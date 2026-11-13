package com.dash390.app;

/**
 * One telemetry sample. Everything except rpm and speed is optional: a value the
 * ESP32 does not send (short packet or "unknown" marker) is {@link #UNKNOWN}
 * and the dash shows dashes for it.
 *
 * The wire format is documented in docs/ESP32_BLE_PROTOCOL.md.
 */
final class Telemetry {

    static final int UNKNOWN = Integer.MIN_VALUE;

    /**
     * Full packet length; shorter packets (4 bytes or more) are accepted. 20 bytes is the
     * most a BLE notification carries without an MTU exchange, so the packet fills it and
     * keeps bytes 13-19 as placeholders for future data.
     */
    static final int PACKET_LENGTH = 20;

    /** Number of spare 16 bit value slots (bytes 14-19). */
    static final int SPARE_SLOTS = 3;
    /** "Not used / unknown" marker of a spare slot. */
    static final int SPARE_UNUSED = 0xFFFF;

    static final int FLAG_CHECK_ENGINE = 0x01;
    static final int FLAG_WARNING = 0x02;
    static final int FLAG_TC_ON = 0x04;
    static final int FLAG_ABS_ON = 0x08;
    static final int FLAG_CRUISE_ON = 0x10;
    /** Left turn signal lamp is lit right now (the ESP32 mirrors the bike's flasher). */
    static final int FLAG_LEFT_INDICATOR = 0x20;
    /** Right turn signal lamp is lit right now. Both bits together = hazard lights. */
    static final int FLAG_RIGHT_INDICATOR = 0x40;

    int rpm;
    /** Speed in 0.1 km/h. */
    int speedTenths;
    /** 0 = neutral, 1-6. */
    int gear = UNKNOWN;
    /** 0-100. */
    int fuelPercent = UNKNOWN;
    int coolantC = UNKNOWN;
    /** Degrees, negative = leaning left. */
    int leanDeg = UNKNOWN;
    /** FLAG_* bits. */
    int flags = UNKNOWN;
    /** Odometer in 0.1 km. */
    long odoTenthsKm = UNKNOWN;
    /** Byte 13: second status bit field, all bits reserved for now (EXTRA_* bits go here). */
    int extraFlags = UNKNOWN;
    /** Bytes 14-19: spare uint16 values for future data, UNKNOWN when not sent or 0xFFFF. */
    final int[] spare = {UNKNOWN, UNKNOWN, UNKNOWN};

    float speedKmh() {
        return speedTenths / 10f;
    }

    boolean flag(int bit) {
        return flags != UNKNOWN && (flags & bit) != 0;
    }

    boolean extraFlag(int bit) {
        return extraFlags != UNKNOWN && (extraFlags & bit) != 0;
    }

    /** @return the decoded packet, or null if it is shorter than 4 bytes */
    static Telemetry decode(byte[] v) {
        if (v == null || v.length < 4) return null;
        Telemetry t = new Telemetry();
        t.rpm = u16(v, 0);
        t.speedTenths = u16(v, 2);
        if (v.length > 4 && (v[4] & 0xFF) <= 6) t.gear = v[4] & 0xFF;
        if (v.length > 5 && (v[5] & 0xFF) != 0xFF) t.fuelPercent = Math.min(100, v[5] & 0xFF);
        if (v.length > 6 && (v[6] & 0xFF) != 0xFF) t.coolantC = (v[6] & 0xFF) - 40;
        if (v.length > 7 && v[7] != -128) t.leanDeg = v[7];
        if (v.length > 8) t.flags = v[8] & 0xFF;
        if (v.length > 12) {
            long odo = (v[9] & 0xFFL) | ((v[10] & 0xFFL) << 8) | ((v[11] & 0xFFL) << 16) | ((v[12] & 0xFFL) << 24);
            if (odo != 0xFFFFFFFFL) t.odoTenthsKm = odo;
        }
        if (v.length > 13) t.extraFlags = v[13] & 0xFF;
        for (int i = 0; i < SPARE_SLOTS; i++) {
            int at = 14 + 2 * i;
            if (v.length > at + 1) {
                int value = u16(v, at);
                if (value != SPARE_UNUSED) t.spare[i] = value;
            }
        }
        return t;
    }

    private static int u16(byte[] v, int i) {
        return (v[i] & 0xFF) | ((v[i + 1] & 0xFF) << 8);
    }
}
