package com.dash390.app;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;

public final class MainActivity extends Activity implements BleClient.Listener {

    private static final int REQ_PERMISSIONS = 1;
    private static final int REQ_ENABLE_BT = 2;
    /** Connected but nothing received for this long -> show dashes. */
    private static final long DATA_TIMEOUT_MS = 2000;

    /** What currently prevents us from talking to the ESP32 (decides what a tap does). */
    private enum Blocker { NONE, NO_BLE, PERMISSION, BLUETOOTH_OFF, LOCATION_OFF }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private DashView dash;
    private BluetoothAdapter adapter;
    private BleClient ble;

    private Blocker blocker = Blocker.NONE;
    private boolean started;
    private boolean permissionAsked;
    private boolean permissionAskedByTap;
    private boolean enableAsked;
    private boolean receiverRegistered;
    private BleClient.State linkState = BleClient.State.IDLE;
    private long lastDataMs;

    private boolean demo;
    private final DemoRide demoRide = new DemoRide();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        dash = new DashView(this);
        setContentView(dash);
        dash.setOnClickListener(v -> onTap());
        dash.setOnLongClickListener(v -> {
            setDemo(!demo);
            return true;
        });

        BluetoothManager manager = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
        adapter = manager == null ? null : manager.getAdapter();
        boolean hasLe = getPackageManager().hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE);
        if (adapter != null && hasLe) {
            ble = new BleClient(this, adapter, this);
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        started = true;
        IntentFilter btState = new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Protected system broadcast, so "exported" cannot be spoofed by other apps.
            registerReceiver(bluetoothStateReceiver, btState, Context.RECEIVER_EXPORTED);
        } else {
            registerReceiver(bluetoothStateReceiver, btState);
        }
        receiverRegistered = true;
        handler.post(watchdog);
        if (demo) {
            handler.post(demoTick);
        } else {
            tryStart();
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        started = false;
        if (receiverRegistered) {
            unregisterReceiver(bluetoothStateReceiver);
            receiverRegistered = false;
        }
        handler.removeCallbacks(watchdog);
        handler.removeCallbacks(demoTick);
        if (ble != null) ble.stop();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    @SuppressWarnings("deprecation")
    private void hideSystemBars() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                c.hide(WindowInsets.Type.systemBars());
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        }
    }

    // ------------------------------------------------------- start-up checks

    /** Works through everything Android requires before a BLE scan; starts the link when all is fine. */
    private void tryStart() {
        if (!started || demo) return;
        if (ble == null) {
            block(Blocker.NO_BLE, "No Bluetooth LE on this device");
            return;
        }
        if (!hasPermissions()) {
            block(Blocker.PERMISSION, "Bluetooth permission needed - tap to allow");
            if (!permissionAsked) {
                permissionAsked = true;
                permissionAskedByTap = false;
                requestPermissions(requiredPermissions(), REQ_PERMISSIONS);
            }
            return;
        }
        if (!adapter.isEnabled()) {
            block(Blocker.BLUETOOTH_OFF, "Bluetooth is off - tap to turn on");
            if (!enableAsked) {
                enableAsked = true;
                askToEnableBluetooth();
            }
            return;
        }
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.R && !isLocationOn()) {
            // Android 11 and older return no BLE scan results while location is off.
            block(Blocker.LOCATION_OFF, "Location is off - tap to turn on");
            return;
        }
        blocker = Blocker.NONE;
        if (ble.isRunning()) {
            showLinkState();
        } else {
            ble.start();
        }
    }

    private void block(Blocker b, String message) {
        blocker = b;
        if (ble != null) ble.stop();
        dash.setLive(false);
        dash.setStatus(message, DashView.DOT_ERROR);
    }

    private void onTap() {
        if (demo) return;
        switch (blocker) {
            case PERMISSION:
                permissionAsked = true;
                permissionAskedByTap = true;
                requestPermissions(requiredPermissions(), REQ_PERMISSIONS);
                break;
            case BLUETOOTH_OFF:
                askToEnableBluetooth();
                break;
            case LOCATION_OFF:
                openSettings(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS));
                break;
            default:
                break;
        }
    }

    private String[] requiredPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return new String[] {Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT};
        }
        return new String[] {Manifest.permission.ACCESS_FINE_LOCATION};
    }

    private boolean hasPermissions() {
        for (String p : requiredPermissions()) {
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) return false;
        }
        return true;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_PERMISSIONS) return;
        if (hasPermissions()) {
            tryStart();
            return;
        }
        // Denied. If Android no longer shows the dialog, a tap has to lead to the app settings page.
        boolean canAskAgain = false;
        for (String p : requiredPermissions()) {
            if (shouldShowRequestPermissionRationale(p)) canAskAgain = true;
        }
        if (permissionAskedByTap && !canAskAgain) {
            permissionAskedByTap = false;
            openSettings(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", getPackageName(), null)));
        }
    }

    @SuppressLint("MissingPermission") // only reached after the permission check in tryStart()
    @SuppressWarnings("deprecation")
    private void askToEnableBluetooth() {
        try {
            startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), REQ_ENABLE_BT);
        } catch (RuntimeException e) {
            openSettings(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_ENABLE_BT) tryStart();
    }

    private void openSettings(Intent intent) {
        try {
            startActivity(intent);
        } catch (RuntimeException ignored) {
            // no such settings screen on this device
        }
    }

    private boolean isLocationOn() {
        LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) return true;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) return lm.isLocationEnabled();
        return lm.isProviderEnabled(LocationManager.GPS_PROVIDER)
                || lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER);
    }

    private final BroadcastReceiver bluetoothStateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            int state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR);
            if (state == BluetoothAdapter.STATE_ON || state == BluetoothAdapter.STATE_OFF) {
                tryStart();
            }
        }
    };

    // ----------------------------------------------------------- BLE events

    @Override
    public void onStateChanged(BleClient.State state) {
        linkState = state;
        if (!demo && blocker == Blocker.NONE) showLinkState();
    }

    @Override
    public void onTelemetry(int rpm, float speedKmh) {
        lastDataMs = SystemClock.uptimeMillis();
        if (demo || blocker != Blocker.NONE) return;
        dash.setLive(true);
        dash.setValues(rpm, speedKmh);
        dash.setStatus("Connected", DashView.DOT_OK);
    }

    private void showLinkState() {
        switch (linkState) {
            case CONNECTED:
                // Numbers appear with the first packet.
                lastDataMs = SystemClock.uptimeMillis();
                dash.setStatus("Connected", DashView.DOT_OK);
                break;
            case CONNECTING:
                dash.setLive(false);
                dash.setStatus("Connecting...", DashView.DOT_BUSY);
                break;
            case SCANNING:
            case IDLE:
            default:
                dash.setLive(false);
                dash.setStatus("Searching for " + BleClient.DEVICE_NAME + "...", DashView.DOT_BUSY);
                break;
        }
    }

    /** Detects a connected ESP32 that has stopped sending. */
    private final Runnable watchdog = new Runnable() {
        @Override
        public void run() {
            if (!demo && blocker == Blocker.NONE && linkState == BleClient.State.CONNECTED
                    && SystemClock.uptimeMillis() - lastDataMs > DATA_TIMEOUT_MS) {
                dash.setLive(false);
                dash.setStatus("Connected - no data", DashView.DOT_BUSY);
            }
            handler.postDelayed(this, 500);
        }
    };

    // ----------------------------------------------------------------- demo

    /** Long-press toggles a simulated ride so the dash can be tried without the bike. */
    private void setDemo(boolean on) {
        demo = on;
        handler.removeCallbacks(demoTick);
        if (on) {
            if (ble != null) ble.stop();
            demoRide.reset();
            dash.setLive(true);
            dash.setStatus("Demo - long-press to exit", DashView.DOT_BUSY);
            handler.post(demoTick);
        } else {
            dash.setLive(false);
            tryStart();
        }
    }

    private final Runnable demoTick = new Runnable() {
        @Override
        public void run() {
            if (!demo || !started) return;
            demoRide.step();
            dash.setValues(demoRide.rpm, demoRide.speedKmh());
            handler.postDelayed(this, 33);
        }
    };

    /** Runs up through six gears to the redline, then brakes back down, forever. */
    private static final class DemoRide {
        private static final float[] KMH_PER_1000_RPM = {5.2f, 7.6f, 9.8f, 11.9f, 13.8f, 15.4f};
        float rpm;
        int gear;
        boolean braking;

        void reset() {
            rpm = 1600f;
            gear = 0;
            braking = false;
        }

        void step() {
            if (!braking) {
                rpm += 150f - gear * 18f;
                if (rpm >= 11400f) {
                    if (gear < KMH_PER_1000_RPM.length - 1) {
                        rpm *= KMH_PER_1000_RPM[gear] / KMH_PER_1000_RPM[gear + 1];
                        gear++;
                    } else {
                        braking = true;
                    }
                }
            } else {
                rpm -= 110f;
                if (rpm <= 4200f && gear > 0) {
                    rpm *= KMH_PER_1000_RPM[gear] / KMH_PER_1000_RPM[gear - 1];
                    gear--;
                } else if (rpm <= 1600f) {
                    braking = false;
                }
            }
        }

        float speedKmh() {
            return rpm / 1000f * KMH_PER_1000_RPM[gear];
        }
    }
}
