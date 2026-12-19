package com.vaultsemplice.safe;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Build;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Snow that falls over a screen and settles on its buttons. It is a transparent layer on top: touches go through it.
 * The same class is used by Vault Semplice, Vault Safe and IR Remote TV (only the package changes), and it behaves
 * like snow.js in the website dashboard.
 *
 * On its own it runs from 1 December to 8 January (two weeks after Christmas), unless animations are off on the phone
 * or the battery saver is on. The choice made in the settings wins, but "on" chosen during the season ends with it, so
 * the snow always turns itself off after the holidays; chosen at another time it stays on.
 */
final class SnowView extends View {
    /** Tag for keys that must not lose their snow when pressed: on a PIN pad the clean keys would give the code away. */
    static final String KEEP = "snow-keep";
    static final String PREF = "snow";
    /** The season in which the choice was made, 0 outside the season. */
    static final String PREF_SEASON = "snow_season";
    /** Choices saved by the first versions have no season: they were made in this one. */
    private static final int FIRST_SEASON = 2026;

    /** For views that draw their own button inside themselves. */
    interface Ledge {
        /** The button, in the coordinates of the view. */
        void ledge(RectF out);
        float ledgeRadius();
        boolean ledgePressed();
    }

    private static final int FRAME_MS = 33;
    private static final int MAX_FLAKES = 70;

    private static final class Shelf {
        final String name;
        final float seed;
        float x, y, w, radius;
        float[] h = new float[0];
        boolean show, pressed, dirty = true;
        final Path body = new Path(), rim = new Path();

        Shelf(String name, float seed) {
            this.name = name;
            this.seed = seed;
        }
    }

    private final ViewGroup host;
    private final SharedPreferences prefs;
    private final float d, col, cap;
    private final boolean dark;
    private final Random rnd = new Random();
    /** x, y, radius, speed, alpha, phase, sway */
    private final List<float[]> flakes = new ArrayList<>();
    /** x, y, radius, vx, vy, life */
    private final List<float[]> clumps = new ArrayList<>();
    private final Map<View, Shelf> shelves = new LinkedHashMap<>();
    private final Map<String, float[]> parked = new HashMap<>();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG), pile = new Paint(Paint.ANTI_ALIAS_FLAG), edge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int[] here = new int[2], there = new int[2];
    private final RectF box = new RectF();
    private final Rect seen = new Rect();
    private boolean wanted, running;
    private long last, nextScan, nextCheck;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!running) return;
            frame(SystemClock.uptimeMillis());
            invalidate();
            postDelayed(this, FRAME_MS);
        }
    };

    /** @param host the views that can carry snow; @param depthDp the deepest layer */
    SnowView(Context context, SharedPreferences prefs, ViewGroup host, boolean dark, float depthDp) {
        super(context);
        this.prefs = prefs;
        this.host = host;
        this.dark = dark;
        d = getResources().getDisplayMetrics().density;
        col = 3 * d;
        cap = depthDp * d;
        setClickable(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        pile.setShader(new LinearGradient(0, -cap, 0, 2 * d, Color.WHITE, dark ? 0xFFC3D2EA : 0xFFBFD2EE, Shader.TileMode.CLAMP));
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeWidth(d);
        edge.setColor(0x99708EBC);
    }

    // ------------------------------------------------------------------ setting

    /** The year of the December of this snow season, or 0 outside it. */
    static int seasonOf(Calendar c) {
        int month = c.get(Calendar.MONTH);
        if (month == Calendar.DECEMBER) return c.get(Calendar.YEAR);
        return month == Calendar.JANUARY && c.get(Calendar.DAY_OF_MONTH) <= 8 ? c.get(Calendar.YEAR) - 1 : 0;
    }

    /** The choice made in the settings, or null when there is none or when it ended with its season. */
    static Boolean choice(SharedPreferences prefs, Calendar now) {
        if (!prefs.contains(PREF)) return null;
        if (!prefs.getBoolean(PREF, false)) return false;
        int season = prefs.getInt(PREF_SEASON, FIRST_SEASON);
        return season == 0 || season == seasonOf(now) ? true : null;
    }

    /** Whether the date and the choice allow the snow. */
    static boolean due(SharedPreferences prefs, Calendar now) {
        Boolean chosen = choice(prefs, now);
        return chosen != null ? chosen : seasonOf(now) != 0;
    }

    static boolean enabled(Context c, SharedPreferences prefs) {
        Calendar now = Calendar.getInstance();
        if (!due(prefs, now)) return false;
        if (choice(prefs, now) != null) return true;
        if (Settings.Global.getFloat(c.getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f) return false;
        PowerManager power = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
        return Build.VERSION.SDK_INT < 21 || power == null || !power.isPowerSaveMode();
    }

    /** Turns the snow on or off and applies it at once. */
    void choose(boolean on) {
        prefs.edit().putBoolean(PREF, on).putInt(PREF_SEASON, seasonOf(Calendar.getInstance())).apply();
        setSnowing(on);
    }

    void setSnowing(boolean on) {
        wanted = on;
        if (!on) {
            shelves.clear();
            parked.clear();
        }
        sync();
    }

    boolean snowing() {
        return running;
    }

    /** For the tests: how many buttons carry snow. */
    int covered() {
        int n = 0;
        for (Shelf s : shelves.values()) if (s.show && top(s) > 0.5f * d) n++;
        return n;
    }

    /** For the tests: the deepest snow on this button, in px. */
    float depthOn(View v) {
        Shelf s = shelves.get(v);
        return s == null ? 0 : top(s);
    }

    private void sync() {
        boolean run = wanted && isAttachedToWindow() && getWindowVisibility() == VISIBLE;
        setVisibility(wanted ? VISIBLE : GONE);
        if (run == running) return;
        running = run;
        removeCallbacks(tick);
        if (run) {
            last = 0;
            nextScan = 0;
            nextCheck = 0;
            post(tick);
        } else {
            flakes.clear();
            clumps.clear();
        }
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        sync();
    }

    @Override protected void onDetachedFromWindow() {
        running = false;
        removeCallbacks(tick);
        super.onDetachedFromWindow();
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        sync();
    }

    // ------------------------------------------------------------------ the buttons

    private void frame(long now) {
        if (now >= nextCheck) { // the app may stay open past the end of the season
            nextCheck = now + 60000;
            if (!due(prefs, Calendar.getInstance())) {
                setSnowing(false);
                return;
            }
        }
        if (getWidth() == 0) return;
        float dt = last == 0 ? 1 : Math.min(3, (now - last) / 16.7f);
        last = now;
        getLocationInWindow(here);
        if (now >= nextScan) {
            nextScan = now + 400;
            scan();
        }
        for (Map.Entry<View, Shelf> e : shelves.entrySet()) {
            View v = e.getKey();
            Shelf s = e.getValue();
            place(v, s);
            boolean down = v instanceof Ledge ? ((Ledge) v).ledgePressed() : v.isPressed();
            if (down && !s.pressed && v.getTag() != KEEP) shake(s);
            s.pressed = down;
        }
        step(dt, now);
    }

    private void scan() {
        List<View> found = new ArrayList<>();
        walk(host, found);
        for (Iterator<Map.Entry<View, Shelf>> it = shelves.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<View, Shelf> e = it.next();
            if (found.contains(e.getKey())) continue;
            // the screen was drawn again: the same button gets its snow back
            if (!e.getKey().isShown()) parked.put(e.getValue().name, e.getValue().h);
            it.remove();
        }
        if (parked.size() > 200) parked.clear();
        Map<String, Integer> count = new HashMap<>();
        for (View v : found) {
            String name = v.getClass().getSimpleName() + "|" + label(v);
            Integer n = count.get(name);
            count.put(name, n = n == null ? 1 : n + 1);
            Shelf s = shelves.get(v);
            if (s == null) shelves.put(v, s = new Shelf(name + "#" + n, shelves.size() * 1.7f));
            measure(v, s);
            int cols = Math.max(4, (int) (s.w / col));
            if (s.h.length == cols) continue;
            float[] old = s.h.length > 0 ? s.h : parked.get(s.name);
            s.h = new float[cols];
            s.dirty = true;
            if (old != null && old.length > 0) for (int i = 0; i < cols; i++) s.h[i] = old[Math.min(old.length - 1, i * old.length / cols)];
        }
    }

    private static String label(View v) {
        if (v instanceof TextView) return ((TextView) v).getText().toString();
        if (v.getContentDescription() != null) return v.getContentDescription().toString();
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) {
            String s = label(((ViewGroup) v).getChildAt(i));
            if (!s.isEmpty()) return s;
        }
        return "";
    }

    private void walk(View v, List<View> found) {
        if (v == this || v.getVisibility() != VISIBLE || v.getAlpha() < 0.3f || v instanceof EditText) return;
        if (v instanceof Ledge || (v.isClickable() && v.getHeight() <= 130 * d && background(v) >= 0)) {
            if (v.getWidth() >= 30 * d && v.getHeight() >= 20 * d) found.add(v);
            return;
        }
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) walk(((ViewGroup) v).getChildAt(i), found);
    }

    /** Corner radius of the button background, or -1 if there is nothing to see (text links, unselected tabs). */
    private static float background(View v) {
        if (Build.VERSION.SDK_INT < 24) return -1;
        Drawable b = v.getBackground();
        while (b instanceof LayerDrawable && ((LayerDrawable) b).getNumberOfLayers() > 0) b = ((LayerDrawable) b).getDrawable(0);
        if (!(b instanceof GradientDrawable)) return -1;
        GradientDrawable g = (GradientDrawable) b;
        if (g.getColors() == null && (g.getColor() == null || Color.alpha(g.getColor().getDefaultColor()) < 20)) return -1;
        return g.getShape() == GradientDrawable.OVAL ? v.getHeight() / 2f : g.getCornerRadius();
    }

    private void measure(View v, Shelf s) {
        if (v instanceof Ledge) {
            ((Ledge) v).ledge(box);
            s.radius = ((Ledge) v).ledgeRadius();
        } else {
            box.set(0, 0, v.getWidth(), v.getHeight());
            s.radius = background(v);
        }
        s.radius = Math.max(0, Math.min(s.radius, Math.min(box.width(), box.height()) / 2));
        s.w = box.width() - s.radius * 0.6f;
        v.getLocationInWindow(there);
        s.x = there[0] - here[0] + box.left + s.radius * 0.3f;
        s.y = there[1] - here[1] + box.top;
    }

    private void place(View v, Shelf s) {
        s.show = false;
        if (!v.isShown() || !v.getGlobalVisibleRect(seen)) return;
        measure(v, s);
        // scrolled out of its area: no snow over the rest of the screen
        s.show = seen.height() >= Math.min(v.getHeight(), 20 * d) && s.y > 0 && s.y < getHeight() && !clippedAtTop(v);
    }

    private static boolean clippedAtTop(View v) {
        Rect part = new Rect();
        return !v.getLocalVisibleRect(part) || part.top > 1;
    }

    /** Rounded corners: how far below the top edge the surface is at this column. */
    private float curve(Shelf s, int i) {
        float r = s.radius;
        if (r <= 0) return 0;
        float x = r * 0.3f + i * col, e = Math.min(x, s.w + r * 0.6f - x);
        return e >= r ? 0 : r - (float) Math.sqrt(Math.max(0, r * r - (r - e) * (r - e)));
    }

    /** Deepest snow at this column: thinner at the ends, with gentle humps that differ from button to button. */
    private float limit(Shelf s, int i) {
        double ends = Math.min(1, Math.sqrt((Math.min(i, s.h.length - 1 - i) + 0.1) / 5));
        return (float) (cap * ends * (0.78 + 0.14 * Math.sin(i * 0.23 + s.seed) + 0.08 * Math.sin(i * 0.61 + s.seed * 2.3)));
    }

    private static float top(Shelf s) {
        float m = 0;
        for (float h : s.h) if (h > m) m = h;
        return m;
    }

    private void settle(Shelf s, int i, float volume) {
        for (int k = -8; k <= 8; k++) {
            int j = i + k;
            if (j >= 0 && j < s.h.length) s.h[j] = Math.min(limit(s, j), s.h[j] + volume / col * 0.1f * (float) Math.exp(-(k * k) / 32.0));
        }
        s.dirty = true;
    }

    private void shake(Shelf s) {
        for (int i = 0; i < s.h.length; i++) {
            if (i % 2 == 0 && s.h[i] > 0.8f * d && clumps.size() < 160) {
                clumps.add(new float[] {s.x + i * col, s.y + curve(s, i) - s.h[i] / 2, 0.8f * d + s.h[i] * 0.24f, (rnd.nextFloat() - 0.5f) * 1.6f * d, (-0.6f - rnd.nextFloat() * 0.9f) * d, 1});
            }
            s.h[i] *= 0.1f;
        }
        s.dirty = true;
    }

    // ------------------------------------------------------------------ the flakes

    private void reset(float[] f, boolean fromTop) {
        float z = rnd.nextFloat();
        f[0] = rnd.nextFloat() * (getWidth() + 60 * d) - 30 * d;
        f[1] = fromTop ? -(6 + rnd.nextFloat() * 40) * d : rnd.nextFloat() * getHeight();
        f[2] = (0.9f + z * 2) * d;
        f[3] = (0.75f + z * 1.15f) * d;
        f[4] = 0.45f + z * 0.45f;
        f[5] = rnd.nextFloat() * 6.28f;
        f[6] = (0.2f + rnd.nextFloat() * 0.5f) * d;
    }

    private void step(float dt, long now) {
        int want = (int) Math.max(26, Math.min(MAX_FLAKES, getWidth() / d * (getHeight() / d) / 11000f));
        while (flakes.size() < want) {
            float[] f = new float[7];
            reset(f, false);
            flakes.add(f);
        }
        while (flakes.size() > want) flakes.remove(flakes.size() - 1);
        float wind = (float) (Math.sin(now / 9000.0) * 0.35 + Math.sin(now / 3700.0) * 0.15);
        for (float[] f : flakes) {
            float y0 = f[1];
            f[5] += 0.03f * dt;
            f[1] += f[3] * dt;
            f[0] += (wind * f[3] + (float) Math.sin(f[5]) * f[6] * 0.6f) * dt;
            boolean done = f[1] > getHeight() + 6 * d;
            for (Shelf s : shelves.values()) {
                if (!s.show || s.h.length == 0 || f[0] < s.x || f[0] > s.x + s.w || f[1] < s.y - cap - 2 * d || y0 > s.y + s.radius) continue;
                int i = Math.min(s.h.length - 1, (int) ((f[0] - s.x) / col));
                float surface = s.y + curve(s, i) - s.h[i];
                if (y0 <= surface && f[1] > surface && rnd.nextFloat() < 0.55f) { // the others pass in front, so the lower buttons get their share
                    float r = f[2] / d;
                    settle(s, i, r * r * 12 * d * d);
                    done = true;
                    break;
                }
            }
            if (done) reset(f, true);
        }
        for (Iterator<float[]> it = clumps.iterator(); it.hasNext(); ) {
            float[] c = it.next();
            c[4] += 0.16f * d * dt;
            c[0] += c[3] * dt;
            c[1] += c[4] * dt;
            c[5] -= 0.016f * dt;
            if (c[5] <= 0 || c[1] > getHeight() + 8 * d) it.remove();
        }
    }

    // ------------------------------------------------------------------ drawing

    @Override protected void onDraw(Canvas c) {
        if (!running) return;
        paint.setColor(dark ? Color.WHITE : 0xFF9FB4D4);
        for (float[] f : flakes) {
            paint.setAlpha((int) (255 * (dark ? f[4] * 0.8f : f[4])));
            c.drawCircle(f[0], f[1], f[2], paint);
        }
        for (Shelf s : shelves.values()) {
            if (!s.show) continue;
            if (s.dirty) build(s);
            c.save();
            c.translate(s.x, s.y);
            if (!dark) c.drawPath(s.rim, edge);
            c.drawPath(s.body, pile);
            c.restore();
        }
        paint.setColor(Color.WHITE);
        for (float[] k : clumps) {
            paint.setAlpha((int) (255 * Math.min(1, k[5] * 1.6f)));
            c.drawCircle(k[0], k[1], k[2], paint);
            if (!dark) c.drawCircle(k[0], k[1], k[2], edge);
        }
    }

    /** The outline of the snow on one button, kept until more snow lands on it. */
    private void build(Shelf s) {
        s.dirty = false;
        s.body.rewind();
        s.rim.rewind();
        float least = 0.35f * d;
        for (int from = 0; from < s.h.length; from++) {
            if (s.h[from] < least) continue;
            int to = from;
            while (to + 1 < s.h.length && s.h[to + 1] >= least) to++;
            if (to > from) {
                ridge(s.rim, s, from, to);
                ridge(s.body, s, from, to);
                for (int i = to; i >= from; i--) s.body.lineTo(x(i), foot(s, i));
                s.body.close();
            }
            from = to;
        }
    }

    private float x(int i) {
        return i * col + col / 2;
    }

    private float ridgeY(Shelf s, int i) {
        return curve(s, i) - s.h[i];
    }

    private float foot(Shelf s, int i) {
        return curve(s, i) + Math.min(d, s.h[i]);
    }

    private void ridge(Path p, Shelf s, int from, int to) {
        p.moveTo(x(from), foot(s, from));
        p.lineTo(x(from), ridgeY(s, from));
        for (int i = from + 1; i <= to; i++) p.quadTo(x(i - 1), ridgeY(s, i - 1), (x(i - 1) + x(i)) / 2, (ridgeY(s, i - 1) + ridgeY(s, i)) / 2);
        p.lineTo(x(to), ridgeY(s, to));
        p.lineTo(x(to), foot(s, to));
    }
}
