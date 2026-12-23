package com.edward.stickermaker;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

/** Colours, sizes and small view helpers shared by every screen. */
public final class Ui {
    public static final int DOWN = 0xFF3B82F6, ACCENT = 0xFF3B82F6, OK = 0xFF10B981, WARN = 0xFFF59E0B, BAD = 0xFFEF4444;
    public static int BG, CARD, CARD2, BORDER, TEXT, MUTED;
    public static boolean dark;

    private Ui() {}

    public static void load(Context c) {
        dark = (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        if (dark) {
            BG = 0xFF0B111E; CARD = 0xFF131B2D; CARD2 = 0xFF1C263D; BORDER = 0xFF26324C; TEXT = 0xFFE8EEF8; MUTED = 0xFF8B98B3;
        } else {
            BG = 0xFFF3F6FB; CARD = 0xFFFFFFFF; CARD2 = 0xFFEEF2F8; BORDER = 0xFFE3E8F0; TEXT = 0xFF0F172A; MUTED = 0xFF64748B;
        }
    }

    public static void styleBars(Activity a) {
        a.getWindow().setStatusBarColor(BG);
        a.getWindow().setNavigationBarColor(CARD);
        a.getWindow().getDecorView().setBackgroundColor(BG);
        View d = a.getWindow().getDecorView();
        int f = d.getSystemUiVisibility();
        if (dark) f &= ~(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        else f |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        d.setSystemUiVisibility(f);
    }

    public static int dp(Context c, float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    public static GradientDrawable round(Context c, int color, float r) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(c, r));
        return g;
    }

    public static GradientDrawable card(Context c) {
        GradientDrawable g = round(c, CARD, 18);
        g.setStroke(Math.max(1, dp(c, 1) / 2 + 1), BORDER);
        return g;
    }

    public static void clickable(View v, int color, float radius) {
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(dark ? 0x33FFFFFF : 0x1A000000), round(v.getContext(), color, radius), null));
        v.setClickable(true);
    }

    public static TextView text(Context c, String s, float sp, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        return t;
    }

    public static TextView bold(Context c, String s, float sp, int color) {
        TextView t = text(c, s, sp, color);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return t;
    }

    public static LinearLayout vbox(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    public static LinearLayout hbox(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    public static LinearLayout.LayoutParams lp(int w, int h) { return new LinearLayout.LayoutParams(w, h); }

    public static LinearLayout.LayoutParams lp(int w, int h, float weight) { return new LinearLayout.LayoutParams(w, h, weight); }

    public static LinearLayout.LayoutParams margins(LinearLayout.LayoutParams p, Context c, int l, int t, int r, int b) {
        p.setMargins(dp(c, l), dp(c, t), dp(c, r), dp(c, b));
        return p;
    }

    /** A rounded chip; selected chips are filled blue. */
    public static TextView chip(Context c, String label, boolean selected, View.OnClickListener l) {
        TextView t = bold(c, label, 13, selected ? 0xFFFFFFFF : TEXT);
        t.setPadding(dp(c, 14), dp(c, 8), dp(c, 14), dp(c, 8));
        GradientDrawable bg = round(c, selected ? DOWN : CARD, 20);
        if (!selected) bg.setStroke(dp(c, 1), BORDER);
        t.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22000000), bg, null));
        t.setOnClickListener(l);
        return t;
    }

    public static TextView button(Context c, String label, boolean primary, View.OnClickListener l) {
        TextView t = bold(c, label, 14, primary ? 0xFFFFFFFF : TEXT);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(c, 18), dp(c, 11), dp(c, 18), dp(c, 11));
        GradientDrawable bg = round(c, primary ? DOWN : CARD2, 12);
        t.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), bg, null));
        t.setOnClickListener(l);
        return t;
    }

    public static void toast(Context c, String s) { Toast.makeText(c, s, Toast.LENGTH_LONG).show(); }

    /** Closes a pop-up without crashing if its screen has already gone. */
    public static void dismiss(android.app.Dialog d) { try { d.dismiss(); } catch (Exception ignored) {} }

    public static boolean gone(Activity a) { return a.isFinishing() || a.isDestroyed(); }

    // ---------- numbers ----------

    public static String bytes(long b) {
        if (b < 1024) return b + " B";
        double v = b / 1024.0;
        if (v < 1024) return num(v) + " KB";
        v /= 1024;
        if (v < 1024) return num(v) + " MB";
        v /= 1024;
        return num(v) + " GB";
    }

    private static String num(double v) {
        return String.format(Locale.US, v < 10 ? "%.2f" : v < 100 ? "%.1f" : "%.0f", v);
    }

    public static String size(long b) { return bytes(b); }
}
