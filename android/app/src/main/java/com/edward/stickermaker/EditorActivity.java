package com.edward.stickermaker;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Locale;

/** Crop, trim, remove background and add a caption, then save as a WhatsApp-ready sticker. */
public class EditorActivity extends Activity implements EditView.Listener {
    public static final String EXTRA_URI = "uri", EXTRA_ID = "id";

    private static final int TAB_CROP = 0, TAB_TRIM = 1, TAB_BG = 2, TAB_TEXT = 3;
    private static final int TOOL_AREA = 0, TOOL_ALL = 1, TOOL_ERASE = 2, TOOL_RESTORE = 3;

    private final Handler main = new Handler(Looper.getMainLooper());
    private HandlerThread thread;
    private Handler work;

    private EditView view;
    private LinearLayout tabsRow, panel;
    private TextView saveBtn;

    private Library.Incoming inc;
    private Source src;
    private String editId;
    private EditSpec spec;
    private byte[] brush, auto;
    private int tab = TAB_CROP, tool = TOOL_AREA, keysVersion;
    private long previewMs;
    private boolean playing, ready;
    private String original = ""; // the edits as first opened, to know if anything changed
    private TextView playBtn;
    private Runnable renderJob;
    private final ArrayDeque<Object[]> undo = new ArrayDeque<>();

    // worker-side cache
    private Bitmap baseFrame;
    private long baseTime = -1;
    private int[] keyed;
    private int keyedVersion = -1;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Ui.load(this);
        Ui.styleBars(this);
        thread = new HandlerThread("editor");
        thread.start();
        work = new Handler(thread.getLooper());
        buildUi();
        view.setMessage("Opening…");
        editId = getIntent().getStringExtra(EXTRA_ID);
        Uri uri = getIntent().getParcelableExtra(EXTRA_URI);
        work.post(() -> load(uri));
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        playing = false;
        main.removeCallbacksAndMessages(null);
        work.post(() -> { if (src != null) src.close(); if (inc != null && editId == null && inc.file != null) inc.file.delete(); });
        thread.quitSafely();
    }

    /** Runs on the screen's thread, unless the screen has been closed meanwhile. */
    private void ui(Runnable r) { main.post(() -> { if (!Ui.gone(this)) r.run(); }); }

    // ---------- loading ----------

    private void load(Uri uri) {
        try {
            Store st = Store.get(this);
            if (editId != null) {
                Store.Sticker s = st.sticker(editId);
                if (s == null) throw new Exception("That sticker no longer exists.");
                inc = new Library.Incoming();
                inc.ext = s.srcExt;
                inc.file = st.sourceFile(s.id, s.srcExt);
                inc.name = s.name;
                inc.sha = s.sha;
                if (!inc.file.exists()) throw new Exception("The original file for this sticker is missing, so it can't be edited again.");
                src = Source.open(inc.file);
                inc.animated = src.animated;
                EditSpec saved = EditSpec.load(st.specFile(s.id));
                spec = saved != null ? saved : Library.defaultSpec(src);
                Library.fixTimes(spec, src);
                brush = EditSpec.loadMask(st.maskFile(s.id, "brush"), src.width, src.height);
                auto = EditSpec.loadMask(st.maskFile(s.id, "auto"), src.width, src.height);
                if (auto == null) spec.auto = false;
            } else {
                if (uri == null) throw new Exception("Nothing to open.");
                inc = Library.copyIn(this, uri);
                src = Library.open(inc);
                spec = Library.defaultSpec(src);
            }
            previewMs = spec.start;
            original = spec.json().toString();
            Store.Sticker dup = editId == null ? st.findDuplicate(inc.sha, inc.phash, inc.animated, "") : null;
            ui(() -> {
                ready = true;
                view.setSpec(spec);
                showTab(TAB_CROP);
                if (dup != null) askDuplicate(dup);
            });
        } catch (Throwable e) {
            String why = e instanceof OutOfMemoryError ? "This file is too big to open." : e.getMessage();
            ui(() -> {
                new AlertDialog.Builder(this).setTitle("Couldn't open").setMessage(why == null ? "Unknown problem." : why)
                        .setPositiveButton("OK", (d, w) -> finish()).setOnCancelListener(d -> finish()).show();
            });
        }
    }

    private void askDuplicate(Store.Sticker dup) {
        new AlertDialog.Builder(this)
                .setTitle("Already in your stickers")
                .setMessage("This looks like a sticker you already saved" + (dup.name.isEmpty() ? "" : " (\"" + dup.name + "\")") + ".")
                .setPositiveButton("Make it anyway", null)
                .setNegativeButton("Cancel", (d, w) -> finish())
                .show();
    }

    // ---------- layout ----------

    private void buildUi() {
        LinearLayout root = Ui.vbox(this);
        root.setBackgroundColor(Ui.BG);
        root.setFitsSystemWindows(true);

        LinearLayout top = Ui.hbox(this);
        top.setPadding(Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
        TextView close = Ui.bold(this, "✕", 20, Ui.TEXT);
        close.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
        close.setOnClickListener(v -> confirmLeave());
        top.addView(close);
        TextView title = Ui.bold(this, getIntent().hasExtra(EXTRA_ID) ? "Edit sticker" : "New sticker", 19, Ui.TEXT);
        top.addView(title, Ui.lp(0, -2, 1));
        TextView undoBtn = Ui.button(this, "Undo", false, v -> doUndo());
        top.addView(undoBtn, Ui.margins(Ui.lp(-2, -2), this, 0, 0, 8, 0));
        saveBtn = Ui.button(this, "Save", true, v -> askSave());
        top.addView(saveBtn);
        root.addView(top, Ui.lp(-1, -2));

        view = new EditView(this);
        view.setListener(this);
        root.addView(view, Ui.lp(-1, -2));

        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        tabsRow = Ui.hbox(this);
        tabsRow.setPadding(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6));
        hs.addView(tabsRow);
        root.addView(hs, Ui.lp(-1, -2));

        ScrollView sv = new ScrollView(this);
        panel = Ui.vbox(this);
        panel.setPadding(Ui.dp(this, 16), Ui.dp(this, 6), Ui.dp(this, 16), Ui.dp(this, 24));
        sv.addView(panel);
        root.addView(sv, Ui.lp(-1, 0, 1));
        setContentView(root);
    }

    @Override public void onBackPressed() { confirmLeave(); }

    private void confirmLeave() {
        if (!ready || (editId != null && !changed())) { finish(); return; }
        new AlertDialog.Builder(this).setMessage(editId != null ? "Leave without saving your changes?" : "Leave without saving this sticker?")
                .setPositiveButton("Leave", (d, w) -> finish()).setNegativeButton("Stay", null).show();
    }

    private boolean changed() {
        try { return !undo.isEmpty() || !spec.json().toString().equals(original); } catch (Exception e) { return true; }
    }

    private void showTab(int t) {
        tab = t;
        tabsRow.removeAllViews();
        String[] names = {"Crop", "Trim", "Background", "Text"};
        for (int i = 0; i < names.length; i++) {
            if (i == TAB_TRIM && !src.animated) continue;
            final int k = i;
            tabsRow.addView(Ui.chip(this, names[i], i == t, v -> showTab(k)), Ui.margins(Ui.lp(-2, -2), this, 0, 0, 8, 0));
        }
        if (src.animated) {
            playBtn = Ui.chip(this, playing ? "❚❚ Pause" : "▶ Play", playing, v -> { setPlaying(!playing); showTab(tab); });
            tabsRow.addView(playBtn, Ui.lp(-2, -2));
        }
        panel.removeAllViews();
        if (t == TAB_CROP) cropPanel();
        else if (t == TAB_TRIM) trimPanel();
        else if (t == TAB_BG) bgPanel();
        else textPanel();
        render();
    }

    private TextView hint(String s) {
        TextView h = Ui.text(this, s, 13, Ui.MUTED);
        h.setLineSpacing(0, 1.2f);
        panel.addView(h, Ui.margins(Ui.lp(-1, -2), this, 0, 6, 0, 10));
        return h;
    }

    private LinearLayout row() {
        LinearLayout r = Ui.hbox(this);
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.addView(r);
        panel.addView(hs, Ui.margins(Ui.lp(-1, -2), this, 0, 4, 0, 8));
        return r;
    }

    private void addChip(LinearLayout r, String label, boolean on, View.OnClickListener l) {
        r.addView(Ui.chip(this, label, on, l), Ui.margins(Ui.lp(-2, -2), this, 0, 0, 8, 0));
    }

    private SeekBar slider(String label, int max, int value, SeekBar.OnSeekBarChangeListener l) {
        panel.addView(Ui.bold(this, label, 13, Ui.TEXT), Ui.margins(Ui.lp(-1, -2), this, 0, 8, 0, 0));
        SeekBar s = new SeekBar(this);
        s.setMax(max);
        s.setProgress(value);
        s.setOnSeekBarChangeListener(l);
        panel.addView(s, Ui.lp(-1, -2));
        return s;
    }

    private static SeekBar.OnSeekBarChangeListener onChange(java.util.function.IntConsumer c, Runnable onStart) {
        return new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) { if (user) c.accept(p); }
            @Override public void onStartTrackingTouch(SeekBar s) { if (onStart != null) onStart.run(); }
            @Override public void onStopTrackingTouch(SeekBar s) {}
        };
    }

    // ---------- crop ----------

    private void cropPanel() {
        view.setMode(EditView.CROP);
        hint("Drag the corners to crop, or drag inside the box to move it. The sticker keeps its shape and fits in a square.");
        LinearLayout r = row();
        addChip(r, "Free", !squareCrop, v -> { squareCrop = false; view.setSquare(false); showTab(TAB_CROP); });
        addChip(r, "Square", squareCrop, v -> {
            pushUndo();
            squareCrop = true;
            view.setSquare(true);
            float iw = src.width, ih = src.height, side = Math.min(iw, ih);
            spec.left = (iw - side) / 2 / iw; spec.right = 1 - spec.left;
            spec.top = (ih - side) / 2 / ih; spec.bottom = 1 - spec.top;
            showTab(TAB_CROP);
        });
        addChip(r, "Reset", false, v -> { pushUndo(); spec.left = spec.top = 0; spec.right = spec.bottom = 1; showTab(TAB_CROP); });
    }

    private boolean squareCrop;

    @Override public void dragStarted() { pushUndo(); }

    // ---------- trim ----------

    private TextView trimLabel;

    private void trimPanel() {
        view.setMode(EditView.OUTPUT);
        hint("Choose the part to keep. WhatsApp allows up to 10 seconds per animated sticker.");
        trimLabel = Ui.bold(this, "", 15, Ui.TEXT);
        panel.addView(trimLabel);
        int steps = (int) Math.max(1, (src.durationMs + 49) / 50);
        SeekBar[] bars = new SeekBar[2];
        bars[0] = slider("Start", steps, (int) (spec.start / 50), onChange(p -> {
            stopPlaying();
            spec.start = Math.max(0, Math.min(p * 50L, src.durationMs - 200));
            if (spec.end - spec.start < 200) spec.end = Math.min(src.durationMs, spec.start + 200);
            if (spec.end - spec.start > EditSpec.MAX_ANIM_MS) spec.end = spec.start + EditSpec.MAX_ANIM_MS;
            bars[1].setProgress((int) ((spec.end + 49) / 50));
            previewMs = spec.start;
            updateTrimLabel();
            render();
        }, this::pushUndo));
        bars[1] = slider("End", steps, (int) ((spec.end + 49) / 50), onChange(p -> {
            stopPlaying();
            spec.end = Math.min(src.durationMs, Math.max(p * 50L, 200));
            if (spec.end - spec.start < 200) spec.start = Math.max(0, spec.end - 200);
            if (spec.end - spec.start > EditSpec.MAX_ANIM_MS) spec.start = spec.end - EditSpec.MAX_ANIM_MS;
            bars[0].setProgress((int) (spec.start / 50));
            previewMs = Math.max(spec.start, spec.end - 50);
            updateTrimLabel();
            render();
        }, this::pushUndo));
        updateTrimLabel();
        LinearLayout r = row();
        addChip(r, "Keep all", false, v -> {
            pushUndo();
            spec.start = 0;
            spec.end = Math.min(src.durationMs, EditSpec.MAX_ANIM_MS);
            showTab(TAB_TRIM);
        });
    }

    private void updateTrimLabel() {
        if (trimLabel != null) trimLabel.setText(String.format(Locale.US, "%.1fs to %.1fs  ·  %.1f seconds",
                spec.start / 1000f, spec.end / 1000f, (spec.end - spec.start) / 1000f));
    }

    private int playRound; // so an old play loop can't run on next to a new one

    private void setPlaying(boolean on) {
        playing = on;
        previewMs = spec.start;
        playRound++;
        if (on) tick(playRound);
    }

    private void stopPlaying() {
        if (!playing) return;
        playing = false;
        if (playBtn != null) playBtn.setText("▶ Play");
    }

    /** Shows the next frame, waits as long as that frame should stay up, and goes round again. */
    private void tick(int round) {
        if (!playing || round != playRound || Ui.gone(this)) return;
        if (previewMs >= spec.end || previewMs < spec.start) previewMs = spec.start;
        long began = android.os.SystemClock.uptimeMillis(), next = src.nextTime(previewMs);
        long hold = Math.max(20, Math.min(next, spec.end) - previewMs);
        draw(() -> main.postDelayed(() -> {
            if (!playing || round != playRound) return;
            previewMs = next;
            tick(round);
        }, Math.max(1, hold - (android.os.SystemClock.uptimeMillis() - began))));
    }

    // ---------- background ----------

    private SeekBar strength;

    private void bgPanel() {
        boolean still = !src.animated;
        if (tool >= TOOL_ERASE && !still) tool = TOOL_AREA;
        view.setMode(tool <= TOOL_ALL ? EditView.TAP : EditView.BRUSH);
        if (still) {
            LinearLayout a = row();
            addChip(a, spec.auto ? "✓ Auto cut-out on" : "Auto cut-out (people)", spec.auto, v -> toggleAuto());
            addChip(a, "Clear background edits", false, v -> {
                pushUndo();
                spec.keys.clear();
                spec.auto = false;
                brush = null;
                keysVersion++;
                showTab(TAB_BG);
            });
        }
        else if (!spec.keys.isEmpty()) {
            addChip(row(), "Clear background edits", false, v -> { pushUndo(); spec.keys.clear(); keysVersion++; showTab(TAB_BG); });
        }
        LinearLayout r = row();
        addChip(r, "Tap a colour: area", tool == TOOL_AREA, v -> { tool = TOOL_AREA; showTab(TAB_BG); });
        addChip(r, "Tap a colour: everywhere", tool == TOOL_ALL, v -> { tool = TOOL_ALL; showTab(TAB_BG); });
        if (still) {
            addChip(r, "Eraser", tool == TOOL_ERASE, v -> { tool = TOOL_ERASE; showTab(TAB_BG); });
            addChip(r, "Restore", tool == TOOL_RESTORE, v -> { tool = TOOL_RESTORE; showTab(TAB_BG); });
        }
        if (tool <= TOOL_ALL) {
            hint(tool == TOOL_AREA
                    ? "Tap the background. The patch of that colour touching where you tapped becomes see-through."
                      + (still ? "" : " This is done on every frame of the animation.")
                    : "Tap a colour. Every pixel of that colour, anywhere in the sticker, becomes see-through."
                      + (still ? "" : " This is done on every frame of the animation."));
            int cur = spec.keys.isEmpty() ? 25 : spec.keys.get(spec.keys.size() - 1).tolerance;
            strength = slider("How similar a colour counts (last tap)", 80, cur, onChange(p -> {
                if (spec.keys.isEmpty()) return;
                spec.keys.get(spec.keys.size() - 1).tolerance = Math.max(1, p);
                keysVersion++;
                render();
            }, this::pushUndo));
        } else {
            hint(tool == TOOL_ERASE ? "Rub over parts you want to remove." : "Rub over parts you want back (undoes erasing and colour removal there).");
            slider("Brush size", 60, (int) view.brushDp - 6, onChange(p -> view.brushDp = 6 + p, null));
        }
        if (!spec.keys.isEmpty()) {
            TextView n = Ui.text(this, spec.keys.size() + " colour pick" + (spec.keys.size() == 1 ? "" : "s") + " applied. Undo removes the last one.", 12, Ui.MUTED);
            panel.addView(n, Ui.margins(Ui.lp(-1, -2), this, 0, 8, 0, 0));
        }
    }

    private void toggleAuto() {
        if (spec.auto) { pushUndo(); spec.auto = false; keysVersion++; showTab(TAB_BG); return; }
        if (auto != null) { pushUndo(); spec.auto = true; keysVersion++; showTab(TAB_BG); return; }
        Ui.toast(this, "Finding the person…");
        work.post(() -> {
            Bitmap f = baseFrame != null ? baseFrame.copy(Bitmap.Config.ARGB_8888, false) : null;
            if (f == null) return; // nothing on screen yet
            ui(() -> AutoCut.run(f, (mask, err) -> {
                if (Ui.gone(this)) return;
                if (mask == null) { Ui.toast(this, err); return; }
                pushUndo();
                auto = mask;
                spec.auto = true;
                keysVersion++;
                if (tab == TAB_BG) showTab(TAB_BG); else render();
            }));
        });
    }

    @Override public void tapped(float nx, float ny) {
        work.post(() -> {
            if (baseFrame == null || keyed == null) return;
            int x = Math.round(nx * (baseFrame.getWidth() - 1)), y = Math.round(ny * (baseFrame.getHeight() - 1));
            int shownPx = keyed[y * baseFrame.getWidth() + x];
            int color = baseFrame.getPixel(x, y);
            ui(() -> {
                if ((shownPx >>> 24) == 0 && tool == TOOL_AREA) { Ui.toast(this, "That spot is already see-through."); return; }
                pushUndo();
                EditSpec.Key k = new EditSpec.Key();
                k.x = nx; k.y = ny; k.color = color;
                k.tolerance = strength != null ? Math.max(1, strength.getProgress()) : 25;
                k.connected = tool == TOOL_AREA;
                spec.keys.add(k);
                keysVersion++;
                showTab(TAB_BG);
            });
        });
    }

    private int strokeX, strokeY;

    @Override public void brush(float nx, float ny, float radiusPx, int action) {
        if (src.animated) return;
        if (action == MotionEvent.ACTION_CANCEL) return;
        int w = src.width, h = src.height;
        if (brush == null) { brush = new byte[w * h]; Arrays.fill(brush, Render.BRUSH_NEUTRAL); }
        byte val = tool == TOOL_ERASE ? Render.BRUSH_ERASE : Render.BRUSH_KEEP;
        int cx = Math.round(nx * (w - 1)), cy = Math.round(ny * (h - 1));
        int rad = Math.max(1, Math.round(radiusPx)), r2 = rad * rad;
        // fill the gap since the last point, so a quick stroke is one line and not a row of dots
        if (action == MotionEvent.ACTION_DOWN) { strokeX = cx; strokeY = cy; }
        int n = Math.max(1, (int) Math.ceil(Math.hypot(cx - strokeX, cy - strokeY) / Math.max(1, rad / 3f)));
        for (int k = 1; k <= n; k++) {
            int dx = strokeX + (cx - strokeX) * k / n, dy = strokeY + (cy - strokeY) * k / n;
            for (int y = Math.max(0, dy - rad); y <= Math.min(h - 1, dy + rad); y++)
                for (int x = Math.max(0, dx - rad); x <= Math.min(w - 1, dx + rad); x++)
                    if ((x - dx) * (x - dx) + (y - dy) * (y - dy) <= r2) brush[y * w + x] = val;
        }
        strokeX = cx;
        strokeY = cy;
        render();
    }

    // ---------- text ----------

    private void textPanel() {
        view.setMode(EditView.TEXT);
        hint("Type a caption, then drag on the preview to move it.");
        EditText et = new EditText(this);
        et.setText(spec.text);
        et.setHint("Caption (optional)");
        et.setTextColor(Ui.TEXT);
        et.setHintTextColor(Ui.MUTED);
        et.setBackground(Ui.card(this));
        et.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));
        et.addTextChangedListener(new TextWatcher() {
            private boolean noted;
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { if (!noted) { noted = true; pushUndo(); } }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable e) { spec.text = e.toString(); render(); }
        });
        panel.addView(et, Ui.lp(-1, -2));
        LinearLayout colours = row();
        int[] cs = {0xFFFFFFFF, 0xFF000000, 0xFFFFD60A, 0xFF3B82F6, 0xFFEF4444, 0xFF22C55E, 0xFFEC4899, 0xFFF97316};
        for (int c : cs) {
            View dot = new View(this);
            android.graphics.drawable.GradientDrawable g = Ui.round(this, c, 18);
            g.setStroke(Ui.dp(this, c == spec.textColor ? 3 : 1), c == spec.textColor ? Ui.ACCENT : Ui.BORDER);
            dot.setBackground(g);
            dot.setOnClickListener(v -> { pushUndo(); spec.textColor = c; showTab(TAB_TEXT); });
            colours.addView(dot, Ui.margins(Ui.lp(Ui.dp(this, 36), Ui.dp(this, 36)), this, 0, 0, 10, 0));
        }
        slider("Size", 116, (int) spec.textSize - 24, onChange(p -> { spec.textSize = 24 + p; render(); }, this::pushUndo));
        LinearLayout r = row();
        addChip(r, "Outline", spec.outline, v -> { pushUndo(); spec.outline = !spec.outline; showTab(TAB_TEXT); });
        addChip(r, "Top", false, v -> { pushUndo(); spec.textX = 0.5f; spec.textY = 0.13f; render(); });
        addChip(r, "Middle", false, v -> { pushUndo(); spec.textX = 0.5f; spec.textY = 0.5f; render(); });
        addChip(r, "Bottom", false, v -> { pushUndo(); spec.textX = 0.5f; spec.textY = 0.87f; render(); });
    }

    @Override public void textMoved(float nx, float ny) {
        spec.textX = nx;
        spec.textY = ny;
        render();
    }

    // ---------- undo ----------

    private void pushUndo() {
        if (spec == null) return;
        undo.push(new Object[]{spec.copy(), brush == null ? null : brush.clone(), auto});
        while (undo.size() > 20) undo.removeLast();
    }

    private void doUndo() {
        if (undo.isEmpty()) { Ui.toast(this, "Nothing to undo."); return; }
        Object[] u = undo.pop();
        EditSpec s = (EditSpec) u[0];
        spec.left = s.left; spec.top = s.top; spec.right = s.right; spec.bottom = s.bottom;
        spec.start = s.start; spec.end = s.end;
        spec.keys.clear(); spec.keys.addAll(s.keys);
        spec.auto = s.auto;
        spec.text = s.text; spec.textColor = s.textColor; spec.textSize = s.textSize; spec.textX = s.textX; spec.textY = s.textY; spec.outline = s.outline;
        brush = (byte[]) u[1];
        auto = (byte[]) u[2];
        keysVersion++;
        showTab(tab);
    }

    // ---------- preview rendering (on the worker thread, newest request wins) ----------

    /** Redraws after an edit. While playing, the next frame picks the change up anyway. */
    private void render() { if (!playing) draw(null); }

    private void draw(Runnable then) {
        if (!ready) return;
        final EditSpec s = spec.copy();
        final long t = previewMs;
        final int kv = keysVersion;
        final byte[] br = brush, au = auto;
        final boolean output = view.mode() == EditView.OUTPUT || view.mode() == EditView.TEXT;
        if (renderJob != null) work.removeCallbacks(renderJob); // only older redraws: taps and other jobs stay in line
        renderJob = () -> {
            try {
                if (baseFrame == null || baseTime != t) {
                    Bitmap nf = src.frameAt(t);
                    if (nf == null) return;
                    if (baseFrame != null) baseFrame.recycle();
                    baseFrame = nf;
                    baseTime = t;
                    keyed = null;
                }
                int w = baseFrame.getWidth(), h = baseFrame.getHeight();
                if (keyed == null || keyedVersion != kv) {
                    Bitmap k = baseFrame.copy(Bitmap.Config.ARGB_8888, true);
                    EditSpec onlyKeys = s.copy();
                    Render.applyAlpha(k, onlyKeys, null, src.animated ? null : au);
                    keyed = new int[w * h];
                    k.getPixels(keyed, 0, w, 0, 0, w, h);
                    k.recycle();
                    keyedVersion = kv;
                }
                int[] px = keyed.clone();
                if (br != null && !src.animated && br.length == px.length) {
                    int[] orig = new int[w * h];
                    baseFrame.getPixels(orig, 0, w, 0, 0, w, h);
                    for (int i = 0; i < px.length; i++) {
                        if (br[i] == Render.BRUSH_ERASE) px[i] = 0;
                        else if (br[i] == Render.BRUSH_KEEP) px[i] = orig[i];
                    }
                }
                Bitmap full = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
                Bitmap shown = output ? Render.toSticker(full, s) : full;
                ui(() -> { view.show(shown); if (then != null) then.run(); });
            } catch (Throwable e) {
                ui(() -> { stopPlaying(); view.setMessage("Preview failed"); });
            }
        };
        work.post(renderJob);
    }

    // ---------- saving ----------

    private void askSave() {
        if (!ready) return;
        stopPlaying();
        Store.Sticker existing = editId == null ? null : Store.get(this).sticker(editId);
        LinearLayout box = Ui.vbox(this);
        int p = Ui.dp(this, 20);
        box.setPadding(p, Ui.dp(this, 8), p, 0);
        EditText name = Dialogs.field(this, "Name or search words (optional)", existing != null ? existing.name : inc.name);
        box.addView(name, Ui.lp(-1, -2));
        EditText emo = Dialogs.field(this, "Up to 3 emojis (for WhatsApp search)", existing != null ? existing.emojis : "");
        box.addView(emo, Ui.margins(Ui.lp(-1, -2), this, 0, 10, 0, 0));
        new AlertDialog.Builder(this)
                .setTitle("Save sticker")
                .setView(box)
                .setPositiveButton("Save", (d, w) -> save(name.getText().toString().trim(), Dialogs.emojis(emo.getText().toString())))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void save(String name, String emojis) {
        LinearLayout box = Ui.vbox(this);
        int p = Ui.dp(this, 20);
        box.setPadding(p, p, p, p);
        TextView label = Ui.text(this, "Making sticker…", 15, Ui.TEXT);
        ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        box.addView(label);
        box.addView(bar, Ui.margins(Ui.lp(-1, -2), this, 0, 10, 0, 0));
        AlertDialog dlg = new AlertDialog.Builder(this).setView(box).setCancelable(false).show();
        final EditSpec s = spec.copy();
        final byte[] br = brush == null ? null : brush.clone();
        final byte[] au = s.auto ? auto : null;
        work.post(() -> {
            try {
                Exporter.Result r = Exporter.make(src, s, br, au, (what, pct) -> ui(() -> { label.setText(what); bar.setProgress(pct); }));
                Store.Sticker st = Library.save(this, editId, inc, s, br, s.auto ? auto : null, src.width, src.height, r);
                st.name = name;
                st.emojis = emojis;
                Store.get(this).save();
                ui(() -> {
                    Ui.dismiss(dlg);
                    afterSave(st);
                });
            } catch (Throwable e) {
                String why = e instanceof OutOfMemoryError ? "Ran out of memory. Trim it shorter and try again." : e.getMessage();
                ui(() -> {
                    Ui.dismiss(dlg);
                    new AlertDialog.Builder(this).setTitle("Couldn't save").setMessage(why == null ? "Something went wrong. Please try again." : why).setPositiveButton("OK", null).show();
                });
            }
        });
    }

    private void afterSave(Store.Sticker st) {
        Ui.toast(this, "Saved (" + Ui.size(st.size) + ")");
        if (editId != null) { setResult(RESULT_OK); finish(); return; }
        Dialogs.addToPack(this, java.util.Collections.singletonList(st), () -> {
            setResult(RESULT_OK, new Intent().putExtra(EXTRA_ID, st.id));
            finish();
        });
    }
}
