package com.edward.stickermaker;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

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

    /** Camera- and download-style names (IMG_2024, sticker 12, long codes) say nothing, so they become blank. */
    static String cleanName(String n) {
        n = n.replaceAll("[_\\-]+", " ").replaceAll("\\s+", " ").trim();
        String rest = n.replaceAll("(?i)\\b(img|vid|image|video|sticker|tiktok|screenshot|download|gif|wa|com|ss|zhiliaoapp|musically|mmexport)\\b", "");
        if (rest.replaceAll("[^\\p{L}]", "").length() < 3 || rest.trim().matches("(?i)[0-9a-f ]{12,}")) return "";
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

    /** Which version of the sticker-making code this is. 2 = GIFs without colour flashes. */
    public static final int ENGINE = 2;

    /** Moving stickers made from GIFs by the first version, which could flash green. */
    public static List<Store.Sticker> needRepair(Context c) {
        Store st = Store.get(c);
        List<Store.Sticker> out = new ArrayList<>();
        synchronized (st) {
            for (Store.Sticker s : st.stickers)
                if (s.engine < ENGINE && s.animated && isGif(st.sourceFile(s.id, s.srcExt))) out.add(s);
        }
        return out;
    }

    private static boolean isGif(File f) {
        try (FileInputStream in = new FileInputStream(f)) { return in.read() == 'G' && in.read() == 'I' && in.read() == 'F'; }
        catch (Exception e) { return false; }
    }

    /** Makes the sticker again from its original file, with the same crop, trim, background and caption. */
    public static void repair(Context c, Store.Sticker s) throws Exception {
        Store st = Store.get(c);
        Incoming inc = new Incoming();
        inc.ext = s.srcExt;
        inc.file = st.sourceFile(s.id, s.srcExt);
        Source src = Source.open(inc.file);
        try {
            EditSpec spec = EditSpec.load(st.specFile(s.id));
            if (spec == null) spec = defaultSpec(src);
            fixTimes(spec, src);
            Exporter.Result r = Exporter.make(src, spec, null, null, (w, p) -> {});
            save(c, s.id, inc, spec, null, null, src.width, src.height, r);
        } finally { src.close(); }
    }

    /** Keeps saved trim points inside the clip (its length can be read slightly differently by newer versions). */
    public static void fixTimes(EditSpec e, Source s) {
        if (!s.animated) return;
        e.end = Math.min(e.end, s.durationMs);
        if (e.end - e.start < 20) { e.start = 0; e.end = Math.min(s.durationMs, EditSpec.MAX_ANIM_MS); }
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
        s.engine = ENGINE;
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
        Thumbs.forget(s.id);
        return s;
    }

    /** Import with no editing: fit to 512, keep everything. Returns null if you already have this exact file. */
    public static Store.Sticker quick(Context c, Uri uri) throws Exception {
        Incoming inc = copyIn(c, uri);
        if (Store.get(c).findSameFile(inc.sha) != null) { inc.file.delete(); return null; }
        Source src;
        try { src = open(inc); } catch (Throwable e) { inc.file.delete(); throw e; }
        try {
            EditSpec spec = defaultSpec(src);
            Exporter.Result r = Exporter.make(src, spec, null, null, (w, p) -> {});
            return save(c, null, inc, spec, null, null, src.width, src.height, r);
        } finally {
            src.close();
            inc.file.delete();
        }
    }
}
