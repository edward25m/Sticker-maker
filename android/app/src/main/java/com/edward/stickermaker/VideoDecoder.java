package com.edward.stickermaker;

import android.graphics.Bitmap;
import android.graphics.ImageFormat;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.media.Image;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;

import java.io.File;
import java.nio.ByteBuffer;

/**
 * Reads video frames in order, which is much quicker than asking Android for one frame at a time, and turns the
 * video's own colour format into normal pixels here (getting that step wrong is what gives green video frames).
 * Throws if the phone can't do it this way; VideoSource then falls back to the slower method.
 */
final class VideoDecoder {
    private static final long NEAR_US = 17_000, FAR_US = 3_000_000;

    private final MediaExtractor ex = new MediaExtractor();
    private MediaCodec codec;
    private final int rotation, maxSide;
    private boolean inputDone, outputDone;
    private long curUs = -1, lastSeenUs = -1, askedUs = -1;
    private Bitmap cur;
    private int[] px;

    VideoDecoder(File f, int maxSide) throws Exception {
        this.maxSide = maxSide;
        try {
            ex.setDataSource(f.getAbsolutePath());
            MediaFormat fmt = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat m = ex.getTrackFormat(i);
                if (m.getString(MediaFormat.KEY_MIME).startsWith("video/")) { fmt = m; ex.selectTrack(i); break; }
            }
            if (fmt == null) throw new Exception("no video track");
            int transfer = num(fmt, MediaFormat.KEY_COLOR_TRANSFER, 0);
            if (transfer == MediaFormat.COLOR_TRANSFER_ST2084 || transfer == MediaFormat.COLOR_TRANSFER_HLG) throw new Exception("HDR video");
            rotation = num(fmt, MediaFormat.KEY_ROTATION, 0);
            fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
            codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME));
            codec.configure(fmt, null, null, 0);
            codec.start();
        } catch (Exception e) { close(); throw e; }
    }

    private static int num(MediaFormat f, String key, int def) {
        try { return f.containsKey(key) ? f.getInteger(key) : def; } catch (Exception e) { return def; }
    }

    /** The frame showing at this time. Belongs to the decoder: copy it, don't recycle it. */
    Bitmap frameAt(long us) throws Exception {
        long before = askedUs;
        askedUs = us;
        if (cur != null && Math.abs(us - curUs) <= NEAR_US) return cur;
        if (cur != null && before >= 0 && us >= before && us <= curUs) return cur; // long gap between frames: already have the next one
        if (cur != null && outputDone && us >= curUs) return cur; // past the last frame
        if (lastSeenUs >= 0 && (us < lastSeenUs || us - lastSeenUs > FAR_US)) seek(us);
        if (!decodeUntil(us - NEAR_US)) {
            // the video ended before that time: show its last frame
            if (lastSeenUs < 0) throw new Exception("no frames");
            long last = lastSeenUs;
            if (cur == null || curUs != last) { seek(last); decodeUntil(last); }
            outputDone = true;
        }
        if (cur == null) throw new Exception("no frame");
        return cur;
    }

    private void seek(long us) {
        ex.seekTo(Math.max(0, us), MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
        codec.flush();
        inputDone = outputDone = false;
        lastSeenUs = -1;
    }

    /** Decodes forward and keeps the first frame at or after this time. False if the video ends first. */
    private boolean decodeUntil(long us) throws Exception {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        long giveUp = System.nanoTime() + 6_000_000_000L;
        while (!outputDone) {
            if (!inputDone) {
                int in = codec.dequeueInputBuffer(0);
                if (in >= 0) {
                    ByteBuffer b = codec.getInputBuffer(in);
                    int n = ex.readSampleData(b, 0);
                    if (n < 0) {
                        codec.queueInputBuffer(in, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                        inputDone = true;
                    } else {
                        codec.queueInputBuffer(in, 0, n, ex.getSampleTime(), 0);
                        ex.advance();
                    }
                }
            }
            int out = codec.dequeueOutputBuffer(info, 5000);
            if (out < 0) {
                if (System.nanoTime() > giveUp) throw new Exception("video decoder stuck");
                continue;
            }
            giveUp = System.nanoTime() + 6_000_000_000L;
            boolean end = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
            boolean hit = false;
            try {
                if (info.size > 0) {
                    lastSeenUs = info.presentationTimeUs;
                    if (info.presentationTimeUs >= us) {
                        convert(codec.getOutputImage(out), codec.getOutputFormat(out));
                        curUs = info.presentationTimeUs;
                        hit = true;
                    }
                }
            } finally { codec.releaseOutputBuffer(out, false); }
            if (end) outputDone = true;
            if (hit) return true;
        }
        return false;
    }

    private void convert(Image img, MediaFormat fmt) throws Exception {
        if (img == null || img.getFormat() != ImageFormat.YUV_420_888) throw new Exception("unusual colour format");
        Rect crop = img.getCropRect();
        Image.Plane[] p = img.getPlanes();
        int w = crop.width(), h = crop.height();
        int step = Math.max(1, Math.max(w, h) / maxSide);
        int ow = w / step, oh = h / step;
        if (px == null || px.length != ow * oh) px = new int[ow * oh];
        int std = num(fmt, MediaFormat.KEY_COLOR_STANDARD, 0);
        boolean hd = std == MediaFormat.COLOR_STANDARD_BT709 || (std == 0 && Math.min(w, h) >= 720);
        boolean full = num(fmt, MediaFormat.KEY_COLOR_RANGE, 0) == MediaFormat.COLOR_RANGE_FULL;
        byte[] y = bytes(p[0]), u = bytes(p[1]), v = bytes(p[2]);
        Yuv.toArgb(y, p[0].getRowStride(), p[0].getPixelStride(), u, v, p[1].getRowStride(), p[1].getPixelStride(),
                crop.left, crop.top, ow, oh, step, hd, full, px);
        Bitmap b = Bitmap.createBitmap(px, ow, oh, Bitmap.Config.ARGB_8888);
        float s = Math.min(1f, maxSide / (float) Math.max(ow, oh));
        if (s < 1f || rotation != 0) {
            Matrix m = new Matrix();
            m.postScale(s, s);
            m.postRotate(rotation);
            b = Bitmap.createBitmap(b, 0, 0, ow, oh, m, true);
        }
        if (cur != null) cur.recycle();
        cur = b;
    }

    private static byte[] bytes(Image.Plane p) {
        ByteBuffer b = p.getBuffer().duplicate();
        b.rewind();
        byte[] a = new byte[b.remaining()];
        b.get(a);
        return a;
    }

    void close() {
        try { if (codec != null) codec.stop(); } catch (Exception ignored) {}
        try { if (codec != null) codec.release(); } catch (Exception ignored) {}
        codec = null;
        ex.release();
        cur = null;
    }
}
