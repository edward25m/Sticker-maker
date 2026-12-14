package com.edward.stickermaker;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Loads sticker pictures into lists without freezing the screen. Animated ones play. */
public final class Thumbs {
    private static final ExecutorService pool = Executors.newFixedThreadPool(2);
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final LruCache<String, Bitmap> still = new LruCache<String, Bitmap>(24 * 1024 * 1024) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };

    private Thumbs() {}

    public static void forget(String id) {
        for (String k : still.snapshot().keySet()) if (k.startsWith(id + "|")) still.remove(k);
    }

    /** animate = play moving stickers (detail view and grids). */
    public static void load(ImageView iv, Store.Sticker s, boolean animate) {
        String key = s.id + "|" + s.size;
        iv.setTag(key);
        Store st = Store.get(iv.getContext());
        if (!(s.animated && animate)) {
            Bitmap b = still.get(key);
            if (b != null) { iv.setImageBitmap(b); return; }
        }
        iv.setImageDrawable(null);
        File webp = st.stickerFile(s.id), thumb = st.thumbFile(s.id);
        pool.execute(() -> {
            Drawable d = null;
            Bitmap b = null;
            try {
                if (s.animated && animate) {
                    d = ImageDecoder.decodeDrawable(ImageDecoder.createSource(webp));
                } else {
                    b = BitmapFactory.decodeFile(thumb.exists() ? thumb.getPath() : webp.getPath());
                    if (b != null) still.put(key, b);
                }
            } catch (Exception ignored) {}
            final Drawable fd = d;
            final Bitmap fb = b;
            main.post(() -> {
                if (!key.equals(iv.getTag())) return;
                if (fd != null) {
                    iv.setImageDrawable(fd);
                    if (fd instanceof AnimatedImageDrawable) ((AnimatedImageDrawable) fd).start();
                } else if (fb != null) iv.setImageBitmap(fb);
            });
        });
    }
}
