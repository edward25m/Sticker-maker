package com.edward.stickermaker;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.icu.text.BreakIterator;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;

import java.util.ArrayList;
import java.util.List;

/** Small pop-ups used on several screens. */
public final class Dialogs {
    private Dialogs() {}

    public interface Text { void got(String s); }

    public static EditText field(Context c, String hint, String value) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setText(value == null ? "" : value);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        e.setTextColor(Ui.TEXT);
        e.setHintTextColor(Ui.MUTED);
        return e;
    }

    public static void ask(Activity a, String title, String hint, String value, Text t) { ask(a, title, hint, value, t, null); }

    public static void ask(Activity a, String title, String hint, String value, Text t, Runnable cancelled) {
        LinearLayout box = Ui.vbox(a);
        int p = Ui.dp(a, 20);
        box.setPadding(p, Ui.dp(a, 8), p, 0);
        EditText e = field(a, hint, value);
        box.addView(e, Ui.lp(-1, -2));
        new AlertDialog.Builder(a).setTitle(title).setView(box)
                .setPositiveButton("OK", (d, w) -> t.got(e.getText().toString().trim()))
                .setNegativeButton("Cancel", (d, w) -> { if (cancelled != null) cancelled.run(); })
                .setOnCancelListener(d -> { if (cancelled != null) cancelled.run(); }).show();
    }

    /** Keeps up to 3 emojis from whatever was typed (spaces optional). Default 😀. */
    public static String emojis(String in) {
        List<String> out = new ArrayList<>();
        BreakIterator it = BreakIterator.getCharacterInstance();
        it.setText(in);
        int start = it.first();
        for (int end = it.next(); end != BreakIterator.DONE && out.size() < 3; start = end, end = it.next()) {
            String g = in.substring(start, end);
            if (g.trim().isEmpty() || g.trim().equals(",")) continue;
            int cp = g.codePointAt(0);
            if ((cp < 0x200 && g.indexOf('\u20E3') < 0) || (Character.isLetterOrDigit(cp) && cp < 0x1F000)) continue; // skip letters and punctuation
            out.add(g);
        }
        if (out.isEmpty()) out.add("😀");
        return String.join(" ", out);
    }

    /** Adds stickers to a pack the user picks (or a new one). Moving and still stickers can't share a pack. */
    public static void addToPack(Activity a, List<Store.Sticker> list, Runnable done) {
        Store st = Store.get(a);
        boolean anyAnim = false, anyStill = false;
        for (Store.Sticker s : list) { if (s.animated) anyAnim = true; else anyStill = true; }
        if (anyAnim && anyStill) { // WhatsApp keeps the two kinds in separate packs, so ask twice
            List<Store.Sticker> still = new ArrayList<>(), moving = new ArrayList<>();
            for (Store.Sticker s : list) (s.animated ? moving : still).add(s);
            addToPack(a, still, () -> addToPack(a, moving, done));
            return;
        }
        final boolean kindAnim = anyAnim;
        List<Store.Pack> fits = new ArrayList<>();
        for (Store.Pack p : st.packs) if (p.animated == kindAnim) fits.add(p);
        List<String> labels = new ArrayList<>();
        for (Store.Pack p : fits) labels.add(p.name + "  (" + p.ids.size() + "/" + Store.PACK_MAX + ")");
        labels.add("＋ New " + (kindAnim ? "animated" : "still") + " pack…");
        new AlertDialog.Builder(a)
                .setTitle("Add " + (list.size() > 1 ? list.size() + (kindAnim ? " moving stickers" : " still stickers") : (kindAnim ? "moving sticker" : "still sticker")) + " to a pack")
                .setItems(labels.toArray(new String[0]), (d, which) -> {
                    if (which == fits.size()) {
                        ask(a, "New pack", "Pack name", kindAnim ? "Animated stickers" : "My stickers", name -> {
                            if (name.isEmpty()) name = "My stickers";
                            Store.Pack p = st.newPack(name.length() > 120 ? name.substring(0, 120) : name, kindAnim);
                            put(a, p, list);
                            if (done != null) done.run();
                        }, done);
                    } else {
                        put(a, fits.get(which), list);
                        if (done != null) done.run();
                    }
                })
                .setNegativeButton("Not now", (d, w) -> { if (done != null) done.run(); })
                .setOnCancelListener(d -> { if (done != null) done.run(); })
                .show();
    }

    private static void put(Activity a, Store.Pack p, List<Store.Sticker> list) {
        Store st = Store.get(a);
        int added = 0, skipped = 0, full = 0;
        synchronized (st) {
            for (Store.Sticker s : list) {
                if (s.animated != p.animated) { skipped++; continue; }
                if (p.ids.contains(s.id)) continue;
                if (p.ids.size() >= Store.PACK_MAX) { full++; continue; }
                p.ids.add(s.id);
                added++;
            }
            st.touch(p);
        }
        Exporter.makeTray(a, p);
        String msg = added + " added to \"" + p.name + "\"";
        if (full > 0) msg += ". " + full + " didn't fit (a pack holds " + Store.PACK_MAX + ")";
        if (skipped > 0) msg += ". " + skipped + " skipped (wrong kind)";
        if (p.ids.size() < Store.PACK_MIN) msg += ". Add " + (Store.PACK_MIN - p.ids.size()) + " more before it can go to WhatsApp";
        Ui.toast(a, msg + ".");
    }
}
