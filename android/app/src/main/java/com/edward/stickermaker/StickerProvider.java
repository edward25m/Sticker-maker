package com.edward.stickermaker;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;
import java.util.ArrayList;
import java.util.List;

/**
 * How WhatsApp reads our packs (same layout as WhatsApp's official sample), and how other apps
 * like Telegram are handed sticker files.
 */
public class StickerProvider extends ContentProvider {
    public static final String AUTHORITY = "com.edward.stickermaker.stickercontentprovider";

    @Override public boolean onCreate() { return true; }

    private Store store() { return Store.get(getContext()); }

    /** content:// link for a sticker file, for sharing. */
    public static Uri shareUri(String stickerId) {
        return new Uri.Builder().scheme("content").authority(AUTHORITY).appendPath("share").appendPath(stickerId + ".webp").build();
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        List<String> seg = uri.getPathSegments();
        if (seg.isEmpty()) return null;
        switch (seg.get(0)) {
            case "metadata": {
                List<Store.Pack> list = new ArrayList<>();
                if (seg.size() >= 2) { Store.Pack p = store().pack(seg.get(1)); if (p != null) list.add(p); }
                else list.addAll(store().packs);
                return packCursor(list);
            }
            case "stickers": {
                Store.Pack p = seg.size() >= 2 ? store().pack(seg.get(1)) : null;
                MatrixCursor c = new MatrixCursor(new String[]{"sticker_file_name", "sticker_emoji", "sticker_accessibility_text"});
                if (p != null) for (Store.Sticker s : store().stickersOf(p))
                    c.addRow(new Object[]{s.id + ".webp", String.join(",", s.emojiList()), s.name.isEmpty() ? "sticker" : cut(s.name, 120)});
                return c;
            }
            case "share": {
                File f = shareFile(seg);
                MatrixCursor c = new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE});
                if (f != null && f.exists()) c.addRow(new Object[]{f.getName(), f.length()});
                return c;
            }
        }
        return null;
    }

    /** WhatsApp refuses names over about 125 letters. */
    private static String cut(String s, int max) { return s.length() > max ? s.substring(0, max) : s; }

    private Cursor packCursor(List<Store.Pack> packs) {
        MatrixCursor c = new MatrixCursor(new String[]{
                "sticker_pack_identifier", "sticker_pack_name", "sticker_pack_publisher", "sticker_pack_icon",
                "android_play_store_link", "ios_app_download_link", "sticker_pack_publisher_email",
                "sticker_pack_publisher_website", "sticker_pack_privacy_policy_website", "sticker_pack_license_agreement_website",
                "image_data_version", "whatsapp_will_not_cache_stickers", "animated_sticker_pack"});
        for (Store.Pack p : packs) {
            c.addRow(new Object[]{p.id, cut(p.name, 120), p.publisher.isEmpty() ? "Me" : cut(p.publisher, 120), "tray_" + p.id + ".png",
                    "", "", "", "", "", "", String.valueOf(p.version), 0, p.animated ? 1 : 0});
        }
        return c;
    }

    @Override public AssetFileDescriptor openAssetFile(Uri uri, String mode) throws FileNotFoundException {
        List<String> seg = uri.getPathSegments();
        if (seg.size() == 3 && seg.get(0).equals("stickers_asset")) {
            String packId = seg.get(1), name = seg.get(2);
            File f;
            if (name.equals("tray_" + packId + ".png")) {
                f = store().trayFile(packId);
                if (!f.exists()) { Store.Pack p = store().pack(packId); if (p != null) Exporter.makeTray(getContext(), p); }
            } else {
                f = safe(store().folder("stickers"), name);
            }
            if (f == null || !f.exists()) throw new FileNotFoundException(name);
            return new AssetFileDescriptor(ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY), 0, f.length());
        }
        if (seg.size() == 2 && seg.get(0).equals("share")) {
            File f = shareFile(seg);
            if (f == null || !f.exists()) throw new FileNotFoundException();
            return new AssetFileDescriptor(ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY), 0, f.length());
        }
        throw new FileNotFoundException(uri.toString());
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        AssetFileDescriptor a = openAssetFile(uri, mode);
        return a.getParcelFileDescriptor();
    }

    private File shareFile(List<String> seg) {
        return seg.size() == 2 ? safe(store().folder("stickers"), seg.get(1)) : null;
    }

    /** Only plain file names inside our own folder. */
    private static File safe(File dir, String name) {
        if (name == null || name.contains("/") || name.contains("\\") || name.startsWith(".")) return null;
        return new File(dir, name);
    }

    @Override public String getType(Uri uri) {
        String p = uri.getLastPathSegment();
        if (p == null) return null;
        if (p.endsWith(".webp")) return "image/webp";
        if (p.endsWith(".png")) return "image/png";
        List<String> seg = uri.getPathSegments();
        if (!seg.isEmpty() && seg.get(0).equals("metadata")) return "vnd.android.cursor.dir/vnd." + AUTHORITY + ".metadata";
        if (!seg.isEmpty() && seg.get(0).equals("stickers")) return "vnd.android.cursor.dir/vnd." + AUTHORITY + ".stickers";
        return null;
    }

    @Override public Uri insert(Uri uri, ContentValues v) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String s, String[] a) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { throw new UnsupportedOperationException(); }
}
