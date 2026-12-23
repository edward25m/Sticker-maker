package com.edward.stickermaker;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** One pack: its stickers, and the buttons to send it to WhatsApp or Telegram. */
public class PackActivity extends Activity {
    public static final String EXTRA_ID = "id";

    private Store.Pack pack;
    private LinearLayout root;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Ui.load(this);
        Ui.styleBars(this);
        pack = Store.get(this).pack(getIntent().getStringExtra(EXTRA_ID));
        if (pack == null) { finish(); return; }
        root = Ui.vbox(this);
        root.setBackgroundColor(Ui.BG);
        root.setFitsSystemWindows(true);
        setContentView(root);
    }

    @Override protected void onResume() {
        super.onResume();
        if (pack != null) build();
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (pack == null) return;
        if (req == Apps.REQ_WHATSAPP) Apps.whatsAppResult(this, res, data);
        build();
    }

    private void build() {
        root.removeAllViews();
        Store st = Store.get(this);
        List<Store.Sticker> list = st.stickersOf(pack);

        LinearLayout top = Ui.hbox(this);
        top.setPadding(Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 4));
        TextView back = Ui.bold(this, "←", 22, Ui.TEXT);
        back.setPadding(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6));
        back.setOnClickListener(v -> finish());
        top.addView(back);
        ImageView icon = new ImageView(this);
        if (st.trayFile(pack.id).exists()) icon.setImageURI(null);
        if (st.trayFile(pack.id).exists()) icon.setImageURI(Uri.fromFile(st.trayFile(pack.id)));
        top.addView(icon, Ui.lp(Ui.dp(this, 40), Ui.dp(this, 40)));
        LinearLayout col = Ui.vbox(this);
        TextView name = Ui.bold(this, pack.name + "  ✎", 19, Ui.TEXT);
        name.setOnClickListener(v -> Dialogs.ask(this, "Pack name", "Name", pack.name, n -> {
            if (n.isEmpty()) return;
            pack.name = n.length() > 120 ? n.substring(0, 120) : n;
            st.touch(pack);
            build();
        }));
        col.addView(name);
        TextView status = Ui.text(this, (pack.animated ? "Animated" : "Still") + " · " + list.size() + "/" + Store.PACK_MAX + " stickers", 13, Ui.MUTED);
        col.addView(status, Ui.margins(Ui.lp(-2, -2), this, 0, 3, 0, 0));
        top.addView(col, Ui.margins(Ui.lp(0, -2, 1), this, 12, 0, 0, 0));
        root.addView(top);

        // WhatsApp status is checked in the background (asks WhatsApp)
        new Thread(() -> {
            boolean in = Apps.inWhatsApp(this, pack.id);
            runOnUiThread(() -> { if (in && !Ui.gone(this)) status.setText(status.getText() + " · ✓ in WhatsApp"); });
        }).start();

        LinearLayout actions = Ui.hbox(this);
        actions.setPadding(Ui.dp(this, 16), Ui.dp(this, 10), Ui.dp(this, 16), Ui.dp(this, 4));
        actions.addView(Ui.button(this, "Add to WhatsApp", true, v -> Apps.addToWhatsApp(this, pack)), Ui.lp(0, -2, 1));
        actions.addView(Ui.button(this, "Telegram", false, v -> Apps.toTelegram(this, pack)), Ui.margins(Ui.lp(-2, -2), this, 8, 0, 0, 0));
        root.addView(actions);
        LinearLayout actions2 = Ui.hbox(this);
        actions2.setPadding(Ui.dp(this, 16), Ui.dp(this, 6), Ui.dp(this, 16), Ui.dp(this, 6));
        actions2.addView(Ui.button(this, "＋ Add stickers", false, v -> pickStickers()), Ui.lp(0, -2, 1));
        actions2.addView(Ui.button(this, "Delete pack", false, v -> new AlertDialog.Builder(this)
                .setMessage("Delete the pack \"" + pack.name + "\"? Your stickers stay in the library. If it's in WhatsApp, remove it there too (WhatsApp > Stickers > My stickers).")
                .setPositiveButton("Delete", (d, w) -> { Store.get(this).deletePack(pack); finish(); })
                .setNegativeButton("Cancel", null).show()), Ui.margins(Ui.lp(-2, -2), this, 8, 0, 0, 0));
        root.addView(actions2);

        String problem = Apps.problem(this, pack);
        TextView note = Ui.text(this, problem != null ? problem
                : "Tap a sticker to make it the pack icon or remove it. After changes, tap Add to WhatsApp again so WhatsApp picks them up.", 13, problem != null ? Ui.WARN : Ui.MUTED);
        note.setPadding(Ui.dp(this, 18), Ui.dp(this, 6), Ui.dp(this, 18), Ui.dp(this, 6));
        note.setLineSpacing(0, 1.2f);
        root.addView(note);

        GridView grid = grid(list, null);
        grid.setOnItemClickListener((p, v, pos, id) -> stickerMenu(list.get(pos)));
        root.addView(grid, Ui.lp(-1, 0, 1));
    }

    private GridView grid(List<Store.Sticker> list, Set<String> sel) {
        GridView g = new GridView(this);
        g.setNumColumns(GridView.AUTO_FIT);
        g.setColumnWidth(Ui.dp(this, sel == null ? 96 : 80));
        g.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        g.setHorizontalSpacing(Ui.dp(this, 8));
        g.setVerticalSpacing(Ui.dp(this, 8));
        g.setPadding(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 24));
        g.setClipToPadding(false);
        g.setSelector(new android.graphics.drawable.ColorDrawable(0));
        g.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return list.size(); }
            @Override public Object getItem(int p) { return list.get(p); }
            @Override public long getItemId(int p) { return p; }
            @Override public View getView(int pos, View v, ViewGroup parent) {
                FrameLayout cell = (FrameLayout) v;
                if (cell == null) {
                    cell = new FrameLayout(PackActivity.this);
                    MainActivity.SquareImage iv = new MainActivity.SquareImage(PackActivity.this);
                    int p = Ui.dp(PackActivity.this, 6);
                    iv.setPadding(p, p, p, p);
                    cell.addView(iv, new FrameLayout.LayoutParams(-1, -2));
                    TextView badge = Ui.bold(PackActivity.this, "", 12, Ui.ACCENT);
                    FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
                    bp.setMargins(0, Ui.dp(PackActivity.this, 4), Ui.dp(PackActivity.this, 6), 0);
                    cell.addView(badge, bp);
                }
                Store.Sticker s = list.get(pos);
                boolean on = sel != null && sel.contains(s.id);
                android.graphics.drawable.GradientDrawable bg = Ui.card(PackActivity.this);
                if (on) bg.setStroke(Ui.dp(PackActivity.this, 3), Ui.ACCENT);
                cell.setBackground(bg);
                Thumbs.load((ImageView) cell.getChildAt(0), s, sel == null);
                String badge = on ? "✓" : (sel == null && s.id.equals(pack.trayId) ? "icon" : "");
                ((TextView) cell.getChildAt(1)).setText(badge);
                return cell;
            }
        });
        return g;
    }

    private void stickerMenu(Store.Sticker s) {
        Store st = Store.get(this);
        new AlertDialog.Builder(this)
                .setItems(new String[]{"Use as pack icon", "Move to the front", "Remove from this pack"}, (d, w) -> {
                    if (w == 0) { pack.trayId = s.id; st.touch(pack); Exporter.makeTray(this, pack); }
                    else if (w == 1) { pack.ids.remove(s.id); pack.ids.add(0, s.id); st.touch(pack); }
                    else { pack.ids.remove(s.id); st.touch(pack); Exporter.makeTray(this, pack); }
                    build();
                }).show();
    }

    /** Pick stickers of the right kind from the library. */
    private void pickStickers() {
        Store st = Store.get(this);
        List<Store.Sticker> options = new ArrayList<>();
        for (Store.Sticker s : st.search("", 0)) if (s.animated == pack.animated && !pack.ids.contains(s.id)) options.add(s);
        if (options.isEmpty()) {
            Ui.toast(this, "No more " + (pack.animated ? "animated" : "still") + " stickers to add. Make some first on the home screen.");
            return;
        }
        Set<String> sel = new HashSet<>();
        GridView g = grid(options, sel);
        g.setOnItemClickListener((p, v, pos, id) -> {
            String sid = options.get(pos).id;
            if (!sel.remove(sid)) {
                if (pack.ids.size() + sel.size() >= Store.PACK_MAX) { Ui.toast(this, "A pack holds " + Store.PACK_MAX + " stickers."); return; }
                sel.add(sid);
            }
            ((BaseAdapter) g.getAdapter()).notifyDataSetChanged();
        });
        new AlertDialog.Builder(this).setTitle("Add " + (pack.animated ? "animated" : "still") + " stickers").setView(g)
                .setPositiveButton("Add", (d, w) -> {
                    for (Store.Sticker s : options) if (sel.contains(s.id)) pack.ids.add(s.id);
                    st.touch(pack);
                    Exporter.makeTray(this, pack);
                    build();
                })
                .setNegativeButton("Cancel", null).show();
    }
}
