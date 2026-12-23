package com.edward.stickermaker;

import android.content.Context;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/** One backup file with every sticker, pack and edit, saved wherever the user picks (phone, SD card, USB…). */
public final class Backup {
    private static final String[] FOLDERS = {"stickers", "thumbs", "src", "spec", "masks", "tray"};

    private Backup() {}

    public static int save(Context c, Uri to) throws Exception {
        Store st = Store.get(c);
        st.save();
        int files = 0;
        try (OutputStream os = c.getContentResolver().openOutputStream(to); ZipOutputStream z = new ZipOutputStream(os)) {
            if (os == null) throw new Exception("Couldn't write the backup there.");
            add(z, new File(st.root(), "library.json"), "library.json");
            for (String f : FOLDERS) {
                File[] list = st.folder(f).listFiles();
                if (list == null) continue;
                for (File x : list) if (x.isFile() && !x.getName().endsWith(".tmp")) { add(z, x, f + "/" + x.getName()); files++; }
            }
        }
        return files;
    }

    private static void add(ZipOutputStream z, File f, String name) throws Exception {
        if (!f.exists()) return;
        z.putNextEntry(new ZipEntry(name));
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] b = new byte[65536];
            int n;
            while ((n = in.read(b)) > 0) z.write(b, 0, n);
        }
        z.closeEntry();
    }

    /** Adds what's in the backup; stickers and packs you already have are left as they are. Returns {stickers, packs} added. */
    public static int[] restore(Context c, Uri from) throws Exception {
        Store st = Store.get(c);
        File tmp = new File(c.getCacheDir(), "restore");
        deleteAll(tmp);
        tmp.mkdirs();
        try (InputStream is = c.getContentResolver().openInputStream(from); ZipInputStream z = new ZipInputStream(is)) {
            if (is == null) throw new Exception("Couldn't open that file.");
            ZipEntry e;
            byte[] b = new byte[65536];
            while ((e = z.getNextEntry()) != null) {
                File out = new File(tmp, e.getName());
                if (!out.getCanonicalPath().startsWith(tmp.getCanonicalPath() + File.separator) || e.isDirectory()) continue;
                out.getParentFile().mkdirs();
                try (FileOutputStream o = new FileOutputStream(out)) { int n; while ((n = z.read(b)) > 0) o.write(b, 0, n); }
            }
        }
        File lib = new File(tmp, "library.json");
        if (!lib.exists()) { deleteAll(tmp); throw new Exception("That isn't a Sticker Maker backup."); }
        JSONObject j = new JSONObject(new String(Files.readAllBytes(lib.toPath()), StandardCharsets.UTF_8));
        int addedS = 0, addedP = 0;
        synchronized (st) {
            JSONArray ss = j.optJSONArray("stickers");
            for (int i = 0; ss != null && i < ss.length(); i++) {
                Store.Sticker s = Store.Sticker.from(ss.getJSONObject(i));
                if (!s.id.matches("\\w+") || st.sticker(s.id) != null) continue;
                File webp = new File(tmp, "stickers/" + s.id + ".webp");
                if (!webp.exists()) continue;
                for (String f : FOLDERS) {
                    File[] list = new File(tmp, f).listFiles();
                    if (list == null) continue;
                    for (File x : list) if (x.getName().startsWith(s.id + ".") || x.getName().startsWith(s.id + "_"))
                        Files.copy(x.toPath(), new File(st.folder(f), x.getName()).toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
                st.stickers.add(s);
                addedS++;
            }
            JSONArray ps = j.optJSONArray("packs");
            for (int i = 0; ps != null && i < ps.length(); i++) {
                Store.Pack p = Store.Pack.from(ps.getJSONObject(i));
                if (!p.id.matches("\\w+") || st.pack(p.id) != null) continue;
                p.ids.removeIf(id -> st.sticker(id) == null);
                st.packs.add(p);
                st.touch(p);
                addedP++;
            }
            if (st.publisher.equals("Me")) st.publisher = j.optString("publisher", "Me");
            st.save();
        }
        for (Store.Pack p : st.packs) Exporter.makeTray(c, p);
        deleteAll(tmp);
        return new int[]{addedS, addedP};
    }

    private static void deleteAll(File f) {
        File[] k = f.listFiles();
        if (k != null) for (File x : k) deleteAll(x);
        f.delete();
    }
}
