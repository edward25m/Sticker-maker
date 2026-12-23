package com.edward.stickermaker;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** All stickers and packs, kept in one small JSON file plus a folder of sticker files. Everything stays on the phone. */
public final class Store {

    public static final class Sticker {
        public String id, name = "", emojis = "😀", sha = "", srcExt = "";
        public boolean animated, fav;
        public long phash, created, size;
        public int engine; // which version of the sticker-making code made the file

        JSONObject json() throws Exception {
            return new JSONObject().put("id", id).put("name", name).put("emojis", emojis).put("sha", sha).put("srcExt", srcExt)
                    .put("animated", animated).put("fav", fav).put("phash", phash).put("created", created).put("size", size).put("engine", engine);
        }

        static Sticker from(JSONObject j) {
            Sticker s = new Sticker();
            s.id = j.optString("id");
            s.name = j.optString("name");
            s.emojis = j.optString("emojis", "😀");
            s.sha = j.optString("sha");
            s.srcExt = j.optString("srcExt");
            s.animated = j.optBoolean("animated");
            s.fav = j.optBoolean("fav");
            s.phash = j.optLong("phash");
            s.created = j.optLong("created");
            s.size = j.optLong("size");
            s.engine = j.optInt("engine");
            return s;
        }

        /** Up to 3 emojis, as WhatsApp and Telegram want them. */
        public List<String> emojiList() {
            List<String> out = new ArrayList<>();
            for (String e : emojis.trim().split("\\s+")) if (!e.isEmpty() && out.size() < 3) out.add(e);
            if (out.isEmpty()) out.add("😀");
            return out;
        }
    }

    public static final class Pack {
        public String id, name = "My stickers", publisher = "Me", trayId = "";
        public boolean animated;
        public int version = 1;
        public final List<String> ids = new ArrayList<>();

        JSONObject json() throws Exception {
            JSONArray a = new JSONArray();
            for (String s : ids) a.put(s);
            return new JSONObject().put("id", id).put("name", name).put("publisher", publisher).put("trayId", trayId)
                    .put("animated", animated).put("version", version).put("ids", a);
        }

        static Pack from(JSONObject j) {
            Pack p = new Pack();
            p.id = j.optString("id");
            p.name = j.optString("name");
            p.publisher = j.optString("publisher", "Me");
            p.trayId = j.optString("trayId");
            p.animated = j.optBoolean("animated");
            p.version = j.optInt("version", 1);
            JSONArray a = j.optJSONArray("ids");
            for (int i = 0; a != null && i < a.length(); i++) p.ids.add(a.optString(i));
            return p;
        }
    }

    public static final int PACK_MIN = 3, PACK_MAX = 30;

    private static Store inst;
    public final List<Sticker> stickers = new ArrayList<>();
    public final List<Pack> packs = new ArrayList<>();
    public String publisher = "Me";
    private final File dir;

    private Store(Context c) {
        dir = c.getApplicationContext().getFilesDir();
        load();
    }

    public static synchronized Store get(Context c) {
        if (inst == null) inst = new Store(c);
        return inst;
    }

    // ---------- files ----------

    public File root() { return dir; }
    public File folder(String name) { File f = new File(dir, name); f.mkdirs(); return f; }
    public File stickerFile(String id) { return new File(folder("stickers"), id + ".webp"); }
    public File thumbFile(String id) { return new File(folder("thumbs"), id + ".png"); }
    public File sourceFile(String id, String ext) { return new File(folder("src"), id + "." + ext); }
    public File specFile(String id) { return new File(folder("spec"), id + ".json"); }
    public File maskFile(String id, String kind) { return new File(folder("masks"), id + "_" + kind + ".bin"); }
    public File trayFile(String packId) { return new File(folder("tray"), packId + ".png"); }

    // ---------- load / save ----------

    private synchronized void load() {
        File f = new File(dir, "library.json"), bak = new File(dir, "library.bak.json");
        if (read(f)) return;
        if (f.exists()) f.renameTo(new File(dir, "library.damaged.json")); // never overwrite a list we couldn't read
        read(bak);
    }

    private boolean read(File f) {
        stickers.clear();
        packs.clear();
        if (!f.exists()) return false;
        try {
            JSONObject j = new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            publisher = j.optString("publisher", "Me");
            JSONArray s = j.optJSONArray("stickers");
            for (int i = 0; s != null && i < s.length(); i++) stickers.add(Sticker.from(s.getJSONObject(i)));
            JSONArray p = j.optJSONArray("packs");
            for (int i = 0; p != null && i < p.length(); i++) packs.add(Pack.from(p.getJSONObject(i)));
            return true;
        } catch (Exception e) {
            stickers.clear();
            packs.clear();
            return false;
        }
    }

    public synchronized void save() {
        try {
            JSONArray s = new JSONArray();
            for (Sticker x : stickers) s.put(x.json());
            JSONArray p = new JSONArray();
            for (Pack x : packs) p.put(x.json());
            String text = new JSONObject().put("publisher", publisher).put("stickers", s).put("packs", p).toString();
            File tmp = new File(dir, "library.json.tmp"), f = new File(dir, "library.json");
            try (FileOutputStream o = new FileOutputStream(tmp)) {
                o.write(text.getBytes(StandardCharsets.UTF_8));
                o.getFD().sync(); // really on disk before it replaces the old list
            }
            if (f.exists()) Files.copy(f.toPath(), new File(dir, "library.bak.json").toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            Files.move(tmp.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception e) { android.util.Log.e("StickerMaker", "couldn't save the library", e); }
    }

    // ---------- lookups ----------

    public synchronized Sticker sticker(String id) {
        for (Sticker s : stickers) if (s.id.equals(id)) return s;
        return null;
    }

    public synchronized Pack pack(String id) {
        for (Pack p : packs) if (p.id.equals(id)) return p;
        return null;
    }

    public synchronized List<Sticker> stickersOf(Pack p) {
        List<Sticker> out = new ArrayList<>();
        for (String id : p.ids) { Sticker s = sticker(id); if (s != null) out.add(s); }
        return out;
    }

    /** Newest first; filter: 0 all, 1 favourites, 2 animated, 3 still. */
    public synchronized List<Sticker> search(String q, int filter) {
        String query = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        List<Sticker> out = new ArrayList<>();
        for (Sticker s : stickers) {
            if (filter == 1 && !s.fav) continue;
            if (filter == 2 && !s.animated) continue;
            if (filter == 3 && s.animated) continue;
            if (!query.isEmpty() && !(s.name.toLowerCase(Locale.ROOT).contains(query) || s.emojis.contains(query))) continue;
            out.add(s);
        }
        Collections.sort(out, (a, b) -> Long.compare(b.created, a.created));
        return out;
    }

    public synchronized List<Pack> packsWith(String stickerId) {
        List<Pack> out = new ArrayList<>();
        for (Pack p : packs) if (p.ids.contains(stickerId)) out.add(p);
        return out;
    }

    // ---------- changes ----------

    public static String newId(String prefix) {
        return prefix + Long.toString(System.currentTimeMillis(), 36) + Integer.toString((int) (Math.random() * 1296), 36);
    }

    public synchronized Pack newPack(String name, boolean animated) {
        Pack p = new Pack();
        p.id = newId("pack_");
        p.name = name;
        p.publisher = publisher;
        p.animated = animated;
        packs.add(0, p);
        save();
        return p;
    }

    /** Call after any change to a pack so WhatsApp knows to fetch it again. */
    public synchronized void touch(Pack p) {
        p.version++;
        if (p.trayId.isEmpty() || !p.ids.contains(p.trayId)) p.trayId = p.ids.isEmpty() ? "" : p.ids.get(0);
        save();
    }

    public synchronized void deleteSticker(String id) {
        Sticker s = sticker(id);
        if (s == null) return;
        stickers.remove(s);
        for (Pack p : packs) if (p.ids.remove(id)) touch(p);
        stickerFile(id).delete();
        thumbFile(id).delete();
        sourceFile(id, s.srcExt).delete();
        specFile(id).delete();
        maskFile(id, "brush").delete();
        maskFile(id, "auto").delete();
        save();
    }

    public synchronized void deletePack(Pack p) {
        packs.remove(p);
        trayFile(p.id).delete();
        save();
    }

    /** A sticker made from exactly the same file. */
    public synchronized Sticker findSameFile(String sha) {
        for (Sticker s : stickers) if (!sha.isEmpty() && sha.equals(s.sha)) return s;
        return null;
    }

    /** A sticker that looks like this one (same file, or almost the same picture). */
    public synchronized Sticker findDuplicate(String sha, long phash, boolean animated, String ignoreId) {
        for (Sticker s : stickers) {
            if (s.id.equals(ignoreId)) continue;
            if (!sha.isEmpty() && sha.equals(s.sha)) return s;
            if (s.animated == animated && Source.usefulHash(s.phash) && Source.usefulHash(phash) && Long.bitCount(s.phash ^ phash) <= 4) return s;
        }
        return null;
    }
}
