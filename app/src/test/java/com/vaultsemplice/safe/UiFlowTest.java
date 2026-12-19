package com.vaultsemplice.safe;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Walks through the real screens (no emulator on this PC) and saves screenshots in build/screens:
 * welcome, master password, quick unlock, grid, photo viewer, note, settings, lock screens (PIN, pattern,
 * password) in English, Italian and dark theme. Unlocks with the PIN typed on the keyboard.
 */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 35, qualifiers = "w393dp-h852dp-xhdpi")
public class UiFlowTest {
    private static final File OUT = new File("build/screens");

    private static void idle(long ms) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));
    }

    private static void waitFor(BooleanSupplier ok, String what) throws Exception {
        long end = System.currentTimeMillis() + 60_000;
        while (!ok.getAsBoolean()) {
            if (System.currentTimeMillis() > end) throw new AssertionError("timeout: " + what);
            idle(60);
            Thread.sleep(40);
        }
        idle(1500);
    }

    private static void shot(MainActivity a, String name) throws Exception {
        idle(1500);
        View root = a.getWindow().getDecorView();
        Bitmap b = Bitmap.createBitmap(root.getWidth(), root.getHeight(), Bitmap.Config.ARGB_8888);
        root.draw(new Canvas(b));
        OUT.mkdirs();
        try (FileOutputStream out = new FileOutputStream(new File(OUT, name + ".png"))) {
            b.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
    }

    private static <T extends View> List<T> find(View v, Class<T> type) {
        List<T> out = new ArrayList<>();
        collect(v, type, out);
        return out;
    }

    private static <T extends View> void collect(View v, Class<T> type, List<T> out) {
        if (type.isInstance(v) && v.isShown()) out.add(type.cast(v));
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) collect(g.getChildAt(i), type, out);
        }
    }

    private static Button button(MainActivity a, String label) {
        for (Button b : find(a.getWindow().getDecorView(), Button.class)) if (label.contentEquals(b.getText())) return b;
        throw new AssertionError("no button " + label);
    }

    private static boolean hasText(MainActivity a, String text) {
        for (TextView t : find(a.getWindow().getDecorView(), TextView.class)) if (t.getText().toString().contains(text)) return true;
        return false;
    }

    private static byte[] photo(int w, int h, int c1, int c2) {
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        c.drawColor(c1);
        p.setColor(c2);
        c.drawCircle(w * 0.62f, h * 0.4f, Math.min(w, h) * 0.28f, p);
        p.setColor(Color.argb(140, 255, 255, 255));
        c.drawRect(0, h * 0.72f, w, h, p);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.JPEG, 90, out);
        return out.toByteArray();
    }

    private static void addPhoto(SafeStore s, String name, int c1, int c2) throws Exception {
        byte[] data = photo(1600, 1200, c1, c2);
        SafeStore.Item d = new SafeStore.Item();
        byte[] thumb = Media.thumbFromBytes(data, SafeStore.PHOTO, "image/jpeg", d);
        s.add(new java.io.ByteArrayInputStream(data), name, "image/jpeg", d, thumb, null);
    }

    @Test
    public void launcherIcon() throws Exception {
        android.content.Context ctx = org.robolectric.RuntimeEnvironment.getApplication();
        android.graphics.drawable.Drawable d = ctx.getDrawable(R.mipmap.ic_launcher);
        Bitmap b = Bitmap.createBitmap(432, 432, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        d.setBounds(0, 0, 432, 432);
        d.draw(c);
        OUT.mkdirs();
        try (FileOutputStream out = new FileOutputStream(new File(OUT, "00-icon.png"))) {
            b.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
    }

    @Test
    public void walkThroughTheApp() throws Exception {
        SafeApp.app.prefs.edit().putBoolean(SnowView.PREF, false).commit(); // the snow has its own test
        ActivityController<MainActivity> ctl = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = ctl.get();
        SafeCoreTest.TestBinder phone = new SafeCoreTest.TestBinder();
        a.device = phone;
        idle(2000);
        assertTrue(hasText(a, "Create my safe"));
        shot(a, "01-welcome-en");

        // create the safe through the real form
        button(a, "Create my safe").performClick();
        idle(800);
        List<EditText> fields = find(a.getWindow().getDecorView(), EditText.class);
        assertEquals(2, fields.size());
        fields.get(0).setText("short");
        button(a, "Create the safe").performClick();
        idle(300);
        assertTrue(hasText(a, "at least 10 characters"));
        fields.get(0).setText("Montagna-Blu-2026!");
        fields.get(1).setText("Montagna-Blu-2026?");
        button(a, "Create the safe").performClick();
        idle(300);
        assertTrue(hasText(a, "different"));
        fields.get(1).setText("Montagna-Blu-2026!");
        shot(a, "02-password");
        button(a, "Create the safe").performClick();
        waitFor(() -> hasText(a, "Quick unlock"), "safe created");
        assertTrue(a.store.exists());
        assertTrue(a.store.isOpen());
        shot(a, "03-quick-unlock");

        // PIN through the real screen: digits, confirm, save
        a.showPinSetup(() -> a.showQuickSetup(true));
        idle(500);
        for (char c : "482916".toCharArray()) a.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_0 + (c - '0')));
        shot(a, "04-pin-setup");
        button(a, "Continue").performClick();
        idle(300);
        for (char c : "482916".toCharArray()) a.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_0 + (c - '0')));
        button(a, "Continue").performClick();
        waitFor(() -> a.store.keyring.has(Keyring.PIN), "pin saved");
        waitFor(() -> hasText(a, "Quick unlock"), "back to quick setup");
        a.store.keyring.setSecret(Keyring.PAT, a.store.masterCopy(), "03678", phone);
        a.store.saveKeyring();

        // contents
        SafeStore s = a.store;
        addPhoto(s, "Passport scan.jpg", Color.rgb(32, 52, 92), Color.rgb(240, 180, 80));
        addPhoto(s, "IMG_2041.jpg", Color.rgb(30, 110, 90), Color.rgb(250, 240, 220));
        addPhoto(s, "IMG_2042.jpg", Color.rgb(140, 60, 70), Color.rgb(250, 210, 120));
        addPhoto(s, "Car insurance.jpg", Color.rgb(200, 205, 215), Color.rgb(60, 80, 160));
        s.addBytes(Home.noteBytes("Bank codes", "Card PIN reminder: in the drawer\nOnline banking user: d.rossi"), "Bank codes", Home.NOTE_MIME, null);
        s.addBytes(Home.noteBytes("Wi-Fi at home", "Network: Casa\nPassword: on the router label"), "Wi-Fi at home", Home.NOTE_MIME, null);
        s.addBytes("%PDF-1.4 not really a pdf".getBytes(StandardCharsets.US_ASCII), "Contract 2026.pdf", "application/pdf", null);
        s.addBytes(new byte[2048], "Tax return.xlsx", SafeStore.guessMime("x.xlsx"), null);
        s.addBytes("hello".getBytes(StandardCharsets.UTF_8), "readme.txt", "text/plain", null);
        assertEquals(9, s.items().size());
        a.home.show();
        waitFor(() -> hasText(a, "9 items"), "grid");
        shot(a, "05-home");

        // photo viewer
        List<SafeStore.Item> photos = new ArrayList<>();
        for (SafeStore.Item it : a.home.shown) if (SafeStore.PHOTO.equals(it.kind)) photos.add(it);
        a.viewer.open(a.home.shown, a.home.shown.indexOf(photos.get(0)));
        idle(2500);
        Thread.sleep(800);
        shot(a, "06-photo");
        a.onBackPressed();
        idle(500);

        // note
        SafeStore.Item note = null;
        for (SafeStore.Item it : s.items()) if (it.name.equals("Bank codes")) note = it;
        a.home.showNote(note);
        SafeStore.Item n = note;
        waitFor(() -> hasText(a, "Online banking"), "note text");
        shot(a, "07-note");
        a.onBackPressed();
        idle(500);

        // a text file in the viewer, then details sheet
        SafeStore.Item txt = null;
        for (SafeStore.Item it : a.home.shown) if (it.name.equals("readme.txt")) txt = it;
        a.viewer.open(a.home.shown, a.home.shown.indexOf(txt));
        waitFor(() -> hasText(a, "hello"), "text viewer");
        a.home.details(txt, null);
        shot(a, "08-details");
        a.onBackPressed();
        a.onBackPressed();
        idle(500);

        // settings
        a.settings.show();
        shot(a, "09-settings");

        // lock: PIN screen, unlock with the keyboard
        a.app.lock();
        idle(800);
        assertFalse(s.isOpen());
        assertTrue(hasText(a, "Enter your PIN"));
        shot(a, "10-lock-pin");
        for (char c : "111111".toCharArray()) a.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_0 + (c - '0')));
        waitFor(() -> hasText(a, "Wrong PIN"), "wrong pin");
        assertFalse(s.isOpen());
        shot(a, "11-lock-wrong");
        idle(1200);
        for (char c : "482916".toCharArray()) a.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_0 + (c - '0')));
        waitFor(s::isOpen, "unlocked with pin");
        waitFor(() -> hasText(a, "Safe"), "home after unlock");
        assertTrue(hasText(a, "wrong attempt"));
        shot(a, "12-after-unlock-report");
        a.onBackPressed();

        // pattern and password screens, Italian
        a.app.lock();
        idle(500);
        a.setLanguage(true);
        a.showLock(Keyring.PAT);
        idle(500);
        assertTrue(hasText(a, "Disegna la sequenza"));
        shot(a, "13-lock-pattern-it");
        a.showLock(Keyring.PW);
        idle(500);
        EditText pw = find(a.getWindow().getDecorView(), EditText.class).get(0);
        pw.setText("Montagna-Blu-2026!");
        button(a, "Apri").performClick();
        waitFor(s::isOpen, "unlocked with password");
        a.home.show();
        idle(500);
        assertTrue(hasText(a, "Cassaforte"));
        shot(a, "14-home-it");

        // dark theme
        a.app.prefs.edit().putString("theme", "dark").apply();
        a.applyTheme();
        a.home.show();
        shot(a, "15-home-dark");
        a.settings.show();
        shot(a, "16-settings-dark");
        a.app.lock();
        idle(500);
        a.showLock(Keyring.PIN);
        shot(a, "17-lock-dark");
        a.setLanguage(false);
        a.app.prefs.edit().putString("theme", "light").apply();
        assertNotNull(n);
    }
}
