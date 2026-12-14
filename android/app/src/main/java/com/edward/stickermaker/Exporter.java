package com.edward.stickermaker;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Build;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

/** Makes the final sticker file: 512 x 512 WebP, small enough for WhatsApp (100 KB still, 500 KB animated). */
public final class Exporter {
    public static final int STILL_LIMIT = 100 * 1024, ANIM_LIMIT = 500 * 1024;

    public interface Progress { void update(String what, int percent); }

    private Exporter() {}

    public static final class Result {
        public byte[] webp;
        public Bitmap firstFrame;
        public boolean animated;
    }

    @SuppressWarnings("deprecation")
    static byte[] encode(Bitmap b, int quality, boolean lossless) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        Bitmap.CompressFormat f = Build.VERSION.SDK_INT >= 30
                ? (lossless ? Bitmap.CompressFormat.WEBP_LOSSLESS : Bitmap.CompressFormat.WEBP_LOSSY)
                : Bitmap.CompressFormat.WEBP;
        b.compress(f, lossless ? 100 : quality, o);
        return o.toByteArray();
    }

    /** One rendered frame: source frame at this time, with all edits, as a 512 sticker frame. */
    public static Bitmap renderFrame(Source src, EditSpec s, byte[] brush, byte[] auto, long ms) throws Exception {
        Bitmap f = src.frameAt(ms);
        Render.applyAlpha(f, s, src.animated ? null : brush, src.animated ? null : auto);
        Bitmap out = Render.toSticker(f, s);
        f.recycle();
        return out;
    }

    public static Result make(Source src, EditSpec s, byte[] brush, byte[] auto, Progress p) throws Exception {
        return src.animated && s.end - s.start > 60 ? animated(src, s, p) : still(src, s, brush, auto, p);
    }

    // ---------- still ----------

    static Result still(Source src, EditSpec s, byte[] brush, byte[] auto, Progress p) throws Exception {
        p.update("Making sticker…", 30);
        Bitmap b = renderFrame(src, s, brush, auto, s.start);
        Result r = new Result();
        r.firstFrame = b;
        byte[] best = encode(b, 100, true);
        if (best.length > STILL_LIMIT) {
            for (int q = 92; q >= 20; q -= 8) {
                best = encode(b, q, false);
                p.update("Shrinking to fit WhatsApp…", 40 + (92 - q) / 2);
                if (best.length <= STILL_LIMIT) break;
            }
        }
        if (best.length > STILL_LIMIT) throw new Exception("This picture is too detailed to fit WhatsApp's 100 KB limit, even at low quality.");
        r.webp = best;
        return r;
    }

    // ---------- animated ----------

    static Result animated(Source src, EditSpec s, Progress p) throws Exception {
        long start = Math.max(0, s.start), end = Math.min(s.end, start + EditSpec.MAX_ANIM_MS);
        long dur = Math.max(100, end - start);
        int fps = 15;
        int count = (int) Math.max(2, Math.min(150, dur * fps / 1000));
        // render every frame once and keep it compressed (lossless) so size retries don't decode again
        List<byte[]> frames = new ArrayList<>();
        Bitmap first = null;
        for (int i = 0; i < count; i++) {
            long t = start + dur * i / count;
            Bitmap b = renderFrame(src, s, null, null, t);
            if (first == null) first = b.copy(Bitmap.Config.ARGB_8888, false);
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            b.compress(Bitmap.CompressFormat.PNG, 100, o);
            frames.add(o.toByteArray());
            b.recycle();
            p.update("Reading frames… " + (i + 1) + "/" + count, 5 + 45 * (i + 1) / count);
        }
        int frameMs = (int) (dur / count);
        int[][] tries = {{80, 1}, {65, 1}, {50, 1}, {50, 2}, {40, 2}, {35, 3}, {30, 4}, {25, 5}, {20, 6}};
        byte[] out = null;
        for (int a = 0; a < tries.length; a++) {
            p.update("Packing animation (try " + (a + 1) + ")…", 50 + 45 * a / tries.length);
            out = pack(frames, tries[a][0], tries[a][1], frameMs);
            if (out.length <= ANIM_LIMIT) break;
        }
        if (out == null || out.length > ANIM_LIMIT)
            throw new Exception("Even squeezed, this animation is over WhatsApp's 500 KB limit. Trim it shorter or crop tighter and try again.");
        Result r = new Result();
        r.webp = out;
        r.firstFrame = first;
        r.animated = true;
        return r;
    }

    /** Packs every step-th frame; frames only store the part that changed since the last one. */
    static byte[] pack(List<byte[]> frames, int quality, int step, int frameMs) {
        WebpContainer.Writer w = new WebpContainer.Writer(Render.SIZE, Render.SIZE);
        int n = Render.SIZE * Render.SIZE;
        int[] prev = null, cur = new int[n];
        byte[] pendBytes = null;
        int px = 0, py = 0, pw = 0, ph = 0, pendDur = 0;
        for (int i = 0; i < frames.size(); i += step) {
            byte[] png = frames.get(i);
            Bitmap b = BitmapFactory.decodeByteArray(png, 0, png.length);
            b.getPixels(cur, 0, Render.SIZE, 0, 0, Render.SIZE, Render.SIZE);
            int d = frameMs * Math.min(step, frames.size() - i);
            int[] r = prev == null ? new int[]{0, 0, Render.SIZE, Render.SIZE} : changed(prev, cur);
            if (r == null) { pendDur += d; b.recycle(); continue; } // nothing moved: show the last frame longer
            if (pendBytes != null) w.add(pendBytes, px, py, pw, ph, pendDur, true, false);
            px = r[0] & ~1; py = r[1] & ~1;
            pw = r[2] - px; ph = r[3] - py;
            Bitmap part = (px == 0 && py == 0 && pw == Render.SIZE && ph == Render.SIZE) ? b : Bitmap.createBitmap(b, px, py, pw, ph);
            pendBytes = encode(part, quality, false);
            pendDur = d;
            if (part != b) part.recycle();
            b.recycle();
            if (prev == null) prev = new int[n];
            System.arraycopy(cur, 0, prev, 0, n);
        }
        if (pendBytes != null) w.add(pendBytes, px, py, pw, ph, pendDur, true, false);
        if (w.frameCount() == 1) { // WhatsApp wants real animations: repeat the single frame
            // (only happens if every frame was identical)
            w.add(pendBytes, px, py, pw, ph, pendDur, true, false);
        }
        return w.finish();
    }

    /** Box around the pixels that changed noticeably, or null if none did: {left, top, right, bottom}. */
    static int[] changed(int[] a, int[] b) {
        int S = Render.SIZE, l = S, t = S, r = -1, btm = -1;
        for (int y = 0; y < S; y++) {
            int row = y * S;
            for (int x = 0; x < S; x++) {
                int p = a[row + x], q = b[row + x];
                if (p == q) continue;
                if (Math.abs((p >>> 24) - (q >>> 24)) > 8 || Math.abs((p >> 16 & 0xFF) - (q >> 16 & 0xFF)) > 6
                        || Math.abs((p >> 8 & 0xFF) - (q >> 8 & 0xFF)) > 6 || Math.abs((p & 0xFF) - (q & 0xFF)) > 6) {
                    if (x < l) l = x;
                    if (x > r) r = x;
                    if (y < t) t = y;
                    if (y > btm) btm = y;
                }
            }
        }
        if (r < 0) return null;
        return new int[]{l, t, r + 1, btm + 1};
    }

    // ---------- saving into the library ----------

    public static void write(File f, byte[] d) throws Exception {
        File tmp = new File(f.getPath() + ".tmp");
        try (FileOutputStream o = new FileOutputStream(tmp)) { o.write(d); }
        if (!tmp.renameTo(f)) { f.delete(); if (!tmp.renameTo(f)) throw new Exception("Couldn't save the sticker file."); }
    }

    public static void savePng(File f, Bitmap b, int size) throws Exception {
        Bitmap s = b.getWidth() == size ? b : Bitmap.createScaledBitmap(b, size, size, true);
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        s.compress(Bitmap.CompressFormat.PNG, 100, o);
        write(f, o.toByteArray());
        if (s != b) s.recycle();
    }

    /** WhatsApp wants a 96 x 96 PNG under 50 KB as the pack's icon. */
    public static void makeTray(Context c, Store.Pack pack) {
        Store st = Store.get(c);
        File thumb = pack.trayId.isEmpty() ? null : st.thumbFile(pack.trayId);
        try {
            Bitmap b = thumb != null && thumb.exists() ? BitmapFactory.decodeFile(thumb.getPath()) : null;
            if (b == null) { st.trayFile(pack.id).delete(); return; }
            Bitmap t = Bitmap.createScaledBitmap(b, 96, 96, true);
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            t.compress(Bitmap.CompressFormat.PNG, 100, o);
            write(st.trayFile(pack.id), o.toByteArray());
        } catch (Exception ignored) {}
    }
}
