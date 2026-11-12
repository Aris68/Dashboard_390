package com.dash390.app;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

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

    private static final int ORANGE = 0xFFFF7A00;
    private static final int RED = 0xFFE5222B;

    @Test
    public void decodesLittleEndianPacket() {
        // 8600 rpm = 0x2198, 97.3 km/h = 973 = 0x03CD
        byte[] packet = {(byte) 0x98, 0x21, (byte) 0xCD, 0x03};
        assertArrayEquals(new int[] {8600, 973}, BleClient.decode(packet));
        assertArrayEquals(new int[] {65535, 65535},
                BleClient.decode(new byte[] {-1, -1, -1, -1, 42}));
        assertNull(BleClient.decode(new byte[] {1, 2, 3}));
        assertNull(BleClient.decode(null));
    }

    @Test
    public void rendersPhoneLandscape() throws Exception {
        Bitmap cruising = render(2400, 1080, true, 8600, 97, "Connected", DashView.DOT_OK);
        save(cruising, "phone_8600rpm.png");
        // Needle at 8600 rpm points to 328.5 deg; sample half-way along it.
        assertEquals(ORANGE, pixelOnDial(cruising, 1080, 8600, 0.45f));
        // Redline arc: 11000 rpm lies inside it, 9000 rpm does not.
        assertEquals(RED, pixelOnDial(cruising, 1080, 11000, 0.89f));
        org.junit.Assert.assertNotEquals(RED, pixelOnDial(cruising, 1080, 9000, 0.89f));

        save(render(2400, 1080, true, 11300, 142, "Connected", DashView.DOT_OK), "phone_redline.png");
        save(render(2400, 1080, false, 0, 0, "Searching for Dash390...", DashView.DOT_BUSY), "phone_searching.png");
        save(render(2400, 1080, false, 0, 0, "Bluetooth permission needed - tap to allow", DashView.DOT_ERROR),
                "phone_permission.png");
    }

    @Test
    public void rendersOtherShapes() throws Exception {
        save(render(1280, 800, true, 4200, 8, "Connected", DashView.DOT_OK), "tablet_16x10.png");
        save(render(1600, 720, true, 12500, 199, "Demo - long-press to exit", DashView.DOT_BUSY), "phone_20x9.png");
    }

    private static Bitmap render(int w, int h, boolean live, float rpm, float kmh, String status, int dot) {
        DashView view = new DashView(RuntimeEnvironment.getApplication());
        view.setLive(live);
        if (live) view.setValues(rpm, kmh);
        view.setStatus(status, dot);
        view.snap();
        view.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
        view.layout(0, 0, w, h);
        Bitmap bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        view.draw(new Canvas(bitmap));
        return bitmap;
    }

    /** Pixel at the given rpm angle and fraction of the dial radius (same geometry as DashView). */
    private static int pixelOnDial(Bitmap b, int h, float rpm, float radiusFraction) {
        float pad = h * 0.04f;
        float r = Math.min(h - 2f * pad, b.getWidth() * 0.56f) / 2f;
        float cx = pad + r;
        float cy = h / 2f;
        double a = Math.toRadians(135.0 + 270.0 * rpm / DashView.MAX_RPM);
        return b.getPixel(Math.round(cx + (float) Math.cos(a) * r * radiusFraction),
                Math.round(cy + (float) Math.sin(a) * r * radiusFraction));
    }

    private static void save(Bitmap bitmap, String name) throws Exception {
        File dir = new File("build/dash-preview");
        dir.mkdirs();
        try (OutputStream out = new FileOutputStream(new File(dir, name))) {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
    }
}
