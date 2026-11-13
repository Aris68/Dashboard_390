# ESP32 firmware guide for Dash 390

A walk-through for writing the ESP32 code that feeds the Android dash.
[ESP32_BLE_PROTOCOL.md](ESP32_BLE_PROTOCOL.md) is the short specification; this
document explains the reasoning, the timing the app expects, how to structure the
firmware, and how to test each step.

The code fragments are starting points to adapt, not finished firmware. **They have
not been compiled or run on a board.** Check names against the version of ESP-IDF or
the BLE library you actually use.

Contents:

1. [What the firmware must do](#1-what-the-firmware-must-do)
2. [The BLE interface in detail](#2-the-ble-interface-in-detail)
3. [The packet](#3-the-packet)
4. [What the app does, and what it expects when](#4-what-the-app-does-and-what-it-expects-when)
5. [Firmware structure](#5-firmware-structure)
6. [Measuring wheel speed and rpm](#6-measuring-wheel-speed-and-rpm)
7. [ESP-IDF (NimBLE) fragments](#7-esp-idf-nimble-fragments)
8. [Arduino (NimBLE-Arduino) fragments](#8-arduino-nimble-arduino-fragments)
9. [Bring-up and testing, step by step](#9-bring-up-and-testing-step-by-step)
10. [Troubleshooting by symptom](#10-troubleshooting-by-symptom)
11. [Extending the packet later](#11-extending-the-packet-later)

---

## 1. What the firmware must do

Checklist. If every line is true, the app works.

- [ ] Runs as a BLE **peripheral** with a **GATT server**.
- [ ] Advertises, connectable, with the 128-bit service UUID in the advertisement and the name `Dash390`.
- [ ] Has one primary service with one characteristic that supports **NOTIFY**.
- [ ] That characteristic has a Client Characteristic Configuration descriptor (`0x2902`).
- [ ] Requires no pairing, bonding, PIN or encryption.
- [ ] While a phone is subscribed, notifies the **20-byte** packet of section 3 **10–20 times per second, always**, including when the values are zero or unchanged.
- [ ] Fills every field it cannot measure with that field's "unknown" value.
- [ ] Restarts advertising every time the phone disconnects.
- [ ] Sends 0 for a value whose sensor has gone quiet (wheel stopped, engine off).

## 2. The BLE interface in detail

### Roles

| | ESP32 | Phone |
|---|---|---|
| GAP role | Peripheral (advertises) | Central (scans, connects) |
| GATT role | Server (owns the data) | Client (subscribes) |
| Data direction | sends notifications | receives |

The phone never writes data to the ESP32. The only thing it writes is the `0x2902`
descriptor, to switch notifications on.

### GATT table

| Attribute | UUID | Properties | Value |
|---|---|---|---|
| Primary service | `4d6f746f-4461-7368-3339-300000000001` | – | – |
| Telemetry characteristic | `4d6f746f-4461-7368-3339-300000000002` | NOTIFY (READ optional) | 20-byte packet |
| CCC descriptor | `0x2902` | read / write, no security | `01 00` when the phone subscribes |

The UUIDs spell `MotoDash390` in ASCII followed by a counter. They are ordinary custom
128-bit UUIDs; nothing depends on the spelling.

Many stacks want 128-bit UUIDs **least-significant byte first**:

| UUID | Bytes, LSB first |
|---|---|
| Service | `01 00 00 00 00 30 39 33 68 73 61 44 6f 74 6f 4d` |
| Telemetry | `02 00 00 00 00 30 39 33 68 73 61 44 6f 74 6f 4d` |

If the phone connects but then drops after about a second, a reversed UUID is the first
thing to check: the app looks the service up by UUID and gives up if it is not there.

### Advertising

The app scans with two filters and takes the first device that matches **either**:

1. the advertisement lists the service UUID, or
2. the advertised complete local name is exactly `Dash390` (case-sensitive).

Do both. Everything fits in one legacy advertisement (31 bytes maximum):

| Field | Bytes | Content |
|---|---|---|
| Flags | 3 | `02 01 06` (general discoverable, BR/EDR not supported) |
| Complete list of 128-bit UUIDs | 18 | `11 07` + 16 UUID bytes, LSB first |
| Complete local name | 9 | `08 09` + `Dash390` |
| **Total** | **30** | |

A longer name will not fit next to the UUID. If you want one, put the name in the
**scan response** and keep the UUID in the advertisement.

Settings:

- Type: connectable, undirected, general discoverable.
- Interval: 100 ms is a good value (found within a second, low power cost). Up to about
  250 ms still feels quick.
- Address: public or static random both work. The app does not remember the address,
  it finds the device again by UUID/name each time.

**Advertising stops when a central connects.** This is normal BLE behaviour. The
firmware must start it again in the disconnect handler, otherwise the phone can never
reconnect after the first drop (ignition off/on, walking away and back).

## 3. The packet

One notification carries **20 bytes**, little-endian (the most that fits in one
notification at the default MTU). Bytes 0–3 are mandatory; every later field is optional (see "Sending only part of it" below).

| Offset | Size | Type | Field | Coding | Range | "Unknown" value |
|---|---|---|---|---|---|---|
| 0 | 2 | `uint16` | rpm | 1 rpm | 0 – 65 535 | – |
| 2 | 2 | `uint16` | speed | 0.1 km/h | 0 – 6 553.5 km/h | – |
| 4 | 1 | `uint8` | gear | 0 = neutral, 1–6 | 0 – 6 | `0xFF` |
| 5 | 1 | `uint8` | fuel level | percent | 0 – 100 | `0xFF` |
| 6 | 1 | `uint8` | coolant temperature | °C **+ 40** | −40 – 214 °C | `0xFF` |
| 7 | 1 | `int8` | lean angle | degrees, **negative = left**, positive = right | −127 – 127 | `-128` (`0x80`) |
| 8 | 1 | `uint8` | status flags | bit field, below | | – |
| 9 | 4 | `uint32` | odometer | 0.1 km | 0 – 429 496 729.4 km | `0xFFFFFFFF` |
| 13 | 1 | `uint8` | extra flags | bit field, **all bits reserved** | | send `0` |
| 14 | 2 | `uint16` | spare slot 0 | reserved for future data | | `0xFFFF` |
| 16 | 2 | `uint16` | spare slot 1 | reserved for future data | | `0xFFFF` |
| 18 | 2 | `uint16` | spare slot 2 | reserved for future data | | `0xFFFF` |

Status flags (offset 8). A set bit means "true":

| Bit | Mask | Meaning | Dash when set | Dash when clear |
|---|---|---|---|---|
| 0 | `0x01` | check engine lamp on | amber engine symbol | symbol dark |
| 1 | `0x02` | general warning on | red warning triangle | symbol dark |
| 2 | `0x04` | traction control **enabled** | `TRACTION ON` | `TRACTION OFF`, amber TC lamp |
| 3 | `0x08` | ABS **enabled** | `ABS ON` | `ABS OFF`, amber ABS lamp |
| 4 | `0x10` | cruise control **enabled** | `CRUISE ON`, green cruise symbol | `CRUISE OFF` |
| 5 | `0x20` | left turn signal lamp **lit** | green left arrow | arrow dark |
| 6 | `0x40` | right turn signal lamp **lit** | green right arrow | arrow dark |
| 7 | | reserved | send 0 | |

Note the polarity: for TC and ABS the bit says the system is **enabled**, which is the
normal riding state. A bike with everything working and cruise off sends `0x0C`.

The turn signal bits follow the **lamp**, not the switch: set the bit while the bulb is
lit and clear it while it is dark, so the bike's own flasher makes the arrow blink in
step with the real lamps (hazards = both bits). The app does not blink anything itself.

```c
#define DASH_PACKET_LEN     20
#define DASH_SPARE_SLOTS    3

#define DASH_GEAR_UNKNOWN   0xFF
#define DASH_FUEL_UNKNOWN   0xFF
#define DASH_TEMP_UNKNOWN   INT16_MIN       // pass this as coolant_c
#define DASH_LEAN_UNKNOWN   INT16_MIN       // pass this as lean_deg
#define DASH_ODO_UNKNOWN    0xFFFFFFFFu
#define DASH_SPARE_UNUSED   0xFFFF

#define DASH_FLAG_CHECK_ENGINE  0x01
#define DASH_FLAG_WARNING       0x02
#define DASH_FLAG_TC_ON         0x04
#define DASH_FLAG_ABS_ON        0x08
#define DASH_FLAG_CRUISE_ON     0x10
#define DASH_FLAG_LEFT_IND      0x20     // left turn signal lamp lit
#define DASH_FLAG_RIGHT_IND     0x40     // right turn signal lamp lit

typedef struct {
    uint16_t rpm;            // 1 rpm
    float    speed_kmh;
    uint8_t  gear;           // 0 = N, 1..6, DASH_GEAR_UNKNOWN
    uint8_t  fuel_percent;   // 0..100, DASH_FUEL_UNKNOWN
    int16_t  coolant_c;      // degrees C, DASH_TEMP_UNKNOWN
    int16_t  lean_deg;       // negative = left, DASH_LEAN_UNKNOWN
    uint8_t  flags;          // DASH_FLAG_*
    uint32_t odo_tenths_km;  // 0.1 km, DASH_ODO_UNKNOWN
    uint8_t  extra_flags;    // reserved, 0
    uint16_t spare[DASH_SPARE_SLOTS]; // reserved, DASH_SPARE_UNUSED
} dash_telemetry_t;

static void encode_packet(uint8_t out[DASH_PACKET_LEN], const dash_telemetry_t *t)
{
    float speed = t->speed_kmh < 0.0f ? 0.0f : t->speed_kmh;
    uint32_t s = (uint32_t)(speed * 10.0f + 0.5f);          // round to 0.1 km/h
    if (s > 65535u) s = 65535u;

    out[0] = (uint8_t)(t->rpm & 0xFF);
    out[1] = (uint8_t)(t->rpm >> 8);
    out[2] = (uint8_t)(s & 0xFF);
    out[3] = (uint8_t)(s >> 8);

    out[4] = t->gear <= 6 ? t->gear : DASH_GEAR_UNKNOWN;
    out[5] = t->fuel_percent <= 100 ? t->fuel_percent : DASH_FUEL_UNKNOWN;

    if (t->coolant_c == DASH_TEMP_UNKNOWN) {
        out[6] = 0xFF;
    } else {
        int c = t->coolant_c + 40;                           // offset so -40 C is 0
        out[6] = (uint8_t)(c < 0 ? 0 : (c > 254 ? 254 : c));
    }

    if (t->lean_deg == DASH_LEAN_UNKNOWN) {
        out[7] = 0x80;                                       // -128
    } else {
        int l = t->lean_deg < -127 ? -127 : (t->lean_deg > 127 ? 127 : t->lean_deg);
        out[7] = (uint8_t)(int8_t)l;                         // two's complement
    }

    out[8]  = t->flags & 0x7F;

    out[9]  = (uint8_t)(t->odo_tenths_km & 0xFF);
    out[10] = (uint8_t)((t->odo_tenths_km >> 8) & 0xFF);
    out[11] = (uint8_t)((t->odo_tenths_km >> 16) & 0xFF);
    out[12] = (uint8_t)((t->odo_tenths_km >> 24) & 0xFF);

    out[13] = t->extra_flags;
    for (int i = 0; i < DASH_SPARE_SLOTS; i++) {
        out[14 + 2 * i] = (uint8_t)(t->spare[i] & 0xFF);
        out[15 + 2 * i] = (uint8_t)(t->spare[i] >> 8);
    }
}
```

Test vectors (use these to check your encoder). The first six only vary rpm and speed
and use: gear unknown, fuel unknown, coolant unknown, lean unknown, flags `0x0C`,
odometer unknown, placeholders unused, i.e. the tail `FF FF FF 80 0C FF FF FF FF 00 FF FF FF FF FF FF`.

| rpm | speed (km/h) | Bytes on air | Dash shows |
|---|---|---|---|
| 0 | 0.0 | `00 00 00 00 FF FF FF 80 0C FF FF FF FF 00 FF FF FF FF FF FF` | rev band empty, `0`, speed `0`, MENU button visible |
| 1500 | 0.0 | `DC 05 00 00 FF FF FF 80 0C FF FF FF FF 00 FF FF FF FF FF FF` | idle, `1500` |
| 8600 | 97.3 | `98 21 CD 03 FF FF FF 80 0C FF FF FF FF 00 FF FF FF FF FF FF` | `8600`, `97` |
| 10000 | 120.0 | `10 27 B0 04 FF FF FF 80 0C FF FF FF FF 00 FF FF FF FF FF FF` | start of redline, rev band red |
| 12000 | 165.5 | `E0 2E 77 06 FF FF FF 80 0C FF FF FF FF 00 FF FF FF FF FF FF` | rev band full, `166` |
| 13500 | 180.0 | `BC 34 08 07 FF FF FF 80 0C FF FF FF FF 00 FF FF FF FF FF FF` | rev band stays full, digits show `13500` |

Full packets:

| Situation | Bytes on air | Dash shows |
|---|---|---|
| 8600 rpm, 97.3 km/h, gear 4, fuel 62 %, coolant 87 °C, lean 32° left, check engine on, TC + ABS on, 12 345.6 km | `98 21 CD 03 04 3E 7F E0 0D 40 E2 01 00 00 FF FF FF FF FF FF` | gear `4`, `62%`, `87°C`, `32°` `LEFT`, engine symbol, `012345` |
| 1500 rpm, standing, neutral, fuel 100 %, coolant 34 °C, upright, TC + ABS on, 12 345.0 km | `DC 05 00 00 00 64 4A 00 0C 3A E2 01 00 00 FF FF FF FF FF FF` | green `N`, `100%`, `34°C` in blue, MENU button |
| 11 300 rpm, 142 km/h, gear 5, fuel 9 %, coolant 118 °C, lean 41° right, check engine + warning, TC and ABS off, 99 999.0 km | `24 2C 8C 05 05 09 9E 29 03 36 42 0F 00 00 FF FF FF FF FF FF` | everything red/amber: redline, low fuel, overheating, all lamps |
| 6000 rpm, 120 km/h, gear 6, fuel 50 %, coolant 90 °C, upright, cruise on, TC + ABS on, 500.0 km | `70 17 B0 04 06 32 82 00 1C 88 13 00 00 00 FF FF FF FF FF FF` | `CRUISE ON` in green |
| 1500 rpm, standing, neutral, fuel 100 %, coolant 34 °C, upright, TC + ABS on, hazard lights (both lamps lit this instant), 12 345.0 km | `DC 05 00 00 00 64 4A 00 6C 3A E2 01 00 00 FF FF FF FF FF FF` | both green arrows; send `0C` in byte 8 on the next flasher half-cycle and they go dark |

Worked example for the first full packet: rpm 8600 = `0x2198` → `98 21`; speed 973 =
`0x03CD` → `CD 03`; gear `04`; fuel 62 = `3E`; coolant 87 + 40 = 127 = `7F`; lean −32 =
`E0`; flags check engine `01` + TC `04` + ABS `08` = `0D`; odometer 123 456 = `0x0001E240`
→ `40 E2 01 00`; extra flags `00`; three unused spare slots `FF FF` each.

### Sending only part of it

You do not need every sensor before the dash is useful:

- **A field you cannot measure yet:** send its "unknown" value. The dash shows dashes
  (or a ghost digit) for it and keeps everything else working.
- **Flags have no unknown value.** If you cannot read the rider aid states, send `0x0C`
  (TC and ABS enabled, no lamps) so the dash does not show warnings, or stop the packet
  after byte 7 (next point).
- **Shorter packets are accepted.** The app reads as many fields as fit and treats the
  rest as unknown: 4 bytes = rpm + speed only (the first firmware version), 5 bytes adds
  gear, 8 bytes adds fuel, coolant and lean, 9 adds flags, 13 adds the odometer (the
  packet of earlier firmware), 20 is everything. Fewer than 4 bytes → packet ignored.
  The odometer and each spare slot need all of their bytes.
- Bytes after the 20th are ignored.

How the app treats the values:

- **Rev band**: clamped to 0–12 000. The digital readout shows the real number,
  rounded to the nearest 10.
- **Redline**: 10 000 rpm and above; the rev band and the gear number turn red.
- **Speed**: rounded to whole km/h for display. The MENU (settings) button is shown only
  while the speed is below 0.5 km/h, so send a clean 0 when the wheel has stopped.
- **Gear**: `N` in green for 0, the number in orange for 1–6, a small dash when unknown.
- **Fuel**: bar and percentage, amber at 15 % and below.
- **Coolant**: bar spans 40–120 °C; readout blue below 50 °C, red (plus the red
  temperature symbol) from 115 °C.
- **Lean angle**: shown as a positive number with `LEFT` / `RIGHT` and a tilting bike
  symbol; values beyond ±99° are shown as 99.
- **Odometer**: whole kilometres, six digits.
- **Smoothing**: the app low-pass filters the rev band (about 70 ms time constant).
  Send raw or lightly filtered values; heavy averaging on the ESP32 only adds lag.
  Nothing else is smoothed by the app, so filter fuel level and lean angle yourself
  (section 6).

Common encoding mistakes:

| Mistake | What you see on the dash |
|---|---|
| Big-endian instead of little-endian | 8600 rpm shows as 38 945 (rev band full and red) |
| Coolant sent without the +40 offset | 87 °C shows as `47°C` |
| Lean angle sent as `uint8` / absolute value | bike always leans `RIGHT` |
| TC / ABS bits used as "lamp on" instead of "system enabled" | `OFF` and amber lamps while everything is fine |
| Odometer sent in km or metres instead of 0.1 km | reading 10× too small or 100× too large |
| Speed sent in km/h, not 0.1 km/h | speed is 10× too low (`97` shows as `10`) |
| Sending text such as `"8600,97"` | nonsense numbers; the app reads raw bytes |
| Sending a 2-byte or 3-byte packet | connected but `CONNECTED - NO DATA` |
| Sending `float`s | nonsense numbers |

## 4. What the app does, and what it expects when

### Sequence

```
Phone                                   ESP32
  |  scan (filter: UUID or name)          |  advertising
  |<------------- advertisement ----------|
  |-------------- connect --------------->|  advertising stops
  |-------------- discover services ----->|
  |-------------- write 01 00 to 0x2902 ->|  "subscribed" event
  |-------------- conn. param update ---->|  (asks for a short interval)
  |<------------- notify (20 bytes) ------|  20 Hz
  |<------------- notify (20 bytes) ------|
  |                 ...                   |
  |   link lost / phone leaves            |  disconnect event -> start advertising
```

### Timing the app enforces

| Situation | App behaviour |
|---|---|
| Device found → notifications enabled takes longer than **12 s** | disconnects, scans again |
| Service or characteristic UUID not found | disconnects, scans again |
| No `0x2902` descriptor on the characteristic | disconnects, scans again |
| Descriptor write rejected (e.g. needs encryption) | disconnects, scans again |
| Connected, but no packet for **2 s** | status `NO DATA`, numbers become dashes, rev band empty; recovers on the next packet |
| Link drops | scans again, at the earliest 0.5 s later |
| Several failures in a row | at most one scan start every 6.5 s (an Android limit) |

### Status line on the phone

| Status | Meaning for the firmware |
|---|---|
| `SEARCHING FOR DASH390...` | No matching advertisement seen. ESP32 not advertising, wrong UUID/name in the advertisement, or out of range. |
| `CONNECTING...` | Advertisement seen; connecting / discovering / subscribing. If it flips between this and searching, the GATT table is not what the app expects. |
| `CONNECTED` (dashes) | Subscribed, waiting for the first packet. |
| `CONNECTED` (numbers) | Packets arriving. |
| `CONNECTED - NO DATA` | Subscribed, but nothing received for 2 s. The send loop stopped or the packets are too short. |

### Connection parameters

After subscribing, the app asks Android for a high-priority connection, which makes
the phone request a connection interval of roughly 11–15 ms. Accept it (the default in
both NimBLE and Bluedroid). At 20 notifications per second and 20 bytes each there is a
lot of headroom; the default 23-byte MTU (20 bytes of payload) is exactly enough and no MTU exchange is needed.

## 5. Firmware structure

Keep three things separate: measuring (interrupt-driven), sending (a periodic task),
and the BLE stack (its own task, driven by events).

```
 wheel sensor --> ISR / PCNT --> shared "latest speed" --+
                                                         +--> 20 Hz send task --> notify
 rpm signal ---> ISR / PCNT --> shared "latest rpm" ----+              ^
                                                                        |
 BLE host task: connect / subscribe / disconnect events --> "subscribed" flag
```

Rules that avoid the usual problems:

- **Never call BLE functions from an ISR.** The ISR only records a timestamp or
  increments a counter.
- **One sender.** Only the send task calls notify. Do not notify from the ISR, the BLE
  callbacks and the main loop at the same time.
- **Fixed rate.** Notify every 50 ms (20 Hz) with `vTaskDelayUntil`, whether or not the
  values changed. Do not send "on change only": the app would show `NO DATA` at a
  constant speed. Do not send much faster than 50 Hz either; it gains nothing on screen.
- **Only send while subscribed.** Track the subscribe event (or the connection state)
  and skip the notify call otherwise.
- **Share values safely.** Values written in an ISR and read in a task need to be
  `volatile` and read atomically: a single 32-bit variable is atomic on the ESP32; for
  64-bit timestamps or several related fields use a critical section
  (`portENTER_CRITICAL` / `portENTER_CRITICAL_ISR`).

Send task, in outline:

```c
static void send_task(void *arg)
{
    TickType_t last = xTaskGetTickCount();
    for (;;) {
        vTaskDelayUntil(&last, pdMS_TO_TICKS(50));          // 20 Hz
        if (!phone_subscribed) continue;

        dash_telemetry_t t = {
            .rpm           = measure_rpm(),                 // section 6
            .speed_kmh     = measure_speed_kmh(),           // section 6
            .gear          = read_gear(),                   // section 6, "The other values"
            .fuel_percent  = read_fuel_percent(),
            .coolant_c     = read_coolant_c(),
            .lean_deg      = read_lean_deg(),
            .flags         = read_flags(),
            .odo_tenths_km = read_odometer_tenths_km(),
            .extra_flags   = 0,                             // reserved
            .spare         = { DASH_SPARE_UNUSED, DASH_SPARE_UNUSED, DASH_SPARE_UNUSED },
        };
        // Not wired up yet? Return the DASH_*_UNKNOWN value from that function
        // (flags: DASH_FLAG_TC_ON | DASH_FLAG_ABS_ON).

        uint8_t pkt[DASH_PACKET_LEN];
        encode_packet(pkt, &t);
        notify_packet(pkt, sizeof pkt);                     // section 7 or 8
    }
}
```

## 6. Measuring wheel speed and rpm

Both signals are pulse trains. There are two ways to turn pulses into a rate:

| Method | How | Good when | Weak when |
|---|---|---|---|
| **Period** | time between two pulses | few pulses per second (slow wheel, 1 pulse/rev) | many pulses: jittery, lots of interrupts |
| **Count** | pulses in a fixed window | many pulses per second (toothed ring, crank signal) | few pulses: coarse steps at low speed |

For a dash refreshed at 20 Hz the period method usually gives the nicer result,
averaged over the last few pulses.

### Wheel speed

```
speed_kmh = 3.6 × circumference_m / (pulses_per_rev × period_s)
          = 3.6 × circumference_m × pulses_per_second / pulses_per_rev
```

- `circumference_m`: rolling circumference of the rear tyre. Measure it (roll the bike
  one wheel turn with a chalk mark, rider seated) rather than computing it from the
  tyre size; computed values are typically a few percent off.
- `pulses_per_rev`: 1 for a single magnet, or the tooth count of the ABS/tone ring.

Worked example: circumference 1.95 m, 40 pulses per revolution, 554 pulses/s
→ `3.6 × 1.95 × 554 / 40` = 97.2 km/h → send `972` (`CC 03`).

Sizing check for the same wheel: 180 km/h is 50 m/s → 25.6 rev/s → about 1 026
pulses/s. That is fine for a GPIO interrupt; for much higher rates use the PCNT
(pulse counter) peripheral instead of one interrupt per pulse.

### Engine speed

```
rpm = 60 × pulses_per_second / pulses_per_crank_rev
    = 60 / (pulses_per_crank_rev × period_s)
```

`pulses_per_crank_rev` depends on where the signal comes from; find it by comparing
against the bike's own tacho at a steady rpm:

| Source | Typical pulses per crank revolution |
|---|---|
| Ignition coil / injector, 4-stroke single | 0.5 (one event every two revolutions), or 1 with wasted spark |
| Crank position sensor | number of teeth on the trigger wheel (often with a missing-tooth gap) |
| Tacho output wire from the ECU | defined by the ECU, commonly 1 or 2 |

Worked example: 0.5 pulses per revolution, 71.7 pulses/s → `60 × 71.7 / 0.5` = 8 604 rpm.

A trigger wheel with a missing-tooth gap produces one long period per revolution.
Either count pulses over a window, or reject a period that is much longer than the
previous one.

### Electrical cautions

- ESP32 inputs are **3.3 V only**. A bike's electrical system is nominally 12 V (more
  while charging) with large spikes. Never connect a bike signal straight to a GPIO.
- Ignition-coil primary and injector signals carry spikes of tens to hundreds of
  volts. Use an optocoupler or a purpose-built conditioning circuit.
- Inductive (VR) sensors produce an AC signal whose amplitude grows with speed; they
  need a conditioner (comparator / VR interface IC), not a resistor divider.
- Hall sensors with open-collector outputs need a pull-up **to 3.3 V**, not to 12 V.
- Tapping ABS or ECU sensor lines can disturb those systems. Prefer a separate sensor
  or an output intended for instruments, and keep the tap high-impedance.
- Power the ESP32 from a proper automotive-rated regulator, with reverse-polarity and
  transient protection.

### Period measurement in an ISR

```c
static portMUX_TYPE mux = portMUX_INITIALIZER_UNLOCKED;
static volatile int64_t wheel_last_us;     // time of the last pulse
static volatile uint32_t wheel_period_us;  // time between the last two pulses

static void IRAM_ATTR wheel_isr(void *arg)
{
    int64_t now = esp_timer_get_time();    // microseconds, safe in an ISR
    portENTER_CRITICAL_ISR(&mux);
    int64_t dt = now - wheel_last_us;
    if (dt > 300) {                        // ignore glitches shorter than 300 us
        wheel_period_us = (uint32_t)dt;
        wheel_last_us = now;
    }
    portEXIT_CRITICAL_ISR(&mux);
}

static float measure_speed_kmh(void)
{
    portENTER_CRITICAL(&mux);
    uint32_t period = wheel_period_us;
    int64_t  age    = esp_timer_get_time() - wheel_last_us;
    portEXIT_CRITICAL(&mux);

    if (period == 0 || age > 500000) return 0.0f;      // no pulse for 0.5 s -> stopped
    if (age > period) period = (uint32_t)age;          // slowing down: decay smoothly
    return 3.6f * WHEEL_CIRCUMFERENCE_M * 1e6f / (PULSES_PER_WHEEL_REV * (float)period);
}
```

Points worth keeping from this fragment:

- **Glitch filter.** Choose the minimum period from the highest real pulse rate
  (1 026 pulses/s above is 975 µs between pulses, so 300 µs is safe).
- **Timeout to zero.** Without it the last speed stays on the dash after stopping.
  Pick the timeout from the slowest speed you want to show: with 40 pulses/rev and a
  0.5 s timeout, anything below about 0.35 km/h reads as 0. With a single magnet
  (1 pulse/rev) 0.5 s cuts off below about 14 km/h, so use a longer timeout (2 s → 3.5 km/h).
- **Decay while slowing.** Using `age` when it exceeds the last period makes the value
  fall smoothly instead of freezing until the timeout.
- The rpm measurement is the same code with its own variables and constants.

Optional smoothing, if the raw value is jumpy: average the last 3–5 periods, or apply
`value += (new - value) * 0.3f` in the send task. Keep it light.

### The other values

rpm and speed are pulse measurements; the remaining fields are slower and simpler. Where
they usually come from, and what to do before sending:

| Field | Typical source | Before sending |
|---|---|---|
| Gear | gear position sensor (one resistor value / voltage step per gear, read with the ADC) or the bike's CAN bus | map the reading to 0–6 with thresholds half-way between the steps; send `0xFF` while the reading is between two steps for more than ~0.3 s |
| Fuel level | tank sender (variable resistor or thermistor), ADC through a divider | calibrate empty and full, convert to 0–100, low-pass heavily (time constant 10–30 s) so sloshing does not show |
| Coolant temperature | NTC sensor (ADC + lookup table / Steinhart–Hart) or CAN | whole °C; update once per second is plenty |
| Lean angle | IMU (MPU6050, ICM-20948, BNO055 …) | use a **fused** roll angle (complementary / Madgwick filter or the sensor's own fusion), not the raw accelerometer angle: in a corner the accelerometer reads almost zero lean. Zero it with the bike upright. Sign: negative = left |
| Check engine / warning | the lamp drive lines, or CAN | set the bit while the lamp is on |
| TC / ABS / cruise state | CAN, or the switch / lamp lines | bit set = system enabled |
| Turn signals | the left and right indicator lamp lines (12 V, switched by the flasher), through an opto-coupler or divider + clamp each | read each line every send cycle and set its bit while the lamp is lit; no long debounce, or the blinking gets lost |
| Odometer | CAN, or counted on the ESP32 from the wheel pulses | see below |

Counting the odometer yourself: add `circumference_m / pulses_per_rev` metres for every
wheel pulse, keep the total in metres in a 64-bit variable, and send `metres / 100`
(= 0.1 km units). Store it in NVS so it survives power-off, but not on every pulse:
write every 500 m or so and once more when the ignition goes off (flash wear). Seed it
once with the bike's real odometer reading.

Never connect bike signals straight to an ESP32 pin. Everything on the loom is 12 V
level and noisy: use dividers and clamps for analogue senders, an opto-coupler or
transistor stage for lamp lines, and a CAN transceiver (SN65HVD230, TJA1051 …) for the
bus (see "Electrical cautions" above).

## 7. ESP-IDF (NimBLE) fragments

Enable in `menuconfig` / `sdkconfig.defaults`:

```
CONFIG_BT_ENABLED=y
CONFIG_BT_NIMBLE_ENABLED=y
```

The `bleprph` example in ESP-IDF (`examples/bluetooth/nimble/bleprph`) is the closest
complete reference; the fragments below show what differs for this project.

**UUIDs and GATT table**

```c
static const ble_uuid128_t svc_uuid = BLE_UUID128_INIT(
    0x01,0x00,0x00,0x00,0x00,0x30,0x39,0x33,0x68,0x73,0x61,0x44,0x6f,0x74,0x6f,0x4d);
static const ble_uuid128_t chr_uuid = BLE_UUID128_INIT(
    0x02,0x00,0x00,0x00,0x00,0x30,0x39,0x33,0x68,0x73,0x61,0x44,0x6f,0x74,0x6f,0x4d);

static uint16_t telemetry_handle;            // filled in by the stack
static uint8_t  last_packet[4];

// Called for READ (optional). NOTIFY does not go through this.
static int telemetry_access(uint16_t conn, uint16_t attr,
                            struct ble_gatt_access_ctxt *ctxt, void *arg)
{
    return os_mbuf_append(ctxt->om, last_packet, sizeof last_packet) == 0
               ? 0 : BLE_ATT_ERR_INSUFFICIENT_RES;
}

static const struct ble_gatt_svc_def gatt_svcs[] = {
    {
        .type = BLE_GATT_SVC_TYPE_PRIMARY,
        .uuid = &svc_uuid.u,
        .characteristics = (struct ble_gatt_chr_def[]) {
            {
                .uuid       = &chr_uuid.u,
                .access_cb  = telemetry_access,
                .flags      = BLE_GATT_CHR_F_READ | BLE_GATT_CHR_F_NOTIFY,
                .val_handle = &telemetry_handle,
            },
            { 0 }
        },
    },
    { 0 }
};
```

NimBLE adds the `0x2902` descriptor automatically for a NOTIFY characteristic.
Register the table with `ble_gatts_count_cfg(gatt_svcs)` and `ble_gatts_add_svcs(gatt_svcs)`
after `ble_svc_gap_init()` / `ble_svc_gatt_init()` and before the host starts.

**Advertising**

```c
static void start_advertising(void)
{
    struct ble_hs_adv_fields fields = { 0 };
    fields.flags = BLE_HS_ADV_F_DISC_GEN | BLE_HS_ADV_F_BREDR_UNSUP;
    fields.uuids128 = (ble_uuid128_t *)&svc_uuid;
    fields.num_uuids128 = 1;
    fields.uuids128_is_complete = 1;
    fields.name = (const uint8_t *)"Dash390";
    fields.name_len = 7;
    fields.name_is_complete = 1;
    int rc = ble_gap_adv_set_fields(&fields);      // fails if the data exceeds 31 bytes
    if (rc != 0) { /* log rc */ return; }

    struct ble_gap_adv_params adv = { 0 };
    adv.conn_mode = BLE_GAP_CONN_MODE_UND;         // connectable
    adv.disc_mode = BLE_GAP_DISC_MODE_GEN;         // general discoverable
    adv.itvl_min  = BLE_GAP_ADV_ITVL_MS(100);
    adv.itvl_max  = BLE_GAP_ADV_ITVL_MS(120);
    ble_gap_adv_start(own_addr_type, NULL, BLE_HS_FOREVER, &adv, gap_event, NULL);
}
```

Call it from the host's sync callback (`ble_hs_cfg.sync_cb`), after
`ble_hs_id_infer_auto(0, &own_addr_type)`, not straight from `app_main`: the stack is
not ready until the sync callback fires.

**Connection events**

```c
static volatile bool     phone_subscribed;
static volatile uint16_t conn_handle = BLE_HS_CONN_HANDLE_NONE;

static int gap_event(struct ble_gap_event *event, void *arg)
{
    switch (event->type) {
    case BLE_GAP_EVENT_CONNECT:
        if (event->connect.status == 0) {
            conn_handle = event->connect.conn_handle;
        } else {
            start_advertising();                   // connection attempt failed
        }
        break;

    case BLE_GAP_EVENT_DISCONNECT:
        conn_handle = BLE_HS_CONN_HANDLE_NONE;
        phone_subscribed = false;
        start_advertising();                       // essential, see section 2
        break;

    case BLE_GAP_EVENT_SUBSCRIBE:
        if (event->subscribe.attr_handle == telemetry_handle) {
            phone_subscribed = event->subscribe.cur_notify;
        }
        break;

    case BLE_GAP_EVENT_ADV_COMPLETE:
        start_advertising();
        break;
    }
    return 0;
}
```

**Sending one packet**

```c
static void notify_packet(const uint8_t *pkt, size_t len)
{
    memcpy(last_packet, pkt, len);
    struct os_mbuf *om = ble_hs_mbuf_from_flat(pkt, len);
    if (om == NULL) return;                        // out of buffers: skip this sample
    ble_gatts_notify_custom(conn_handle, telemetry_handle, om);   // takes ownership of om
}
```

A non-zero return code now and then (buffers full during a radio hiccup) is harmless:
drop that sample and send the next one 50 ms later. Do not retry in a loop.

## 8. Arduino (NimBLE-Arduino) fragments

NimBLE-Arduino is lighter than the built-in `BLEDevice` library and has the same
overall shape. **Callback signatures changed between NimBLE-Arduino 1.x and 2.x**, so
take the exact signatures from the examples shipped with the version you installed
(`NimBLE_Server`), and use the fragment below for the structure.

```cpp
#include <NimBLEDevice.h>

static const char *SVC_UUID = "4d6f746f-4461-7368-3339-300000000001";
static const char *CHR_UUID = "4d6f746f-4461-7368-3339-300000000002";

static NimBLECharacteristic *telemetry;

void setup() {
    NimBLEDevice::init("Dash390");
    NimBLEServer *server = NimBLEDevice::createServer();
    // server->setCallbacks(...): in onDisconnect, call NimBLEDevice::startAdvertising()
    // (2.x can do this for you with server->advertiseOnDisconnect(true)).

    NimBLEService *service = server->createService(SVC_UUID);
    telemetry = service->createCharacteristic(
        CHR_UUID, NIMBLE_PROPERTY::READ | NIMBLE_PROPERTY::NOTIFY);   // 0x2902 added automatically
    service->start();

    NimBLEAdvertising *adv = NimBLEDevice::getAdvertising();
    adv->addServiceUUID(SVC_UUID);     // UUID must be in the advertisement
    // make sure the name is advertised too (adv->setName("Dash390") on 2.x,
    // scan response on 1.x)
    adv->start();
}

void loop() {
    static uint32_t next = 0;
    if (millis() - next >= 50) {                        // 20 Hz
        next = millis();
        if (NimBLEDevice::getServer()->getConnectedCount() > 0) {
            dash_telemetry_t t = {};                    // fill as in the send task of section 5
            t.rpm           = measure_rpm();
            t.speed_kmh     = measure_speed_kmh();
            t.gear          = read_gear();
            t.fuel_percent  = read_fuel_percent();
            t.coolant_c     = read_coolant_c();
            t.lean_deg      = read_lean_deg();
            t.flags         = read_flags();
            t.odo_tenths_km = read_odometer_tenths_km();
            for (int i = 0; i < DASH_SPARE_SLOTS; i++) t.spare[i] = DASH_SPARE_UNUSED;

            uint8_t pkt[DASH_PACKET_LEN];
            encode_packet(pkt, &t);                     // section 3
            telemetry->setValue(pkt, sizeof pkt);       // 20 bytes
            telemetry->notify();
        }
    }
}
```

With the built-in `BLEDevice` library the differences are: add the descriptor
yourself (`characteristic->addDescriptor(new BLE2902())`), and restart advertising in
`onDisconnect` with `BLEDevice::startAdvertising()`.

Pass the UUIDs as the normal text form; these libraries do the byte reversal.

## 9. Bring-up and testing, step by step

Work through these in order. Each step isolates one layer, so a failure points at one place.

**Step 1: advertising.** Flash firmware that only advertises. On the phone, open a BLE
scanner app (for example "nRF Connect"). You should see a device named `Dash390` whose
advertisement lists the service UUID `4d6f746f-...0001`. Not visible → advertising not
started, or started before the stack was ready.

**Step 2: GATT table.** Connect from the scanner app. Check there is one service with
that UUID, one characteristic `...0002` with the NOTIFY property, and a `0x2902`
descriptor under it. UUID shown with its bytes reversed → fix the byte order.

**Step 3: fixed packet.** Notify the constant packet
`98 21 CD 03 04 3E 7F E0 0D 40 E2 01 00 00 FF FF FF FF FF FF` at 10–20 Hz. In the scanner app, enable
notifications: the value should update as those 20 bytes. Then open Dash 390: it must show
**8600 rpm**, **97 km/h**, gear **4**, **62%**, **87°C**, **32° LEFT**, the amber engine
symbol, `TRACTION ON`, `ABS ON`, `CRUISE OFF`, **012345 km**, status `CONNECTED`. Try the
other full packets of section 3 as well; they exercise every colour and lamp.

**Step 4: reconnect.** Reset the ESP32 while the app is open: the app should go to
`SEARCHING...` and be back at `CONNECTED` within a few seconds. Then force-close the
app and reopen it: it must connect again. If the second connection never happens, the
firmware is not restarting advertising after a disconnect.

**Step 5: synthetic values.** Replace the constant with a ramp (rpm 0 → 12 000 → 0,
speed following) to check the rev band, the redline colouring and the byte order across
the whole range.

**Step 6: real sensors on the bench.** Feed the inputs from a signal generator (or a
second ESP32 pin toggling at a known frequency) and compare with the formulas in
section 6. 554 Hz on the wheel input with the example numbers must read 97 km/h.

**Step 7: on the bike.** Compare against the bike's own speedometer and tacho at a few
steady points, and adjust `circumference_m` / `pulses_per_rev`.

Reference implementation: [tools/esp32_emulator.py](../tools/esp32_emulator.py) is a PC
program that plays the ESP32's role with the same service and packets. If the app works
against the emulator but not against your board, the difference is in the firmware.
(At the time of writing the emulator has not yet been confirmed against the phone.)

The app's own demo mode (MENU → START DEMO) needs no Bluetooth at all, so it only
tells you how the dash looks, not whether the link works.

## 10. Troubleshooting by symptom

| Symptom | Likely cause | Check |
|---|---|---|
| App stays on `SEARCHING FOR DASH390...` | Not advertising; UUID not in the advertisement and name not exactly `Dash390`; advertisement over 31 bytes and rejected by the stack | Scanner app: is the device listed, with UUID and name? Return code of the advertising calls |
| Stays on searching on an Android 11 or older phone only | Location is switched off on the phone (Android needs it for BLE scans) | The app's status line says so |
| `CONNECTING...` then back to searching, repeating every few seconds | Service/characteristic UUID wrong or byte-reversed; characteristic lacks NOTIFY; no `0x2902` descriptor; descriptor requires encryption/pairing | Scanner app: inspect the GATT table |
| Connects once, never again after a drop | Advertising not restarted on disconnect | Step 4 above |
| `CONNECTED` but dashes, then `NO DATA` | Send task not running; notify called before the phone subscribed and never again; packet shorter than 4 bytes; notifying a different characteristic handle | Scanner app: do notifications arrive, and how long are they? |
| `NO DATA` only when riding at steady speed | Firmware sends on change only | Send at a fixed rate |
| Rev band full and red, digits show a huge number | rpm sent big-endian | Test vector `98 21 CD 03` |
| Speed 10× too low or too high | Unit is 0.1 km/h | Section 3 |
| Speed or rpm off by a constant factor | Wrong circumference or pulses per revolution | Compare at one steady point and scale |
| Value sticks at the last reading after stopping | No timeout to zero | Section 6 |
| Value jumps to huge numbers now and then | Electrical noise counted as pulses | Glitch filter, signal conditioning, shielded wire, common ground |
| Rev band lags behind the engine | Too much averaging on the ESP32, or send rate too low | Send 20 Hz, lighter filter |
| Random disconnects while riding | Supply dips or noise resetting the ESP32; antenna shielded by metal | Log the reset reason at boot (`esp_reset_reason()`), check the supply, move the board |
| Works on the bench, resets when the engine starts | Supply transients / brown-out during cranking | Proper automotive supply, bulk capacitor, brown-out log |

## 11. Changing the packet later

The packet layout is in section 3. It already has room set aside, so most additions need
no change to the packet length or to any existing byte:

- **An on/off signal** (a new lamp, a mode): take a free bit: bit 7 of byte 8, or any
  bit of byte 13 (extra flags). Old firmware sends 0 there, which reads as "off".
- **A number** (oil temperature, battery voltage, trip, ...): take a spare slot
  (bytes 14–15, 16–17, 18–19). Each is a `uint16`; pick a unit and offset that fit
  0–65 534 and keep `0xFFFF` as "unknown". A signed value can use an offset, as coolant does.
- **Record the choice** in the tables of section 3 and in `docs/ESP32_BLE_PROTOCOL.md`.
- **In the app** the bytes are already decoded into `Telemetry.extraFlags` and
  `Telemetry.spare[0..2]` (`Telemetry.UNKNOWN` when not sent); add a named constant or
  accessor there and the drawing code in `DashView`. Nothing in `BleClient` changes.

Rules: never change the meaning or position of existing bytes, keep everything
little-endian, and give each new field an "unknown" value. Going past 20 bytes needs an
MTU exchange (the app does not request one today), so use up the placeholders first.
