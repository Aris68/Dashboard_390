# Dash 390

Android motorcycle dash. Receives engine rpm and rear wheel speed from an ESP32
over Bluetooth Low Energy and shows an analogue tachometer (0–12 ×1000 rpm, redline
10–12, orange needle) next to a large digital speed readout in km/h.

![Dash preview](docs/preview.png)

## Install

1. Copy [release/Dash390.apk](release/Dash390.apk) to the phone (or download it on the phone).
2. Open it. Android asks once to allow installing from that source (file manager / browser) — allow, then Install.
3. Start **Dash 390** and allow the "Nearby devices" permission
   (on Android 11 and older: Location, which Android requires for BLE scanning, and location must be switched on).

Requires Android 8.0 or newer with Bluetooth LE.

## Use

- The app searches for the ESP32 (`Dash390`) on its own, connects, and reconnects after any drop.
  No pairing in the Android Bluetooth settings is needed.
- The status line at the top right shows what is going on. A red status can be tapped to fix it
  (grant permission, switch Bluetooth on, switch location on).
- **Long-press** the screen for demo mode (simulated ride), long-press again to leave it.
- The screen stays on and the app runs full-screen in landscape (both rotations).

## ESP32 side

The BLE service and packet layout are specified in
[docs/ESP32_BLE_PROTOCOL.md](docs/ESP32_BLE_PROTOCOL.md). A detailed guide for writing the
firmware (structure, measuring, code fragments, testing, troubleshooting) is in
[docs/ESP32_FIRMWARE_GUIDE.md](docs/ESP32_FIRMWARE_GUIDE.md).
In short: advertise as `Dash390`, notify 4 bytes (`uint16` rpm, `uint16` speed in 0.1 km/h,
little-endian) on characteristic `4d6f746f-4461-7368-3339-300000000002` at 10–20 Hz.

## Test without the ESP32

`tools/esp32_emulator.py` makes a Windows PC act as the ESP32 (same BLE service and packets):

```bash
pip install -r tools/requirements.txt
```

```bash
python tools/esp32_emulator.py
```

Options: `--fixed 8600 97.3` (constant values), `--sweep` (0–12000 rpm sweep), `--rate 10` (packets per second).

## Build from source

Needs JDK 17 and the Android SDK (platform 34, build-tools 34.0.0). Point
`local.properties` (`sdk.dir=...`) or `ANDROID_HOME` at the SDK, then:

```bash
./gradlew assembleRelease
```

The APK lands in `app/build/outputs/apk/release/`. `./gradlew testReleaseUnitTest`
renders the dash off-device to `app/build/dash-preview/*.png`.

Source layout (`app/src/main/java/com/dash390/app`):

- `MainActivity.java` – permissions, Bluetooth state, status line, demo mode
- `BleClient.java` – scan, connect, subscribe, reconnect, packet decoding
- `DashView.java` – all drawing
