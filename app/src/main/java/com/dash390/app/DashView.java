package com.dash390.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.View;

import java.util.Locale;

/**
 * The whole dash, drawn on one canvas: analogue tachometer on the left
 * (0-12 x1000 rpm, redline 10-12, orange needle) and a large digital
 * speed readout on the right.
 */
public final class DashView extends View {

    public static final int MAX_RPM = 12000;
    public static final int REDLINE_RPM = 10000;

    public static final int DOT_OK = 0xFF2ECC71;
    public static final int DOT_BUSY = 0xFFFFC233;
    public static final int DOT_ERROR = 0xFFE5222B;

    private static final int COLOR_BG = 0xFF0B0D10;
    private static final int COLOR_FACE = 0xFF14171C;
    private static final int COLOR_RIM = 0xFF2A2F36;
    private static final int COLOR_TRACK = 0xFF333941;
    private static final int COLOR_TEXT = 0xFFF2F4F7;
    private static final int COLOR_DIM = 0xFF8A929C;
    private static final int COLOR_RED = 0xFFE5222B;
    private static final int COLOR_NEEDLE = 0xFFFF7A00; // orange
    private static final int COLOR_HUB = 0xFF1D2127;

    /** Gauge sweep in canvas degrees (0 = 3 o'clock, clockwise). */
    private static final float START_ANGLE = 135f;
    private static final float SWEEP_ANGLE = 270f;
    /** Needle smoothing time constant. */
    private static final float SMOOTH_MS = 70f;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path needle = new Path();
    private final RectF arc = new RectF();

    private final Typeface numberFont = Typeface.create("sans-serif-condensed", Typeface.BOLD);
    private final Typeface labelFont = Typeface.create("sans-serif-medium", Typeface.NORMAL);

    private boolean live;
    private float targetRpm;
    private float shownRpm;
    private float speedKmh;
    private String status = "";
    private int statusColor = DOT_BUSY;
    private long lastFrameMs;

    public DashView(Context context) {
        super(context);
        fill.setStyle(Paint.Style.FILL);
        stroke.setStyle(Paint.Style.STROKE);
        text.setTextAlign(Paint.Align.CENTER);
    }

    /** New telemetry sample. */
    public void setValues(float rpm, float speedKmh) {
        this.targetRpm = Math.max(0f, rpm);
        this.speedKmh = Math.max(0f, speedKmh);
        invalidate();
    }

    /** live = false shows dashes instead of numbers and parks the needle at zero. */
    public void setLive(boolean live) {
        if (this.live == live) return;
        this.live = live;
        if (!live) {
            targetRpm = 0f;
            speedKmh = 0f;
        }
        invalidate();
    }

    public void setStatus(String status, int dotColor) {
        this.status = status == null ? "" : status;
        this.statusColor = dotColor;
        invalidate();
    }

    /** Skip the needle animation (used for tests / screenshots). */
    public void snap() {
        shownRpm = targetRpm;
        lastFrameMs = 0;
        invalidate();
    }

    private static float angleFor(float rpm) {
        float clamped = Math.max(0f, Math.min(MAX_RPM, rpm));
        return START_ANGLE + SWEEP_ANGLE * clamped / MAX_RPM;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final int w = getWidth();
        final int h = getHeight();
        if (w == 0 || h == 0) return;

        stepAnimation();
        canvas.drawColor(COLOR_BG);

        final float pad = h * 0.04f;
        final float r = Math.min(h - 2f * pad, w * 0.56f) / 2f;
        final float cx = pad + r;
        final float cy = h / 2f;

        drawTacho(canvas, cx, cy, r);

        final float panelLeft = cx + r + pad;
        final float panelRight = w - pad;
        drawSpeed(canvas, panelLeft, panelRight, cy, h);
        drawStatus(canvas, panelLeft, panelRight, pad, h);
    }

    private void stepAnimation() {
        long now = SystemClock.uptimeMillis();
        float diff = targetRpm - shownRpm;
        if (Math.abs(diff) < 2f) {
            shownRpm = targetRpm;
            lastFrameMs = 0;
            return;
        }
        if (lastFrameMs != 0) {
            float dt = Math.min(100f, now - lastFrameMs);
            shownRpm += diff * (1f - (float) Math.exp(-dt / SMOOTH_MS));
        }
        lastFrameMs = now;
        postInvalidateOnAnimation();
    }

    private void drawTacho(Canvas canvas, float cx, float cy, float r) {
        // Face and rim
        fill.setColor(COLOR_FACE);
        canvas.drawCircle(cx, cy, r, fill);
        stroke.setStrokeCap(Paint.Cap.BUTT);
        stroke.setColor(COLOR_RIM);
        stroke.setStrokeWidth(r * 0.02f);
        canvas.drawCircle(cx, cy, r - r * 0.01f, stroke);

        // Scale arc: grey track, red from 10 to 12, bright fill up to the current rpm
        final float arcR = r * 0.89f;
        final float arcW = r * 0.055f;
        final float redStart = angleFor(REDLINE_RPM);
        arc.set(cx - arcR, cy - arcR, cx + arcR, cy + arcR);
        stroke.setStrokeWidth(arcW);
        stroke.setColor(COLOR_TRACK);
        canvas.drawArc(arc, START_ANGLE, redStart - START_ANGLE, false, stroke);
        stroke.setColor(COLOR_RED);
        canvas.drawArc(arc, redStart, START_ANGLE + SWEEP_ANGLE - redStart, false, stroke);
        if (shownRpm > 0f) {
            float litEnd = Math.min(angleFor(shownRpm), redStart);
            stroke.setColor(COLOR_TEXT);
            canvas.drawArc(arc, START_ANGLE, litEnd - START_ANGLE, false, stroke);
        }

        // Ticks every 500 rpm, numbers every 1000 rpm
        text.setTypeface(numberFont);
        text.setTextSize(r * 0.16f);
        final float numberDrop = -(text.ascent() + text.descent()) / 2f;
        for (int rpm = 0; rpm <= MAX_RPM; rpm += 500) {
            boolean major = rpm % 1000 == 0;
            boolean red = rpm >= REDLINE_RPM;
            double a = Math.toRadians(angleFor(rpm));
            float cos = (float) Math.cos(a);
            float sin = (float) Math.sin(a);
            float outer = r * 0.84f;
            float inner = r * (major ? 0.72f : 0.78f);
            stroke.setStrokeWidth(r * (major ? 0.022f : 0.011f));
            stroke.setColor(red ? COLOR_RED : (major ? COLOR_TEXT : COLOR_DIM));
            canvas.drawLine(cx + cos * inner, cy + sin * inner, cx + cos * outer, cy + sin * outer, stroke);
            if (major) {
                text.setColor(red ? COLOR_RED : COLOR_TEXT);
                float nr = r * 0.59f;
                canvas.drawText(String.valueOf(rpm / 1000), cx + cos * nr, cy + sin * nr + numberDrop, text);
            }
        }

        // Captions and digital rpm (in the open gap at the bottom of the dial)
        text.setTypeface(labelFont);
        text.setColor(COLOR_DIM);
        text.setTextSize(r * 0.075f);
        canvas.drawText("x1000 r/min", cx, cy - r * 0.26f, text);
        canvas.drawText("RPM", cx, cy + r * 0.82f, text);

        text.setTypeface(numberFont);
        text.setTextSize(r * 0.21f);
        text.setColor(live && targetRpm >= REDLINE_RPM ? COLOR_RED : COLOR_TEXT);
        String rpmText = live ? String.valueOf(Math.round(targetRpm / 10f) * 10) : "- - - -";
        canvas.drawText(rpmText, cx, cy + r * 0.69f, text);

        // Needle (orange), built pointing along +x then rotated into place
        final float tip = r * 0.80f;
        final float tail = r * 0.16f;
        final float halfBase = r * 0.028f;
        final float halfTip = r * 0.007f;
        needle.rewind();
        needle.moveTo(cx - tail, cy - halfBase);
        needle.lineTo(cx + tip, cy - halfTip);
        needle.lineTo(cx + tip, cy + halfTip);
        needle.lineTo(cx - tail, cy + halfBase);
        needle.close();
        canvas.save();
        canvas.rotate(angleFor(shownRpm), cx, cy);
        fill.setColor(COLOR_NEEDLE);
        canvas.drawPath(needle, fill);
        canvas.restore();

        // Hub
        fill.setColor(COLOR_HUB);
        canvas.drawCircle(cx, cy, r * 0.085f, fill);
        stroke.setColor(COLOR_NEEDLE);
        stroke.setStrokeWidth(r * 0.02f);
        canvas.drawCircle(cx, cy, r * 0.085f, stroke);
    }

    private void drawSpeed(Canvas canvas, float left, float right, float cy, int h) {
        final float panelW = right - left;
        if (panelW <= 0f) return;
        final float px = (left + right) / 2f;

        String speedText = live ? String.valueOf(Math.round(speedKmh)) : "- -";
        text.setTypeface(numberFont);
        text.setColor(COLOR_TEXT);
        float size = h * 0.50f;
        text.setTextSize(size);
        // Reserve room for three digits so the number does not change size while riding
        float needed = Math.max(text.measureText("888"), text.measureText(speedText));
        if (needed > panelW * 0.92f) {
            size *= panelW * 0.92f / needed;
            text.setTextSize(size);
        }
        float baseline = cy - (text.ascent() + text.descent()) / 2f - size * 0.06f;
        canvas.drawText(speedText, px, baseline, text);

        text.setTypeface(labelFont);
        text.setColor(COLOR_DIM);
        text.setTextSize(size * 0.17f);
        canvas.drawText("km/h", px, baseline + size * 0.27f, text);
    }

    private void drawStatus(Canvas canvas, float left, float right, float pad, int h) {
        if (status.isEmpty()) return;
        final float panelW = right - left;
        if (panelW <= 0f) return;

        text.setTypeface(labelFont);
        text.setColor(COLOR_DIM);
        float size = h * 0.05f;
        text.setTextSize(size);
        String label = status.toUpperCase(Locale.ROOT);
        float dot = size * 0.34f;
        float gap = size * 0.5f;
        float total = text.measureText(label) + 2f * dot + gap;
        if (total > panelW) {
            float k = panelW / total;
            size *= k;
            dot *= k;
            gap *= k;
            text.setTextSize(size);
            total = panelW;
        }
        float x = (left + right) / 2f - total / 2f;
        float baseline = pad + h * 0.075f;
        float mid = baseline + (text.ascent() + text.descent()) / 2f;

        fill.setColor(statusColor);
        canvas.drawCircle(x + dot, mid, dot, fill);
        text.setTextAlign(Paint.Align.LEFT);
        canvas.drawText(label, x + 2f * dot + gap, baseline, text);
        text.setTextAlign(Paint.Align.CENTER);
    }
}
