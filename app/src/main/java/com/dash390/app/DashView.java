package com.dash390.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import java.util.Calendar;
import java.util.Locale;

/**
 * The whole dash, drawn on one canvas in the style of the current KTM TFT displays:
 * a mirrored rev band running from both edges towards the big gear number in the
 * centre, speed on the right, lean angle and rider aids on the left, tell-tales in
 * the top row and fuel / odometer / coolant along the bottom.
 */
public final class DashView extends View {

    public static final int MAX_RPM = 12000;
    public static final int REDLINE_RPM = 10000;
    /** Coolant temperature from which the temperature tell-tale lights up. */
    public static final int COOLANT_HOT_C = 115;
    public static final int FUEL_LOW_PERCENT = 15;

    public static final int COLOR_BG = 0xFF000000;
    public static final int COLOR_WHITE = 0xFFF5F6F7;
    public static final int COLOR_GREY = 0xFF858B92;
    public static final int COLOR_LINE = 0xFF3A3F45;
    public static final int COLOR_GHOST = 0xFF25282C;
    public static final int COLOR_ORANGE = 0xFFFF6600;
    public static final int COLOR_RED = 0xFFFF2A1F;
    public static final int COLOR_GREEN = 0xFF7BE03C;
    public static final int COLOR_AMBER = 0xFFFFB800;
    public static final int COLOR_BLUE = 0xFF3BA4FF;

    public static final int DOT_OK = COLOR_GREEN;
    public static final int DOT_BUSY = COLOR_AMBER;
    public static final int DOT_ERROR = COLOR_RED;

    /** The rev band is a little longer than MAX_RPM so the last number is not cut off. */
    private static final float SCALE_RPM = MAX_RPM + 600f;
    /** Rev band smoothing time constant. */
    private static final float SMOOTH_MS = 70f;
    /** Width / height of the layout; wider screens get more room, taller ones black bars. */
    private static final float MIN_ASPECT = 2.2f;

    /** Loading screen: steady slogan with a soft fade in and out, no blinking. */
    private static final long BOOT_FADE_IN_MS = 800;
    private static final long BOOT_FADE_OUT_MS = 800;
    private static final long BOOT_TOTAL_MS = 5000;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final StrokeFont font = new StrokeFont();
    private final Path path = new Path();
    private final RectF rect = new RectF();
    private final RectF menuRect = new RectF();
    private final Paint bootText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect textBounds = new Rect();
    private final Calendar clock = Calendar.getInstance();
    private final Runnable clockTick = this::invalidate;

    private boolean live;
    private Telemetry data = new Telemetry();
    private float shownRpm;
    private String status = "";
    private int statusColor = DOT_BUSY;
    private long lastFrameMs;

    private long bootStartMs;
    private boolean bootPreview;
    private boolean menuVisible;
    private float downX = -1f;
    private float downY = -1f;

    // Layout of the current frame.
    private float w;
    private float u;      // layout unit = height of the dash area
    private float top;    // top of the dash area
    private float m;      // outer margin
    private float cx;
    private float bandTop;
    private float bandH;
    private float bandOuter;
    private float bandInner;

    public DashView(Context context) {
        super(context);
        fill.setStyle(Paint.Style.FILL);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        // Heavy condensed grotesque, the closest built-in match to the READY TO RACE lettering.
        bootText.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        bootText.setFakeBoldText(true);
        bootText.setLetterSpacing(0.02f);
        bootText.setTextScaleX(0.9f);
        bootText.setTextAlign(Paint.Align.CENTER);
        bootText.setColor(COLOR_ORANGE);
    }

    /** New telemetry sample. */
    public void setTelemetry(Telemetry t) {
        if (t == null) return;
        data = t;
        invalidate();
    }

    /** live = false shows ghost digits and dashes and empties the rev band. */
    public void setLive(boolean live) {
        if (this.live == live) return;
        this.live = live;
        if (!live) data = new Telemetry();
        invalidate();
    }

    public void setStatus(String status, int dotColor) {
        this.status = status == null ? "" : status;
        this.statusColor = dotColor;
        invalidate();
    }

    /** Skip the rev band animation (used for tests / screenshots). */
    public void snap() {
        shownRpm = live ? Math.min(data.rpm, MAX_RPM) : 0f;
        lastFrameMs = 0;
        invalidate();
    }

    /** Shows the loading screen permanently (used for tests / screenshots). */
    public void setBootPreview(boolean on) {
        bootPreview = on;
        invalidate();
    }

    /** Ends the loading screen early. @return true if it was showing */
    public boolean skipBoot() {
        if (!booting()) return false;
        bootStartMs = 0;
        invalidate();
        return true;
    }

    /** True if the last touch landed on the MENU button while it was showing. */
    public boolean isMenuTouch() {
        if (!menuVisible || booting()) return false;
        float slop = menuRect.height() * 0.6f;
        return downX >= menuRect.left - slop && downX <= menuRect.right + slop
                && downY >= menuRect.top - slop && downY <= menuRect.bottom + slop;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            downX = event.getX();
            downY = event.getY();
        }
        return super.onTouchEvent(event);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        bootStartMs = SystemClock.uptimeMillis();
    }

    private boolean booting() {
        return bootPreview
                || (bootStartMs != 0 && SystemClock.uptimeMillis() - bootStartMs < BOOT_TOTAL_MS);
    }

    /** X position of an engine speed on the left half of the rev band (same geometry the view draws). */
    float revX(float rpm) {
        float clamped = Math.max(0f, Math.min(MAX_RPM, rpm));
        return bandOuter + (bandInner - bandOuter) * clamped / SCALE_RPM;
    }

    /** Vertical position inside the rev band that is free of numbers and ticks. */
    float revSampleY() {
        return bandTop + bandH * 0.25f;
    }

    // ------------------------------------------------------------------ draw

    @Override
    protected void onDraw(Canvas canvas) {
        final int width = getWidth();
        final int height = getHeight();
        if (width == 0 || height == 0) return;

        canvas.drawColor(COLOR_BG);

        w = width;
        u = Math.min(height, width / MIN_ASPECT);
        top = (height - u) / 2f;
        m = u * 0.04f;
        cx = w / 2f;
        bandTop = top + u * 0.16f;
        bandH = u * 0.12f;
        bandOuter = m;
        bandInner = cx - u * 0.23f;

        if (booting()) {
            drawBoot(canvas);
            if (!bootPreview) postInvalidateOnAnimation();
            return;
        }

        stepAnimation();

        drawTopRow(canvas);
        drawRevBand(canvas, false);
        drawRevBand(canvas, true);
        drawGear(canvas);
        drawLeftBlock(canvas);
        drawRightBlock(canvas);
        drawBottomRow(canvas);

        // Keep the clock running while nothing else changes.
        removeCallbacks(clockTick);
        postDelayed(clockTick, 15000);
    }

    private void stepAnimation() {
        long now = SystemClock.uptimeMillis();
        float target = live ? Math.min(data.rpm, MAX_RPM) : 0f;
        float diff = target - shownRpm;
        if (Math.abs(diff) < 2f) {
            shownRpm = target;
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

    // ---------------------------------------------------------- loading screen

    /** READY TO RACE in the heavy condensed lettering of the KTM slogan. */
    private void drawBoot(Canvas canvas) {
        float alpha = 1f;
        if (!bootPreview) {
            long t = SystemClock.uptimeMillis() - bootStartMs;
            if (t < BOOT_FADE_IN_MS) {
                alpha = t / (float) BOOT_FADE_IN_MS;
            } else if (t > BOOT_TOTAL_MS - BOOT_FADE_OUT_MS) {
                alpha = (BOOT_TOTAL_MS - t) / (float) BOOT_FADE_OUT_MS;
            }
            alpha = Math.max(0f, Math.min(1f, alpha));
        }
        bootText.setAlpha(Math.round(255 * alpha));

        final String slogan = "READY TO RACE";
        final float cap = u * 0.2f;
        bootText.setTextSize(100f);
        bootText.getTextBounds("H", 0, 1, textBounds);
        float size = 100f * cap / textBounds.height();
        bootText.setTextSize(size);
        float maxW = w - 6f * m;
        float textW = bootText.measureText(slogan);
        if (textW > maxW) bootText.setTextSize(size * maxW / textW);
        bootText.getTextBounds("H", 0, 1, textBounds);
        canvas.drawText(slogan, cx, top + u * 0.5f + textBounds.height() / 2f, bootText);
    }

    // ----------------------------------------------------------------- top row

    private void drawTopRow(Canvas canvas) {
        final float rowTop = top + u * 0.04f;
        final float rowH = u * 0.075f;
        final float cap = u * 0.03f;
        final float baseline = rowTop + rowH / 2f + cap / 2f;
        float x = m;

        // MENU (settings) button, only while the bike stands still.
        menuVisible = !live || data.speedTenths < 5;
        menuRect.set(x, rowTop, x + u * 0.16f, rowTop + rowH);
        if (menuVisible) {
            stroke.setColor(COLOR_WHITE);
            stroke.setStrokeWidth(u * 0.005f);
            canvas.drawRoundRect(menuRect, u * 0.014f, u * 0.014f, stroke);
            font.draw(canvas, "MENU", menuRect.centerX(), baseline, cap, COLOR_WHITE, 0, true);
        }
        x = menuRect.right + u * 0.045f;

        clock.setTimeInMillis(System.currentTimeMillis());
        String time = String.format(Locale.ROOT, "%02d:%02d",
                clock.get(Calendar.HOUR_OF_DAY), clock.get(Calendar.MINUTE));
        font.draw(canvas, time, x, baseline, cap, COLOR_WHITE, -1, false);
        x += font.measure("00:00", cap, false) + u * 0.045f;

        // Tell-tales, right aligned.
        final float icon = rowH;
        final float gap = u * 0.032f;
        float ix = w - m - icon;
        boolean hot = live && data.coolantC != Telemetry.UNKNOWN && data.coolantC >= COOLANT_HOT_C;
        drawCoolantIcon(canvas, ix, rowTop, icon, hot ? COLOR_RED : COLOR_GHOST);
        ix -= icon + gap;
        drawCruiseIcon(canvas, ix, rowTop, icon, live && data.flag(Telemetry.FLAG_CRUISE_ON) ? COLOR_GREEN : COLOR_GHOST);
        ix -= icon + gap;
        boolean absOff = live && data.flags != Telemetry.UNKNOWN && !data.flag(Telemetry.FLAG_ABS_ON);
        drawBadgeIcon(canvas, ix, rowTop, icon, "ABS", absOff ? COLOR_AMBER : COLOR_GHOST);
        ix -= icon + gap;
        boolean tcOff = live && data.flags != Telemetry.UNKNOWN && !data.flag(Telemetry.FLAG_TC_ON);
        drawBadgeIcon(canvas, ix, rowTop, icon, "TC", tcOff ? COLOR_AMBER : COLOR_GHOST);
        ix -= icon + gap;
        drawWarningIcon(canvas, ix, rowTop, icon, live && data.flag(Telemetry.FLAG_WARNING) ? COLOR_RED : COLOR_GHOST);
        ix -= icon * 1.25f + gap;
        drawEngineIcon(canvas, ix, rowTop, icon, live && data.flag(Telemetry.FLAG_CHECK_ENGINE) ? COLOR_AMBER : COLOR_GHOST);

        // Link status between the clock and the tell-tales.
        if (!status.isEmpty()) {
            String label = status.toUpperCase(Locale.ROOT);
            float sCap = u * 0.024f;
            float dot = sCap * 0.42f;
            float room = ix - gap - x - 3f * dot;
            float textW = font.measure(label, sCap, false);
            if (textW > room && room > 0f) sCap *= room / textW;
            float sBase = rowTop + rowH / 2f + sCap / 2f;
            fill.setColor(statusColor);
            canvas.drawCircle(x + dot, rowTop + rowH / 2f, dot, fill);
            font.draw(canvas, label, x + 3f * dot, sBase, sCap,
                    statusColor == DOT_ERROR ? COLOR_RED : COLOR_GREY, -1, false);
        }
    }

    private void iconStroke(int color, float size) {
        stroke.setColor(color);
        stroke.setStrokeWidth(size * 0.085f);
        stroke.setStrokeCap(Paint.Cap.ROUND);
    }

    /** Engine outline (malfunction indicator), 1.25 x size wide. */
    private void drawEngineIcon(Canvas canvas, float x, float y, float size, int color) {
        float k = size / 8f;
        iconStroke(color, size);
        path.rewind();
        path.moveTo(x + 2f * k, y + 3.1f * k);
        path.lineTo(x + 3.4f * k, y + 3.1f * k);
        path.lineTo(x + 3.4f * k, y + 2.3f * k);
        path.lineTo(x + 6.4f * k, y + 2.3f * k);
        path.lineTo(x + 6.4f * k, y + 3.1f * k);
        path.lineTo(x + 7.6f * k, y + 3.1f * k);
        path.lineTo(x + 7.6f * k, y + 4f * k);
        path.lineTo(x + 8.6f * k, y + 4f * k);
        path.lineTo(x + 8.6f * k, y + 3.3f * k);
        path.lineTo(x + 9.5f * k, y + 3.3f * k);
        path.lineTo(x + 9.5f * k, y + 6.6f * k);
        path.lineTo(x + 8.6f * k, y + 6.6f * k);
        path.lineTo(x + 8.6f * k, y + 5.9f * k);
        path.lineTo(x + 7.6f * k, y + 5.9f * k);
        path.lineTo(x + 7.6f * k, y + 7f * k);
        path.lineTo(x + 4f * k, y + 7f * k);
        path.lineTo(x + 3.2f * k, y + 6.2f * k);
        path.lineTo(x + 2f * k, y + 6.2f * k);
        path.close();
        path.moveTo(x + 0.6f * k, y + 3.7f * k);
        path.lineTo(x + 0.6f * k, y + 5.7f * k);
        path.moveTo(x + 0.6f * k, y + 4.7f * k);
        path.lineTo(x + 2f * k, y + 4.7f * k);
        path.moveTo(x + 4f * k, y + 1.2f * k);
        path.lineTo(x + 5.8f * k, y + 1.2f * k);
        path.moveTo(x + 4.9f * k, y + 1.2f * k);
        path.lineTo(x + 4.9f * k, y + 2.3f * k);
        canvas.drawPath(path, stroke);
    }

    /** Filled turn signal arrow in a w x h box, pointing left or right. */
    private void drawIndicator(Canvas canvas, float x, float y, float w, float h, boolean left, int color) {
        final float headW = w * 0.5f;
        final float shaftH = h * 0.42f;
        final float midY = y + h / 2f;
        path.rewind();
        if (left) {
            path.moveTo(x, midY);
            path.lineTo(x + headW, y);
            path.lineTo(x + headW, midY - shaftH / 2f);
            path.lineTo(x + w, midY - shaftH / 2f);
            path.lineTo(x + w, midY + shaftH / 2f);
            path.lineTo(x + headW, midY + shaftH / 2f);
            path.lineTo(x + headW, y + h);
        } else {
            path.moveTo(x + w, midY);
            path.lineTo(x + w - headW, y);
            path.lineTo(x + w - headW, midY - shaftH / 2f);
            path.lineTo(x, midY - shaftH / 2f);
            path.lineTo(x, midY + shaftH / 2f);
            path.lineTo(x + w - headW, midY + shaftH / 2f);
            path.lineTo(x + w - headW, y + h);
        }
        path.close();
        fill.setColor(color);
        canvas.drawPath(path, fill);
    }

    /** General warning: triangle with exclamation mark. */
    private void drawWarningIcon(Canvas canvas, float x, float y, float size, int color) {
        float k = size / 8f;
        iconStroke(color, size);
        path.rewind();
        path.moveTo(x + 4f * k, y + 0.9f * k);
        path.lineTo(x + 7.7f * k, y + 7.2f * k);
        path.lineTo(x + 0.3f * k, y + 7.2f * k);
        path.close();
        path.moveTo(x + 4f * k, y + 3.2f * k);
        path.lineTo(x + 4f * k, y + 5f * k);
        path.moveTo(x + 4f * k, y + 6f * k);
        path.lineTo(x + 4f * k, y + 6.1f * k);
        canvas.drawPath(path, stroke);
    }

    /** Round badge with letters (TC, ABS). */
    private void drawBadgeIcon(Canvas canvas, float x, float y, float size, String label, int color) {
        iconStroke(color, size);
        float r = size * 0.46f;
        canvas.drawCircle(x + size / 2f, y + size / 2f, r, stroke);
        float cap = size * 0.26f;
        float maxW = r * 1.45f;
        float textW = font.measure(label, cap, true);
        if (textW > maxW) cap *= maxW / textW;
        font.draw(canvas, label, x + size / 2f, y + size / 2f + cap / 2f, cap, color, 0, true);
    }

    /** Cruise control: speedometer with a set-speed marker. */
    private void drawCruiseIcon(Canvas canvas, float x, float y, float size, int color) {
        float k = size / 8f;
        iconStroke(color, size);
        rect.set(x + 0.7f * k, y + 1.6f * k, x + 7.3f * k, y + 8.2f * k);
        canvas.drawArc(rect, 160f, 220f, false, stroke);
        path.rewind();
        path.moveTo(x + 4f * k, y + 4.9f * k);
        path.lineTo(x + 5.9f * k, y + 3.1f * k);
        path.moveTo(x + 3.1f * k, y + 0.3f * k);
        path.lineTo(x + 4f * k, y + 1.3f * k);
        path.lineTo(x + 4.9f * k, y + 0.3f * k);
        canvas.drawPath(path, stroke);
        fill.setColor(color);
        canvas.drawCircle(x + 4f * k, y + 4.9f * k, 0.55f * k, fill);
    }

    /** Coolant temperature: thermometer standing in liquid. */
    private void drawCoolantIcon(Canvas canvas, float x, float y, float size, int color) {
        float k = size / 8f;
        iconStroke(color, size);
        path.rewind();
        path.moveTo(x + 4f * k, y + 0.7f * k);
        path.lineTo(x + 4f * k, y + 4.6f * k);
        path.moveTo(x + 4f * k, y + 1.3f * k);
        path.lineTo(x + 5.7f * k, y + 1.3f * k);
        path.moveTo(x + 4f * k, y + 2.9f * k);
        path.lineTo(x + 5.7f * k, y + 2.9f * k);
        // Waves
        path.moveTo(x + 0.4f * k, y + 6.6f * k);
        path.quadTo(x + 1.3f * k, y + 7.8f * k, x + 2.2f * k, y + 6.6f * k);
        path.moveTo(x + 5.8f * k, y + 6.6f * k);
        path.quadTo(x + 6.7f * k, y + 7.8f * k, x + 7.6f * k, y + 6.6f * k);
        canvas.drawPath(path, stroke);
        fill.setColor(color);
        canvas.drawCircle(x + 4f * k, y + 5.6f * k, 1.15f * k, fill);
    }

    // ---------------------------------------------------------------- rev band

    /** One half of the mirrored rev band; both halves grow from the screen edge towards the gear. */
    private void drawRevBand(Canvas canvas, boolean mirrored) {
        final float bottom = bandTop + bandH;
        final float thin = Math.max(1f, u * 0.003f);
        final boolean overRev = shownRpm >= REDLINE_RPM;
        final float xNow = side(revX(shownRpm), mirrored);
        final float xOuter = side(bandOuter, mirrored);
        final float xInner = side(bandInner, mirrored);
        final float xRed = side(revX(REDLINE_RPM - 500), mirrored);

        // Fill up to the current engine speed.
        if (shownRpm > 0f) {
            fill.setColor(overRev ? COLOR_RED : COLOR_ORANGE);
            canvas.drawRect(Math.min(xOuter, xNow), bandTop, Math.max(xOuter, xNow), bottom, fill);
        }

        // Frame: top and bottom rule, red bracket around the redline.
        stroke.setStrokeCap(Paint.Cap.BUTT);
        stroke.setStrokeWidth(thin);
        stroke.setColor(COLOR_LINE);
        canvas.drawLine(xOuter, bandTop, xRed, bandTop, stroke);
        canvas.drawLine(xOuter, bottom, xRed, bottom, stroke);
        stroke.setColor(COLOR_RED);
        stroke.setStrokeWidth(thin * 2f);
        rect.set(Math.min(xRed, xInner), bandTop, Math.max(xRed, xInner), bottom);
        canvas.drawRect(rect, stroke);

        // Ticks and numbers every 1000 rpm.
        final float cap = bandH * 0.2f;
        final float baseline = bandTop + bandH / 2f + cap / 2f;
        final float tick = bandH * 0.16f;
        for (int k = 1; k <= MAX_RPM / 1000; k++) {
            float x = side(revX(k * 1000f), mirrored);
            boolean passed = shownRpm >= k * 1000f;
            boolean red = k * 1000 >= REDLINE_RPM;
            int color = passed ? COLOR_BG : (red ? COLOR_RED : COLOR_GREY);
            stroke.setColor(passed ? COLOR_BG : (red ? COLOR_RED : COLOR_LINE));
            stroke.setStrokeWidth(thin * 1.5f);
            canvas.drawLine(x, bandTop, x, bandTop + tick, stroke);
            canvas.drawLine(x, bottom - tick, x, bottom, stroke);
            font.draw(canvas, String.valueOf(k), x, baseline, cap, color, 0, true);
        }

        // Cursor at the current engine speed.
        if (shownRpm > 0f) {
            stroke.setColor(COLOR_WHITE);
            stroke.setStrokeWidth(u * 0.006f);
            canvas.drawLine(xNow, bandTop - u * 0.012f, xNow, bottom + u * 0.012f, stroke);
        }

        // Captions under the outer ends: rpm readout on the left, unit on the right.
        final float subCap = u * 0.022f;
        final float subBase = bottom + u * 0.05f;
        if (!mirrored) {
            String rpmText = live ? (Math.round(data.rpm / 10f) * 10) + " RPM" : "---- RPM";
            font.draw(canvas, rpmText, xOuter, subBase, subCap, COLOR_GREY, -1, false);
        } else {
            font.draw(canvas, "X1000 RPM", xOuter, subBase, subCap, COLOR_GREY, 1, false);
        }
    }

    private float side(float x, boolean mirrored) {
        return mirrored ? w - x : x;
    }

    // -------------------------------------------------------------------- gear

    private void drawGear(Canvas canvas) {
        float cap = u * 0.40f;
        float baseline = bandTop + u * 0.46f;
        String text = "-";
        int color = COLOR_GHOST;
        if (live && data.gear != Telemetry.UNKNOWN) {
            if (data.gear == 0) {
                text = "N";
                color = COLOR_GREEN;
            } else {
                text = String.valueOf(data.gear);
                color = data.rpm >= REDLINE_RPM ? COLOR_RED : COLOR_ORANGE;
            }
        }
        if (color == COLOR_GHOST) {
            // No gear information: a small dash instead of a huge one.
            baseline -= cap * 0.3f;
            cap *= 0.4f;
        }
        font.drawHeavy(canvas, text, cx, baseline, cap, color, 0);
    }

    // -------------------------------------------------------------- left block

    /** Lean angle, traction control and ABS. */
    private void drawLeftBlock(Canvas canvas) {
        final float baseline = top + u * 0.62f;
        final float cap = u * 0.12f;
        final float labelCap = u * 0.022f;
        boolean known = live && data.leanDeg != Telemetry.UNKNOWN;
        int lean = known ? Math.max(-99, Math.min(99, data.leanDeg)) : 0;

        font.draw(canvas, "LEAN ANGLE", m, baseline - cap - u * 0.03f, labelCap, COLOR_GREY, -1, false);

        // Two fixed digit places so the number does not jump around.
        float adv = font.digitAdvance(cap);
        String digits = String.format(Locale.ROOT, "%02d", Math.abs(lean));
        for (int i = 0; i < 2; i++) {
            boolean ghost = !known || (i == 0 && digits.charAt(0) == '0');
            font.drawHeavy(canvas, digits.substring(i, i + 1), m + i * adv, baseline, cap,
                    ghost ? COLOR_GHOST : COLOR_WHITE, -1);
        }
        float x = m + 2f * adv;
        font.draw(canvas, "°", x, baseline - cap + cap * 0.45f, cap * 0.45f,
                known ? COLOR_WHITE : COLOR_GHOST, -1, true);

        drawLeanIcon(canvas, x + u * 0.065f, baseline, u * 0.11f, lean, known);
        if (known && lean != 0) {
            font.draw(canvas, lean < 0 ? "LEFT" : "RIGHT", m, baseline + u * 0.055f, labelCap,
                    COLOR_ORANGE, -1, false);
        }

        // Rider aid boxes, right aligned to the end of the rev band.
        final float boxW = u * 0.2f;
        final float boxGap = u * 0.02f;
        final float boxTop = baseline - u * 0.18f;
        boolean flags = live && data.flags != Telemetry.UNKNOWN;
        drawBox(canvas, bandInner - boxW, boxTop, bandInner, baseline, "ABS",
                onOff(flags, data.flag(Telemetry.FLAG_ABS_ON)), offColor(flags, data.flag(Telemetry.FLAG_ABS_ON)));
        drawBox(canvas, bandInner - 2f * boxW - boxGap, boxTop, bandInner - boxW - boxGap, baseline, "TRACTION",
                onOff(flags, data.flag(Telemetry.FLAG_TC_ON)), offColor(flags, data.flag(Telemetry.FLAG_TC_ON)));
    }

    private static String onOff(boolean known, boolean on) {
        return !known ? "--" : (on ? "ON" : "OFF");
    }

    /** Rider aids: white when on, amber when switched off. */
    private static int offColor(boolean known, boolean on) {
        return !known ? COLOR_GHOST : (on ? COLOR_WHITE : COLOR_AMBER);
    }

    /** Bike seen from behind, tilted by the lean angle, standing on a ground line. */
    private void drawLeanIcon(Canvas canvas, float centerX, float ground, float size, int lean, boolean known) {
        int color = known ? COLOR_WHITE : COLOR_GHOST;
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setColor(COLOR_LINE);
        stroke.setStrokeWidth(size * 0.035f);
        canvas.drawLine(centerX - size * 0.5f, ground, centerX + size * 0.5f, ground, stroke);

        canvas.save();
        canvas.rotate(Math.max(-60, Math.min(60, lean)), centerX, ground);
        fill.setColor(color);
        // Tyre
        rect.set(centerX - size * 0.085f, ground - size * 0.46f, centerX + size * 0.085f, ground);
        canvas.drawRoundRect(rect, size * 0.08f, size * 0.08f, fill);
        // Tail and rider
        rect.set(centerX - size * 0.16f, ground - size * 0.74f, centerX + size * 0.16f, ground - size * 0.5f);
        canvas.drawRoundRect(rect, size * 0.06f, size * 0.06f, fill);
        canvas.drawCircle(centerX, ground - size * 0.88f, size * 0.105f, fill);
        // Handlebar
        stroke.setColor(color);
        stroke.setStrokeWidth(size * 0.05f);
        canvas.drawLine(centerX - size * 0.33f, ground - size * 0.66f, centerX + size * 0.33f, ground - size * 0.66f, stroke);
        canvas.restore();
    }

    /** KTM style info box: thin frame, small caption on top, bold value below. */
    private void drawBox(Canvas canvas, float l, float t, float r, float b, String label, String value, int valueColor) {
        stroke.setStrokeCap(Paint.Cap.BUTT);
        stroke.setColor(COLOR_LINE);
        stroke.setStrokeWidth(Math.max(1f, u * 0.004f));
        rect.set(l, t, r, b);
        canvas.drawRoundRect(rect, u * 0.012f, u * 0.012f, stroke);
        float pad = u * 0.022f;
        float labelCap = u * 0.022f;
        font.draw(canvas, label, l + pad, t + pad + labelCap, labelCap, COLOR_GREY, -1, false);
        font.draw(canvas, value, l + pad, b - pad, u * 0.052f, valueColor, -1, true);
    }

    // ------------------------------------------------------------- right block

    /** Cruise control and speed. */
    private void drawRightBlock(Canvas canvas) {
        final float baseline = top + u * 0.62f;
        final float boxLeft = w - bandInner;
        boolean flags = live && data.flags != Telemetry.UNKNOWN;
        boolean cruise = data.flag(Telemetry.FLAG_CRUISE_ON);
        drawBox(canvas, boxLeft, baseline - u * 0.18f, boxLeft + u * 0.2f, baseline, "CRUISE",
                onOff(flags, cruise), !flags ? COLOR_GHOST : (cruise ? COLOR_GREEN : COLOR_GREY));

        // Three fixed digit places; leading zeros stay visible as ghost digits.
        final float cap = u * 0.19f;
        final float adv = font.digitAdvance(cap);
        int kmh = live ? Math.min(999, Math.round(data.speedKmh())) : 0;
        String digits = String.format(Locale.ROOT, "%03d", kmh);
        float x = w - m - 3f * adv + (adv - font.measureHeavy("0", cap));
        boolean leading = true;
        for (int i = 0; i < 3; i++) {
            if (digits.charAt(i) != '0' || i == 2) leading = false;
            boolean ghost = !live || leading;
            font.drawHeavy(canvas, digits.substring(i, i + 1), x + i * adv, baseline, cap,
                    ghost ? COLOR_GHOST : COLOR_WHITE, -1);
        }
        font.draw(canvas, "km/h", w - m, baseline + u * 0.065f, u * 0.035f, COLOR_GREY, 1, false);
    }

    // -------------------------------------------------------------- bottom row

    /** Fuel level, odometer and coolant temperature. */
    private void drawBottomRow(Canvas canvas) {
        final float cap = u * 0.04f;
        final float baseline = top + u * 0.9f;
        final float mid = baseline - cap / 2f;
        final float icon = u * 0.06f;
        final float barLen = u * 0.36f;
        final float textRoom = font.measure("100%", cap, true);

        // Fuel: icon, percentage, bar.
        boolean fuelKnown = live && data.fuelPercent != Telemetry.UNKNOWN;
        boolean fuelLow = fuelKnown && data.fuelPercent <= FUEL_LOW_PERCENT;
        int fuelColor = !fuelKnown ? COLOR_GHOST : (fuelLow ? COLOR_AMBER : COLOR_WHITE);
        drawFuelIcon(canvas, m, mid - icon / 2f, icon, fuelKnown ? fuelColor : COLOR_GREY);
        float x = m + icon + u * 0.02f;
        font.draw(canvas, fuelKnown ? data.fuelPercent + "%" : "--%", x, baseline, cap, fuelColor, -1, true);
        x += textRoom + u * 0.03f;
        drawBar(canvas, x, x + barLen, mid, fuelKnown ? data.fuelPercent / 100f : 0f, fuelColor);
        final float fuelBarRight = x + barLen;

        // Coolant: bar, temperature, icon.
        boolean tempKnown = live && data.coolantC != Telemetry.UNKNOWN;
        int tempColor = COLOR_GHOST;
        if (tempKnown) {
            tempColor = data.coolantC >= COOLANT_HOT_C ? COLOR_RED : (data.coolantC < 50 ? COLOR_BLUE : COLOR_WHITE);
        }
        float right = w - m;
        drawCoolantIcon(canvas, right - icon, mid - icon / 2f, icon, tempKnown ? tempColor : COLOR_GREY);
        right -= icon + u * 0.02f;
        String temp = (tempKnown ? String.valueOf(data.coolantC) : "--") + "°C";
        font.draw(canvas, temp, right, baseline, cap, tempColor, 1, true);
        right -= font.measure("100°C", cap, true) + u * 0.03f;
        float fraction = tempKnown ? (data.coolantC - 40) / 80f : 0f;
        drawBar(canvas, right - barLen, right, mid, fraction, tempColor);

        // Odometer in the middle.
        boolean odoKnown = live && data.odoTenthsKm != Telemetry.UNKNOWN;
        String odo = odoKnown ? String.format(Locale.ROOT, "%06d", data.odoTenthsKm / 10) : "------";
        float labelCap = u * 0.022f;
        float odoW = font.measure(odo, cap, true);
        float labelW = font.measure("ODO", labelCap, false);
        float unitW = font.measure("km", labelCap, false);
        float gap = u * 0.018f;
        float odoBlockW = labelW + gap + odoW + gap + unitW;
        float ox = cx - odoBlockW / 2f;
        font.draw(canvas, "ODO", ox, baseline, labelCap, COLOR_GREY, -1, false);
        ox += labelW + gap;
        font.draw(canvas, odo, ox, baseline, cap, odoKnown ? COLOR_WHITE : COLOR_GHOST, -1, true);
        ox += odoW + gap;
        font.draw(canvas, "km", ox, baseline, labelCap, COLOR_GREY, -1, false);

        // Turn signals either side of the odometer, each centred in the gap to its gauge bar.
        // The ESP32 sends the lamp state as it flashes, so the arrows blink with the bike.
        final float arrowH = u * 0.075f;
        final float arrowW = arrowH * 1.15f;
        final float arrowTop = mid - arrowH / 2f;
        float leftCenter = (fuelBarRight + cx - odoBlockW / 2f) / 2f;
        float rightCenter = (right - barLen + cx + odoBlockW / 2f) / 2f;
        drawIndicator(canvas, leftCenter - arrowW / 2f, arrowTop, arrowW, arrowH, true,
                live && data.flag(Telemetry.FLAG_LEFT_INDICATOR) ? COLOR_GREEN : COLOR_GHOST);
        drawIndicator(canvas, rightCenter - arrowW / 2f, arrowTop, arrowW, arrowH, false,
                live && data.flag(Telemetry.FLAG_RIGHT_INDICATOR) ? COLOR_GREEN : COLOR_GHOST);
    }

    /** Thin level bar with end marks, as under the KTM fuel and temperature readouts. */
    private void drawBar(Canvas canvas, float l, float r, float y, float fraction, int color) {
        float f = Math.max(0f, Math.min(1f, fraction));
        float half = u * 0.007f;
        fill.setColor(COLOR_GHOST);
        canvas.drawRect(l, y - half, r, y + half, fill);
        if (f > 0f) {
            fill.setColor(color);
            canvas.drawRect(l, y - half, l + (r - l) * f, y + half, fill);
        }
        stroke.setStrokeCap(Paint.Cap.BUTT);
        stroke.setColor(COLOR_GREY);
        stroke.setStrokeWidth(Math.max(1f, u * 0.004f));
        canvas.drawLine(l, y - 3f * half, l, y + 3f * half, stroke);
        canvas.drawLine(r, y - 3f * half, r, y + 3f * half, stroke);
    }

    private void drawFuelIcon(Canvas canvas, float x, float y, float size, int color) {
        float k = size / 8f;
        iconStroke(color, size);
        path.rewind();
        path.moveTo(x + 0.8f * k, y + 7.4f * k);
        path.lineTo(x + 0.8f * k, y + 0.8f * k);
        path.lineTo(x + 4.8f * k, y + 0.8f * k);
        path.lineTo(x + 4.8f * k, y + 7.4f * k);
        path.close();
        path.moveTo(x + 4.8f * k, y + 3.6f * k);
        path.lineTo(x + 6.1f * k, y + 3.6f * k);
        path.lineTo(x + 6.1f * k, y + 6.6f * k);
        path.lineTo(x + 7.4f * k, y + 6.6f * k);
        path.lineTo(x + 7.4f * k, y + 2.6f * k);
        path.lineTo(x + 6.2f * k, y + 1.2f * k);
        canvas.drawPath(path, stroke);
        fill.setColor(color);
        canvas.drawRect(x + 1.8f * k, y + 1.9f * k, x + 3.8f * k, y + 3.6f * k, fill);
    }
}
