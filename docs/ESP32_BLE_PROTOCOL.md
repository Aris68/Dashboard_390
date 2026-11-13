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
| Payload | 20 bytes, little-endian (see below); shorter packets (down to the first 4) also work |
| Send rate | 10–20 Hz, continuously |
| Pairing / bonding / PIN | none |

## Payload

One notification = one packet of **20 bytes**, little-endian. 20 bytes is the most one
notification carries at the default MTU; bytes 13–19 are placeholders for future data.

| Byte | Type | Meaning | Unit / coding | "Unknown" value |
|---|---|---|---|---|
| 0–1 | `uint16` | Engine speed | 1 rpm | – |
| 2–3 | `uint16` | Rear wheel speed | 0.1 km/h | – |
| 4 | `uint8` | Gear | 0 = neutral, 1–6 | `0xFF` |
| 5 | `uint8` | Fuel level | 0–100 % | `0xFF` |
| 6 | `uint8` | Coolant temperature | °C + 40 (0 = −40 °C, 127 = 87 °C) | `0xFF` |
| 7 | `int8` | Lean angle | degrees, negative = leaning left | `-128` (`0x80`) |
| 8 | `uint8` | Status flags | bit field, see below | – |
| 9–12 | `uint32` | Odometer | 0.1 km | `0xFFFFFFFF` |
| 13 | `uint8` | Extra flags | bit field, **all reserved**, send 0 | – |
| 14–15 | `uint16` | Spare slot 0 | reserved for future data | `0xFFFF` |
| 16–17 | `uint16` | Spare slot 1 | reserved for future data | `0xFFFF` |
| 18–19 | `uint16` | Spare slot 2 | reserved for future data | `0xFFFF` |

Status flags (byte 8), bit set = true:

| Bit | Mask | Meaning | On the dash |
|---|---|---|---|
| 0 | `0x01` | Check engine (MIL) | amber engine symbol |
| 1 | `0x02` | General warning | red warning triangle |
| 2 | `0x04` | Traction control **enabled** | `TRACTION ON`; when clear: `OFF` + amber TC lamp |
| 3 | `0x08` | ABS **enabled** | `ABS ON`; when clear: `OFF` + amber ABS lamp |
| 4 | `0x10` | Cruise control **enabled** | `CRUISE ON` + green cruise symbol |
| 5 | `0x20` | Left turn signal lamp **lit** | green left arrow |
| 6 | `0x40` | Right turn signal lamp **lit** | green right arrow |
| 7 | | reserved, send 0 | |

Turn signals: set the bit while the lamp is actually lit, i.e. mirror the bike's flasher
output (it switches on and off by itself about 1.5 times a second). The arrow then flashes
in step with the bike. Hazard lights = both bits. Sample the lamp line at least at the
10–20 Hz send rate; do not latch or debounce it for longer than ~50 ms.

Example: 8600 rpm, 97.3 km/h, 4th gear, 62 % fuel, 87 °C, 32° left, check engine on with
TC and ABS enabled, 12 345.6 km, placeholders unused is sent as

`98 21 CD 03 04 3E 7F E0 0D 40 E2 01 00 00 FF FF FF FF FF FF`

```c
static void encode_packet(uint8_t p[20], uint16_t rpm, float speed_kmh, uint8_t gear,
                          uint8_t fuel_percent, int coolant_c, int lean_deg,
                          uint8_t flags, uint32_t odo_tenths_km)
{
    uint16_t speed10 = (uint16_t)(speed_kmh * 10.0f + 0.5f);
    p[0] = rpm & 0xFF;      p[1] = rpm >> 8;
    p[2] = speed10 & 0xFF;  p[3] = speed10 >> 8;
    p[4] = gear;                          // 0 = N, 1..6, 0xFF = unknown
    p[5] = fuel_percent;                  // 0..100, 0xFF = unknown
    p[6] = (uint8_t)(coolant_c + 40);     // 0xFF = unknown
    p[7] = (uint8_t)(int8_t)lean_deg;     // -128 = unknown
    p[8] = flags;
    p[9]  = odo_tenths_km & 0xFF;         p[10] = (odo_tenths_km >> 8) & 0xFF;
    p[11] = (odo_tenths_km >> 16) & 0xFF; p[12] = (odo_tenths_km >> 24) & 0xFF;
    p[13] = 0;                            // extra flags, reserved
    for (int i = 14; i < 20; i++) p[i] = 0xFF;   // spare slots 0-2 unused
}
// set characteristic value to p (20 bytes) and notify
```

More test packets, a struct-based encoder with range checks, and where each value
usually comes from on the bike are in [ESP32_FIRMWARE_GUIDE.md](ESP32_FIRMWARE_GUIDE.md)
(sections 3 and 6).

- **Send what you have.** A value you cannot measure yet is sent as its "unknown" value
  and the dash shows dashes for it. The packet may also simply be cut short: the old
  4-byte packet (rpm + speed only) and the 13-byte packet of earlier firmware still
  work, and everything after the last byte sent counts as unknown. Byte 8 has no unknown value, so either send real flags or stop the
  packet before it.
- Bytes after the 20th are ignored. Packets shorter than 4 bytes are dropped.
- **Adding data later:** put it into a spare slot (a `uint16` each, `0xFFFF` = not sent)
  or a free bit of byte 13, so the packet length and every existing byte stay as they
  are. The app already decodes these into `Telemetry.extraFlags` and `Telemetry.spare[]`;
  showing a new value only needs a named constant there and drawing code in `DashView`.
  Going past 20 bytes would need an MTU exchange, so use the placeholders first.
- The rev band stops at 12 000 rpm; the small rpm readout shows the real value. From
  10 000 rpm the band and the gear number turn red.
- The coolant symbol and readout turn red from 115 °C, the readout is blue below 50 °C.
  The fuel readout turns amber at 15 % and below.
- The MENU (settings) button is only shown while the speed is below 0.5 km/h.
- The app smooths the rev band itself. Send raw (or lightly filtered) values, do not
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
shows `NO DATA` and dashes, so **keep notifying even when the values
do not change** (bike standing still, engine off).

## Pointers per framework

**Arduino (NimBLE-Arduino, or the built-in `BLEDevice` library)**

- `BLEDevice::init("Dash390")`, create a server, a service with the service UUID and
  one characteristic with `PROPERTY_NOTIFY` (`| PROPERTY_READ` if wanted).
- With the built-in library add the descriptor yourself: `addDescriptor(new BLE2902())`.
  NimBLE creates the `0x2902` descriptor automatically for NOTIFY characteristics.
- Add the service UUID to the advertising data (`addServiceUUID(...)`) and start advertising.
- In the loop / a timer every 50–100 ms: `setValue(pkt, 20); notify();`.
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
  holding the 20 bytes; only while a central is subscribed (`BLE_GAP_EVENT_SUBSCRIBE`).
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

- In the app, open **MENU → START DEMO**: demo mode runs a simulated ride (tap the screen to stop it).
- To test the real link, notify a fixed packet such as `98 21 CD 03 04 3E 7F E0 0D 40 E2 01 00 00 FF FF FF FF FF FF` at 10 Hz: the dash must
  show 8600 rpm, 97 km/h, gear 4, 62 %, 87 °C, 32° left and 012345 km. The free "nRF Connect" phone app is handy for checking that the
  ESP32 advertises the name/UUID and that the characteristic notifies, before trying the dash.
