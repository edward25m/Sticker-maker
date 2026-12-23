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

    /** Moving stickers play at this size in lists: sharp enough, and a full screen of them stays smooth. */
    private static final int PLAY_SIZE = 320;

    private Thumbs() {}

    public static void forget(String id) {
        for (String k : still.snapshot().keySet()) if (k.startsWith(id + "|")) still.remove(k);
    }

    /** animate = play moving stickers (detail view and grids). */
    public static void load(ImageView iv, Store.Sticker s, boolean animate) {
        Store st = Store.get(iv.getContext());
        File webp = st.stickerFile(s.id), thumb = st.thumbFile(s.id);
        String key = s.id + "|" + webp.lastModified() + (animate && s.animated ? "|a" : "");
        if (key.equals(iv.getTag()) && iv.getDrawable() != null) return; // already showing: reloading would only flicker
        iv.setTag(key);
        String stillKey = s.id + "|" + webp.lastModified();
        Bitmap have = still.get(stillKey);
        if (have != null) iv.setImageBitmap(have); else iv.setImageDrawable(null);
        boolean play = s.animated && animate;
        if (have != null && !play) return;
        pool.execute(() -> {
            if (!key.equals(iv.getTag())) return; // scrolled away already
            if (have == null) {
                Bitmap b = BitmapFactory.decodeFile(thumb.exists() ? thumb.getPath() : webp.getPath());
                if (b != null) {
                    still.put(stillKey, b);
                    main.post(() -> { if (key.equals(iv.getTag()) && iv.getDrawable() == null) iv.setImageBitmap(b); });
                }
            }
            if (!play) return;
            try {
                Drawable d = ImageDecoder.decodeDrawable(ImageDecoder.createSource(webp), (dec, info, src) -> dec.setTargetSize(PLAY_SIZE, PLAY_SIZE));
                main.post(() -> {
                    if (!key.equals(iv.getTag())) return;
                    iv.setImageDrawable(d);
                    if (d instanceof AnimatedImageDrawable) ((AnimatedImageDrawable) d).start();
                });
            } catch (Exception ignored) {}
        });
    }
}
