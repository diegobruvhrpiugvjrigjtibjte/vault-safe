package com.vaultsemplice.safe;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Switch;
import android.widget.TextView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;
import java.io.FileOutputStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.List;

/** Snow: it settles on the buttons, falls off when they are pressed (never on the PIN pad), and follows the setting. */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 35, qualifiers = "w393dp-h852dp-xhdpi")
public class SnowTest {
    private static void idle(long ms) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));
    }

    private static <T extends View> List<T> find(View v, Class<T> type) {
        List<T> out = new ArrayList<>();
        if (type.isInstance(v) && v.isShown()) out.add(type.cast(v));
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) out.addAll(find(((ViewGroup) v).getChildAt(i), type));
        return out;
    }

    private static TextView text(MainActivity a, String label) {
        for (TextView t : find(a.root, TextView.class)) if (label.contentEquals(t.getText())) return t;
        throw new AssertionError("no " + label);
    }

    private static void shot(MainActivity a, String name) throws Exception {
        View root = a.getWindow().getDecorView();
        Bitmap b = Bitmap.createBitmap(root.getWidth(), root.getHeight(), Bitmap.Config.ARGB_8888);
        root.draw(new Canvas(b));
        File dir = new File("build/screens");
        dir.mkdirs();
        try (FileOutputStream out = new FileOutputStream(new File(dir, name + ".png"))) {
            b.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
    }

    private static void touch(MainActivity a, View v, int action) {
        int[] at = new int[2];
        v.getLocationInWindow(at);
        long t = SystemClock.uptimeMillis();
        a.root.dispatchTouchEvent(MotionEvent.obtain(t, t, action, at[0] + v.getWidth() / 2f, at[1] + v.getHeight() / 2f, 0));
    }

    private static MainActivity open() {
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().get();
        a.device = new SafeCoreTest.TestBinder();
        idle(1000);
        return a;
    }

    @Test
    public void season() {
        Calendar last = new GregorianCalendar(2027, Calendar.JANUARY, 8, 23, 59), over = new GregorianCalendar(2027, Calendar.JANUARY, 9);
        Calendar next = new GregorianCalendar(2027, Calendar.DECEMBER, 1);
        assertEquals(2026, SnowView.seasonOf(new GregorianCalendar(2026, Calendar.DECEMBER, 1)));
        assertEquals(2026, SnowView.seasonOf(last));
        assertEquals(0, SnowView.seasonOf(over));
        assertEquals(0, SnowView.seasonOf(new GregorianCalendar(2026, Calendar.NOVEMBER, 30)));
        android.content.SharedPreferences p = SafeApp.app.prefs;
        p.edit().remove(SnowView.PREF).remove(SnowView.PREF_SEASON).commit();
        assertTrue(SnowView.due(p, last));
        assertFalse("turns itself off", SnowView.due(p, over));
        p.edit().putBoolean(SnowView.PREF, true).commit(); // saved by 1.0.2, without the season
        assertTrue(SnowView.due(p, last));
        assertFalse(SnowView.due(p, over));
        p.edit().putInt(SnowView.PREF_SEASON, 2026).commit();
        assertFalse("turned on in December: ends with the season", SnowView.due(p, over));
        assertTrue(SnowView.due(p, next));
        p.edit().putInt(SnowView.PREF_SEASON, 0).commit();
        assertTrue("turned back on after the holidays: stays", SnowView.due(p, over));
        p.edit().putBoolean(SnowView.PREF, false).commit();
        assertFalse(SnowView.due(p, next));
    }

    /** The app left open when the season ends. */
    @Test
    public void stopsWhileOpen() {
        SafeApp.app.prefs.edit().putBoolean(SnowView.PREF, true).putInt(SnowView.PREF_SEASON, 0).commit();
        MainActivity a = open();
        assertTrue(a.snow.snowing());
        SafeApp.app.prefs.edit().putInt(SnowView.PREF_SEASON, 2001).commit(); // a season that is over...
        boolean now = SnowView.due(SafeApp.app.prefs, Calendar.getInstance()); // ...but today may be in another one
        idle(62000);
        assertEquals(now, a.snow.snowing());
        SafeApp.app.prefs.edit().putBoolean(SnowView.PREF, false).commit();
        idle(62000);
        assertFalse(a.snow.snowing());
    }

    @Test
    public void settlesFallsAndFollowsTheSetting() throws Exception {
        SafeApp.app.prefs.edit().putBoolean(SnowView.PREF, true).putInt(SnowView.PREF_SEASON, 0).putString("theme", "light").commit();
        MainActivity a = open();
        TextView create = text(a, "Create my safe");
        for (int i = 0; i < 200 && a.snow.depthOn(create) < 8; i++) idle(1000);
        assertTrue("depth " + a.snow.depthOn(create), a.snow.depthOn(create) >= 8);
        shot(a, "snow-welcome");
        float before = a.snow.depthOn(create);
        touch(a, create, MotionEvent.ACTION_DOWN);
        idle(250);
        shot(a, "snow-press");
        assertTrue("the press shakes it off", a.snow.depthOn(create) < before * 0.5f);
        touch(a, create, MotionEvent.ACTION_UP);
        idle(900);
        assertEquals("the touch went through the snow", 2, find(a.root, EditText.class).size());

        // settings: the switch
        a.store.create("Montagna-Blu-2026!");
        a.settings.show();
        idle(800);
        Switch sw = null;
        for (Switch s : find(a.root, Switch.class)) if (find((View) s.getParent(), TextView.class).get(0).getText().toString().equals("Snow on the buttons")) sw = s;
        assertTrue(sw.isChecked());
        sw.setChecked(false);
        idle(200);
        assertFalse(a.snow.snowing());
        assertFalse(SafeApp.app.prefs.getBoolean(SnowView.PREF, true));
        sw.setChecked(true);
        idle(200);
        assertTrue(a.snow.snowing());
        // a photo or a video is never covered
        a.setScreen(new View(a), null, true);
        assertFalse(a.snow.snowing());
    }

    /** Clean keys would tell which digits were pressed: on the PIN pad the snow stays where it is. */
    @Test
    public void pinPadKeepsItsSnow() throws Exception {
        SafeApp.app.prefs.edit().putBoolean(SnowView.PREF, true).putInt(SnowView.PREF_SEASON, 0).putString("theme", "dark").commit();
        MainActivity a = open();
        a.setScreen(a.scroll(a.new PinEntry(6).pad), null, false);
        idle(500);
        TextView five = text(a, "5");
        for (int i = 0; i < 300 && a.snow.depthOn(five) < 6; i++) idle(1000);
        float before = a.snow.depthOn(five);
        assertTrue("depth " + before, before >= 6);
        shot(a, "snow-pin");
        touch(a, five, MotionEvent.ACTION_DOWN);
        idle(250);
        touch(a, five, MotionEvent.ACTION_UP);
        idle(100);
        assertTrue(a.snow.depthOn(five) >= before);
    }
}
