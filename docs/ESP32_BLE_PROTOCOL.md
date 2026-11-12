# ESP32 → Dash 390 BLE protocol

What the ESP32 firmware has to do so the Android app finds it and shows data.
This is a specification with pointers, not finished firmware. For a longer walk-through
(timing, firmware structure, measuring, code fragments, testing, troubleshooting) see
[ESP32_FIRMWARE_GUIDE.md](ESP32_FIRMWARE_GUIDE.md).

## Summary

| Item | Value |
|---|---|
| Radio | Bluetooth Low Energy, ESP32 is the **peripheral / GATT server** |
| Advertised name | `Dash390` |
| Service UUID | `4d6f746f-4461-7368-3339-300000000001` |
| Telemetry characteristic UUID | `4d6f746f-4461-7368-3339-300000000002` |
| Characteristic properties | **NOTIFY** (READ optional) |
| Descriptor | Client Characteristic Configuration `0x2902` (required) |
| Payload | 4 bytes, little-endian (see below) |
| Send rate | 10–20 Hz, continuously |
| Pairing / bonding / PIN | none |

## Payload

One notification = one packet of 4 bytes:

| Byte | Type | Meaning | Unit | Example |
|---|---|---|---|---|
| 0–1 | `uint16` LE | Engine speed | 1 rpm | 8600 rpm → `98 21` |
| 2–3 | `uint16` LE | Rear wheel speed | 0.1 km/h | 97.3 km/h → 973 → `CD 03` |

So 8600 rpm at 97.3 km/h is sent as `98 21 CD 03`.

```c
uint16_t rpm     = engine_rpm;                        // 0..65535
uint16_t speed10 = (uint16_t)(speed_kmh * 10.0f + 0.5f);
uint8_t  pkt[4]  = { rpm & 0xFF, rpm >> 8, speed10 & 0xFF, speed10 >> 8 };
// set characteristic value to pkt (4 bytes) and notify
```

- The app ignores any bytes after the first four, so the packet can be extended later.
- Packets shorter than 4 bytes are dropped.
- The tacho needle stops at 12 000 rpm; the digital rpm readout shows the real value.
- The app smooths the needle itself. Send raw (or lightly filtered) values, do not
  add heavy averaging on the ESP32.

## Advertising

The app scans with two filters and accepts a device that matches **either**:

1. the advertisement contains the 128-bit service UUID above, or
2. the advertised complete local name is exactly `Dash390`.

Do both. Flags (3 bytes) + 128-bit UUID (18 bytes) + name `Dash390` (9 bytes) is
30 bytes, which fits in a single 31-byte advertisement; the name may also go in the
scan response. Use connectable undirected advertising, interval about 100 ms.

**Restart advertising in the disconnect callback.** Most ESP32 BLE stacks stop
advertising once a central connects; if it is not restarted the phone can never
reconnect after the first drop.

## Connection sequence (what the app does)

1. Scan → connect (LE transport) → discover services.
2. Looks up the service and the telemetry characteristic by UUID.
3. Writes `01 00` to the `0x2902` descriptor to enable notifications
   (`02 00` if the characteristic only supports INDICATE).
4. Requests a high-priority (short) connection interval.
5. Shows data from every notification.

If any step fails, or takes longer than 12 s in total, the app disconnects and
starts scanning again. If the link is up but no packet arrives for 2 s, the app
shows `CONNECTED - NO DATA` and dashes, so **keep notifying even when the values
do not change** (bike standing still, engine off).

## Pointers per framework

**Arduino (NimBLE-Arduino, or the built-in `BLEDevice` library)**

- `BLEDevice::init("Dash390")`, create a server, a service with the service UUID and
  one characteristic with `PROPERTY_NOTIFY` (`| PROPERTY_READ` if wanted).
- With the built-in library add the descriptor yourself: `addDescriptor(new BLE2902())`.
  NimBLE creates the `0x2902` descriptor automatically for NOTIFY characteristics.
- Add the service UUID to the advertising data (`addServiceUUID(...)`) and start advertising.
- In the loop / a timer every 50–100 ms: `setValue(pkt, 4); notify();`.
- In `onDisconnect` of the server callbacks: start advertising again.
- UUIDs are passed as the strings shown in the table.

**ESP-IDF (NimBLE host)**

- UUIDs are written least-significant byte first:
  - service: `BLE_UUID128_INIT(0x01,0x00,0x00,0x00,0x00,0x30,0x39,0x33,0x68,0x73,0x61,0x44,0x6f,0x74,0x6f,0x4d)`
  - telemetry: `BLE_UUID128_INIT(0x02,0x00,0x00,0x00,0x00,0x30,0x39,0x33,0x68,0x73,0x61,0x44,0x6f,0x74,0x6f,0x4d)`
- Characteristic flags: `BLE_GATT_CHR_F_NOTIFY` (`| BLE_GATT_CHR_F_READ`). NimBLE adds the CCCD itself.
- `ble_svc_gap_device_name_set("Dash390")`; put `uuids128` and the complete name in the
  advertising fields.
- Send with `ble_gatts_notify_custom(conn_handle, chr_val_handle, om)` where `om` is an mbuf
  holding the 4 bytes; only while a central is subscribed (`BLE_GAP_EVENT_SUBSCRIBE`).
- On `BLE_GAP_EVENT_DISCONNECT` start advertising again.

**Any ESP32 with BLE works** (ESP32, S3, C3, C6, H2). Bluetooth Classic / SPP is not used.

## Measuring hints

- Do the pulse timing in an interrupt / PCNT / RMT capture, and keep BLE work in a task;
  never call BLE functions from an ISR.
- Speed: `km/h = wheel_pulses_per_second / pulses_per_wheel_rev × tyre_circumference_m × 3.6`.
- RPM: `rpm = ignition_or_crank_pulses_per_second × 60 / pulses_per_crank_rev`.
- Send 0 when no pulse has arrived for ~0.5 s (wheel stopped / engine off); otherwise
  the last value would stay on the dash.

## Quick test without the bike

- In the app, **long-press** the screen: demo mode runs a simulated ride (long-press again to exit).
- To test the real link, notify a fixed packet such as `98 21 CD 03` at 10 Hz: the dash must
  show 8600 rpm and 97 km/h. The free "nRF Connect" phone app is handy for checking that the
  ESP32 advertises the name/UUID and that the characteristic notifies, before trying the dash.
