package com.edward.stickermaker;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Build;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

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
        return src.animated && s.end - s.start >= 20 ? animated(src, s, p) : still(src, s, brush, auto, p);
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
        for (int side = 320; best.length > STILL_LIMIT && side >= 160; side -= 80) { // extremely detailed: soften it a little
            Bitmap soft = soften(b, side);
            best = encode(soft, 30, false);
            soft.recycle();
        }
        if (best.length > STILL_LIMIT) throw new Exception("This picture is too detailed to fit WhatsApp's 100 KB limit, even at low quality.");
        r.webp = best;
        return r;
    }

    /** Same size, less fine detail, so the file gets smaller. */
    private static Bitmap soften(Bitmap b, int side) {
        Bitmap small = Bitmap.createScaledBitmap(b, side, side, true);
        Bitmap out = Bitmap.createScaledBitmap(small, b.getWidth(), b.getHeight(), true);
        small.recycle();
        return out;
    }

    // ---------- animated ----------

    /** Finished frames waiting to be packed: lightly compressed in a temporary file, so long clips don't fill the memory. */
    private static final class FrameStore implements Closeable {
        private final File file;
        private final RandomAccessFile f;
        private final List<long[]> at = new ArrayList<>();
        private final ByteBuffer raw = ByteBuffer.allocate(Render.SIZE * Render.SIZE * 4);
        private final byte[] buf = new byte[Render.SIZE * Render.SIZE * 4 + 65536];

        FrameStore() throws Exception {
            file = File.createTempFile("frames", ".tmp");
            f = new RandomAccessFile(file, "rw");
        }

        int size() { return at.size(); }

        void add(Bitmap b) throws Exception {
            raw.rewind();
            b.copyPixelsToBuffer(raw);
            Deflater z = new Deflater(Deflater.BEST_SPEED);
            z.setInput(raw.array());
            z.finish();
            long start = f.length();
            f.seek(start);
            while (!z.finished()) { int n = z.deflate(buf); f.write(buf, 0, n); }
            z.end();
            at.add(new long[]{start, f.length() - start});
        }

        Bitmap get(int i) throws Exception {
            byte[] in = new byte[(int) at.get(i)[1]];
            f.seek(at.get(i)[0]);
            f.readFully(in);
            Inflater z = new Inflater();
            z.setInput(in);
            int p = 0;
            while (p < raw.capacity()) { int n = z.inflate(raw.array(), p, raw.capacity() - p); if (n <= 0) break; p += n; }
            z.end();
            raw.rewind();
            Bitmap b = Bitmap.createBitmap(Render.SIZE, Render.SIZE, Bitmap.Config.ARGB_8888);
            b.copyPixelsFromBuffer(raw);
            return b;
        }

        @Override public void close() {
            try { f.close(); } catch (Exception ignored) {}
            file.delete();
        }
    }

    private static final int MAX_FRAMES = 200;

    /** When each sticker frame starts, plus the end time. GIFs and animated stickers keep their own timing. */
    static long[] plan(Source src, long start, long end) {
        List<Long> out = new ArrayList<>();
        long[] own = src.frameTimes();
        if (own != null) {
            for (int gap = 30; ; gap += 10) {
                out.clear();
                out.add(start);
                for (long t : own) if (t > start && t < end - 10 && t - out.get(out.size() - 1) >= gap) out.add(t);
                if (out.size() <= MAX_FRAMES) break;
            }
        } else {
            long dur = end - start;
            int n = (int) Math.max(2, Math.min(MAX_FRAMES, dur * (dur <= 5000 ? 20 : 15) / 1000));
            for (int i = 0; i < n; i++) out.add(start + dur * i / n);
        }
        out.add(end);
        long[] a = new long[out.size()];
        for (int i = 0; i < a.length; i++) a[i] = out.get(i);
        return a;
    }

    /** {quality, use every n-th frame, soften to this size (0 = no)}, from best to smallest. */
    private static final int[][] TRIES = {{82, 1, 0}, {70, 1, 0}, {58, 1, 0}, {45, 1, 0}, {55, 2, 0}, {42, 2, 0}, {30, 2, 0},
            {40, 2, 320}, {40, 3, 320}, {30, 4, 320}, {20, 5, 256}, {10, 8, 200}};

    static Result animated(Source src, EditSpec s, Progress p) throws Exception {
        long start = Math.max(0, s.start), end = Math.min(src.durationMs, Math.min(s.end, start + EditSpec.MAX_ANIM_MS));
        long[] times = plan(src, start, Math.max(end, start + 20));
        int count = times.length - 1;
        Bitmap first = null, best = null;
        try (FrameStore frames = new FrameStore()) {
            for (int i = 0; i < count; i++) {
                Bitmap b = renderFrame(src, s, null, null, times[i]);
                if (first == null) first = b.copy(Bitmap.Config.ARGB_8888, false);
                if (best == null && !nearlyEmpty(b)) best = b.copy(Bitmap.Config.ARGB_8888, false); // for the small picture in lists
                frames.add(b);
                b.recycle();
                p.update("Reading frames… " + (i + 1) + "/" + count, 5 + 45 * (i + 1) / count);
            }
            byte[] out = null;
            int from = -1;
            for (int a = 0; a < TRIES.length; ) {
                p.update("Making it small enough for WhatsApp…", 50 + 45 * a / TRIES.length);
                double[] over = new double[1];
                byte[] got = pack(frames, times, TRIES[a], over);
                if (got != null) {
                    out = got;
                    // jumped several steps and landed far below the limit: the step before looks better, see if it fits too
                    if (a - from > 1 && got.length < ANIM_LIMIT * 7 / 10) {
                        byte[] nicer = pack(frames, times, TRIES[a - 1], over);
                        if (nicer != null) out = nicer;
                    }
                    break;
                }
                from = a;
                int jump = over[0] > 5 ? 5 : over[0] > 3 ? 4 : over[0] > 2 ? 3 : over[0] > 1.5 ? 2 : 1;
                a = a == TRIES.length - 1 ? TRIES.length : Math.min(TRIES.length - 1, a + jump);
            }
            if (out == null)
                throw new Exception("Even squeezed, this animation is over WhatsApp's 500 KB limit. Trim it shorter or crop tighter and try again.");
            Result r = new Result();
            r.webp = out;
            r.firstFrame = best != null ? best : first;
            r.animated = true;
            return r;
        }
    }

    /** True if almost everything is see-through (some stickers start on a blank frame). */
    private static boolean nearlyEmpty(Bitmap b) {
        int seen = 0;
        for (int y = 4; y < b.getHeight(); y += 8) for (int x = 4; x < b.getWidth(); x += 8) if ((b.getPixel(x, y) >>> 24) > 40) seen++;
        return seen < 40; // of 4096 spots
    }

    /**
     * Packs the frames; each one only stores the part that changed since the last. Returns null if it goes over
     * WhatsApp's limit, with over[0] = roughly how many times too big it would be.
     */
    static byte[] pack(FrameStore frames, long[] times, int[] how, double[] over) throws Exception {
        final int S = Render.SIZE, quality = how[0], step = how[1], soft = how[2], count = frames.size();
        WebpContainer.Writer w = new WebpContainer.Writer(S, S);
        int[] prev = null, cur = new int[S * S];
        byte[] pend = null;
        int px = 0, py = 0, pw = 0, ph = 0, pendDur = 0;
        for (int i = 0; i < count; i += step) {
            Bitmap b = frames.get(i);
            if (soft > 0) { Bitmap x = soften(b, soft); b.recycle(); b = x; }
            b.getPixels(cur, 0, S, 0, 0, S, S);
            int d = (int) (times[Math.min(count, i + step)] - times[i]);
            int[] r = prev == null ? new int[]{0, 0, S, S} : changed(prev, cur);
            if (r == null) { pendDur += d; b.recycle(); continue; } // nothing moved: show the last frame longer
            if (pend != null) w.add(pend, px, py, pw, ph, pendDur, true, false);
            px = r[0] & ~1; py = r[1] & ~1;
            pw = r[2] - px; ph = r[3] - py;
            Bitmap part = pw == S && ph == S ? b : Bitmap.createBitmap(b, px, py, pw, ph);
            pend = encode(part, quality, false);
            pendDur = d;
            if (part != b) part.recycle();
            b.recycle();
            if (w.size() + pend.length > ANIM_LIMIT) {
                over[0] = (w.size() + pend.length) / (double) ANIM_LIMIT * count / Math.min(count, i + step);
                return null;
            }
            if (prev == null) prev = new int[S * S];
            System.arraycopy(cur, 0, prev, 0, prev.length);
        }
        if (w.frameCount() == 0) { // nothing moves at all, but WhatsApp wants at least two frames: show the same one twice
            int half = Math.max(10, pendDur / 2);
            w.add(pend, px, py, pw, ph, half, true, false);
            pendDur = Math.max(10, pendDur - half);
        }
        w.add(pend, px, py, pw, ph, pendDur, true, false);
        byte[] out = w.finish();
        if (out.length > ANIM_LIMIT) { over[0] = out.length / (double) ANIM_LIMIT; return null; }
        return out;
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
