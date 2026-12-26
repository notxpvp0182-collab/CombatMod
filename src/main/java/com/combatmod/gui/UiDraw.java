package com.combatmod.gui;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.math.MathHelper;

/** Small 2D drawing toolkit: rounded rectangles, soft shadows, gradients, colour math. */
public final class UiDraw {
    private UiDraw() {
    }

    public static int alpha(int color, float mul) {
        int a = (int) (((color >>> 24) & 0xFF) * MathHelper.clamp(mul, 0.0f, 1.0f));
        return (a << 24) | (color & 0xFFFFFF);
    }

    public static int lerp(int a, int b, float t) {
        t = MathHelper.clamp(t, 0.0f, 1.0f);
        int aa = (a >>> 24) & 0xFF, ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
        int ba = (b >>> 24) & 0xFF, br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
        int ra = (int) (aa + (ba - aa) * t);
        int rr = (int) (ar + (br - ar) * t);
        int rg = (int) (ag + (bg - ag) * t);
        int rb = (int) (ab + (bb - ab) * t);
        return (ra << 24) | (rr << 16) | (rg << 8) | rb;
    }

    /** Filled rounded rectangle (scan-line corners, no overlap so translucent colours stay clean). */
    public static void rr(DrawContext g, int x, int y, int w, int h, int r, int color) {
        if (w <= 0 || h <= 0 || ((color >>> 24) & 0xFF) == 0) {
            return;
        }
        r = Math.max(0, Math.min(r, Math.min(w, h) / 2));
        if (r == 0) {
            g.fill(x, y, x + w, y + h, color);
            return;
        }
        for (int i = 0; i < r; i++) {
            double dy = r - i - 0.5;
            int inset = (int) Math.round(r - Math.sqrt(r * r - dy * dy));
            g.fill(x + inset, y + i, x + w - inset, y + i + 1, color);
            g.fill(x + inset, y + h - 1 - i, x + w - inset, y + h - i, color);
        }
        if (h - 2 * r > 0) {
            g.fill(x, y + r, x + w, y + h - r, color);
        }
    }

    /** Rounded rectangle with a 1px border. */
    public static void rrBorder(DrawContext g, int x, int y, int w, int h, int r, int fill, int border) {
        rr(g, x, y, w, h, r, border);
        rr(g, x + 1, y + 1, w - 2, h - 2, Math.max(0, r - 1), fill);
    }

    /** Soft drop shadow made of a few expanding translucent rounded rects. */
    public static void shadow(DrawContext g, int x, int y, int w, int h, int r, int layers, float strength) {
        for (int i = layers; i >= 1; i--) {
            float a = strength * (1.0f - (i - 1) / (float) layers) / layers;
            int col = ((int) (MathHelper.clamp(a, 0.0f, 1.0f) * 255) << 24);
            rr(g, x - i, y - i + 2, w + i * 2, h + i * 2, r + i, col);
        }
    }

    /** Horizontal gradient strip. */
    public static void gradH(DrawContext g, int x, int y, int w, int h, int c1, int c2) {
        int slice = 2;
        for (int i = 0; i < w; i += slice) {
            int sw = Math.min(slice, w - i);
            g.fill(x + i, y, x + i + sw, y + h, lerp(c1, c2, i / (float) Math.max(1, w - 1)));
        }
    }
}
