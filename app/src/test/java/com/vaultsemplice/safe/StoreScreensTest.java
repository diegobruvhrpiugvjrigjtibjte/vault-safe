package com.vaultsemplice.safe;

import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Insets;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.EditText;
import android.widget.TextView;

import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Screens for the store listing, taken from the real app: phone and tablets, English and Italian.
 * The photos come from the folder in VSAFE_STORE_PHOTOS; without it the test is skipped.
 */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 35)
public class StoreScreensTest {
    private static final File OUT = new File("build/store");
    private MainActivity a;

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

    private static boolean has(View v, String text) {
        if (v instanceof TextView && v.isShown() && ((TextView) v).getText().toString().contains(text)) return true;
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) if (has(((ViewGroup) v).getChildAt(i), text)) return true;
        return false;
    }

    private boolean has(String text) {
        return has(a.getWindow().getDecorView(), text);
    }

    private void insets() {
        float d = a.getResources().getDisplayMetrics().density;
        WindowInsets in = new WindowInsets.Builder()
            .setInsets(WindowInsets.Type.systemBars(), Insets.of(0, (int) (36 * d), 0, (int) (20 * d))).build();
        ((ViewGroup) a.findViewById(android.R.id.content)).getChildAt(0).dispatchApplyWindowInsets(in);
        idle(300);
    }

    private void shot(String name) throws Exception {
        idle(1500);
        Thread.sleep(250);
        idle(500);
        View root = a.getWindow().getDecorView();
        Bitmap b = Bitmap.createBitmap(root.getWidth(), root.getHeight(), Bitmap.Config.ARGB_8888);
        root.draw(new Canvas(b));
        OUT.mkdirs();
        try (FileOutputStream out = new FileOutputStream(new File(OUT, name + ".png"))) {
            b.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
    }

    private void keys(String digits) {
        for (char c : digits.toCharArray()) a.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_0 + (c - '0')));
    }

    private void photo(File dir, String file, String name, boolean fav) throws Exception {
        byte[] data = Files.readAllBytes(new File(dir, file).toPath());
        SafeStore.Item d = new SafeStore.Item();
        byte[] thumb = Media.thumbFromBytes(data, SafeStore.PHOTO, "image/jpeg", d);
        a.store.add(new ByteArrayInputStream(data), name, "image/jpeg", d, thumb, null);
    }

    private void walk(String tag, boolean it) throws Exception {
        String env = System.getenv("VSAFE_STORE_PHOTOS");
        Assume.assumeTrue(env != null && new File(env).isDirectory());
        File dir = new File(env);
        SafeApp.app.prefs.edit().putBoolean(SnowView.PREF, false).commit();
        a = Robolectric.buildActivity(MainActivity.class).setup().get();
        a.device = new SafeCoreTest.TestBinder();
        insets();
        a.setLanguage(it);
        a.showWelcome();
        insets();
        shot(tag + "-welcome");

        SafeStore s = a.store;
        a.showCreatePassword();
        idle(500);
        List<EditText> f = new ArrayList<>();
        fields(a.getWindow().getDecorView(), f);
        f.get(0).setText("Montagna-Blu-2026!");
        f.get(1).setText("Montagna-Blu-2026!");
        press(it ? "Crea la cassaforte" : "Create the safe");
        waitFor(() -> has(it ? "Sblocco rapido" : "Quick unlock"), "safe created");
        shot(tag + "-quick");
        s.keyring.setSecret(Keyring.PIN, s.masterCopy(), "482916", a.device);
        s.keyring.setSecret(Keyring.PAT, s.masterCopy(), "03678", a.device);
        s.saveKeyring();

        photo(dir, "p6.jpg", "IMG_2038.jpg", false);
        photo(dir, "p5.jpg", "IMG_2039.jpg", false);
        photo(dir, "p4.jpg", "IMG_2040.jpg", false);
        s.addBytes(new byte[58_112], it ? "Spese di casa.xlsx" : "Home budget.xlsx", SafeStore.guessMime("x.xlsx"), null);
        note(it ? "Codici armadietto" : "Locker codes", it ? "Palestra: 4 cifre nel portafogli\nUfficio: chiave di riserva in casa" : "Gym: 4 digits, in my wallet\nOffice: spare key at home");
        photo(dir, "p3.jpg", "IMG_2041.jpg", false);
        photo(dir, "p2.jpg", "IMG_2042.jpg", false);
        s.addBytes(new byte[214_300], it ? "Contratto 2026.pdf" : "Contract 2026.pdf", "application/pdf", null);
        photo(dir, "p1.jpg", "IMG_2043.jpg", false);
        String noteName = it ? "Viaggio di maggio" : "Trip in May";
        note(noteName, it ? "Volo alle 9:40, gate sul biglietto.\n\nAppartamento: chiavi nella cassetta vicino alla porta, codice arrivato per messaggio.\n\nDa portare:\n• passaporto\n• tessera sanitaria\n• caricatore" : "Flight at 9:40, gate on the ticket.\n\nApartment: keys in the box next to the door, the code came by text message.\n\nTo bring:\n• passport\n• health card\n• charger");
        s.addBytes(new byte[96_700], it ? "Assicurazione auto.pdf" : "Car insurance.pdf", "application/pdf", null);
        photo(dir, "p7.jpg", "IMG_2044.jpg", false);

        a.home.show();
        waitFor(() -> has(it ? "Cassaforte" : "Safe"), "home");
        shot(tag + "-home");

        int at = -1;
        for (int i = 0; i < a.home.shown.size(); i++) if (a.home.shown.get(i).name.equals("IMG_2043.jpg")) at = i;
        assertTrue(at >= 0);
        a.viewer.open(a.home.shown, at);
        idle(2500);
        Thread.sleep(900);
        shot(tag + "-photo");
        a.onBackPressed();
        idle(500);

        SafeStore.Item n = null;
        for (SafeStore.Item x : s.items()) if (x.name.equals(noteName)) n = x;
        a.home.showNote(n);
        waitFor(() -> has("9:40"), "note");
        shot(tag + "-note");
        a.onBackPressed();
        idle(500);
        a.settings.show();
        shot(tag + "-settings");

        a.app.lock();
        idle(800);
        a.showLock(Keyring.PIN);
        idle(400);
        keys("482");
        shot(tag + "-pin");
        a.showLock(Keyring.PAT);
        shot(tag + "-pattern");
        a.app.prefs.edit().putString("theme", "dark").apply();
        a.applyTheme();
        a.showLock(Keyring.PIN);
        idle(400);
        keys("48");
        shot(tag + "-pin-dark");
        a.showLock(Keyring.PIN);
        idle(300);
        keys("482916");
        waitFor(s::isOpen, "unlocked");
        a.home.show();
        shot(tag + "-home-dark");
        a.app.prefs.edit().putString("theme", "light").apply();
        a.setLanguage(false);
    }

    private void note(String title, String body) throws Exception {
        a.store.addBytes(Home.noteBytes(title, body), title, Home.NOTE_MIME, null);
    }

    private static void fields(View v, List<EditText> out) {
        if (v instanceof EditText && v.isShown()) out.add((EditText) v);
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) fields(((ViewGroup) v).getChildAt(i), out);
    }

    private void press(String label) {
        assertTrue("button " + label, press(a.getWindow().getDecorView(), label));
    }

    private static boolean press(View v, String label) {
        if (v instanceof android.widget.Button && label.contentEquals(((TextView) v).getText())) return v.performClick();
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) if (press(((ViewGroup) v).getChildAt(i), label)) return true;
        return false;
    }

    @Test @Config(qualifiers = "w411dp-h823dp-xxhdpi") public void phoneEn() throws Exception { walk("phone-en", false); }
    @Test @Config(qualifiers = "w411dp-h823dp-xxhdpi") public void phoneIt() throws Exception { walk("phone-it", true); }
    @Test @Config(qualifiers = "w600dp-h960dp-xhdpi") public void tablet7En() throws Exception { walk("t7-en", false); }
    @Test @Config(qualifiers = "w600dp-h960dp-xhdpi") public void tablet7It() throws Exception { walk("t7-it", true); }
    @Test @Config(qualifiers = "w1280dp-h800dp-land-xhdpi") public void tablet10En() throws Exception { walk("t10-en", false); }
    @Test @Config(qualifiers = "w1280dp-h800dp-land-xhdpi") public void tablet10It() throws Exception { walk("t10-it", true); }
}
