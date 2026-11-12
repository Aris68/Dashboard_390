package com.dash390.app;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.BluetoothStatusCodes;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Finds the ESP32, connects, subscribes to the telemetry characteristic and
 * keeps the link alive (automatic re-scan / re-connect on any failure).
 *
 * All public methods must be called on the main thread; the listener is always
 * invoked on the main thread. The caller is responsible for holding the
 * Bluetooth runtime permissions before calling {@link #start()}.
 *
 * The wire format is documented in docs/ESP32_BLE_PROTOCOL.md.
 */
@SuppressLint("MissingPermission")
final class BleClient {

    /** Advertised name of the ESP32. */
    static final String DEVICE_NAME = "Dash390";
    static final UUID SERVICE_UUID = UUID.fromString("4d6f746f-4461-7368-3339-300000000001");
    static final UUID TELEMETRY_UUID = UUID.fromString("4d6f746f-4461-7368-3339-300000000002");
    private static final UUID CCCD_UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    /** Android blocks apps that start more than 5 scans in 30 s, so space them out. */
    private static final long MIN_SCAN_INTERVAL_MS = 6500;
    private static final long RESCAN_DELAY_MS = 500;
    /** Max time from "device found" to "notifications enabled". */
    private static final long SETUP_TIMEOUT_MS = 12000;

    enum State { IDLE, SCANNING, CONNECTING, CONNECTED }

    interface Listener {
        void onStateChanged(State state);

        void onTelemetry(int rpm, float speedKmh);
    }

    private final Context context;
    private final BluetoothAdapter adapter;
    private final Listener listener;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private boolean running;
    private boolean scanning;
    private long lastScanStart = -MIN_SCAN_INTERVAL_MS;
    private BluetoothLeScanner scanner;
    private BluetoothGatt gatt;
    private State state = State.IDLE;

    BleClient(Context context, BluetoothAdapter adapter, Listener listener) {
        this.context = context.getApplicationContext();
        this.adapter = adapter;
        this.listener = listener;
    }

    boolean isRunning() {
        return running;
    }

    void start() {
        if (running) return;
        running = true;
        scheduleScan();
    }

    void stop() {
        if (!running) return;
        running = false;
        handler.removeCallbacksAndMessages(null);
        stopScan();
        closeGatt();
        setState(State.IDLE);
    }

    // ------------------------------------------------------------------ scan

    private final Runnable startScanRunnable = this::startScan;

    private void scheduleScan() {
        if (!running) return;
        setState(State.SCANNING);
        long sinceLast = SystemClock.uptimeMillis() - lastScanStart;
        long delay = Math.max(RESCAN_DELAY_MS, MIN_SCAN_INTERVAL_MS - sinceLast);
        handler.removeCallbacks(startScanRunnable);
        handler.postDelayed(startScanRunnable, delay);
    }

    private void startScan() {
        if (!running || scanning || gatt != null) return;
        scanner = adapter.isEnabled() ? adapter.getBluetoothLeScanner() : null;
        if (scanner == null) {
            // Bluetooth is off or still starting up; try again shortly.
            handler.removeCallbacks(startScanRunnable);
            handler.postDelayed(startScanRunnable, 2000);
            return;
        }
        List<ScanFilter> filters = new ArrayList<>();
        filters.add(new ScanFilter.Builder().setServiceUuid(new ParcelUuid(SERVICE_UUID)).build());
        filters.add(new ScanFilter.Builder().setDeviceName(DEVICE_NAME).build());
        ScanSettings settings = new ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build();
        lastScanStart = SystemClock.uptimeMillis();
        try {
            scanner.startScan(filters, settings, scanCallback);
            scanning = true;
        } catch (RuntimeException e) {
            // e.g. permission revoked or adapter switched off in between
            scheduleScan();
        }
    }

    private void stopScan() {
        if (!scanning) return;
        scanning = false;
        try {
            if (scanner != null && adapter.isEnabled()) scanner.stopScan(scanCallback);
        } catch (RuntimeException ignored) {
            // adapter went away; nothing left to stop
        }
    }

    private final ScanCallback scanCallback = new ScanCallback() {
        @Override
        public void onScanResult(int callbackType, ScanResult result) {
            final BluetoothDevice device = result.getDevice();
            handler.post(() -> onDeviceFound(device));
        }

        @Override
        public void onScanFailed(int errorCode) {
            handler.post(() -> {
                if (!running) return;
                scanning = false;
                scheduleScan();
            });
        }
    };

    private void onDeviceFound(BluetoothDevice device) {
        if (!running || !scanning || gatt != null) return;
        stopScan();
        setState(State.CONNECTING);
        handler.postDelayed(setupTimeout, SETUP_TIMEOUT_MS);
        try {
            gatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE);
        } catch (RuntimeException e) {
            gatt = null;
        }
        if (gatt == null) dropLinkAndRescan();
    }

    // ------------------------------------------------------------------ gatt

    private final Runnable setupTimeout = () -> {
        if (running && state != State.CONNECTED) dropLinkAndRescan();
    };

    private void dropLinkAndRescan() {
        handler.removeCallbacks(setupTimeout);
        closeGatt();
        scheduleScan();
    }

    private void closeGatt() {
        BluetoothGatt g = gatt;
        gatt = null;
        if (g == null) return;
        try {
            g.disconnect();
            g.close();
        } catch (RuntimeException ignored) {
            // already gone
        }
    }

    private final BluetoothGattCallback gattCallback = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
            handler.post(() -> {
                if (g != gatt) return; // stale callback from a closed link
                if (status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED) {
                    if (!safeDiscover(g)) dropLinkAndRescan();
                } else {
                    dropLinkAndRescan();
                }
            });
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt g, int status) {
            handler.post(() -> {
                if (g != gatt) return;
                if (status != BluetoothGatt.GATT_SUCCESS || !subscribe(g)) dropLinkAndRescan();
            });
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor descriptor, int status) {
            handler.post(() -> {
                if (g != gatt || !CCCD_UUID.equals(descriptor.getUuid())) return;
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    dropLinkAndRescan();
                    return;
                }
                handler.removeCallbacks(setupTimeout);
                try {
                    g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH);
                } catch (RuntimeException ignored) {
                    // only an optimisation
                }
                setState(State.CONNECTED);
            });
        }

        // Android 13+ delivers the value as a parameter.
        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] value) {
            if (TELEMETRY_UUID.equals(c.getUuid())) deliver(g, value);
        }

        // Android 12 and older.
        @Override
        @SuppressWarnings("deprecation")
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return; // handled above
            if (TELEMETRY_UUID.equals(c.getUuid())) deliver(g, c.getValue());
        }
    };

    private boolean safeDiscover(BluetoothGatt g) {
        try {
            return g.discoverServices();
        } catch (RuntimeException e) {
            return false;
        }
    }

    @SuppressWarnings("deprecation")
    private boolean subscribe(BluetoothGatt g) {
        try {
            BluetoothGattService service = g.getService(SERVICE_UUID);
            if (service == null) return false;
            BluetoothGattCharacteristic c = service.getCharacteristic(TELEMETRY_UUID);
            if (c == null) return false;
            BluetoothGattDescriptor cccd = c.getDescriptor(CCCD_UUID);
            if (cccd == null) return false;
            if (!g.setCharacteristicNotification(c, true)) return false;

            boolean canNotify = (c.getProperties() & BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0;
            byte[] enable = canNotify
                    ? BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    : BluetoothGattDescriptor.ENABLE_INDICATION_VALUE;

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                return g.writeDescriptor(cccd, enable) == BluetoothStatusCodes.SUCCESS;
            }
            cccd.setValue(enable);
            return g.writeDescriptor(cccd);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Called on a Bluetooth binder thread. */
    private void deliver(BluetoothGatt g, byte[] value) {
        final int[] decoded = decode(value);
        if (decoded == null) return;
        handler.post(() -> {
            if (g != gatt || !running) return;
            listener.onTelemetry(decoded[0], decoded[1] / 10f);
        });
    }

    /**
     * Telemetry packet, little-endian: uint16 rpm, uint16 speed in 0.1 km/h.
     * Extra trailing bytes are ignored so the packet can grow later.
     *
     * @return {rpm, speed in 0.1 km/h} or null if the packet is too short
     */
    static int[] decode(byte[] v) {
        if (v == null || v.length < 4) return null;
        int rpm = (v[0] & 0xFF) | ((v[1] & 0xFF) << 8);
        int speedTenths = (v[2] & 0xFF) | ((v[3] & 0xFF) << 8);
        return new int[] {rpm, speedTenths};
    }

    private void setState(State s) {
        if (state == s) return;
        state = s;
        listener.onStateChanged(s);
    }
}
