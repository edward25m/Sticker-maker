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
        for (int y = 0; y < h; y++) {
            int my = Math.min(mh - 1, y * mh / h);
            for (int x = 0; x < w; x++) {
                int mx = Math.min(mw - 1, x * mw / w);
                float c = conf[my * mw + mx];
                float a = c < 0.35f ? 0f : c > 0.65f ? 1f : (c - 0.35f) / 0.3f;
                out[y * w + x] = (byte) Math.round(a * 255);
            }
        }
        return out;
    }
}
