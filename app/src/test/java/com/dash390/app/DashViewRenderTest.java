package com.dash390.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.View;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;

/** Renders the dash off-device into build/dash-preview/*.png and checks the packet decoder. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class DashViewRenderTest {

    @Test
    public void decodesShortPacket() {
        // 8600 rpm = 0x2198, 97.3 km/h = 973 = 0x03CD
        Telemetry t = Telemetry.decode(new byte[] {(byte) 0x98, 0x21, (byte) 0xCD, 0x03});
        assertEquals(8600, t.rpm);
        assertEquals(973, t.speedTenths);
        assertEquals(Telemetry.UNKNOWN, t.gear);
        assertEquals(Telemetry.UNKNOWN, t.fuelPercent);
        assertEquals(Telemetry.UNKNOWN, t.coolantC);
        assertEquals(Telemetry.UNKNOWN, t.leanDeg);
        assertEquals(Telemetry.UNKNOWN, t.flags);
        assertEquals(Telemetry.UNKNOWN, t.odoTenthsKm);
        assertNull(Telemetry.decode(new byte[] {1, 2, 3}));
        assertNull(Telemetry.decode(null));
    }

    @Test
    public void decodesFullPacket() {
        // gear 4, fuel 62 %, coolant 87 C (127), lean -32 deg (0xE0), flags TC+ABS+engine+left (0x2D),
        // odometer 12345.6 km = 123456 = 0x0001E240, extra flags 0, spare slots 1234 / unused / 0
        byte[] packet = {(byte) 0x98, 0x21, (byte) 0xCD, 0x03, 4, 62, 127, (byte) 0xE0, 0x2D,
                0x40, (byte) 0xE2, 0x01, 0x00, 0x00, (byte) 0xD2, 0x04, (byte) 0xFF, (byte) 0xFF, 0x00, 0x00};
        assertEquals(Telemetry.PACKET_LENGTH, packet.length);
        Telemetry t = Telemetry.decode(packet);
        assertTrue(t.flag(Telemetry.FLAG_LEFT_INDICATOR));
        assertFalse(t.flag(Telemetry.FLAG_RIGHT_INDICATOR));
        assertEquals(0, t.extraFlags);
        assertEquals(1234, t.spare[0]);
        assertEquals(Telemetry.UNKNOWN, t.spare[1]);
        assertEquals(0, t.spare[2]);
        assertEquals(4, t.gear);
        assertEquals(62, t.fuelPercent);
        assertEquals(87, t.coolantC);
        assertEquals(-32, t.leanDeg);
        assertTrue(t.flag(Telemetry.FLAG_CHECK_ENGINE));
        assertFalse(t.flag(Telemetry.FLAG_WARNING));
        assertTrue(t.flag(Telemetry.FLAG_TC_ON));
        assertTrue(t.flag(Telemetry.FLAG_ABS_ON));
        assertFalse(t.flag(Telemetry.FLAG_CRUISE_ON));
        assertEquals(123456L, t.odoTenthsKm);

        // "Unknown" markers
        byte[] unknown = {0, 0, 0, 0, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0x80, 0,
                (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF};
        Telemetry n = Telemetry.decode(unknown);
        assertEquals(Telemetry.UNKNOWN, n.gear);
        assertEquals(Telemetry.UNKNOWN, n.fuelPercent);
        assertEquals(Telemetry.UNKNOWN, n.coolantC);
        assertEquals(Telemetry.UNKNOWN, n.leanDeg);
        assertEquals(Telemetry.UNKNOWN, n.odoTenthsKm);
        assertEquals(0, n.flags);

        // 13 byte packet of older firmware: no indicators, placeholders unknown.
        byte[] old = {(byte) 0x98, 0x21, (byte) 0xCD, 0x03, 4, 62, 127, (byte) 0xE0, 0x0D,
                0x40, (byte) 0xE2, 0x01, 0x00};
        Telemetry o = Telemetry.decode(old);
        assertEquals(123456L, o.odoTenthsKm);
        assertFalse(o.flag(Telemetry.FLAG_LEFT_INDICATOR));
        assertEquals(Telemetry.UNKNOWN, o.extraFlags);
        for (int slot : o.spare) assertEquals(Telemetry.UNKNOWN, slot);
    }

    @Test
    public void rendersPhoneLandscape() throws Exception {
        Telemetry cruising = sample(8600, 97, 4, 62, 87, -32, 12345,
                Telemetry.FLAG_TC_ON | Telemetry.FLAG_ABS_ON | Telemetry.FLAG_CRUISE_ON
                        | Telemetry.FLAG_LEFT_INDICATOR);
        DashView view = view(2400, 1080, cruising, "Connected", DashView.DOT_OK);
        Bitmap b = draw(view);
        save(b, "phone_8600rpm.png");
        // The rev band is filled orange up to 8600 rpm on both halves and empty after it.
        int y = Math.round(view.revSampleY());
        assertEquals(DashView.COLOR_ORANGE, b.getPixel(Math.round(view.revX(4500)), y));
        assertEquals(DashView.COLOR_ORANGE, b.getPixel(b.getWidth() - Math.round(view.revX(4500)), y));
        assertNotEquals(DashView.COLOR_ORANGE, b.getPixel(Math.round(view.revX(9200)), y));

        Telemetry redline = sample(11300, 142, 5, 9, 118, 41, 99999,
                Telemetry.FLAG_CHECK_ENGINE | Telemetry.FLAG_WARNING);
        view = view(2400, 1080, redline, "Connected", DashView.DOT_OK);
        b = draw(view);
        save(b, "phone_redline.png");
        assertEquals(DashView.COLOR_RED, b.getPixel(Math.round(view.revX(4500)), Math.round(view.revSampleY())));

        Telemetry standing = sample(1500, 0, 0, 100, 34, 0, 12345, Telemetry.FLAG_TC_ON | Telemetry.FLAG_ABS_ON);
        save(draw(view(2400, 1080, standing, "Connected", DashView.DOT_OK)), "phone_neutral.png");

        // Old 4 byte firmware: only rpm and speed known.
        Telemetry basic = Telemetry.decode(new byte[] {(byte) 0x98, 0x21, (byte) 0xCD, 0x03});
        save(draw(view(2400, 1080, basic, "Connected", DashView.DOT_OK)), "phone_rpm_speed_only.png");

        save(draw(view(2400, 1080, null, "Searching Dash390", DashView.DOT_BUSY)), "phone_searching.png");
        save(draw(view(2400, 1080, null, "Allow Bluetooth - tap", DashView.DOT_ERROR)), "phone_permission.png");

        DashView boot = view(2400, 1080, null, "", DashView.DOT_BUSY);
        boot.setBootPreview(true);
        save(draw(boot), "phone_loading.png");
    }

    @Test
    public void rendersOtherShapes() throws Exception {
        Telemetry t = sample(4200, 8, 1, 45, 71, 5, 321, Telemetry.FLAG_TC_ON | Telemetry.FLAG_ABS_ON
                | Telemetry.FLAG_LEFT_INDICATOR | Telemetry.FLAG_RIGHT_INDICATOR);
        save(draw(view(1280, 800, t, "Connected", DashView.DOT_OK)), "tablet_16x10.png");
        Telemetry fast = sample(12500, 199, 6, 30, 95, -55, 4242, Telemetry.FLAG_ABS_ON);
        save(draw(view(1600, 720, fast, "Demo - tap to stop", DashView.DOT_BUSY)), "phone_20x9.png");
    }

    @Test
    public void rendersSettings() throws Exception {
        View settings = new SettingsActivity.SettingsView(RuntimeEnvironment.getApplication(), false);
        save(draw(layout(settings, 2400, 1080)), "phone_settings.png");
        View settingsDemo = new SettingsActivity.SettingsView(RuntimeEnvironment.getApplication(), true);
        save(draw(layout(settingsDemo, 2400, 1080)), "phone_settings_demo.png");
    }

    /** All numerals in the heavy and the bold weight, for comparing against the KTM typeface. */
    @Test
    public void rendersDigits() throws Exception {
        Bitmap b = Bitmap.createBitmap(1400, 400, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(b);
        canvas.drawColor(DashView.COLOR_BG);
        StrokeFont font = new StrokeFont();
        font.drawHeavy(canvas, "0123456789", 700, 190, 130, DashView.COLOR_WHITE, 0);
        font.draw(canvas, "0123456789 km/h 87°C 62%", 700, 320, 60, DashView.COLOR_WHITE, 0, true);
        save(b, "digits.png");
    }

    private static Telemetry sample(int rpm, int kmh, int gear, int fuel, int coolant, int lean, int odoKm, int flags) {
        Telemetry t = new Telemetry();
        t.rpm = rpm;
        t.speedTenths = kmh * 10;
        t.gear = gear;
        t.fuelPercent = fuel;
        t.coolantC = coolant;
        t.leanDeg = lean;
        t.odoTenthsKm = odoKm * 10L;
        t.flags = flags;
        return t;
    }

    /** telemetry = null renders the dash without a link. */
    private static DashView view(int w, int h, Telemetry telemetry, String status, int dot) {
        DashView view = new DashView(RuntimeEnvironment.getApplication());
        view.setLive(telemetry != null);
        if (telemetry != null) view.setTelemetry(telemetry);
        view.setStatus(status, dot);
        view.snap();
        layout(view, w, h);
        return view;
    }

    private static <V extends View> V layout(V view, int w, int h) {
        view.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
        view.layout(0, 0, w, h);
        return view;
    }

    private static Bitmap draw(View view) {
        Bitmap bitmap = Bitmap.createBitmap(view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888);
        view.draw(new Canvas(bitmap));
        return bitmap;
    }

    private static void save(Bitmap bitmap, String name) throws Exception {
        File dir = new File("build/dash-preview");
        dir.mkdirs();
        try (OutputStream out = new FileOutputStream(new File(dir, name))) {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
    }
}
