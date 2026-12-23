package com.edward.stickermaker;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads and writes the WebP file layout (no pixel work here, only the boxes the pixels live in).
 * Android can save a single WebP picture but not an animated one, so animated stickers are made by
 * saving each frame as a normal WebP and packing those frames into one animated file here.
 */
public final class WebpContainer {

    /** One frame of an animated WebP, still in compressed form. */
    public static final class Frame {
        public int x, y, w, h, durationMs;
        public boolean noBlend, dispose;
        public byte[] chunks; // ALPH + VP8, or VP8L, ready to put inside a frame box or a still file
        public boolean hasAlpha;
    }

    public static final class Info {
        public boolean animated;
        public int width, height, loops;
        public final List<Frame> frames = new ArrayList<>();
    }

    private WebpContainer() {}

    // ---------- writing ----------

    public static final class Writer {
        private final int width, height;
        private final ByteArrayOutputStream body = new ByteArrayOutputStream();
        private boolean alpha;
        private int count;

        public Writer(int width, int height) { this.width = width; this.height = height; }

        public int frameCount() { return count; }

        /** Bytes used so far. */
        public int size() { return body.size(); }

        /**
         * Adds a frame that was saved as a normal (still) WebP file. x and y are where the frame goes on the
         * canvas and must be even numbers.
         */
        public void add(byte[] stillWebp, int x, int y, int w, int h, int durationMs, boolean noBlend, boolean dispose) {
            ByteArrayOutputStream inner = new ByteArrayOutputStream();
            boolean[] a = new boolean[1];
            extractImageChunks(stillWebp, inner, a);
            if (a[0]) alpha = true;
            ByteArrayOutputStream f = new ByteArrayOutputStream();
            u24(f, x / 2);
            u24(f, y / 2);
            u24(f, w - 1);
            u24(f, h - 1);
            u24(f, Math.max(1, Math.min(0xFFFFFF, durationMs)));
            f.write((noBlend ? 0x02 : 0) | (dispose ? 0x01 : 0));
            byte[] in = inner.toByteArray();
            f.write(in, 0, in.length);
            chunk(body, "ANMF", f.toByteArray());
            count++;
        }

        public byte[] finish() {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ByteArrayOutputStream vp8x = new ByteArrayOutputStream();
            vp8x.write((alpha ? 0x10 : 0) | 0x02);
            vp8x.write(0); vp8x.write(0); vp8x.write(0);
            u24(vp8x, width - 1);
            u24(vp8x, height - 1);
            ByteArrayOutputStream anim = new ByteArrayOutputStream();
            anim.write(0); anim.write(0); anim.write(0); anim.write(0); // transparent background
            anim.write(0); anim.write(0); // loop forever
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            chunk(all, "VP8X", vp8x.toByteArray());
            chunk(all, "ANIM", anim.toByteArray());
            byte[] b = body.toByteArray();
            all.write(b, 0, b.length);
            byte[] payload = all.toByteArray();
            out.write('R'); out.write('I'); out.write('F'); out.write('F');
            u32(out, payload.length + 4);
            out.write('W'); out.write('E'); out.write('B'); out.write('P');
            out.write(payload, 0, payload.length);
            return out.toByteArray();
        }
    }

    /** Copies the picture boxes (ALPH, VP8, VP8L) out of a still WebP file. */
    static void extractImageChunks(byte[] webp, ByteArrayOutputStream out, boolean[] hasAlpha) {
        if (webp.length < 20 || !tag(webp, 0, "RIFF") || !tag(webp, 8, "WEBP")) throw new IllegalArgumentException("not a WebP file");
        int p = 12;
        while (p + 8 <= webp.length) {
            String t = new String(webp, p, 4, java.nio.charset.StandardCharsets.US_ASCII);
            int size = u32(webp, p + 4);
            int total = 8 + size + (size & 1);
            if (size < 0 || p + 8 + size > webp.length) break;
            if (t.equals("ALPH") || t.equals("VP8 ") || t.equals("VP8L")) {
                out.write(webp, p, Math.min(total, webp.length - p));
                if (total > webp.length - p) out.write(0);
                if (t.equals("ALPH")) hasAlpha[0] = true;
                if (t.equals("VP8L") && (webp[p + 8 + 4] & 0x10) != 0) hasAlpha[0] = true; // VP8L alpha hint bit
            }
            p += total;
        }
    }

    // ---------- reading ----------

    public static Info read(byte[] d) {
        Info info = new Info();
        if (d.length < 20 || !tag(d, 0, "RIFF") || !tag(d, 8, "WEBP")) return null;
        int p = 12;
        while (p + 8 <= d.length) {
            String t = new String(d, p, 4, java.nio.charset.StandardCharsets.US_ASCII);
            int size = u32(d, p + 4);
            int start = p + 8;
            if (size < 0 || start + size > d.length) size = d.length - start;
            if (t.equals("VP8X") && size >= 10) {
                info.animated = (d[start] & 0x02) != 0;
                info.width = u24(d, start + 4) + 1;
                info.height = u24(d, start + 7) + 1;
            } else if (t.equals("ANIM") && size >= 6) {
                info.loops = (d[start + 4] & 0xFF) | ((d[start + 5] & 0xFF) << 8);
            } else if (t.equals("ANMF") && size >= 16) {
                Frame f = new Frame();
                f.x = u24(d, start) * 2;
                f.y = u24(d, start + 3) * 2;
                f.w = u24(d, start + 6) + 1;
                f.h = u24(d, start + 9) + 1;
                f.durationMs = u24(d, start + 12);
                f.noBlend = (d[start + 15] & 0x02) != 0;
                f.dispose = (d[start + 15] & 0x01) != 0;
                ByteArrayOutputStream inner = new ByteArrayOutputStream();
                int q = start + 16, end = start + size;
                while (q + 8 <= end) {
                    String it = new String(d, q, 4, java.nio.charset.StandardCharsets.US_ASCII);
                    int isz = u32(d, q + 4);
                    int itotal = 8 + isz + (isz & 1);
                    if (isz < 0 || q + 8 + isz > end) break;
                    if (it.equals("ALPH") || it.equals("VP8 ") || it.equals("VP8L")) {
                        inner.write(d, q, Math.min(itotal, end - q));
                        if (itotal > end - q) inner.write(0);
                        if (it.equals("ALPH")) f.hasAlpha = true;
                    }
                    q += itotal;
                }
                f.chunks = inner.toByteArray();
                info.frames.add(f);
            }
            p = start + size + (size & 1);
        }
        return info;
    }

    /** Turns one frame back into a normal still WebP file that Android can open. */
    public static byte[] frameAsStill(Frame f) {
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        if (f.hasAlpha) {
            ByteArrayOutputStream vp8x = new ByteArrayOutputStream();
            vp8x.write(0x10);
            vp8x.write(0); vp8x.write(0); vp8x.write(0);
            u24(vp8x, f.w - 1);
            u24(vp8x, f.h - 1);
            chunk(all, "VP8X", vp8x.toByteArray());
        }
        all.write(f.chunks, 0, f.chunks.length);
        byte[] payload = all.toByteArray();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write('R'); out.write('I'); out.write('F'); out.write('F');
        u32(out, payload.length + 4);
        out.write('W'); out.write('E'); out.write('B'); out.write('P');
        out.write(payload, 0, payload.length);
        return out.toByteArray();
    }

    public static boolean isWebp(byte[] d) { return d.length >= 12 && tag(d, 0, "RIFF") && tag(d, 8, "WEBP"); }

    // ---------- bytes ----------

    private static boolean tag(byte[] d, int p, String t) {
        for (int i = 0; i < 4; i++) if (d[p + i] != t.charAt(i)) return false;
        return true;
    }

    private static void chunk(ByteArrayOutputStream out, String tag, byte[] payload) {
        for (int i = 0; i < 4; i++) out.write(tag.charAt(i));
        u32(out, payload.length);
        out.write(payload, 0, payload.length);
        if ((payload.length & 1) == 1) out.write(0);
    }

    private static void u24(ByteArrayOutputStream o, int v) { o.write(v & 0xFF); o.write((v >> 8) & 0xFF); o.write((v >> 16) & 0xFF); }

    private static void u32(ByteArrayOutputStream o, int v) { u24(o, v); o.write((v >> 24) & 0xFF); }

    private static int u24(byte[] d, int p) { return (d[p] & 0xFF) | ((d[p + 1] & 0xFF) << 8) | ((d[p + 2] & 0xFF) << 16); }

    private static int u32(byte[] d, int p) { return u24(d, p) | ((d[p + 3] & 0xFF) << 24); }
}
