package com.edward.stickermaker;

import android.graphics.Bitmap;

import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.segmentation.Segmentation;
import com.google.mlkit.vision.segmentation.SegmentationMask;
import com.google.mlkit.vision.segmentation.Segmenter;
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions;

import java.nio.ByteBuffer;

/** Automatic "keep the person, remove the rest". The model is inside the app, so it works offline. */
public final class AutoCut {
    public interface Done { void result(byte[] mask, String error); }

    private AutoCut() {}

    public static void run(Bitmap picture, Done done) {
        SelfieSegmenterOptions o = new SelfieSegmenterOptions.Builder()
                .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
                .enableRawSizeMask()
                .build();
        Segmenter seg = Segmentation.getClient(o);
        final int w = picture.getWidth(), h = picture.getHeight();
        seg.process(InputImage.fromBitmap(picture, 0))
                .addOnSuccessListener(m -> {
                    try { done.result(toMask(m, w, h), null); }
                    catch (Exception e) { done.result(null, "Auto cut-out failed: " + e.getMessage()); }
                    seg.close();
                })
                .addOnFailureListener(e -> {
                    done.result(null, "Auto cut-out failed: " + e.getMessage());
                    seg.close();
                });
    }

    /** Model gives 0..1 "is person" per pixel; turn it into 0..255 at the picture's size, with soft edges. */
    private static byte[] toMask(SegmentationMask m, int w, int h) {
        int mw = m.getWidth(), mh = m.getHeight();
        ByteBuffer buf = m.getBuffer();
        buf.rewind();
        float[] conf = new float[mw * mh];
        buf.asFloatBuffer().get(conf);
        byte[] out = new byte[w * h];
        // blend between the model's (smaller) grid points, otherwise edges come out as little steps
        for (int y = 0; y < h; y++) {
            float fy = Math.max(0, Math.min(mh - 1, (y + 0.5f) * mh / h - 0.5f));
            int y0 = (int) fy, y1 = Math.min(mh - 1, y0 + 1);
            float ty = fy - y0;
            for (int x = 0; x < w; x++) {
                float fx = Math.max(0, Math.min(mw - 1, (x + 0.5f) * mw / w - 0.5f));
                int x0 = (int) fx, x1 = Math.min(mw - 1, x0 + 1);
                float tx = fx - x0;
                float c = (conf[y0 * mw + x0] * (1 - tx) + conf[y0 * mw + x1] * tx) * (1 - ty)
                        + (conf[y1 * mw + x0] * (1 - tx) + conf[y1 * mw + x1] * tx) * ty;
                float a = c < 0.35f ? 0f : c > 0.65f ? 1f : (c - 0.35f) / 0.3f;
                out[y * w + x] = (byte) Math.round(a * 255);
            }
        }
        return out;
    }
}
