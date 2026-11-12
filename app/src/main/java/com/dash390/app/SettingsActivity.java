package com.dash390.app;

import android.app.Activity;
import android.content.Context;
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
 * Still empty: it has the dash styling and a way back, the settings themselves come later.
 */
public final class SettingsActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(new SettingsView(this));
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

    /** Title, BACK button and a placeholder, drawn with the dash lettering. */
    static final class SettingsView extends View {

        private final StrokeFont font = new StrokeFont();
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF back = new RectF();

        SettingsView(Context context) {
            super(context);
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

            font.draw(canvas, "NOTHING TO SET YET", m, top + u * 0.5f, u * 0.03f, DashView.COLOR_GREY, -1, false);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                float slop = back.height() * 0.6f;
                if (event.getX() >= back.left - slop && event.getX() <= back.right + slop
                        && event.getY() >= back.top - slop && event.getY() <= back.bottom + slop) {
                    ((Activity) getContext()).finish();
                }
            }
            return true;
        }
    }
}
