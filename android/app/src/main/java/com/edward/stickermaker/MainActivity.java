package com.edward.stickermaker;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Home screen: all stickers (search, favourites, select many) and all packs. */
public class MainActivity extends Activity {
    public static final String EXTRA_IMPORT = "import_uris";
    private static final int REQ_PICK_ONE = 1, REQ_PICK_MANY = 2, REQ_EDIT = 3, REQ_BACKUP = 4, REQ_RESTORE = 5, REQ_PACK = 6;

    private final Handler main = new Handler(Looper.getMainLooper());
    private int tab = 0, filter = 0;
    private String query = "";
    private final Set<String> selected = new HashSet<>();
    private List<Store.Sticker> shown = new ArrayList<>();

    private LinearLayout root, body, selBar;
    private TextView selLabel;
    private StickerAdapter adapter;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Ui.load(this);
        Ui.styleBars(this);
        build();
        handleImport(getIntent());
        cleanLeftovers();
        repairOld();
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        handleImport(i);
    }

    @Override protected void onResume() {
        super.onResume();
        refresh();
    }

    @Override public void onBackPressed() {
        if (!selected.isEmpty()) { selected.clear(); refresh(); return; }
        super.onBackPressed();
    }

    // ---------- layout ----------

    private void build() {
        root = Ui.vbox(this);
        root.setBackgroundColor(Ui.BG);
        root.setFitsSystemWindows(true);

        LinearLayout top = Ui.hbox(this);
        top.setPadding(Ui.dp(this, 20), Ui.dp(this, 14), Ui.dp(this, 8), Ui.dp(this, 6));
        top.addView(Ui.bold(this, "Sticker Maker", 24, Ui.TEXT), Ui.lp(0, -2, 1));
        TextView menu = Ui.bold(this, "⋮", 24, Ui.TEXT);
        menu.setPadding(Ui.dp(this, 14), Ui.dp(this, 4), Ui.dp(this, 14), Ui.dp(this, 4));
        menu.setOnClickListener(v -> menu());
        top.addView(menu);
        root.addView(top);

        LinearLayout tabs = Ui.hbox(this);
        tabs.setTag("tabs");
        tabs.setPadding(Ui.dp(this, 16), Ui.dp(this, 4), Ui.dp(this, 16), Ui.dp(this, 8));
        root.addView(tabs);

        selBar = Ui.hbox(this);
        selBar.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 8));
        selBar.setBackgroundColor(Ui.CARD2);
        selLabel = Ui.bold(this, "", 15, Ui.TEXT);
        selBar.addView(selLabel, Ui.lp(0, -2, 1));
        selBar.addView(Ui.button(this, "Add to pack", true, v -> Dialogs.addToPack(this, picked(), () -> { selected.clear(); refresh(); })));
        selBar.addView(Ui.button(this, "Delete", false, v -> confirmDelete(picked())), Ui.margins(Ui.lp(-2, -2), this, 8, 0, 0, 0));
        selBar.addView(Ui.button(this, "✕", false, v -> { selected.clear(); refresh(); }), Ui.margins(Ui.lp(-2, -2), this, 8, 0, 0, 0));
        selBar.setVisibility(View.GONE);
        root.addView(selBar, Ui.lp(-1, -2));

        body = Ui.vbox(this);
        FrameLayout frame = new FrameLayout(this);
        frame.addView(body, new FrameLayout.LayoutParams(-1, -1));
        TextView add = Ui.bold(this, "＋  Add stickers", 16, 0xFFFFFFFF);
        add.setGravity(Gravity.CENTER);
        add.setPadding(Ui.dp(this, 22), Ui.dp(this, 15), Ui.dp(this, 22), Ui.dp(this, 15));
        Ui.clickable(add, Ui.ACCENT, 28);
        add.setElevation(Ui.dp(this, 6));
        add.setOnClickListener(v -> addMenu());
        FrameLayout.LayoutParams ap = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
        ap.setMargins(0, 0, Ui.dp(this, 18), Ui.dp(this, 18));
        frame.addView(add, ap);
        root.addView(frame, Ui.lp(-1, 0, 1));
        setContentView(root);
    }

    private void refresh() {
        LinearLayout tabs = root.findViewWithTag("tabs");
        tabs.removeAllViews();
        Store st = Store.get(this);
        tabs.addView(Ui.chip(this, "Stickers  " + st.stickers.size(), tab == 0, v -> { tab = 0; selected.clear(); refresh(); }),
                Ui.margins(Ui.lp(-2, -2), this, 0, 0, 8, 0));
        tabs.addView(Ui.chip(this, "Packs  " + st.packs.size(), tab == 1, v -> { tab = 1; selected.clear(); refresh(); }));
        selBar.setVisibility(selected.isEmpty() ? View.GONE : View.VISIBLE);
        selLabel.setText(selected.size() + " selected");
        if (tab == 0) stickersTab(); else packsTab();
    }

    // ---------- stickers tab ----------

    private GridView grid;
    private EditText search;

    private void stickersTab() {
        if (grid == null || grid.getParent() != body) {
            body.removeAllViews();
            search = new EditText(this);
            search.setHint("Search by name or emoji");
            search.setSingleLine(true);
            search.setText(query);
            search.setTextColor(Ui.TEXT);
            search.setHintTextColor(Ui.MUTED);
            search.setBackground(Ui.card(this));
            search.setPadding(Ui.dp(this, 14), Ui.dp(this, 11), Ui.dp(this, 14), Ui.dp(this, 11));
            search.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
                @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
                @Override public void afterTextChanged(Editable e) { query = e.toString(); fill(); }
            });
            body.addView(search, Ui.margins(Ui.lp(-1, -2), this, 16, 0, 16, 8));
            LinearLayout filters = Ui.hbox(this);
            filters.setTag("filters");
            filters.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), Ui.dp(this, 6));
            body.addView(filters);
            grid = new GridView(this);
            grid.setNumColumns(GridView.AUTO_FIT);
            grid.setColumnWidth(Ui.dp(this, 100));
            grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
            grid.setHorizontalSpacing(Ui.dp(this, 8));
            grid.setVerticalSpacing(Ui.dp(this, 8));
            grid.setPadding(Ui.dp(this, 12), Ui.dp(this, 4), Ui.dp(this, 12), Ui.dp(this, 90));
            grid.setClipToPadding(false);
            grid.setSelector(new android.graphics.drawable.ColorDrawable(0));
            adapter = new StickerAdapter();
            grid.setAdapter(adapter);
            grid.setOnItemClickListener((p, v, pos, id) -> {
                Store.Sticker s = shown.get(pos);
                if (!selected.isEmpty()) toggleSel(s); else detail(s);
            });
            grid.setOnItemLongClickListener((p, v, pos, id) -> { toggleSel(shown.get(pos)); return true; });
            body.addView(grid, Ui.lp(-1, 0, 1));
        }
        LinearLayout filters = body.findViewWithTag("filters");
        filters.removeAllViews();
        String[] names = {"All", "★ Favourites", "Animated", "Still"};
        for (int i = 0; i < names.length; i++) {
            final int k = i;
            filters.addView(Ui.chip(this, names[i], filter == i, v -> { filter = k; refresh(); }), Ui.margins(Ui.lp(-2, -2), this, 0, 0, 6, 0));
        }
        fill();
    }

    private void fill() {
        shown = Store.get(this).search(query, filter);
        adapter.notifyDataSetChanged();
        View old = body.findViewWithTag("empty");
        if (old != null) body.removeView(old);
        if (shown.isEmpty()) {
            TextView e = Ui.text(this, Store.get(this).stickers.isEmpty()
                    ? "No stickers yet.\n\nSave a sticker from a TikTok comment (press and hold it, then Save), then tap \"Add stickers\". You can also share a picture, GIF or short video straight to Sticker Maker from any app."
                    : "Nothing matches.", 15, Ui.MUTED);
            e.setTag("empty");
            e.setGravity(Gravity.CENTER);
            e.setLineSpacing(0, 1.25f);
            e.setPadding(Ui.dp(this, 32), Ui.dp(this, 40), Ui.dp(this, 32), 0);
            body.addView(e, 2, Ui.lp(-1, -2));
        }
    }

    private void toggleSel(Store.Sticker s) {
        if (!selected.remove(s.id)) selected.add(s.id);
        selBar.setVisibility(selected.isEmpty() ? View.GONE : View.VISIBLE);
        selLabel.setText(selected.size() + " selected");
        adapter.notifyDataSetChanged();
    }

    private List<Store.Sticker> picked() {
        List<Store.Sticker> out = new ArrayList<>();
        for (String id : selected) { Store.Sticker s = Store.get(this).sticker(id); if (s != null) out.add(s); }
        return out;
    }

    static final class SquareImage extends ImageView {
        SquareImage(Context c) { super(c); }
        @Override protected void onMeasure(int w, int h) { super.onMeasure(w, w); }
    }

    private final class StickerAdapter extends BaseAdapter {
        @Override public int getCount() { return shown.size(); }
        @Override public Object getItem(int p) { return shown.get(p); }
        @Override public long getItemId(int p) { return p; }

        @Override public View getView(int pos, View v, ViewGroup parent) {
            FrameLayout cell = (FrameLayout) v;
            if (cell == null) {
                cell = new FrameLayout(MainActivity.this);
                SquareImage iv = new SquareImage(MainActivity.this);
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                int p = Ui.dp(MainActivity.this, 8);
                iv.setPadding(p, p, p, p);
                cell.addView(iv, new FrameLayout.LayoutParams(-1, -2));
                TextView badge = Ui.bold(MainActivity.this, "", 11, Ui.MUTED);
                FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
                bp.setMargins(0, Ui.dp(MainActivity.this, 4), Ui.dp(MainActivity.this, 6), 0);
                cell.addView(badge, bp);
            }
            Store.Sticker s = shown.get(pos);
            boolean sel = selected.contains(s.id);
            android.graphics.drawable.GradientDrawable bg = Ui.card(MainActivity.this);
            if (sel) bg.setStroke(Ui.dp(MainActivity.this, 3), Ui.ACCENT);
            cell.setBackground(bg);
            Thumbs.load((ImageView) cell.getChildAt(0), s, true);
            ((TextView) cell.getChildAt(1)).setText((sel ? "✓ " : "") + (s.fav ? "★" : "") + (s.animated ? " ▶" : ""));
            ((TextView) cell.getChildAt(1)).setTextColor(sel ? Ui.ACCENT : Ui.MUTED);
            return cell;
        }
    }

    // ---------- sticker detail ----------

    private void detail(Store.Sticker s) {
        LinearLayout box = Ui.vbox(this);
        int p = Ui.dp(this, 18);
        box.setPadding(p, p, p, Ui.dp(this, 6));
        ImageView iv = new ImageView(this);
        iv.setBackground(Ui.round(this, Ui.CARD2, 16));
        iv.setPadding(p, p, p, p);
        Thumbs.load(iv, s, true);
        box.addView(iv, Ui.lp(-1, Ui.dp(this, 220)));
        TextView name = Ui.bold(this, (s.name.isEmpty() ? "Untitled" : s.name) + "   " + String.join(" ", s.emojiList()), 17, Ui.TEXT);
        box.addView(name, Ui.margins(Ui.lp(-1, -2), this, 0, 12, 0, 2));
        List<Store.Pack> in = Store.get(this).packsWith(s.id);
        StringBuilder sb = new StringBuilder((s.animated ? "Animated" : "Still") + " · " + Ui.size(s.size));
        if (!in.isEmpty()) { sb.append(" · In: "); for (int i = 0; i < in.size(); i++) sb.append(i > 0 ? ", " : "").append(in.get(i).name); }
        box.addView(Ui.text(this, sb.toString(), 13, Ui.MUTED));

        AlertDialog[] dlg = new AlertDialog[1];
        LinearLayout r1 = Ui.hbox(this), r2 = Ui.hbox(this);
        r1.addView(Ui.button(this, s.fav ? "★ Favourite" : "☆ Favourite", s.fav, v -> {
            s.fav = !s.fav; Store.get(this).save(); dlg[0].dismiss(); refresh();
        }), Ui.lp(0, -2, 1));
        r1.addView(Ui.button(this, "Add to pack", false, v -> { dlg[0].dismiss(); Dialogs.addToPack(this, java.util.Collections.singletonList(s), this::refresh); }),
                Ui.margins(Ui.lp(0, -2, 1), this, 8, 0, 0, 0));
        r1.addView(Ui.button(this, "Send", false, v -> Apps.share(this, s)), Ui.margins(Ui.lp(0, -2, 1), this, 8, 0, 0, 0));
        r2.addView(Ui.button(this, "Edit", false, v -> {
            dlg[0].dismiss();
            startActivityForResult(new Intent(this, EditorActivity.class).putExtra(EditorActivity.EXTRA_ID, s.id), REQ_EDIT);
        }), Ui.lp(0, -2, 1));
        r2.addView(Ui.button(this, "Name & emojis", false, v -> { dlg[0].dismiss(); rename(s); }), Ui.margins(Ui.lp(0, -2, 1), this, 8, 0, 0, 0));
        r2.addView(Ui.button(this, "Delete", false, v -> { dlg[0].dismiss(); confirmDelete(java.util.Collections.singletonList(s)); }),
                Ui.margins(Ui.lp(0, -2, 1), this, 8, 0, 0, 0));
        box.addView(r1, Ui.margins(Ui.lp(-1, -2), this, 0, 14, 0, 0));
        box.addView(r2, Ui.margins(Ui.lp(-1, -2), this, 0, 8, 0, 0));
        dlg[0] = new AlertDialog.Builder(this).setView(box).setNegativeButton("Close", null).show();
    }

    private void rename(Store.Sticker s) {
        LinearLayout box = Ui.vbox(this);
        int p = Ui.dp(this, 20);
        box.setPadding(p, Ui.dp(this, 8), p, 0);
        EditText name = Dialogs.field(this, "Name or search words", s.name);
        EditText emo = Dialogs.field(this, "Up to 3 emojis", s.emojis);
        box.addView(name, Ui.lp(-1, -2));
        box.addView(emo, Ui.margins(Ui.lp(-1, -2), this, 0, 10, 0, 0));
        new AlertDialog.Builder(this).setTitle("Name & emojis").setView(box)
                .setPositiveButton("Save", (d, w) -> {
                    Store st = Store.get(this);
                    s.name = name.getText().toString().trim();
                    s.emojis = Dialogs.emojis(emo.getText().toString());
                    for (Store.Pack pk : st.packsWith(s.id)) st.touch(pk);
                    st.save();
                    refresh();
                })
                .setNegativeButton("Cancel", null).show();
    }

    private void confirmDelete(List<Store.Sticker> list) {
        if (list.isEmpty()) return;
        new AlertDialog.Builder(this)
                .setMessage(list.size() == 1 ? "Delete this sticker? It will also leave any packs it's in." : "Delete " + list.size() + " stickers? They will also leave any packs they're in.")
                .setPositiveButton("Delete", (d, w) -> {
                    Store st = Store.get(this);
                    for (Store.Sticker s : list) st.deleteSticker(s.id);
                    for (Store.Pack p : st.packs) Exporter.makeTray(this, p);
                    selected.clear();
                    refresh();
                })
                .setNegativeButton("Cancel", null).show();
    }

    // ---------- packs tab ----------

    private void packsTab() {
        grid = null;
        body.removeAllViews();
        Store st = Store.get(this);
        ListView lv = new ListView(this);
        lv.setDivider(null);
        lv.setPadding(Ui.dp(this, 14), 0, Ui.dp(this, 14), Ui.dp(this, 90));
        lv.setClipToPadding(false);
        lv.setSelector(new android.graphics.drawable.ColorDrawable(0));
        List<Store.Pack> packs = new ArrayList<>(st.packs);
        lv.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return packs.size() + 1; }
            @Override public Object getItem(int p) { return null; }
            @Override public long getItemId(int p) { return p; }
            @Override public View getView(int pos, View v, ViewGroup parent) {
                LinearLayout card = Ui.hbox(MainActivity.this);
                int pd = Ui.dp(MainActivity.this, 14);
                card.setPadding(pd, pd, pd, pd);
                card.setBackground(Ui.card(MainActivity.this));
                ListView.LayoutParams lp = new ListView.LayoutParams(-1, -2);
                card.setLayoutParams(lp);
                if (pos == packs.size()) {
                    TextView t = Ui.bold(MainActivity.this, "＋  New pack", 16, Ui.ACCENT);
                    card.setGravity(Gravity.CENTER);
                    card.addView(t);
                    card.setOnClickListener(x -> newPack());
                    return wrap(card);
                }
                Store.Pack p = packs.get(pos);
                ImageView icon = new ImageView(MainActivity.this);
                java.io.File tray = st.trayFile(p.id);
                if (!tray.exists()) Exporter.makeTray(MainActivity.this, p);
                if (tray.exists()) icon.setImageURI(Uri.fromFile(tray));
                icon.setBackground(Ui.round(MainActivity.this, Ui.CARD2, 12));
                card.addView(icon, Ui.lp(Ui.dp(MainActivity.this, 56), Ui.dp(MainActivity.this, 56)));
                LinearLayout col = Ui.vbox(MainActivity.this);
                col.addView(Ui.bold(MainActivity.this, p.name, 16, Ui.TEXT));
                int n = st.stickersOf(p).size();
                TextView sub = Ui.text(MainActivity.this, (p.animated ? "Animated" : "Still") + " · " + n + "/" + Store.PACK_MAX
                        + (n < Store.PACK_MIN ? " · needs " + (Store.PACK_MIN - n) + " more" : ""), 13, n < Store.PACK_MIN ? Ui.WARN : Ui.MUTED);
                col.addView(sub, Ui.margins(Ui.lp(-2, -2), MainActivity.this, 0, 4, 0, 0));
                card.addView(col, Ui.margins(Ui.lp(0, -2, 1), MainActivity.this, 14, 0, 0, 0));
                card.setOnClickListener(x -> startActivityForResult(new Intent(MainActivity.this, PackActivity.class).putExtra(PackActivity.EXTRA_ID, p.id), REQ_PACK));
                return wrap(card);
            }
        });
        body.addView(lv, Ui.lp(-1, -1));
    }

    private View wrap(View card) {
        LinearLayout w = Ui.vbox(this);
        w.setPadding(0, Ui.dp(this, 5), 0, Ui.dp(this, 5));
        w.addView(card, Ui.lp(-1, -2));
        return w;
    }

    private void newPack() {
        new AlertDialog.Builder(this).setTitle("What kind of pack?")
                .setItems(new String[]{"Still stickers", "Animated stickers"}, (d, which) ->
                        Dialogs.ask(this, "New pack", "Pack name", which == 1 ? "Animated stickers" : "My stickers", name -> {
                            Store.Pack p = Store.get(this).newPack(name.isEmpty() ? "My stickers" : name, which == 1);
                            startActivityForResult(new Intent(this, PackActivity.class).putExtra(PackActivity.EXTRA_ID, p.id), REQ_PACK);
                        }))
                .show();
    }

    // ---------- adding ----------

    private void addMenu() {
        new AlertDialog.Builder(this).setTitle("Add stickers")
                .setItems(new String[]{"Make one (crop, trim, cut out, caption)", "Import many at once (no editing)", "How do I save TikTok stickers?"}, (d, w) -> {
                    if (w == 2) { tiktokHelp(); return; }
                    Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                    i.setType("*/*");
                    i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"});
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    if (w == 1) i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                    try { startActivityForResult(Intent.createChooser(i, "Pick stickers"), w == 0 ? REQ_PICK_ONE : REQ_PICK_MANY); }
                    catch (Exception e) { Ui.toast(this, "No gallery or file app found."); }
                }).show();
    }

    private void tiktokHelp() {
        new AlertDialog.Builder(this).setTitle("Saving TikTok stickers")
                .setMessage("1. In TikTok comments, press and hold a sticker and tap Save (or Add to favourites, then save from there).\n\n"
                        + "2. It goes to your gallery. Come back here, tap Add stickers and pick it, or open it in Gallery, tap Share and choose Sticker Maker.\n\n"
                        + "3. GIFs, animated WebP stickers and short videos become animated stickers; pictures become still ones.\n\n"
                        + "WhatsApp packs need 3 to 30 stickers, and moving and still stickers go in separate packs.")
                .setPositiveButton("OK", null).show();
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null) { refresh(); return; }
        if (req == REQ_PICK_ONE && data.getData() != null) {
            Intent e = new Intent(this, EditorActivity.class).putExtra(EditorActivity.EXTRA_URI, data.getData());
            e.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            e.setClipData(ClipData.newRawUri("pick", data.getData()));
            startActivityForResult(e, REQ_EDIT);
        } else if (req == REQ_PICK_MANY) {
            ArrayList<Uri> uris = new ArrayList<>();
            if (data.getClipData() != null) for (int i = 0; i < data.getClipData().getItemCount(); i++) uris.add(data.getClipData().getItemAt(i).getUri());
            else if (data.getData() != null) uris.add(data.getData());
            batchImport(uris);
        } else if (req == REQ_BACKUP && data.getData() != null) {
            runTask("Saving backup…", () -> "Backup saved (" + Backup.save(this, data.getData()) + " files).");
        } else if (req == REQ_RESTORE && data.getData() != null) {
            runTask("Restoring…", () -> {
                int[] r = Backup.restore(this, data.getData());
                return "Restored " + r[0] + " stickers and " + r[1] + " packs. Things you already had were kept.";
            });
        }
        refresh();
    }

    private void handleImport(Intent i) {
        if (i == null) return;
        ArrayList<Uri> uris = i.getParcelableArrayListExtra(EXTRA_IMPORT);
        if (uris == null || uris.isEmpty()) return;
        i.removeExtra(EXTRA_IMPORT);
        batchImport(uris);
    }

    /** Half-finished files from an app that was closed mid-way. */
    private void cleanLeftovers() {
        new Thread(() -> {
            long old = System.currentTimeMillis() - 24 * 3600_000L;
            for (java.io.File dir : new java.io.File[]{new java.io.File(getCacheDir(), "incoming"), getCacheDir()}) {
                java.io.File[] l = dir.listFiles();
                if (l != null) for (java.io.File f : l) if (f.isFile() && f.lastModified() < old) f.delete();
            }
        }).start();
    }

    private static boolean repairing;

    /** The first version could put green flashes in stickers made from GIFs: make those again from their originals, once. */
    private void repairOld() {
        if (repairing) return;
        List<Store.Sticker> list = Library.needRepair(this);
        if (list.isEmpty()) return;
        repairing = true;
        android.content.Context app = getApplicationContext();
        AlertDialog dlg = new AlertDialog.Builder(this).setMessage("Improving your moving stickers…").setCancelable(false).show();
        new Thread(() -> {
            int ok = 0;
            boolean inPack = false;
            for (int i = 0; i < list.size(); i++) {
                Store.Sticker s = list.get(i);
                String msg = "Improving your moving stickers… " + (i + 1) + " of " + list.size();
                main.post(() -> dlg.setMessage(msg));
                try {
                    Library.repair(app, s);
                    ok++;
                    inPack |= !Store.get(app).packsWith(s.id).isEmpty();
                } catch (Throwable e) {
                    s.engine = Library.ENGINE; // leave it as it was, and don't try again at every start
                    Store.get(app).save();
                }
            }
            repairing = false;
            final int n = ok;
            final boolean packs = inPack;
            main.post(() -> {
                Ui.dismiss(dlg);
                if (Ui.gone(this)) return;
                refresh();
                if (n > 0) new AlertDialog.Builder(this).setTitle("Stickers updated")
                        .setMessage(n + (n == 1 ? " moving sticker was" : " moving stickers were") + " made again from the original GIF, with colour flashes fixed."
                                + (packs ? " Open your packs and tap Add to WhatsApp again so WhatsApp gets the new ones." : ""))
                        .setPositiveButton("OK", null).show();
            });
        }, "repair").start();
    }

    private void batchImport(List<Uri> uris) {
        if (uris.isEmpty()) return;
        LinearLayout box = Ui.vbox(this);
        int p = Ui.dp(this, 20);
        box.setPadding(p, p, p, p);
        TextView label = Ui.text(this, "Importing…", 15, Ui.TEXT);
        ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(uris.size());
        box.addView(label);
        box.addView(bar, Ui.margins(Ui.lp(-1, -2), this, 0, 10, 0, 0));
        AlertDialog dlg = new AlertDialog.Builder(this).setView(box).setCancelable(false).show();
        new Thread(() -> {
            List<Store.Sticker> added = new ArrayList<>();
            int dupes = 0, failed = 0;
            String lastErr = null;
            for (int k = 0; k < uris.size(); k++) {
                final int n = k + 1;
                main.post(() -> { label.setText("Importing " + n + " of " + uris.size() + "…"); bar.setProgress(n - 1); });
                try {
                    Store.Sticker s = Library.quick(getApplicationContext(), uris.get(k));
                    if (s == null) dupes++; else added.add(s);
                } catch (Throwable e) {
                    failed++;
                    lastErr = e instanceof OutOfMemoryError ? "too big" : e.getMessage();
                }
            }
            final int d = dupes, f = failed;
            final String le = lastErr;
            main.post(() -> {
                Ui.dismiss(dlg);
                if (Ui.gone(this)) return;
                refresh();
                String msg = "Added " + added.size() + ".";
                if (d > 0) msg += " Skipped " + d + " you already had.";
                if (f > 0) msg += " " + f + " couldn't be made" + (le != null ? " (" + le + ")" : "") + ".";
                new AlertDialog.Builder(this).setTitle("Import finished").setMessage(msg)
                        .setPositiveButton(added.isEmpty() ? "OK" : "Add to a pack", (x, y) -> { if (!added.isEmpty()) Dialogs.addToPack(this, added, this::refresh); })
                        .setNegativeButton(added.isEmpty() ? null : "Not now", null).show();
            });
        }, "import").start();
    }

    // ---------- menu ----------

    private void menu() {
        new AlertDialog.Builder(this)
                .setItems(new String[]{"Back up everything to a file", "Restore from a backup file", "Your name on packs (" + Store.get(this).publisher + ")",
                        "Check for updates (uses internet)", "About"}, (d, w) -> {
                    if (w == 0) {
                        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                        i.addCategory(Intent.CATEGORY_OPENABLE);
                        i.setType("application/zip");
                        i.putExtra(Intent.EXTRA_TITLE, "StickerMaker-backup-" + new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(new java.util.Date()) + ".zip");
                        startActivityForResult(i, REQ_BACKUP);
                    } else if (w == 1) {
                        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                        i.addCategory(Intent.CATEGORY_OPENABLE);
                        i.setType("*/*");
                        startActivityForResult(i, REQ_RESTORE);
                    } else if (w == 2) {
                        Dialogs.ask(this, "Your name on packs", "Shown in WhatsApp under each pack", Store.get(this).publisher, name -> {
                            Store st = Store.get(this);
                            st.publisher = name.isEmpty() ? "Me" : name;
                            for (Store.Pack p : st.packs) { p.publisher = st.publisher; st.touch(p); }
                            st.save();
                        });
                    } else if (w == 3) {
                        Updater.check(this, false);
                    } else {
                        new AlertDialog.Builder(this).setTitle("Sticker Maker " + Updater.currentVersion(this))
                                .setMessage("Everything stays on your phone. The only time the app uses the internet is when you tap Check for updates.")
                                .setPositiveButton("OK", null).show();
                    }
                }).show();
    }

    private interface Job { String run() throws Exception; }

    private void runTask(String title, Job job) {
        AlertDialog dlg = new AlertDialog.Builder(this).setMessage(title).setCancelable(false).show();
        new Thread(() -> {
            String msg;
            try { msg = job.run(); } catch (Throwable e) { msg = "Failed: " + e.getMessage(); }
            final String m = msg;
            main.post(() -> {
                Ui.dismiss(dlg);
                if (Ui.gone(this)) return;
                refresh();
                repairOld(); // a restored backup can bring back stickers from the first version
                new AlertDialog.Builder(this).setMessage(m).setPositiveButton("OK", null).show();
            });
        }).start();
    }
}
