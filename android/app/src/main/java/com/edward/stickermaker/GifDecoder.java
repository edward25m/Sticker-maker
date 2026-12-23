package com.edward.stickermaker;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Reads GIFs the way web browsers do. Android's old built-in GIF player (Movie) paints the file's "background colour"
 * wherever a frame is cleared, which shows up as flashes of green (or another colour) on see-through stickers.
 * Here a cleared area always becomes see-through. No Android classes, so it can be tested anywhere.
 */
public final class GifDecoder {
    private static final class Frame {
        int x, y, w, h, disposal, transparent = -1, data, minCode;
        boolean interlaced;
        int[] colors;
    }

    private static final int MAX_SIDE = 4096;

    private final byte[] d;
    private final List<Frame> frames = new ArrayList<>();
    public final int width, height;
    /** When each frame starts, and the total length. */
    public final long[] starts;
    public final long durationMs;

    private int[] canvas, saved; // canvas = what is on screen now; saved = copy for "go back to previous" frames
    private int cur = -1;

    public GifDecoder(byte[] data) throws Exception {
        d = data;
        if (d.length < 13 || d[0] != 'G' || d[1] != 'I' || d[2] != 'F') throw new Exception("This GIF couldn't be opened.");
        int w = u16(6), h = u16(8), p = 13;
        int[] global = null;
        if ((d[10] & 0x80) != 0) {
            int n = 2 << (d[10] & 7);
            global = table(p, n);
            p += 3 * n;
        }
        List<Integer> delays = new ArrayList<>();
        int delay = 0, disposal = 0, transparent = -1;
        while (p < d.length) {
            int b = d[p++] & 0xFF;
            if (b == 0x3B) break;
            if (b == 0x21) {
                if (p >= d.length) break;
                int label = d[p++] & 0xFF;
                if (label == 0xF9 && p + 5 < d.length && (d[p] & 0xFF) >= 4) {
                    int f = d[p + 1] & 0xFF;
                    disposal = (f >> 2) & 7;
                    delay = u16(p + 2) * 10;
                    transparent = (f & 1) != 0 ? d[p + 4] & 0xFF : -1;
                }
                p = skipBlocks(p);
            } else if (b == 0x2C) {
                if (p + 10 > d.length) break;
                Frame f = new Frame();
                f.x = u16(p); f.y = u16(p + 2); f.w = u16(p + 4); f.h = u16(p + 6);
                int flags = d[p + 8] & 0xFF;
                p += 9;
                f.interlaced = (flags & 0x40) != 0;
                f.colors = global;
                if ((flags & 0x80) != 0) {
                    int n = 2 << (flags & 7);
                    f.colors = table(p, n);
                    p += 3 * n;
                }
                if (p >= d.length) break;
                f.minCode = d[p++] & 0xFF;
                f.data = p;
                f.disposal = disposal;
                f.transparent = transparent;
                p = skipBlocks(p);
                if (f.w > 0 && f.h > 0) {
                    frames.add(f);
                    delays.add(delay <= 10 ? 100 : delay); // like browsers: "no delay" plays at 100 ms
                }
                delay = 0; disposal = 0; transparent = -1;
            } // anything else is stray padding: ignore it
        }
        if (frames.isEmpty()) throw new Exception("This GIF has no pictures in it.");
        Frame f0 = frames.get(0);
        if (w == 0 || h == 0 || f0.w > w || f0.h > h) { w = Math.max(w, f0.x + f0.w); h = Math.max(h, f0.y + f0.h); }
        if (w > MAX_SIDE || h > MAX_SIDE) throw new Exception("This GIF is too big to open.");
        width = w;
        height = h;
        starts = new long[frames.size()];
        long t = 0;
        for (int i = 0; i < starts.length; i++) { starts[i] = t; t += delays.get(i); }
        durationMs = t;
    }

    public int frameCount() { return frames.size(); }

    /** The whole picture as it looks at frame k (ARGB, width x height). Valid until the next call; don't change it. */
    public int[] frame(int k) {
        if (canvas == null || k < cur) {
            if (canvas == null) canvas = new int[width * height]; else Arrays.fill(canvas, 0);
            cur = -1;
        }
        while (cur < k) {
            if (cur >= 0) dispose(frames.get(cur));
            cur++;
            Frame f = frames.get(cur);
            if (f.disposal == 3) {
                if (saved == null) saved = new int[canvas.length];
                System.arraycopy(canvas, 0, saved, 0, canvas.length);
            }
            draw(f);
        }
        return canvas;
    }

    private void dispose(Frame f) {
        if (f.disposal == 3 && saved != null) System.arraycopy(saved, 0, canvas, 0, canvas.length);
        else if (f.disposal == 2) {
            int l = Math.min(f.x, width), r = Math.min(f.x + f.w, width);
            for (int y = f.y; y < Math.min(f.y + f.h, height); y++) Arrays.fill(canvas, y * width + l, y * width + r, 0);
        }
    }

    private static final int[] PASS_START = {0, 4, 2, 1}, PASS_STEP = {8, 8, 4, 2};

    // LZW working space
    private final short[] prefix = new short[4096];
    private final byte[] suffix = new byte[4096], stack = new byte[4097];

    /** Unpacks one frame straight onto the canvas. A cut-off file simply leaves the rest of the frame undrawn. */
    private void draw(Frame f) {
        if (f.colors == null || f.minCode < 1 || f.minCode > 11) return;
        final int clear = 1 << f.minCode, end = clear + 1;
        int size = f.minCode + 1, next = clear + 2, old = -1, first = 0;
        int p = f.data, left = 0, bits = 0, nbits = 0, sp = 0;
        int x = 0, y = 0, pass = 0;
        for (int i = 0; i < clear; i++) { prefix[i] = 0; suffix[i] = (byte) i; }
        while (true) {
            while (nbits < size) {
                if (left == 0) {
                    if (p >= d.length) return;
                    left = d[p++] & 0xFF;
                    if (left == 0) return;
                }
                if (p >= d.length) return;
                bits |= (d[p++] & 0xFF) << nbits;
                nbits += 8;
                left--;
            }
            int code = bits & ((1 << size) - 1);
            bits >>>= size;
            nbits -= size;
            if (code == clear) { size = f.minCode + 1; next = clear + 2; old = -1; continue; }
            if (code == end) return;
            int in = code;
            if (old < 0) {
                if (code >= clear) return; // damaged
                first = code;
                stack[sp++] = (byte) code;
            } else {
                if (code > next || (code == next && next >= 4096)) return; // damaged
                if (code == next) { stack[sp++] = (byte) first; code = old; }
                while (code >= clear) { stack[sp++] = suffix[code]; code = prefix[code] & 0xFFFF; }
                first = code;
                stack[sp++] = (byte) code;
                if (next < 4096) {
                    prefix[next] = (short) old;
                    suffix[next] = (byte) first;
                    next++;
                    if (next == (1 << size) && size < 12) size++;
                }
            }
            old = in;
            while (sp > 0) {
                int c = stack[--sp] & 0xFF;
                if (c != f.transparent) {
                    int cx = f.x + x, cy = f.y + y;
                    if (cx < width && cy < height) canvas[cy * width + cx] = c < f.colors.length ? f.colors[c] : 0xFF000000;
                }
                if (++x == f.w) {
                    x = 0;
                    if (!f.interlaced) y++;
                    else {
                        y += PASS_STEP[pass];
                        while (y >= f.h) { if (++pass > 3) return; y = PASS_START[pass]; }
                    }
                    if (y >= f.h) return;
                }
            }
        }
    }

    private int skipBlocks(int p) {
        while (p < d.length) {
            int n = d[p++] & 0xFF;
            if (n == 0) break;
            p += n;
        }
        return p;
    }

    private int[] table(int p, int n) {
        int[] t = new int[n];
        for (int i = 0; i < n; i++, p += 3)
            t[i] = p + 2 < d.length ? 0xFF000000 | (d[p] & 0xFF) << 16 | (d[p + 1] & 0xFF) << 8 | (d[p + 2] & 0xFF) : 0xFF000000;
        return t;
    }

    private int u16(int p) { return (d[p] & 0xFF) | (d[p + 1] & 0xFF) << 8; }
}
