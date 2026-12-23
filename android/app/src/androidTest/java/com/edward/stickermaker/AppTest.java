package com.edward.stickermaker;

import static org.junit.Assert.*;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ImageDecoder;
import android.graphics.Movie;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.util.Log;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.UiObject2;
import androidx.test.uiautomator.Until;

import org.junit.Before;
import org.junit.FixMethodOrder;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.MethodSorters;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.List;

@RunWith(AndroidJUnit4.class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
public class AppTest {
    private final Instrumentation ins = InstrumentationRegistry.getInstrumentation();
    private final Context app = ins.getTargetContext();
    private File out;

    @Before public void setUp() { out = app.getExternalFilesDir("out"); }

    private File asset(String name) throws Exception {
        File f = new File(app.getCacheDir(), "t_" + name);
        try (InputStream in = ins.getContext().getAssets().open(name); FileOutputStream o = new FileOutputStream(f)) {
            byte[] b = new byte[65536]; int n; while ((n = in.read(b)) > 0) o.write(b, 0, n);
        }
        return f;
    }

    private static int green(Bitmap b) {
        int c = 0;
        for (int y = 0; y < b.getHeight(); y++) for (int x = 0; x < b.getWidth(); x++) {
            int p = b.getPixel(x, y);
            if ((p >>> 24) > 128 && (p >> 8 & 0xFF) > 180 && (p >> 16 & 0xFF) < 90 && (p & 0xFF) < 90) c++;
        }
        return c;
    }

    private void log(String s) { Log.i("STICKERTEST", s); }

    /** Every frame of a finished sticker, as WhatsApp would show it. */
    private void check(String name, Exporter.Result r) throws Exception {
        Files.write(new File(out, name + ".webp").toPath(), r.webp);
        assertTrue(name + " size " + r.webp.length, r.webp.length <= (r.animated ? Exporter.ANIM_LIMIT : Exporter.STILL_LIMIT));
        Drawable d = ImageDecoder.decodeDrawable(ImageDecoder.createSource(java.nio.ByteBuffer.wrap(r.webp)));
        assertEquals(512, d.getIntrinsicWidth());
        assertEquals(512, d.getIntrinsicHeight());
        if (r.animated) {
            assertTrue(d instanceof AnimatedImageDrawable);
            WebpContainer.Info i = WebpContainer.read(r.webp);
            long total = 0;
            for (WebpContainer.Frame f : i.frames) { total += f.durationMs; assertTrue(f.durationMs >= 8); }
            assertTrue(i.frames.size() > 1);
            assertTrue(name + " length " + total, total <= 10000);
            log(name + ": " + i.frames.size() + " frames, " + total + " ms, " + r.webp.length / 1024 + " KB");
        } else log(name + ": still, " + r.webp.length / 1024 + " KB");
    }

    private Exporter.Result make(Source s) throws Exception {
        long t = System.currentTimeMillis();
        Exporter.Result r = Exporter.make(s, Library.defaultSpec(s), null, null, (w, p) -> {});
        log("made in " + (System.currentTimeMillis() - t) + " ms");
        return r;
    }

    @SuppressWarnings("deprecation")
    @Test public void a1_oldPlayerWasGreen_newIsNot() throws Exception {
        File f = asset("first_solid.gif");
        byte[] d = Files.readAllBytes(f.toPath());
        Movie m = Movie.decodeByteArray(d, 0, d.length);
        int old = 0;
        for (int t = 0; t < m.duration(); t += 20) {
            Bitmap b = Bitmap.createBitmap(m.width(), m.height(), Bitmap.Config.ARGB_8888);
            m.setTime(t);
            m.draw(new Canvas(b), 0, 0);
            old = Math.max(old, green(b));
        }
        log("old player: worst frame has " + old + " green pixels of " + m.width() * m.height());
        Source s = Source.open(f);
        int now = 0;
        for (long t = 0; t < s.durationMs; t += 20) now = Math.max(now, green(s.frameAt(t)));
        log("new player: worst frame has " + now + " green pixels");
        if (android.os.Build.VERSION.SDK_INT == 29) assertTrue("the old player should show the problem", old > 0);
        assertEquals(0, now);
    }

    /** For the record: how far off the old player was on each file. */
    @SuppressWarnings("deprecation")
    @Test public void a1b_oldPlayerReport() throws Exception {
        for (String n : new String[]{"first_solid", "bg2_green", "mixed", "interlaced", "prev3", "noise"}) {
            byte[] d = Files.readAllBytes(asset(n + ".gif").toPath());
            Movie m = Movie.decodeByteArray(d, 0, d.length);
            if (m == null) { log("player report " + n + ": old player can't open it"); continue; }
            GifDecoder g = new GifDecoder(d);
            int wrong = 0, worst = 0, gr = 0;
            Bitmap keep = null;
            for (int k = 0; k < g.frameCount(); k++) {
                Bitmap b = Bitmap.createBitmap(m.width(), m.height(), Bitmap.Config.ARGB_8888);
                boolean moved = m.setTime((int) g.starts[k] + 5);
                m.draw(new Canvas(b), 0, 0);
                int[] f = g.frame(k);
                int bad = 0;
                for (int i = 0; i < f.length; i++) if (f[i] != b.getPixel(i % g.width, i / g.width)) bad++;
                if (bad > 0) wrong++;
                gr = Math.max(gr, green(b));
                if (bad >= worst) { worst = bad; keep = b; }
            }
            try (FileOutputStream o = new FileOutputStream(new File(out, "old_" + n + ".png"))) { keep.compress(Bitmap.CompressFormat.PNG, 100, o); }
            log("player report " + n + ": " + wrong + " of " + g.frameCount() + " frames wrong, worst " + worst * 100 / (g.width * g.height)
                    + "% of the picture, green " + gr + ", length old " + m.duration() + " new " + g.durationMs);
        }
    }

    @Test public void a2_gifsBecomeCleanStickers() throws Exception {
        for (String n : new String[]{"first_solid", "bg2_green", "mixed", "interlaced", "prev3", "noise"}) {
            Source s = Source.open(asset(n + ".gif"));
            assertTrue(s.animated);
            Exporter.Result r = make(s);
            check(n, r);
            if (n.equals("noise")) continue; // has its own colours
            WebpSource2 w = new WebpSource2(r.webp, app);
            for (long t = 0; t < w.s.durationMs; t += 40) assertEquals(n + " at " + t, 0, green(w.s.frameAt(t)));
        }
    }

    private static final class WebpSource2 {
        final Source s;
        WebpSource2(byte[] d, Context c) throws Exception {
            File f = new File(c.getCacheDir(), "again.webp");
            Files.write(f.toPath(), d);
            s = Source.open(f);
        }
    }

    private static void near(String what, int want, int got) {
        for (int sh = 0; sh <= 16; sh += 8) assertTrue(what + " wanted " + Integer.toHexString(want) + " got " + Integer.toHexString(got),
                Math.abs((want >> sh & 0xFF) - (got >> sh & 0xFF)) < 45);
    }

    @Test public void a3_videosKeepTheirColours() throws Exception {
        for (String n : new String[]{"v576.mp4", "v358.mp4", "v1080.mp4", "v.webm", "vrot.mp4"}) {
            Source s = Source.open(asset(n));
            assertTrue(n, s.animated);
            log(n + " " + s.width + "x" + s.height + " " + s.durationMs + " ms, fast way: " + ((Source.VideoSource) s).usesFastWay());
            int[] want = {0xFFFF0000, 0xFF0000FF, 0xFFFFFFFF, 0xFF000000};
            for (long t : new long[]{0, 500, 1000, 900, 1990, 0}) {
                Bitmap b = s.frameAt(t);
                assertEquals(s.width, b.getWidth());
                int w = b.getWidth(), h = b.getHeight();
                int[] got = {b.getPixel(w / 4, h / 4), b.getPixel(3 * w / 4, h / 4), b.getPixel(w / 4, 3 * h / 4), b.getPixel(3 * w / 4, 3 * h / 4)};
                if (!n.equals("vrot.mp4")) for (int i = 0; i < 4; i++) near(n + " t" + t + " block " + i, want[i], got[i]);
                near(n + " bottom edge", want[2] == got[2] ? got[2] : got[2], b.getPixel(w / 4, h - 2));
            }
            if (n.equals("vrot.mp4")) assertTrue(s.width > s.height);
            check(n, make(s));
            s.close();
        }
    }

    @Test public void a4_webpAndPhoto() throws Exception {
        Source s = Source.open(asset("anim.webp"));
        assertTrue(s.animated);
        assertEquals(0, s.frameAt(0).getPixel(230, 5) >>> 24);
        check("anim", make(s));
        Source p = Source.open(asset("photo.jpg"));
        assertFalse(p.animated);
        check("photo", make(p));
        // cut-off downloads still open
        byte[] d = Files.readAllBytes(asset("noise.gif").toPath());
        File half = new File(app.getCacheDir(), "half.gif");
        Files.write(half.toPath(), java.util.Arrays.copyOf(d, d.length / 2));
        check("half", make(Source.open(half)));
    }

    @Test public void b1_importDuplicatesRepairBackup() throws Exception {
        Store st = Store.get(app);
        Store.Sticker a = Library.quick(app, Uri.fromFile(asset("bg2_green.gif")));
        assertNotNull(a);
        assertNull(Library.quick(app, Uri.fromFile(asset("bg2_green.gif"))));
        for (String n : new String[]{"mixed.gif", "anim.webp", "prev3.gif", "v358.mp4", "photo.jpg"}) assertNotNull(n, Library.quick(app, Uri.fromFile(asset(n))));
        Store.Pack p = st.newPack("Test", true);
        for (Store.Sticker s : st.stickers) if (s.animated) p.ids.add(s.id);
        st.touch(p);
        Exporter.makeTray(app, p);
        assertNull(Apps.problem(app, p));
        int v = p.version;
        a.engine = 0;
        assertEquals(1, Library.needRepair(app).size());
        Library.repair(app, a);
        assertEquals(0, Library.needRepair(app).size());
        assertTrue(p.version > v);
        // backup, lose everything, restore
        File zip = new File(app.getCacheDir(), "b.zip");
        Files.write(zip.toPath(), new byte[0]);
        int n = st.stickers.size();
        Backup.save(app, Uri.fromFile(zip));
        for (Store.Sticker s : new java.util.ArrayList<>(st.stickers)) st.deleteSticker(s.id);
        st.deletePack(p);
        int[] r = Backup.restore(app, Uri.fromFile(zip));
        assertEquals(n, r[0]);
        assertEquals(1, r[1]);
        assertTrue(st.trayFile(p.id).exists());
        // what WhatsApp asks for
        try (android.database.Cursor c = app.getContentResolver().query(Uri.parse("content://" + StickerProvider.AUTHORITY + "/metadata/" + p.id), null, null, null, null)) {
            assertTrue(c.moveToFirst());
            assertEquals(1, c.getInt(c.getColumnIndexOrThrow("animated_sticker_pack")));
        }
    }

    private UiDevice dev;

    private UiObject2 find(String text) {
        UiObject2 o = dev.wait(Until.findObject(By.textContains(text)), 15000);
        if (o == null) try { shot("missing_" + text.replaceAll("\\W", "")); } catch (Exception ignored) {}
        assertNotNull("on screen: " + text, o);
        return o;
    }

    private void tap(String text) throws Exception { find(text).click(); Thread.sleep(700); }

    private void shot(String n) throws Exception {
        Thread.sleep(500);
        Bitmap b = ins.getUiAutomation().takeScreenshot();
        try (FileOutputStream o = new FileOutputStream(new File(out, n + ".png"))) { b.compress(Bitmap.CompressFormat.PNG, 100, o); }
    }

    @Test public void c1_useTheApp() throws Exception {
        dev = UiDevice.getInstance(ins);
        app.startActivity(new Intent(app, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        find("Add stickers");
        Thread.sleep(2500);
        shot("1_home");
        Store st = Store.get(app);
        int before = st.stickers.size();
        app.startActivity(new Intent(app, EditorActivity.class).putExtra(EditorActivity.EXTRA_URI, Uri.fromFile(asset("interlaced.gif"))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        find("Crop");
        shot("2_crop");
        tap("▶ Play");
        Thread.sleep(1500);
        find("Pause");
        tap("Background");
        int w = dev.getDisplayWidth(), h = dev.getDisplayHeight();
        dev.click(w / 2, h * 3 / 10); // a colour tap while it plays must not be lost
        Thread.sleep(1500);
        tap("Pause");
        shot("3_background");
        tap("Trim");
        shot("4_trim");
        tap("Text");
        UiObject2 field = dev.wait(Until.findObject(By.clazz("android.widget.EditText")), 5000);
        field.setText("Hello");
        dev.waitForIdle();
        dev.pressBack();
        Thread.sleep(800);
        if (dev.hasObject(By.text("Stay"))) tap("Stay");
        dev.swipe(w / 2, h * 35 / 100, w / 2, h * 20 / 100, 20);
        shot("5_text");
        tap("Undo");
        tap("Save");
        find("Save sticker");
        dev.findObject(By.clazz("android.widget.Button").text(java.util.regex.Pattern.compile("(?i)save"))).click();
        find("to a pack");
        shot("6_saved");
        tap("Test");
        find("Add stickers");
        assertEquals(before + 1, st.stickers.size());
        tap("Packs");
        tap("Test");
        Thread.sleep(2000);
        shot("7_pack");
        dev.pressBack();
        tap("Stickers");
        Thread.sleep(1500);
        // still picture: eraser stroke
        app.startActivity(new Intent(app, EditorActivity.class).putExtra(EditorActivity.EXTRA_URI, Uri.fromFile(asset("photo.jpg"))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        if (dev.wait(Until.hasObject(By.textContains("Already in")), 4000)) dev.findObject(By.text(java.util.regex.Pattern.compile("(?i)make it anyway"))).click();
        tap("Background");
        tap("Eraser");
        dev.swipe(w / 4, h * 2 / 10, w * 3 / 4, h * 35 / 100, 6);
        Thread.sleep(600);
        shot("8_eraser");
        dev.pressBack();
        tap(android.os.Build.VERSION.SDK_INT > 0 ? "Stay" : "");
        // rapid open and close must not crash
        dev.pressBack();
        dev.findObject(By.text(java.util.regex.Pattern.compile("(?i)leave"))).click();
        for (int i = 0; i < 4; i++) {
            app.startActivity(new Intent(app, EditorActivity.class).putExtra(EditorActivity.EXTRA_URI, Uri.fromFile(asset("v1080.mp4"))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            Thread.sleep(250);
            dev.pressBack();
            Thread.sleep(300);
            UiObject2 leave = dev.findObject(By.text(java.util.regex.Pattern.compile("(?i)leave")));
            if (leave != null) leave.click();
        }
        Thread.sleep(1500);
        shot("9_end");
    }
}
