# Dash 390

Android motorcycle dash in the style of the current KTM TFT displays. Receives telemetry
from an ESP32 over Bluetooth Low Energy and shows:

- a mirrored rev band (0–12 ×1000 rpm, redline 10–12) running from both screen edges
  towards the big gear number in the centre (orange, green `N`, red at the redline),
- speed in km/h, lean angle in degrees, odometer,
- fuel level in percent and coolant temperature in °C, each with a level bar,
- traction control, ABS and cruise control state,
- tell-tales for check engine, general warning, TC off, ABS off, cruise and coolant overheat,
- a `MENU` button (settings, still empty) that is only there while the bike stands still,
- a `READY TO RACE` loading screen at start-up (tap to skip).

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
- The status next to the clock shows what is going on. A red status can be tapped to fix it
  (grant permission, switch Bluetooth on, switch location on).
- **MENU → START DEMO** runs demo mode (simulated ride); tap the screen to leave it.
- The screen stays on and the app runs full-screen in landscape (both rotations).

## ESP32 side

The BLE service and packet layout are specified in
[docs/ESP32_BLE_PROTOCOL.md](docs/ESP32_BLE_PROTOCOL.md). A detailed guide for writing the
firmware (structure, measuring, code fragments, testing, troubleshooting) is in
[docs/ESP32_FIRMWARE_GUIDE.md](docs/ESP32_FIRMWARE_GUIDE.md).
In short: advertise as `Dash390`, notify 20 bytes (`uint16` rpm, `uint16` speed in 0.1 km/h,
then gear, fuel %, coolant, lean angle, status flags incl. turn signals, `uint32` odometer
and 7 placeholder bytes for future data, little-endian;
the first 4 bytes alone are enough for rpm and speed) on characteristic `4d6f746f-4461-7368-3339-300000000002` at 10–20 Hz.

## Test without the ESP32

`tools/esp32_emulator.py` makes a Windows PC act as the ESP32 (same BLE service and packets):

```bash
pip install -r tools/requirements.txt
```

```bash
python tools/esp32_emulator.py
```

Options: `--fixed 8600 97.3` (constant values), `--sweep` (0–12000 rpm sweep), `--rate 10` (packets per second),
`--basic` (send only rpm and speed, like the first firmware).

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
