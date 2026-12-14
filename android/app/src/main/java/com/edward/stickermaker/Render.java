package com.edward.stickermaker;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;

/** Turns a source frame plus the user's edits into a finished 512 x 512 sticker frame. */
public final class Render {
    public static final int SIZE = 512;
    public static final byte BRUSH_NEUTRAL = (byte) 128, BRUSH_ERASE = 0, BRUSH_KEEP = (byte) 255;

    private Render() {}

    /** Removes background in place: colour picks, the automatic cut-out and the eraser/restore brush. */
    public static void applyAlpha(Bitmap frame, EditSpec s, byte[] brush, byte[] auto) {
        if (s.keys.isEmpty() && brush == null && !(s.auto && auto != null)) return;
        int w = frame.getWidth(), h = frame.getHeight();
        int[] px = new int[w * h];
        frame.getPixels(px, 0, w, 0, 0, w, h);
        int[] orig = px.clone();
        for (EditSpec.Key k : s.keys) {
            if (k.connected) floodClear(px, w, h, Math.round(k.x * (w - 1)), Math.round(k.y * (h - 1)), k.color, k.tolerance);
            else globalClear(px, k.color, k.tolerance);
        }
        if (s.auto && auto != null && auto.length == px.length) {
            for (int i = 0; i < px.length; i++) {
                int a = px[i] >>> 24;
                int m = auto[i] & 0xFF;
                if (m < 255) px[i] = ((a * m / 255) << 24) | (px[i] & 0xFFFFFF);
            }
        }
        if (brush != null && brush.length == px.length) {
            for (int i = 0; i < px.length; i++) {
                byte b = brush[i];
                if (b == BRUSH_ERASE) px[i] = 0;
                else if (b == BRUSH_KEEP) px[i] = orig[i];
            }
        }
        frame.setPixels(px, 0, w, 0, 0, w, h);
    }

    static boolean near(int c, int key, int tol) {
        int lim = Math.round(tol * 2.55f);
        return Math.abs((c >> 16 & 0xFF) - (key >> 16 & 0xFF)) <= lim
                && Math.abs((c >> 8 & 0xFF) - (key >> 8 & 0xFF)) <= lim
                && Math.abs((c & 0xFF) - (key & 0xFF)) <= lim;
    }

    static void globalClear(int[] px, int key, int tol) {
        for (int i = 0; i < px.length; i++) if ((px[i] >>> 24) != 0 && near(px[i], key, tol)) px[i] = 0;
    }

    /** Clears the area of similar colour that touches (sx, sy), like a paint-bucket eraser. */
    static void floodClear(int[] px, int w, int h, int sx, int sy, int key, int tol) {
        if (sx < 0 || sy < 0 || sx >= w || sy >= h) return;
        boolean[] seen = new boolean[w * h];
        int[] stack = new int[w * h];
        int sp = 0;
        stack[sp++] = sy * w + sx;
        seen[sy * w + sx] = true;
        while (sp > 0) {
            int i = stack[--sp];
            int c = px[i];
            if ((c >>> 24) != 0 && !near(c, key, tol)) continue;
            px[i] = 0;
            int x = i % w, y = i / w;
            if (x > 0 && !seen[i - 1]) { seen[i - 1] = true; stack[sp++] = i - 1; }
            if (x < w - 1 && !seen[i + 1]) { seen[i + 1] = true; stack[sp++] = i + 1; }
            if (y > 0 && !seen[i - w]) { seen[i - w] = true; stack[sp++] = i - w; }
            if (y < h - 1 && !seen[i + w]) { seen[i + w] = true; stack[sp++] = i + w; }
        }
    }

    /** Where the cropped picture lands inside the 512 square (kept in proportion, centred). */
    public static RectF placement(int srcW, int srcH, EditSpec s) {
        float cw = Math.max(1, (s.right - s.left) * srcW), ch = Math.max(1, (s.bottom - s.top) * srcH);
        float sc = Math.min(SIZE / cw, SIZE / ch);
        float w = cw * sc, h = ch * sc;
        return new RectF((SIZE - w) / 2f, (SIZE - h) / 2f, (SIZE + w) / 2f, (SIZE + h) / 2f);
    }

    /** Crop + fit into 512 x 512 + caption. The frame should already have had applyAlpha. */
    public static Bitmap toSticker(Bitmap frame, EditSpec s) {
        Bitmap out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        int w = frame.getWidth(), h = frame.getHeight();
        Rect src = new Rect(Math.round(s.left * w), Math.round(s.top * h), Math.round(s.right * w), Math.round(s.bottom * h));
        if (src.width() < 1) src.right = src.left + 1;
        if (src.height() < 1) src.bottom = src.top + 1;
        Paint p = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        c.drawBitmap(frame, src, placement(w, h, s), p);
        drawCaption(c, s, 1f);
        return out;
    }

    /** Draws the caption; scale converts sticker pixels (512) to the canvas being drawn on. */
    public static void drawCaption(Canvas c, EditSpec s, float scale) {
        if (s.text == null || s.text.trim().isEmpty()) return;
        TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        tp.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        tp.setTextSize(s.textSize * scale);
        int width = Math.round((SIZE - 24) * scale);
        StaticLayout fill = StaticLayout.Builder.obtain(s.text, 0, s.text.length(), tp, width).setAlignment(Layout.Alignment.ALIGN_CENTER).build();
        float x = s.textX * SIZE * scale - width / 2f, y = s.textY * SIZE * scale - fill.getHeight() / 2f;
        c.save();
        c.translate(x, y);
        if (s.outline) {
            TextPaint sp = new TextPaint(tp);
            sp.setStyle(Paint.Style.STROKE);
            sp.setStrokeJoin(Paint.Join.ROUND);
            sp.setStrokeWidth(Math.max(2f, s.textSize * scale / 7f));
            sp.setColor(luma(s.textColor) > 110 ? 0xFF000000 : 0xFFFFFFFF);
            StaticLayout.Builder.obtain(s.text, 0, s.text.length(), sp, width).setAlignment(Layout.Alignment.ALIGN_CENTER).build().draw(c);
        }
        tp.setColor(s.textColor);
        fill.draw(c);
        c.restore();
    }

    private static int luma(int c) { return ((c >> 16 & 0xFF) * 3 + (c >> 8 & 0xFF) * 6 + (c & 0xFF)) / 10; }
}
