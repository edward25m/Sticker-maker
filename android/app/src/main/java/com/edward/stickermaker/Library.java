package com.edward.stickermaker;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

/** Bringing files in, and saving finished stickers into the library. */
public final class Library {
    private Library() {}

    public static final class Incoming {
        public File file;
        public String ext, name, sha;
        public long phash;
        public boolean animated;
    }

    /** Copies a shared or picked file into the app (so it works even after the original is deleted). */
    public static Incoming copyIn(Context c, Uri uri) throws Exception {
        ContentResolver cr = c.getContentResolver();
        String name = "Sticker";
        try (Cursor cur = cr.query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cur != null && cur.moveToFirst() && cur.getString(0) != null) name = cur.getString(0);
        } catch (Exception ignored) {}
        String ext = "";
        String mime = cr.getType(uri);
        if (mime != null) { String e = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime); if (e != null) ext = e; }
        int dot = name.lastIndexOf('.');
        if (ext.isEmpty() && dot > 0) ext = name.substring(dot + 1);
        if (dot > 0) name = name.substring(0, dot);
        if (ext.isEmpty()) ext = "bin";
        File dir = new File(c.getCacheDir(), "incoming");
        dir.mkdirs();
        File f = new File(dir, Store.newId("in_") + "." + ext.toLowerCase());
        try (InputStream in = cr.openInputStream(uri); FileOutputStream o = new FileOutputStream(f)) {
            if (in == null) throw new Exception("Couldn't open that file.");
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
        }
        Incoming inc = new Incoming();
        inc.file = f;
        inc.ext = ext.toLowerCase();
        inc.name = cleanName(name);
        inc.sha = Source.sha256(f);
        return inc;
    }

    static String cleanName(String n) {
        n = n.replaceAll("[_\\-]+", " ").replaceAll("\\s+", " ").trim();
        if (n.matches("(?i)(img|vid|image|video|sticker|tiktok|screenshot|download)?\\s*\\d*.*") && n.replaceAll("[^a-zA-Z]", "").length() < 4) n = "";
        return n.length() > 40 ? n.substring(0, 40) : n;
    }

    /** Opens the file and fills in the picture fingerprint. */
    public static Source open(Incoming inc) throws Exception {
        Source s = Source.open(inc.file);
        inc.animated = s.animated;
        Bitmap f = s.frameAt(0);
        inc.phash = Source.pictureHash(f);
        f.recycle();
        return s;
    }

    public static EditSpec defaultSpec(Source s) {
        EditSpec e = new EditSpec();
        if (s.animated) e.end = Math.min(s.durationMs, EditSpec.MAX_ANIM_MS);
        return e;
    }

    /**
     * Stores a finished sticker. existingId = re-edit of that sticker (its packs get refreshed), or null for new.
     */
    public static Store.Sticker save(Context c, String existingId, Incoming inc, EditSpec spec, byte[] brush, byte[] auto,
                                     int w, int h, Exporter.Result r) throws Exception {
        Store st = Store.get(c);
        Store.Sticker s = existingId == null ? null : st.sticker(existingId);
        boolean isNew = s == null;
        if (isNew) {
            s = new Store.Sticker();
            s.id = Store.newId("s_");
            s.created = System.currentTimeMillis();
            s.name = inc.name == null ? "" : inc.name;
            s.sha = inc.sha;
            s.phash = inc.phash;
            s.srcExt = inc.ext;
        }
        boolean wasAnimated = s.animated;
        s.animated = r.animated;
        s.size = r.webp.length;
        Exporter.write(st.stickerFile(s.id), r.webp);
        Exporter.savePng(st.thumbFile(s.id), r.firstFrame, 256);
        File keep = st.sourceFile(s.id, s.srcExt);
        if (inc != null && inc.file != null && !inc.file.equals(keep)) {
            Files.copy(inc.file.toPath(), keep.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
        spec.save(st.specFile(s.id));
        if (brush != null) EditSpec.saveMask(st.maskFile(s.id, "brush"), brush, w, h); else st.maskFile(s.id, "brush").delete();
        if (auto != null) EditSpec.saveMask(st.maskFile(s.id, "auto"), auto, w, h); else st.maskFile(s.id, "auto").delete();
        synchronized (st) {
            if (isNew) st.stickers.add(s);
            for (Store.Pack p : st.packsWith(s.id)) {
                if (!isNew && wasAnimated != s.animated) p.ids.remove(s.id); // can't mix moving and still in one WhatsApp pack
                st.touch(p);
                Exporter.makeTray(c, p);
            }
            st.save();
        }
        return s;
    }

    /** Import with no editing: fit to 512, keep everything. Returns null if it was a duplicate (and skipDupes). */
    public static Store.Sticker quick(Context c, Uri uri, boolean skipDupes) throws Exception {
        Incoming inc = copyIn(c, uri);
        Source src = open(inc);
        try {
            if (skipDupes && Store.get(c).findDuplicate(inc.sha, inc.phash, inc.animated, "") != null) return null;
            EditSpec spec = defaultSpec(src);
            Exporter.Result r = Exporter.make(src, spec, null, null, (w, p) -> {});
            return save(c, null, inc, spec, null, null, src.width, src.height, r);
        } finally {
            src.close();
            inc.file.delete();
        }
    }
}
