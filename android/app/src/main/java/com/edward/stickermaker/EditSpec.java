package com.edward.stickermaker;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/** Everything the user changed in the editor, saved so a sticker can be edited again later. */
public final class EditSpec {

    /** "Remove this colour": everywhere in the picture, or only the area touching the tapped spot. */
    public static final class Key {
        public float x, y;
        public int color, tolerance = 25;
        public boolean connected = true;

        Key copy() { Key k = new Key(); k.x = x; k.y = y; k.color = color; k.tolerance = tolerance; k.connected = connected; return k; }
    }

    public static final int MAX_ANIM_MS = 10000; // WhatsApp's limit for animated stickers

    // crop, as fractions of the picture (0..1)
    public float left = 0, top = 0, right = 1, bottom = 1;
    // trim, for GIFs and videos
    public long start = 0, end = 0;
    // background
    public final List<Key> keys = new ArrayList<>();
    public boolean auto;
    // caption
    public String text = "";
    public int textColor = 0xFFFFFFFF;
    public float textSize = 64, textX = 0.5f, textY = 0.85f;
    public boolean outline = true;

    public EditSpec copy() {
        EditSpec s = new EditSpec();
        s.left = left; s.top = top; s.right = right; s.bottom = bottom;
        s.start = start; s.end = end;
        for (Key k : keys) s.keys.add(k.copy());
        s.auto = auto;
        s.text = text; s.textColor = textColor; s.textSize = textSize; s.textX = textX; s.textY = textY; s.outline = outline;
        return s;
    }

    public boolean hasCrop() { return left > 0.001f || top > 0.001f || right < 0.999f || bottom < 0.999f; }

    public JSONObject json() throws Exception {
        JSONArray k = new JSONArray();
        for (Key x : keys) k.put(new JSONObject().put("x", x.x).put("y", x.y).put("c", x.color).put("t", x.tolerance).put("n", x.connected));
        return new JSONObject().put("l", left).put("t", top).put("r", right).put("b", bottom)
                .put("s", start).put("e", end).put("keys", k).put("auto", auto)
                .put("text", text).put("tc", textColor).put("ts", textSize).put("tx", textX).put("ty", textY).put("o", outline);
    }

    public static EditSpec from(JSONObject j) {
        EditSpec s = new EditSpec();
        s.left = (float) j.optDouble("l", 0); s.top = (float) j.optDouble("t", 0);
        s.right = (float) j.optDouble("r", 1); s.bottom = (float) j.optDouble("b", 1);
        s.start = j.optLong("s"); s.end = j.optLong("e");
        JSONArray k = j.optJSONArray("keys");
        for (int i = 0; k != null && i < k.length(); i++) {
            JSONObject o = k.optJSONObject(i);
            Key x = new Key();
            x.x = (float) o.optDouble("x"); x.y = (float) o.optDouble("y");
            x.color = o.optInt("c"); x.tolerance = o.optInt("t", 25); x.connected = o.optBoolean("n", true);
            s.keys.add(x);
        }
        s.auto = j.optBoolean("auto");
        s.text = j.optString("text"); s.textColor = j.optInt("tc", 0xFFFFFFFF);
        s.textSize = (float) j.optDouble("ts", 64); s.textX = (float) j.optDouble("tx", 0.5); s.textY = (float) j.optDouble("ty", 0.85);
        s.outline = j.optBoolean("o", true);
        return s;
    }

    public void save(File f) {
        try (FileOutputStream o = new FileOutputStream(f)) { o.write(json().toString().getBytes(StandardCharsets.UTF_8)); }
        catch (Exception ignored) {}
    }

    public static EditSpec load(File f) {
        try { return from(new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8))); }
        catch (Exception e) { return null; }
    }

    // ---------- masks (one byte per pixel) ----------

    public static void saveMask(File f, byte[] m, int w, int h) {
        try (java.io.DataOutputStream o = new java.io.DataOutputStream(new GZIPOutputStream(new FileOutputStream(f)))) {
            o.writeInt(w); o.writeInt(h); o.write(m);
        } catch (Exception ignored) {}
    }

    /** Returns null if missing or made for a different picture size. */
    public static byte[] loadMask(File f, int w, int h) {
        if (!f.exists()) return null;
        try (java.io.DataInputStream in = new java.io.DataInputStream(new GZIPInputStream(new FileInputStream(f)))) {
            if (in.readInt() != w || in.readInt() != h) return null;
            byte[] m = new byte[w * h];
            in.readFully(m);
            return m;
        } catch (Exception e) { return null; }
    }
}
