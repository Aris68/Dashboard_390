package com.dash390.app;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;

import java.util.HashMap;
import java.util.Map;

/**
 * The dash typeface, modelled on the lettering of current KTM TFT displays.
 *
 * Letters and symbols are sets of centre lines on a grid 6 units tall (0 = cap line,
 * 6 = base line) that are drawn with a thick stroke, so the weight can be chosen per text.
 * The numerals are not drawn that way: they are the outlines in {@link DigitShapes},
 * traced from the KTM numeral reference, filled as they are and only scaled to the
 * text height. They therefore look the same in every weight.
 */
final class StrokeFont {

    /** Stroke thickness as a fraction of the cap height. */
    static final float REGULAR = 0.125f;
    static final float BOLD = 0.17f;
    /** For the big readouts (speed, gear, lean angle). */
    static final float HEAVY = 0.175f;
    private static final float[] WEIGHTS = {REGULAR, BOLD, HEAVY};

    /** Space between two glyphs, in grid units. */
    private static final float GAP = 0.85f;
    private static final float GLYPH_HEIGHT = 6f;

    /** Every digit sits centred in a cell as wide as the widest one, so numbers do not jump around. */
    private static final float DIGIT_CELL = maxDigitWidth();
    /** Space between two digits, as in the reference (both in digit heights). */
    private static final float DIGIT_GAP = DigitShapes.PITCH - DIGIT_CELL;

    private static final Path[] DIGITS = new Path[10];

    private static final class Glyph {
        final Path path = new Path();
        float width;
    }

    private static final Map<Character, Glyph> GLYPHS = new HashMap<>();

    private static float maxDigitWidth() {
        float max = 0f;
        for (float w : DigitShapes.WIDTH) max = Math.max(max, w);
        return max;
    }

    /** width, then polylines "x,y x,y ..." separated by ';' ('z' closes a polyline). */
    private static void def(char c, float width, String lines) {
        Glyph g = new Glyph();
        g.width = width;
        if (!lines.isEmpty()) {
            for (String line : lines.split(";")) {
                boolean first = true;
                for (String p : line.trim().split(" ")) {
                    if (p.equals("z")) {
                        g.path.close();
                        continue;
                    }
                    String[] xy = p.split(",");
                    float x = Float.parseFloat(xy[0]);
                    float y = Float.parseFloat(xy[1]);
                    if (first) {
                        g.path.moveTo(x, y);
                        first = false;
                    } else {
                        g.path.lineTo(x, y);
                    }
                }
            }
        }
        GLYPHS.put(c, g);
    }

    static {
        for (int d = 0; d < 10; d++) {
            Path path = new Path();
            path.setFillType(Path.FillType.EVEN_ODD);
            for (float[] polygon : DigitShapes.OUTLINE[d]) {
                path.moveTo(polygon[0], polygon[1]);
                for (int i = 2; i < polygon.length; i += 2) path.lineTo(polygon[i], polygon[i + 1]);
                path.close();
            }
            DIGITS[d] = path;
        }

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

    private final Paint[] paints = {newPaint(REGULAR), newPaint(BOLD), newPaint(HEAVY)};
    private final Paint digitPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private static Paint newPaint(float weight) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.SQUARE);
        // Sharp corners; pointed joins (A, N, V, M) are cut flat by the clip in draw().
        p.setStrokeJoin(Paint.Join.MITER);
        p.setStrokeMiter(5f);
        p.setStrokeWidth(strokeUnits(weight));
        return p;
    }

    /** Stroke width in grid units for a given weight. */
    private static float strokeUnits(float weight) {
        return weight * GLYPH_HEIGHT / (1f - weight);
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static Glyph glyph(char c) {
        Glyph g = GLYPHS.get(c);
        return g != null ? g : GLYPHS.get('-');
    }

    /** Width of the box a character occupies, in grid units. The text box is 6 + stroke units tall. */
    private static float boxUnits(char c, float stroke) {
        if (isDigit(c)) return DIGIT_CELL * (GLYPH_HEIGHT + stroke);
        return glyph(c).width + stroke;
    }

    /** Space between a character and the next one, in grid units. */
    private static float gapUnits(char c, char next, float stroke) {
        if (isDigit(c) && isDigit(next)) return DIGIT_GAP * (GLYPH_HEIGHT + stroke);
        return GAP;
    }

    private static float widthUnits(String s, float stroke) {
        float units = 0f;
        for (int i = 0; i < s.length(); i++) {
            units += boxUnits(s.charAt(i), stroke);
            if (i + 1 < s.length()) units += gapUnits(s.charAt(i), s.charAt(i + 1), stroke);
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

    /** Distance from one digit to the next (all digits have the same cell width). */
    float digitAdvance(float cap) {
        return DigitShapes.PITCH * cap;
    }

    /**
     * Draws the text with its cap line at baseline - cap.
     *
     * @param align -1 = x is the left edge, 0 = x is the centre, 1 = x is the right edge
     */
    void draw(Canvas canvas, String s, float x, float baseline, float cap, int color, int align, boolean isBold) {
        draw(canvas, s, x, baseline, cap, color, align, isBold ? 1 : 0);
    }

    /** Same as draw, in the heavy weight of the big readouts. */
    void drawHeavy(Canvas canvas, String s, float x, float baseline, float cap, int color, int align) {
        draw(canvas, s, x, baseline, cap, color, align, 2);
    }

    private void draw(Canvas canvas, String s, float x, float baseline, float cap, int color, int align, int style) {
        if (s.isEmpty() || cap <= 0f) return;
        Paint paint = paints[style];
        float weight = WEIGHTS[style];
        float stroke = strokeUnits(weight);
        float unit = cap * (1f - weight) / GLYPH_HEIGHT;
        float boxHeight = GLYPH_HEIGHT + stroke;
        float widthUnits = widthUnits(s, stroke);
        float width = widthUnits * unit;
        float left = align < 0 ? x : (align == 0 ? x - width / 2f : x - width);

        paint.setColor(color);
        digitPaint.setColor(color);
        canvas.save();
        canvas.translate(left, baseline - cap);
        canvas.scale(unit, unit);
        // Pointed joins (N, A, V) would poke out of the text box; cut them flat at its edges.
        canvas.clipRect(0f, 0f, widthUnits, boxHeight);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (isDigit(c)) {
                int d = c - '0';
                canvas.save();
                canvas.translate((DIGIT_CELL - DigitShapes.WIDTH[d]) / 2f * boxHeight, 0f);
                canvas.scale(boxHeight, boxHeight);
                canvas.drawPath(DIGITS[d], digitPaint);
                canvas.restore();
            } else {
                canvas.save();
                canvas.translate(stroke / 2f, stroke / 2f);
                canvas.drawPath(glyph(c).path, paint);
                canvas.restore();
            }
            if (i + 1 < s.length()) {
                canvas.translate(boxUnits(c, stroke) + gapUnits(c, s.charAt(i + 1), stroke), 0f);
            }
        }
        canvas.restore();
    }
}
