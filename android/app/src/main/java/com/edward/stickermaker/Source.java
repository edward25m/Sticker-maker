package com.edward.stickermaker;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorSpace;
import android.graphics.ImageDecoder;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.media.MediaMetadataRetriever;

import java.io.File;
import java.io.FileInputStream;
import java.nio.file.Files;
import java.security.MessageDigest;

/** A picture, GIF, animated WebP or short video that a sticker is made from. Gives back frames by time. */
public abstract class Source {
    /** Largest side we work with. Stickers end up 512 px, so bigger only wastes memory. */
    public static final int MAX_STILL = 1024, MAX_ANIM = 640;

    public int width, height;
    public boolean animated;
    public long durationMs;
    public final File file;

    protected Source(File f) { file = f; }

    /** A fresh ARGB bitmap of the frame shown at this time (width x height). */
    public abstract Bitmap frameAt(long ms) throws Exception;

    /** When each frame starts, or null if there's no fixed list (videos). */
    public long[] frameTimes() { return null; }

    /** When the picture next changes after this time (for playing the preview). */
    public long nextTime(long ms) {
        long[] t = frameTimes();
        if (t != null) { for (long x : t) if (x > ms) return x; return durationMs; }
        return ms + 66;
    }

    public void close() {}

    public static Source open(File f) throws Exception {
        byte[] head = new byte[16];
        try (FileInputStream in = new FileInputStream(f)) { in.read(head); }
        String h = new String(head, 0, 6, java.nio.charset.StandardCharsets.ISO_8859_1);
        Exception why = null;
        try {
            if (h.startsWith("GIF8")) {
                GifDecoder g = new GifDecoder(Files.readAllBytes(f.toPath()));
                if (g.frameCount() > 1) return new GifSource(f, g);
            } else if (h.startsWith("RIFF") && new String(head, 8, 4, java.nio.charset.StandardCharsets.ISO_8859_1).equals("WEBP")) {
                WebpContainer.Info info = WebpContainer.read(Files.readAllBytes(f.toPath()));
                if (info != null && info.animated && info.frames.size() > 1) return new WebpSource(f, info);
            } else if (isVideo(head)) {
                return new VideoSource(f);
            }
        } catch (Exception e) { why = e; }
        try { return new StillSource(f); } // also the last resort for a damaged animation: at least its first picture
        catch (Exception e) { throw why != null && why.getMessage() != null ? why : e; }
    }

    private static boolean isVideo(byte[] h) {
        boolean mp4 = h[4] == 'f' && h[5] == 't' && h[6] == 'y' && h[7] == 'p';
        String brand = new String(h, 8, 4, java.nio.charset.StandardCharsets.ISO_8859_1);
        boolean heic = brand.startsWith("hei") || brand.startsWith("mif") || brand.startsWith("avi") || brand.startsWith("msf") || brand.startsWith("hev");
        boolean webm = (h[0] & 0xFF) == 0x1A && (h[1] & 0xFF) == 0x45 && (h[2] & 0xFF) == 0xDF && (h[3] & 0xFF) == 0xA3;
        return (mp4 && !heic) || webm;
    }

    /** Which frame is showing at this time. */
    protected static int indexAt(long[] starts, long duration, long ms) {
        long t = Math.max(0, Math.min(ms, duration - 1));
        int i = 0;
        while (i + 1 < starts.length && starts[i + 1] <= t) i++;
        return i;
    }

    /** Always a fresh, changeable copy, even when the size is already right. */
    protected static Bitmap scaled(Bitmap b, int w, int h) {
        if (b.getWidth() == w && b.getHeight() == h) return b.copy(Bitmap.Config.ARGB_8888, true);
        Bitmap s = Bitmap.createScaledBitmap(b, w, h, true);
        if (s.isMutable() && s.getConfig() == Bitmap.Config.ARGB_8888) return s;
        Bitmap c = s.copy(Bitmap.Config.ARGB_8888, true);
        s.recycle();
        return c;
    }

    protected static float fitScale(int w, int h, int max) {
        return Math.min(1f, max / (float) Math.max(w, h));
    }

    // ---------- still pictures (JPEG, PNG, still WebP, HEIC…) ----------

    static final class StillSource extends Source {
        private final Bitmap bmp;

        StillSource(File f) throws Exception {
            super(f);
            Bitmap b;
            try {
                b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(f), (dec, info, src) -> {
                    dec.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                    dec.setMutableRequired(true);
                    dec.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB));
                    dec.setOnPartialImageListener(x -> true); // cut-off download: use what's there
                    float s = fitScale(info.getSize().getWidth(), info.getSize().getHeight(), MAX_STILL);
                    if (s < 1f) dec.setTargetSize(Math.max(1, Math.round(info.getSize().getWidth() * s)),
                            Math.max(1, Math.round(info.getSize().getHeight() * s)));
                });
            } catch (Exception e) {
                b = BitmapFactory.decodeFile(f.getAbsolutePath());
                if (b == null) throw new Exception("This file isn't a picture, GIF or video the app can open.");
                float s = fitScale(b.getWidth(), b.getHeight(), MAX_STILL);
                if (s < 1f) b = Bitmap.createScaledBitmap(b, Math.round(b.getWidth() * s), Math.round(b.getHeight() * s), true);
            }
            bmp = b.getConfig() == Bitmap.Config.ARGB_8888 ? b : b.copy(Bitmap.Config.ARGB_8888, true);
            width = bmp.getWidth();
            height = bmp.getHeight();
        }

        @Override public Bitmap frameAt(long ms) { return bmp.copy(Bitmap.Config.ARGB_8888, true); }
    }

    // ---------- GIF ----------

    static final class GifSource extends Source {
        private final GifDecoder gif;
        private final Bitmap full;
        private int shownFrame = -1;

        GifSource(File f, GifDecoder g) {
            super(f);
            gif = g;
            full = Bitmap.createBitmap(g.width, g.height, Bitmap.Config.ARGB_8888);
            float scale = fitScale(g.width, g.height, MAX_ANIM);
            width = Math.max(1, Math.round(g.width * scale));
            height = Math.max(1, Math.round(g.height * scale));
            durationMs = g.durationMs;
            animated = true;
        }

        @Override public long[] frameTimes() { return gif.starts; }

        @Override public synchronized Bitmap frameAt(long ms) {
            int k = indexAt(gif.starts, durationMs, ms);
            if (k != shownFrame) {
                full.setPixels(gif.frame(k), 0, gif.width, 0, 0, gif.width, gif.height);
                shownFrame = k;
            }
            return scaled(full, width, height);
        }
    }

    // ---------- animated WebP (what TikTok comment stickers usually are) ----------

    static final class WebpSource extends Source {
        private final WebpContainer.Info info;
        private final long[] starts;
        private final Bitmap canvasBmp;
        private final Canvas canvas;
        private int cur = -1;
        private Rect disposeRect;
        private final Paint copy = new Paint(), clear = new Paint();

        WebpSource(File f, WebpContainer.Info info) throws Exception {
            super(f);
            if (info.width > 4096 || info.height > 4096) throw new Exception("This animation is too big to open.");
            this.info = info;
            starts = new long[info.frames.size()];
            long t = 0;
            for (int i = 0; i < starts.length; i++) {
                starts[i] = t;
                int d = info.frames.get(i).durationMs;
                t += d <= 10 ? 100 : d; // like browsers: tiny durations play at 100 ms
            }
            durationMs = t;
            animated = true;
            canvasBmp = Bitmap.createBitmap(info.width, info.height, Bitmap.Config.ARGB_8888);
            canvas = new Canvas(canvasBmp);
            float scale = fitScale(info.width, info.height, MAX_ANIM);
            width = Math.max(1, Math.round(info.width * scale));
            height = Math.max(1, Math.round(info.height * scale));
            copy.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC));
            clear.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
        }

        @Override public long[] frameTimes() { return starts; }

        @Override public synchronized Bitmap frameAt(long ms) {
            int k = indexAt(starts, durationMs, ms);
            if (k < cur) { canvasBmp.eraseColor(0); cur = -1; disposeRect = null; }
            while (cur < k) {
                cur++;
                if (disposeRect != null) { canvas.drawRect(disposeRect, clear); disposeRect = null; }
                WebpContainer.Frame fr = info.frames.get(cur);
                byte[] still = WebpContainer.frameAsStill(fr);
                Bitmap b = BitmapFactory.decodeByteArray(still, 0, still.length);
                Rect r = new Rect(fr.x, fr.y, fr.x + fr.w, fr.y + fr.h);
                if (b != null) {
                    if (fr.noBlend) canvas.drawRect(r, clear);
                    canvas.drawBitmap(b, null, r, null);
                    b.recycle();
                }
                if (fr.dispose) disposeRect = r;
            }
            return scaled(canvasBmp, width, height);
        }
    }

    // ---------- short videos (MP4 / WebM) ----------

    static final class VideoSource extends Source {
        private final MediaMetadataRetriever r = new MediaMetadataRetriever();
        private VideoDecoder fast; // null = this phone or video needs the slow way

        VideoSource(File f) throws Exception {
            super(f);
            try {
                r.setDataSource(f.getAbsolutePath());
                String d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                durationMs = d == null ? 0 : Long.parseLong(d);
                Bitmap slow = slowFrame(0), quick = null;
                try {
                    fast = new VideoDecoder(f, MAX_ANIM);
                    quick = fast.frameAt(0);
                    if (slow != null && !alike(slow, quick) && green(slow) < green(quick) + 25) throw new Exception("decoders disagree");
                } catch (Exception e) { dropFast(); quick = null; }
                Bitmap first = quick != null ? quick : slow;
                if (first == null) throw new Exception("This video couldn't be opened.");
                width = first.getWidth();
                height = first.getHeight();
                animated = durationMs > 0;
            } catch (Exception e) {
                close();
                throw e.getMessage() != null && e.getMessage().startsWith("This video") ? e : new Exception("This video couldn't be opened.");
            }
        }

        boolean usesFastWay() { return fast != null; }

        private void dropFast() { if (fast != null) fast.close(); fast = null; }

        /** Same shape and roughly the same colours: guards against a phone whose decoder gives odd colours. */
        private static boolean alike(Bitmap a, Bitmap b) {
            if ((a.getWidth() > a.getHeight()) != (b.getWidth() > b.getHeight())) return false;
            Bitmap x = Bitmap.createScaledBitmap(a, 8, 8, true), y = Bitmap.createScaledBitmap(b, 8, 8, true);
            int diff = 0;
            for (int i = 0; i < 64; i++) {
                int p = x.getPixel(i % 8, i / 8), q = y.getPixel(i % 8, i / 8);
                for (int s = 0; s <= 16; s += 8) diff += Math.abs((p >> s & 0xFF) - (q >> s & 0xFF));
            }
            return diff / 192 < 30;
        }

        /** How green the picture is overall: broken decoders give a green cast. */
        private static int green(Bitmap a) {
            Bitmap x = Bitmap.createScaledBitmap(a, 8, 8, true);
            int g = 0;
            for (int i = 0; i < 64; i++) { int p = x.getPixel(i % 8, i / 8); g += (p >> 8 & 0xFF) - Math.max(p >> 16 & 0xFF, p & 0xFF); }
            return g / 64;
        }

        private Bitmap slowFrame(long t) {
            Bitmap b = null;
            try { b = r.getScaledFrameAtTime(t * 1000, MediaMetadataRetriever.OPTION_CLOSEST, MAX_ANIM, MAX_ANIM); } catch (Exception ignored) {}
            if (b == null) b = r.getFrameAtTime(t * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            return b;
        }

        @Override public synchronized Bitmap frameAt(long ms) {
            long t = Math.max(0, Math.min(ms, Math.max(0, durationMs - 1)));
            if (fast != null) {
                try { return scaled(fast.frameAt(t * 1000), width, height); }
                catch (Exception e) { dropFast(); }
            }
            Bitmap b = slowFrame(t);
            if (b == null) return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            return scaled(b, width, height);
        }

        @Override public synchronized void close() {
            dropFast();
            try { r.release(); } catch (Exception ignored) {}
        }
    }

    // ---------- fingerprints for duplicate checks ----------

    public static String sha256(File f) {
        try (FileInputStream in = new FileInputStream(f)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest()) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) { return ""; }
    }

    /** A 64-bit "looks like" fingerprint: nearly identical pictures give nearly identical numbers. */
    public static long pictureHash(Bitmap b) {
        Bitmap flat = Bitmap.createBitmap(b.getWidth(), b.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(flat);
        c.drawColor(0xFFFFFFFF);
        c.drawBitmap(b, 0, 0, null);
        Bitmap s = Bitmap.createScaledBitmap(flat, 9, 8, true);
        long h = 0;
        for (int y = 0; y < 8; y++) for (int x = 0; x < 8; x++) {
            h <<= 1;
            if (luma(s.getPixel(x, y)) > luma(s.getPixel(x + 1, y))) h |= 1;
        }
        flat.recycle();
        s.recycle();
        return h == 0 ? 1 : h;
    }

    /** Plain pictures (mostly one colour) all get nearly the same fingerprint, so it can't be used to compare them. */
    public static boolean usefulHash(long h) {
        int n = Long.bitCount(h);
        return n >= 10 && n <= 54;
    }

    private static int luma(int c) { return ((c >> 16 & 0xFF) * 3 + (c >> 8 & 0xFF) * 6 + (c & 0xFF)) / 10; }
}
