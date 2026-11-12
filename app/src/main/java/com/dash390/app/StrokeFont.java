package com.dash390.app;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;

import java.util.HashMap;
import java.util.Map;

/**
 * The dash typeface, modelled on the lettering of current KTM TFT displays
 * (a tweaked Blender): letters built from straight strokes with cut-off corners
 * instead of curves, and wide, heavy, square digits with clipped corners and a crossed zero.
 *
 * Every glyph is a set of centre lines on a grid 6 units tall (0 = cap line,
 * 6 = base line) that is drawn with a thick stroke, so no font file is needed
 * and the weight can be chosen per text.
 */
final class StrokeFont {

    /** Stroke thickness as a fraction of the cap height. */
    static final float REGULAR = 0.125f;
    static final float BOLD = 0.17f;
    /** For the big numerals (speed, gear, lean angle). */
    static final float HEAVY = 0.2f;
    private static final float[] WEIGHTS = {REGULAR, BOLD, HEAVY};

    /** Space between two glyphs, in grid units. */
    private static final float GAP = 0.85f;
    private static final float GLYPH_HEIGHT = 6f;
    /** All digits share one width so numbers do not jump around. */
    private static final float DIGIT_WIDTH = 4.8f;

    private static final class Glyph {
        final Path path = new Path();
        /** Fine detail (the slash of the zero), drawn with a thinner stroke. */
        final Path detail = new Path();
        float width;
    }

    private static final Map<Character, Glyph> GLYPHS = new HashMap<>();

    /**
     * width, then polylines "x,y x,y ..." separated by ';' ('z' closes a polyline,
     * a leading '~' puts the polyline into the fine detail layer).
     */
    private static void def(char c, float width, String lines) {
        Glyph g = new Glyph();
        g.width = width;
        if (!lines.isEmpty()) {
            for (String line : lines.split(";")) {
                boolean first = true;
                Path path = g.path;
                if (line.startsWith("~")) {
                    path = g.detail;
                    line = line.substring(1);
                }
                for (String p : line.trim().split(" ")) {
                    if (p.equals("z")) {
                        path.close();
                        continue;
                    }
                    String[] xy = p.split(",");
                    float x = Float.parseFloat(xy[0]);
                    float y = Float.parseFloat(xy[1]);
                    if (first) {
                        path.moveTo(x, y);
                        first = false;
                    } else {
                        path.lineTo(x, y);
                    }
                }
            }
        }
        GLYPHS.put(c, g);
    }

    static {
        // Digits (KTM-Speed numerals): wide and square, outer corners clipped by a small
        // 45 degree cut, zero crossed, the one with a flag and a foot.
        def('0', DIGIT_WIDTH, "0.4,0 4.4,0 4.8,0.4 4.8,5.6 4.4,6 0.4,6 0,5.6 0,0.4 z;~1.2,4.9 3.6,1.1");
        def('1', DIGIT_WIDTH, "0.9,1.5 2.5,0 2.5,6;0.6,6 4.4,6");
        def('2', DIGIT_WIDTH, "0,0 4.4,0 4.8,0.4 4.8,2.6 4.4,3 0.4,3 0,3.4 0,6 4.8,6");
        def('3', DIGIT_WIDTH, "0,0 4.4,0 4.8,0.4 4.8,2.55 4.35,3 4.8,3.45 4.8,5.6 4.4,6 0,6;1.5,3 4.35,3");
        def('4', DIGIT_WIDTH, "4.8,4.3 0,4.3 3.3,0 3.3,6");
        def('5', DIGIT_WIDTH, "4.8,0 0,0 0,2.7 4.4,2.7 4.8,3.1 4.8,5.6 4.4,6 0,6");
        def('6', DIGIT_WIDTH, "4.8,0 0.4,0 0,0.4 0,5.6 0.4,6 4.4,6 4.8,5.6 4.8,3.1 4.4,2.7 0,2.7");
        def('7', DIGIT_WIDTH, "0,0 4.8,0 4.8,0.7 2.3,6");
        def('8', DIGIT_WIDTH, "0.4,0 4.4,0 4.8,0.4 4.8,2.55 4.35,3 4.8,3.45 4.8,5.6 4.4,6 0.4,6 0,5.6 0,3.45 0.45,3 0,2.55 0,0.4 z;0.45,3 4.35,3");
        def('9', DIGIT_WIDTH, "0,6 4.4,6 4.8,5.6 4.8,0.4 4.4,0 0.4,0 0,0.4 0,2.9 0.4,3.3 4.8,3.3");

        // Capitals (KTM-Cockpit): square bowls with the same small corner cut, straight strokes otherwise.
        def('A', 3.8f, "0,6 1.9,0 3.8,6;1,4.2 2.8,4.2");
        def('B', 3.5f, "0,0 2.9,0 3.3,0.4 3.3,2.6 2.9,3 3.1,3 3.5,3.4 3.5,5.6 3.1,6 0,6 z;0,3 2.9,3");
        def('C', 3.4f, "3.4,1.3 3.4,0.4 3,0 0.4,0 0,0.4 0,5.6 0.4,6 3,6 3.4,5.6 3.4,4.7");
        def('D', 3.5f, "0,0 3.1,0 3.5,0.4 3.5,5.6 3.1,6 0,6 z");
        def('E', 3.1f, "2.8,0 0,0 0,6 2.8,6;0,3 2.4,3");
        def('F', 3.1f, "2.8,0 0,0 0,6;0,3 2.4,3");
        def('G', 3.5f, "3.5,1.3 3.5,0.4 3.1,0 0.4,0 0,0.4 0,5.6 0.4,6 3.1,6 3.5,5.6 3.5,3.2 2,3.2");
        def('H', 3.5f, "0,0 0,6;3.5,0 3.5,6;0,3 3.5,3");
        def('I', 0, "0,0 0,6");
        def('J', 2.8f, "2.8,0 2.8,5.6 2.4,6 0.4,6 0,5.6 0,4.4");
        def('K', 3.5f, "0,0 0,6;3.5,0 0,3.6;1.5,2.7 3.5,6");
        def('L', 3f, "0,0 0,6 2.7,6");
        def('M', 4.6f, "0,6 0,0 2.3,3.6 4.6,0 4.6,6");
        def('N', 3.6f, "0,6 0,0 3.6,6 3.6,0");
        def('O', 3.6f, "0.4,0 3.2,0 3.6,0.4 3.6,5.6 3.2,6 0.4,6 0,5.6 0,0.4 z");
        def('P', 3.5f, "0,6 0,0 3.1,0 3.5,0.4 3.5,3.2 3.1,3.6 0,3.6");
        def('Q', 3.6f, "0.4,0 3.2,0 3.6,0.4 3.6,5.6 3.2,6 0.4,6 0,5.6 0,0.4 z;2.2,4.6 3.8,6.4");
        def('R', 3.5f, "0,6 0,0 3.1,0 3.5,0.4 3.5,3.2 3.1,3.6 0,3.6;2,4.2 3.5,6");
        def('S', 3.4f, "3.4,1.3 3.4,0.4 3,0 0.4,0 0,0.4 0,2.6 0.4,3 3,3 3.4,3.4 3.4,5.6 3,6 0.4,6 0,5.6 0,4.7");
        def('T', 3.4f, "0,0 3.4,0;1.7,0 1.7,6");
        def('U', 3.5f, "0,0 0,5.6 0.4,6 3.1,6 3.5,5.6 3.5,0");
        def('V', 3.8f, "0,0 1.9,6 3.8,0");
        def('W', 5.2f, "0,0 1.25,6 2.6,1.6 3.95,6 5.2,0");
        def('X', 3.6f, "0,0 3.6,6;3.6,0 0,6");
        def('Y', 3.6f, "0,0 1.8,3.3 3.6,0;1.8,3.8 1.8,6");
        def('Z', 3.4f, "0,0 3.4,0 0,6 3.4,6");

        // The few lower-case letters needed for units.
        def('k', 2.6f, "0,0 0,6;2.5,2.4 0,4.4;1.2,3.9 2.5,5.8");
        def('m', 4.2f, "0,6 0,2.2 1.5,2.2 2.1,2.8 2.1,6;2.1,2.8 2.7,2.2 3.6,2.2 4.2,2.8 4.2,6");
        def('h', 2.6f, "0,0 0,6;0,2.9 0.7,2.2 2,2.2 2.6,2.8 2.6,6");

        def('/', 2.4f, "0,6 2.4,0");
        def('-', 2.6f, "0.3,3 2.3,3");
        def('+', 3, "0.4,3 2.6,3;1.5,1.9 1.5,4.1");
        def(':', 0, "0,1.9 0,1.95;0,4.45 0,4.5");
        def('.', 0, "0,5.35 0,5.4");
        def('!', 0, "0,0 0,3.6;0,5.35 0,5.4");
        def('°', 1.9f, "0.5,0 1.4,0 1.9,0.5 1.9,1.4 1.4,1.9 0.5,1.9 0,1.4 0,0.5 z");
        def('%', 3.6f, "0.2,5.8 3.4,0.2;0.3,0.75 0.3,0.8;3.3,5.2 3.3,5.25");
        def(' ', 1.6f, "");
    }

    private final Paint[] paints = {newPaint(REGULAR, 1f), newPaint(BOLD, 1f), newPaint(HEAVY, 1f)};
    private final Paint[] details = {newPaint(REGULAR, 0.6f), newPaint(BOLD, 0.5f), newPaint(HEAVY, 0.5f)};

    private static Paint newPaint(float weight, float scale) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(scale < 1f ? Paint.Cap.BUTT : Paint.Cap.SQUARE);
        // Sharp corners; pointed joins (A, N, V, M) are cut flat by the clip in draw().
        p.setStrokeJoin(Paint.Join.MITER);
        p.setStrokeMiter(5f);
        p.setStrokeWidth(strokeUnits(weight) * scale);
        return p;
    }

    /** Stroke width in grid units for a given weight. */
    private static float strokeUnits(float weight) {
        return weight * GLYPH_HEIGHT / (1f - weight);
    }

    private static Glyph glyph(char c) {
        Glyph g = GLYPHS.get(c);
        return g != null ? g : GLYPHS.get('-');
    }

    private static float widthUnits(String s, float stroke) {
        float units = 0f;
        for (int i = 0; i < s.length(); i++) {
            units += glyph(s.charAt(i)).width + stroke;
            if (i > 0) units += GAP;
        }
        return units;
    }

    /** Width in pixels of the text at the given cap height. */
    float measure(String s, float cap, boolean isBold) {
        return measure(s, cap, isBold ? 1 : 0);
    }

    float measureHeavy(String s, float cap) {
        return measure(s, cap, 2);
    }

    private float measure(String s, float cap, int style) {
        float weight = WEIGHTS[style];
        return widthUnits(s, strokeUnits(weight)) * cap * (1f - weight) / GLYPH_HEIGHT;
    }

    /** Distance from one digit to the next (all digits have the same width). */
    float digitAdvance(float cap, boolean isBold) {
        return digitAdvance(cap, isBold ? 1 : 0);
    }

    float digitAdvanceHeavy(float cap) {
        return digitAdvance(cap, 2);
    }

    private float digitAdvance(float cap, int style) {
        float weight = WEIGHTS[style];
        return (DIGIT_WIDTH + strokeUnits(weight) + GAP) * cap * (1f - weight) / GLYPH_HEIGHT;
    }

    /**
     * Draws the text with its cap line at baseline - cap.
     *
     * @param align -1 = x is the left edge, 0 = x is the centre, 1 = x is the right edge
     */
    void draw(Canvas canvas, String s, float x, float baseline, float cap, int color, int align, boolean isBold) {
        draw(canvas, s, x, baseline, cap, color, align, isBold ? 1 : 0);
    }

    /** Same as draw, in the heavy weight of the big numerals. */
    void drawHeavy(Canvas canvas, String s, float x, float baseline, float cap, int color, int align) {
        draw(canvas, s, x, baseline, cap, color, align, 2);
    }

    private void draw(Canvas canvas, String s, float x, float baseline, float cap, int color, int align, int style) {
        if (s.isEmpty() || cap <= 0f) return;
        Paint paint = paints[style];
        Paint detail = details[style];
        float weight = WEIGHTS[style];
        float stroke = strokeUnits(weight);
        float unit = cap * (1f - weight) / GLYPH_HEIGHT;
        float width = widthUnits(s, stroke) * unit;
        float left = align < 0 ? x : (align == 0 ? x - width / 2f : x - width);

        paint.setColor(color);
        detail.setColor(color);
        canvas.save();
        canvas.translate(left, baseline - cap);
        canvas.scale(unit, unit);
        // Pointed joins (N, A, V, 4) would poke out of the text box; cut them flat at its edges.
        canvas.clipRect(0f, 0f, widthUnits(s, stroke), GLYPH_HEIGHT + stroke);
        canvas.translate(stroke / 2f, stroke / 2f);
        for (int i = 0; i < s.length(); i++) {
            Glyph g = glyph(s.charAt(i));
            canvas.drawPath(g.path, paint);
            if (!g.detail.isEmpty()) canvas.drawPath(g.detail, detail);
            canvas.translate(g.width + stroke + GAP, 0f);
        }
        canvas.restore();
    }
}
