package com.edward.stickermaker;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ImageDecoder;
import android.graphics.Movie;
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

    public void close() {}

    public static Source open(File f) throws Exception {
        byte[] head = new byte[16];
        try (FileInputStream in = new FileInputStream(f)) { in.read(head); }
        String h = new String(head, 0, 6, java.nio.charset.StandardCharsets.ISO_8859_1);
        if (h.startsWith("GIF8")) {
            GifSource g = new GifSource(f);
            if (g.animated) return g;
        } else if (h.startsWith("RIFF") && new String(head, 8, 4, java.nio.charset.StandardCharsets.ISO_8859_1).equals("WEBP")) {
            WebpContainer.Info info = WebpContainer.read(Files.readAllBytes(f.toPath()));
            if (info != null && info.animated && info.frames.size() > 1) return new WebpSource(f, info);
        } else if (isVideo(head)) {
            return new VideoSource(f);
        }
        return new StillSource(f);
    }

    private static boolean isVideo(byte[] h) {
        boolean mp4 = h[4] == 'f' && h[5] == 't' && h[6] == 'y' && h[7] == 'p';
        String brand = new String(h, 8, 4, java.nio.charset.StandardCharsets.ISO_8859_1);
        boolean heic = brand.startsWith("hei") || brand.startsWith("mif") || brand.startsWith("avif") || brand.startsWith("hev");
        boolean webm = (h[0] & 0xFF) == 0x1A && (h[1] & 0xFF) == 0x45 && (h[2] & 0xFF) == 0xDF && (h[3] & 0xFF) == 0xA3;
        return (mp4 && !heic) || webm;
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

    @SuppressWarnings("deprecation")
    static final class GifSource extends Source {
        private final Movie movie;
        private final float scale;

        GifSource(File f) throws Exception {
            super(f);
            byte[] d = Files.readAllBytes(f.toPath());
            movie = Movie.decodeByteArray(d, 0, d.length);
            if (movie == null) throw new Exception("This GIF couldn't be opened.");
            scale = fitScale(movie.width(), movie.height(), MAX_ANIM);
            width = Math.max(1, Math.round(movie.width() * scale));
            height = Math.max(1, Math.round(movie.height() * scale));
            durationMs = movie.duration();
            animated = durationMs > 0;
        }

        @Override public Bitmap frameAt(long ms) {
            Bitmap out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(out);
            c.scale(scale, scale);
            movie.setTime(durationMs > 0 ? (int) (ms % durationMs) : 0);
            movie.draw(c, 0, 0);
            return out;
        }
    }

    // ---------- animated WebP (what TikTok comment stickers usually are) ----------

    static final class WebpSource extends Source {
        private final WebpContainer.Info info;
        private final long[] starts;
        private final Bitmap canvasBmp;
        private final Canvas canvas;
        private final float scale;
        private int cur = -1;
        private Rect disposeRect;
        private final Paint copy = new Paint(), clear = new Paint();

        WebpSource(File f, WebpContainer.Info info) {
            super(f);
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
            scale = fitScale(info.width, info.height, MAX_ANIM);
            width = Math.max(1, Math.round(info.width * scale));
            height = Math.max(1, Math.round(info.height * scale));
            copy.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC));
            clear.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
        }

        private int indexAt(long ms) {
            long t = durationMs > 0 ? ms % durationMs : 0;
            int i = 0;
            while (i + 1 < starts.length && starts[i + 1] <= t) i++;
            return i;
        }

        @Override public synchronized Bitmap frameAt(long ms) {
            int k = indexAt(ms);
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
            if (scale >= 1f) return canvasBmp.copy(Bitmap.Config.ARGB_8888, true);
            return Bitmap.createScaledBitmap(canvasBmp, width, height, true);
        }
    }

    // ---------- short videos (MP4 / WebM) ----------

    static final class VideoSource extends Source {
        private final MediaMetadataRetriever r = new MediaMetadataRetriever();

        VideoSource(File f) throws Exception {
            super(f);
            r.setDataSource(f.getAbsolutePath());
            String d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            durationMs = d == null ? 0 : Long.parseLong(d);
            Bitmap first = frameAt(0);
            if (first == null) throw new Exception("This video couldn't be opened.");
            width = first.getWidth();
            height = first.getHeight();
            first.recycle();
            animated = durationMs > 0;
        }

        @Override public synchronized Bitmap frameAt(long ms) {
            long t = Math.max(0, Math.min(ms, Math.max(0, durationMs - 1)));
            Bitmap b = r.getScaledFrameAtTime(t * 1000, MediaMetadataRetriever.OPTION_CLOSEST, MAX_ANIM, MAX_ANIM);
            if (b == null) b = r.getFrameAtTime(t * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            if (b == null) return width > 0 ? Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888) : null;
            if (width > 0 && (b.getWidth() != width || b.getHeight() != height)) b = Bitmap.createScaledBitmap(b, width, height, true);
            return b.getConfig() == Bitmap.Config.ARGB_8888 && b.isMutable() ? b : b.copy(Bitmap.Config.ARGB_8888, true);
        }

        @Override public void close() { try { r.release(); } catch (Exception ignored) {} }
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

    private static int luma(int c) { return ((c >> 16 & 0xFF) * 3 + (c >> 8 & 0xFF) * 6 + (c & 0xFF)) / 10; }
}
