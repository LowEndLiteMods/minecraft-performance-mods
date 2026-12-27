package com.eterna.literec.mc2612.gui;

import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Anti-aliased shapes drawn in real screen pixels (not GUI-scale pixels), so they are not blocky.
 * Use between {@link #begin} and {@link #end}, inside drawManaged().
 */
final class SmoothShapes {
    private SmoothShapes() {
    }

    static void begin(GuiGraphicsExtractor g, float guiScale) {
        g.pose().pushMatrix();
        g.pose().scale(1.0f / guiScale, 1.0f / guiScale);
    }

    static void end(GuiGraphicsExtractor g) {
        g.pose().popMatrix();
    }

    static void roundRect(GuiGraphicsExtractor g, int x, int y, int w, int h, float radius, int color) {
        box(g, x, y, w, h, radius, color, color, 0);
    }

    static void circle(GuiGraphicsExtractor g, float cx, float cy, float diameter, int color) {
        int d = Math.max(2, Math.round(diameter));
        roundRect(g, Math.round(cx - d / 2.0f), Math.round(cy - d / 2.0f), d, d, d / 2.0f, color);
    }

    /** Rounded rectangle with an inner border of {@code bw} pixels. */
    static void box(GuiGraphicsExtractor g, int x, int y, int w, int h, float radius, int fill, int border, int bw) {
        float r = Math.max(0.0f, Math.min(radius, Math.min(w, h) / 2.0f));
        int corner = Math.max((int) Math.ceil(r), bw);
        corner = Math.min(corner, h / 2);

        // Straight middle part
        int midBottom = y + h - corner;
        if (midBottom > y + corner) {
            if (bw > 0) {
                g.fill(x, y + corner, x + bw, midBottom, border);
                g.fill(x + w - bw, y + corner, x + w, midBottom, border);
            }
            g.fill(x + bw, y + corner, x + w - bw, midBottom, fill);
        }

        // Curved top and bottom rows (odd heights get their middle row from the part above)
        for (int i = 0; i < corner; i++) {
            boolean borderRow = i < bw;
            int j = 0;
            int half = (w + 1) / 2;
            for (; j < half; j++) {
                float outer = coverage(r, j, i);
                float inner = bw == 0 ? outer : borderRow || j < bw ? 0.0f : coverage(r - bw, j - bw, i - bw);
                if (outer >= 1.0f && (bw == 0 || borderRow || inner >= 1.0f)) {
                    break;
                }
                edgePixel(g, x, y, w, h, j, i, fill, inner);
                if (bw > 0) {
                    edgePixel(g, x, y, w, h, j, i, border, outer - inner);
                }
            }
            if (w - 2 * j > 0) {
                int color = borderRow ? border : fill;
                g.fill(x + j, y + i, x + w - j, y + i + 1, color);
                g.fill(x + j, y + h - 1 - i, x + w - j, y + h - i, color);
            }
        }
    }

    // Glyph runs {x, y, length, coverage 0..255}, rebuilt only when the GUI scale changes
    private static final int[][][] GLYPHS = new int[10][][];
    private static float glyphScale = -1.0f;

    /**
     * Smooth clock text ("00:42") with round strokes. Advances match the Minecraft font
     * (6 GUI units per digit, 2 per colon), so layout code can keep using font.width().
     */
    static void clock(GuiGraphicsExtractor g, String text, float x, float y, float gs, int color) {
        if (gs != glyphScale) {
            glyphScale = gs;
            for (int d = 0; d < 10; d++) {
                GLYPHS[d] = rasterize(strokes(d), 4.6f * gs, 7.2f * gs, Math.max(1.0f, 1.15f * gs));
            }
        }
        int top = Math.round(y);
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            int left = Math.round(x);
            if (ch < '0' || ch > '9') {
                circle(g, left + 0.5f * gs, top + 2.2f * gs, 1.5f * gs, color);
                circle(g, left + 0.5f * gs, top + 5.2f * gs, 1.5f * gs, color);
                x += 2 * gs;
                continue;
            }
            for (int[] run : GLYPHS[ch - '0']) {
                int c = run[3] == 255 ? color : alpha(color, run[3] / 255.0f);
                if (c != 0) {
                    g.fill(left + run[0], top + run[1], left + run[0] + run[2], top + run[1] + 1, c);
                }
            }
            x += 6 * gs;
        }
    }

    /** Centre lines of a digit in a unit box, as polylines {x0, y0, x1, y1, ...}. */
    private static float[][] strokes(int digit) {
        switch (digit) {
            case 0: return new float[][]{arc(.5f, .32f, .5f, .32f, 180, 360), {1, .32f, 1, .68f},
                    arc(.5f, .68f, .5f, .32f, 0, 180), {0, .68f, 0, .32f}};
            case 1: return new float[][]{{.15f, .22f, .62f, 0, .62f, 1}};
            case 2: return new float[][]{arc(.5f, .28f, .5f, .28f, 180, 400), tail(.5f, .28f, .5f, .28f, 40, 0, 1),
                    {0, 1, 1, 1}};
            case 3: return new float[][]{arc(.48f, .25f, .46f, .25f, 205, 450), arc(.48f, .74f, .52f, .26f, 270, 515)};
            case 4: return new float[][]{{.76f, 1, .76f, 0, 0, .7f, 1, .7f}};
            case 5: return new float[][]{{.92f, 0, .12f, 0, .07f, .48f}, arc(.48f, .68f, .52f, .32f, 218, 510)};
            case 6: return new float[][]{arc(.5f, .68f, .5f, .32f, 0, 360), arc(.9f, .68f, .9f, .68f, 180, 268)};
            case 7: return new float[][]{{0, 0, 1, 0, .34f, 1}};
            case 8: return new float[][]{arc(.5f, .24f, .42f, .24f, 0, 360), arc(.5f, .74f, .5f, .26f, 0, 360)};
            default: return new float[][]{arc(.5f, .32f, .5f, .32f, 0, 360), arc(.1f, .32f, .9f, .68f, 0, 88)};
        }
    }

    private static double segmentDistance(double x1, double y1, double x2, double y2, double px, double py) {
        double dx = x2 - x1;
        double dy = y2 - y1;
        double len = dx * dx + dy * dy;
        double t = len == 0 ? 0 : Math.max(0, Math.min(1, ((px - x1) * dx + (py - y1) * dy) / len));
        return Math.hypot(px - x1 - t * dx, py - y1 - t * dy);
    }

    private static float[] arc(float cx, float cy, float rx, float ry, int from, int to) {
        int steps = Math.max(2, (to - from) / 10);
        float[] p = new float[(steps + 1) * 2];
        for (int i = 0; i <= steps; i++) {
            double a = Math.toRadians(from + (to - from) * (double) i / steps);
            p[i * 2] = cx + rx * (float) Math.cos(a);
            p[i * 2 + 1] = cy + ry * (float) Math.sin(a);
        }
        return p;
    }

    /** Straight line from a point on an ellipse to (x, y). */
    private static float[] tail(float cx, float cy, float rx, float ry, int deg, float x, float y) {
        double a = Math.toRadians(deg);
        return new float[]{cx + rx * (float) Math.cos(a), cy + ry * (float) Math.sin(a), x, y};
    }

    private static int[][] rasterize(float[][] lines, float w, float h, float stroke) {
        java.util.List<int[]> runs = new java.util.ArrayList<>();
        float half = stroke / 2.0f;
        for (int py = 0; py < (int) Math.ceil(h); py++) {
            int[] run = null;
            for (int px = 0; px < (int) Math.ceil(w); px++) {
                double best = Double.MAX_VALUE;
                for (float[] l : lines) {
                    for (int i = 0; i + 3 < l.length; i += 2) {
                        best = Math.min(best, segmentDistance(
                                half + l[i] * (w - stroke), half + l[i + 1] * (h - stroke),
                                half + l[i + 2] * (w - stroke), half + l[i + 3] * (h - stroke),
                                px + 0.5, py + 0.5));
                    }
                }
                int cov = (int) Math.round(Math.max(0.0, Math.min(1.0, half - best + 0.5)) * 8) * 255 / 8;
                if (run != null && run[3] == cov) {
                    run[2]++;
                } else {
                    run = new int[]{px, py, 1, cov};
                    if (cov > 0) {
                        runs.add(run);
                    }
                }
            }
        }
        return runs.toArray(new int[0][]);
    }

    /** Right-pointing triangle. */
    static void playTriangle(GuiGraphicsExtractor g, int x, int y, int w, int h, int color) {
        for (int i = 0; i < h; i++) {
            float len = w * (1.0f - Math.abs(2.0f * (i + 0.5f) / h - 1.0f));
            int full = (int) len;
            if (full > 0) {
                g.fill(x, y + i, x + full, y + i + 1, color);
            }
            int edge = alpha(color, len - full);
            if (edge != 0) {
                g.fill(x + full, y + i, x + full + 1, y + i + 1, edge);
            }
        }
    }

    /** Draws one corner pixel mirrored into all four corners. */
    private static void edgePixel(GuiGraphicsExtractor g, int x, int y, int w, int h, int j, int i, int color, float cov) {
        int c = alpha(color, cov);
        if (c == 0) {
            return;
        }
        int right = x + w - 1 - j;
        int bottom = y + h - 1 - i;
        g.fill(x + j, y + i, x + j + 1, y + i + 1, c);
        g.fill(x + j, bottom, x + j + 1, bottom + 1, c);
        if (right != x + j) {
            g.fill(right, y + i, right + 1, y + i + 1, c);
            g.fill(right, bottom, right + 1, bottom + 1, c);
        }
    }

    /** How much of pixel (col,row), counted from the corner, lies inside a corner of radius r. */
    private static float coverage(float r, int col, int row) {
        if (r <= 0.0f) {
            return 1.0f;
        }
        float dx = Math.max(0.0f, r - (col + 0.5f));
        float dy = Math.max(0.0f, r - (row + 0.5f));
        if (dx == 0.0f || dy == 0.0f) {
            return 1.0f;
        }
        return Math.max(0.0f, Math.min(1.0f, r - (float) Math.sqrt(dx * dx + dy * dy) + 0.5f));
    }

    static int alpha(int argb, float factor) {
        int a = Math.round((argb >>> 24) * Math.max(0.0f, Math.min(1.0f, factor)));
        return a <= 0 ? 0 : (a << 24) | (argb & 0xFFFFFF);
    }
}
