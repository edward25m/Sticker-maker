package com.edward.stickermaker;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Parcelable;

import java.util.ArrayList;
import java.util.List;

/** Sending packs and stickers to WhatsApp, Telegram and other apps. */
public final class Apps {
    public static final int REQ_WHATSAPP = 41;
    public static final String WA = "com.whatsapp", WA_BIZ = "com.whatsapp.w4b";
    public static final String[] TELEGRAMS = {"org.telegram.messenger", "org.telegram.messenger.web", "org.thunderdog.challegram"};

    private Apps() {}

    public static boolean installed(Context c, String pkg) {
        try { c.getPackageManager().getPackageInfo(pkg, 0); return true; } catch (Exception e) { return false; }
    }

    /** Why this pack can't go to WhatsApp yet, or null if it's fine. */
    public static String problem(Context c, Store.Pack p) {
        Store st = Store.get(c);
        int n = st.stickersOf(p).size();
        if (n < Store.PACK_MIN) return "A WhatsApp pack needs at least " + Store.PACK_MIN + " stickers. This one has " + n + ".";
        if (n > Store.PACK_MAX) return "A WhatsApp pack can hold at most " + Store.PACK_MAX + " stickers.";
        for (Store.Sticker s : st.stickersOf(p)) {
            if (s.animated != p.animated) return "\"" + (s.name.isEmpty() ? "A sticker" : s.name) + "\" is the wrong kind for this pack.";
            if (!st.stickerFile(s.id).exists()) return "A sticker file is missing. Remove it from the pack and add it again.";
        }
        return null;
    }

    // ---------- WhatsApp ----------

    public static void addToWhatsApp(Activity a, Store.Pack p) {
        String why = problem(a, p);
        if (why != null) { new AlertDialog.Builder(a).setTitle("Not ready yet").setMessage(why).setPositiveButton("OK", null).show(); return; }
        Exporter.makeTray(a, p);
        boolean wa = installed(a, WA), biz = installed(a, WA_BIZ);
        if (!wa && !biz) { Ui.toast(a, "WhatsApp isn't installed on this phone."); return; }
        Intent i = new Intent("com.whatsapp.intent.action.ENABLE_STICKER_PACK");
        i.putExtra("sticker_pack_id", p.id);
        i.putExtra("sticker_pack_authority", StickerProvider.AUTHORITY);
        i.putExtra("sticker_pack_name", p.name);
        try {
            if (wa && biz) a.startActivityForResult(Intent.createChooser(i, "Add to which WhatsApp?"), REQ_WHATSAPP);
            else { i.setPackage(wa ? WA : WA_BIZ); a.startActivityForResult(i, REQ_WHATSAPP); }
        } catch (ActivityNotFoundException e) {
            Ui.toast(a, "This WhatsApp version can't add sticker packs. Update WhatsApp and try again.");
        }
    }

    /** Called from onActivityResult: WhatsApp says what was wrong, if anything. */
    public static void whatsAppResult(Activity a, int result, Intent data) {
        if (result == Activity.RESULT_CANCELED && data != null) {
            String err = data.getStringExtra("validation_error");
            if (err != null) new AlertDialog.Builder(a).setTitle("WhatsApp said no").setMessage(err).setPositiveButton("OK", null).show();
        }
    }

    /** True if WhatsApp (normal or Business) already has this pack. */
    public static boolean inWhatsApp(Context c, String packId) {
        return whitelisted(c, WA, packId) || whitelisted(c, WA_BIZ, packId);
    }

    private static boolean whitelisted(Context c, String pkg, String packId) {
        if (!installed(c, pkg)) return false;
        Uri u = new Uri.Builder().scheme("content").authority(pkg + ".provider.sticker_whitelist_check").appendPath("is_whitelisted")
                .appendQueryParameter("authority", StickerProvider.AUTHORITY).appendQueryParameter("identifier", packId).build();
        try (Cursor cur = c.getContentResolver().query(u, null, null, null, null)) {
            if (cur != null && cur.moveToFirst()) return cur.getInt(cur.getColumnIndexOrThrow("result")) == 1;
        } catch (Exception ignored) {}
        return false;
    }

    // ---------- Telegram ----------

    public static void toTelegram(Activity a, Store.Pack p) {
        List<Store.Sticker> list = Store.get(a).stickersOf(p);
        if (list.isEmpty()) { Ui.toast(a, "This pack is empty."); return; }
        String tg = null;
        for (String t : TELEGRAMS) if (installed(a, t)) { tg = t; break; }
        if (tg == null) { Ui.toast(a, "Telegram isn't installed on this phone."); return; }
        ArrayList<Parcelable> uris = new ArrayList<>();
        ArrayList<String> emojis = new ArrayList<>();
        for (Store.Sticker s : list) { uris.add(StickerProvider.shareUri(s.id)); emojis.add(s.emojiList().get(0)); }
        if (!p.animated) {
            // Telegram's own "import a sticker set" screen (still stickers)
            Intent i = new Intent("org.telegram.messenger.CREATE_STICKER_PACK");
            i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
            i.putExtra("IMPORTER", a.getPackageName());
            i.putStringArrayListExtra("STICKER_EMOJIS", emojis);
            i.setType("image/*");
            i.setPackage(tg);
            i.setClipData(clip(uris));
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            try { a.startActivity(i); return; } catch (ActivityNotFoundException ignored) {}
        }
        final String pkg = tg;
        new AlertDialog.Builder(a)
                .setTitle("Send to Telegram")
                .setMessage(p.animated
                        ? "Telegram can't import animated WebP packs directly. The stickers will be sent as files to a chat you pick (try Saved Messages); they still play there and you can forward them."
                        : "This Telegram version can't import packs, so the stickers will be sent as files to a chat you pick.")
                .setPositiveButton("Send", (d, w) -> {
                    Intent s = new Intent(Intent.ACTION_SEND_MULTIPLE);
                    s.setType("image/webp");
                    s.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
                    s.setPackage(pkg);
                    s.setClipData(clip(uris));
                    s.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    try { a.startActivity(s); } catch (ActivityNotFoundException e) { Ui.toast(a, "Couldn't open Telegram."); }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    // ---------- any app ----------

    public static void share(Activity a, Store.Sticker s) {
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("image/webp");
        Uri u = StickerProvider.shareUri(s.id);
        i.putExtra(Intent.EXTRA_STREAM, u);
        i.setClipData(ClipData.newRawUri("sticker", u));
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        Intent ch = Intent.createChooser(i, "Send sticker");
        ch.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        a.startActivity(ch);
    }

    /** Lets the receiving app read every file in the list. */
    private static ClipData clip(List<Parcelable> uris) {
        ClipData cd = ClipData.newRawUri("stickers", (Uri) uris.get(0));
        for (int i = 1; i < uris.size(); i++) cd.addItem(new ClipData.Item((Uri) uris.get(i)));
        return cd;
    }
}
