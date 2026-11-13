package com.dash390.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Build;
import android.os.Bundle;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;

/**
 * Settings screen, opened with the MENU button of the dash (only offered at a standstill).
 * Holds the demo mode button; more settings come later.
 */
public final class SettingsActivity extends Activity {

    /** Boolean extra: in = demo currently running, out (RESULT_OK) = demo wanted. */
    static final String EXTRA_DEMO = "com.dash390.app.DEMO";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        boolean demo = getIntent().getBooleanExtra(EXTRA_DEMO, false);
        setContentView(new SettingsView(this, demo));
    }

    /** Starts or stops demo mode and goes straight back to the dash. */
    void toggleDemo(boolean running) {
        setResult(RESULT_OK, new Intent().putExtra(EXTRA_DEMO, !running));
        finish();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    @SuppressWarnings("deprecation")
    private void hideSystemBars() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                c.hide(WindowInsets.Type.systemBars());
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        }
    }

    /** Title, BACK button and the demo button, drawn with the dash lettering. */
    static final class SettingsView extends View {

        private final StrokeFont font = new StrokeFont();
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF back = new RectF();
        private final RectF demoButton = new RectF();
        private final boolean demo;

        SettingsView(Context context, boolean demo) {
            super(context);
            this.demo = demo;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            final float w = getWidth();
            final float h = getHeight();
            if (w == 0f || h == 0f) return;
            final float u = Math.min(h, w / 2.2f);
            final float top = (h - u) / 2f;
            final float m = u * 0.04f;
            canvas.drawColor(DashView.COLOR_BG);

            // Same place and shape as the MENU button on the dash.
            final float rowTop = top + u * 0.04f;
            final float rowH = u * 0.075f;
            final float cap = u * 0.03f;
            back.set(m, rowTop, m + u * 0.16f, rowTop + rowH);
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(DashView.COLOR_WHITE);
            paint.setStrokeWidth(u * 0.005f);
            canvas.drawRoundRect(back, u * 0.014f, u * 0.014f, paint);
            font.draw(canvas, "BACK", back.centerX(), rowTop + rowH / 2f + cap / 2f, cap,
                    DashView.COLOR_WHITE, 0, true);

            final float titleCap = u * 0.09f;
            final float titleBase = top + u * 0.3f;
            font.draw(canvas, "SETTINGS", m, titleBase, titleCap, DashView.COLOR_WHITE, -1, true);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(DashView.COLOR_ORANGE);
            canvas.drawRect(m, titleBase + u * 0.035f, m + font.measure("SETTINGS", titleCap, true),
                    titleBase + u * 0.047f, paint);

            // Demo mode: a simulated ride for trying the dash without the bike.
            final float labelCap = u * 0.035f;
            final float rowY = top + u * 0.5f;
            font.draw(canvas, "DEMO MODE", m, rowY + labelCap / 2f, labelCap, DashView.COLOR_WHITE, -1, false);
            final String label = demo ? "STOP DEMO" : "START DEMO";
            final float btnCap = u * 0.035f;
            final float btnH = u * 0.11f;
            final float btnW = font.measure(label, btnCap, true) + u * 0.12f;
            final float btnLeft = m + u * 0.45f;
            demoButton.set(btnLeft, rowY - btnH / 2f, btnLeft + btnW, rowY + btnH / 2f);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(u * 0.006f);
            paint.setColor(demo ? DashView.COLOR_WHITE : DashView.COLOR_ORANGE);
            canvas.drawRoundRect(demoButton, u * 0.018f, u * 0.018f, paint);
            font.draw(canvas, label, demoButton.centerX(), rowY + btnCap / 2f, btnCap,
                    demo ? DashView.COLOR_WHITE : DashView.COLOR_ORANGE, 0, true);
        }

        private static boolean hit(RectF r, float x, float y, float slop) {
            return x >= r.left - slop && x <= r.right + slop && y >= r.top - slop && y <= r.bottom + slop;
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                float x = event.getX();
                float y = event.getY();
                if (hit(back, x, y, back.height() * 0.6f)) {
                    ((Activity) getContext()).finish();
                } else if (hit(demoButton, x, y, demoButton.height() * 0.2f)) {
                    ((SettingsActivity) getContext()).toggleDemo(demo);
                }
            }
            return true;
        }
    }
}
