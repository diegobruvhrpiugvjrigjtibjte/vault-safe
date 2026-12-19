package com.vaultsemplice.safe;

import android.app.Activity;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.HashMap;
import java.util.Map;

import javax.crypto.Cipher;

/**
 * Vault Safe: one activity, screens built in code (same approach as the Vault Semplice app).
 * Welcome and setup, the lock screen, and the shared pieces (sheets, messages, progress).
 * The list of files is in Home, the viewers in Viewer, the settings in Settings.
 */
public final class MainActivity extends Activity {
    SafeApp app;
    SafeStore store;
    Ui ui;
    final Handler main = new Handler(Looper.getMainLooper());
    Keyring.DeviceBinder device = new Device();

    FrameLayout root;
    FrameLayout content;
    FrameLayout overlay;
    /** Snow between the screen and the sheets; built again when the theme changes. */
    SnowView snow;
    Insets bars = Insets.NONE;
    Insets ime = Insets.NONE;
    boolean fullBleed;
    Runnable backAction;
    Runnable resizeAction;

    Home home;
    Viewer viewer;
    Settings settings;

    /** Files shared to the safe before it was unlocked. */
    Intent pendingShare;

    private View sheetView;
    private Runnable sheetClosed;
    private CancellationSignal bioCancel;
    private Runnable lockTicker;

    // ------------------------------------------------------------------ lifecycle

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        app = SafeApp.app;
        store = app.store;
        getWindow().setDecorFitsSystemWindows(false);
        applySecureFlag();
        root = new FrameLayout(this);
        content = new FrameLayout(this);
        overlay = new FrameLayout(this);
        root.addView(content, new FrameLayout.LayoutParams(-1, -1));
        root.addView(overlay, new FrameLayout.LayoutParams(-1, -1));
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            ime = insets.getInsets(WindowInsets.Type.ime());
            applyPadding();
            return WindowInsets.CONSUMED;
        });
        setContentView(root);
        home = new Home(this);
        viewer = new Viewer(this);
        settings = new Settings(this);
        applyTheme();
        app.onLocked = () -> main.post(() -> {
            viewer.leave();
            if (store.exists()) showLock(null);
        });
        if (isShare(getIntent())) pendingShare = getIntent();
        start();
    }

    private void start() {
        if (!store.exists()) {
            showWelcome();
        } else if (store.isOpen()) {
            home.show();
            consumeShare();
        } else {
            showLock(null);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (isShare(intent)) {
            pendingShare = intent;
            if (store.isOpen()) consumeShare();
        }
    }

    private static boolean isShare(Intent i) {
        return i != null && (Intent.ACTION_SEND.equals(i.getAction()) || Intent.ACTION_SEND_MULTIPLE.equals(i.getAction()));
    }

    void consumeShare() {
        if (pendingShare == null || !store.isOpen()) return;
        Intent i = pendingShare;
        pendingShare = null;
        home.importShared(i);
    }

    @Override
    protected void onStart() {
        super.onStart();
        long since = app.backgroundSince;
        app.backgroundSince = 0;
        if (since > 0 && store.isOpen()) {
            long away = System.currentTimeMillis() - since;
            long limit = app.expectingReturn ? Math.max(app.autoLockMs(), 10 * 60_000L) : app.autoLockMs();
            if (away >= limit) app.lock();
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (isChangingConfigurations()) return;
        app.backgroundSince = System.currentTimeMillis();
        viewer.pause();
        if (app.autoLockMs() == 0 && !app.expectingReturn && store.isOpen()) app.lock();
    }

    @Override
    protected void onDestroy() {
        if (app.onLocked != null) app.onLocked = null;
        viewer.release();
        super.onDestroy();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        boolean dark = isDark();
        if (dark != ui.dark) {
            applyTheme();
            rerender();
        } else if (resizeAction != null) {
            resizeAction.run();
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (sheetView != null) {
            closeSheet();
            return;
        }
        if (backAction != null) {
            backAction.run();
            return;
        }
        super.onBackPressed();
    }

    // ------------------------------------------------------------------ results from other apps

    interface Result {
        void on(int code, Intent data);
    }

    private final Map<Integer, Result> results = new HashMap<>();
    private int nextRequest = 100;

    void launch(Intent intent, Result result) {
        int req = nextRequest++;
        results.put(req, result);
        app.expectingReturn = true;
        try {
            startActivityForResult(intent, req);
        } catch (Exception e) {
            results.remove(req);
            app.expectingReturn = false;
            toast(L.t("No app on this phone can do this.", "Nessuna app sul telefono può farlo."));
        }
    }

    @Override
    protected void onActivityResult(int request, int code, Intent data) {
        super.onActivityResult(request, code, data);
        app.expectingReturn = false;
        Result r = results.remove(request);
        if (r != null && (store.isOpen() || !store.exists())) r.on(code, data);
    }

    // ------------------------------------------------------------------ theme, language, window

    boolean isDark() {
        String theme = app.prefs.getString("theme", "system");
        if ("dark".equals(theme)) return true;
        if ("light".equals(theme)) return false;
        return (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    void applyTheme() {
        ui = new Ui(this, isDark());
        root.setBackgroundColor(ui.bg);
        getWindow().getDecorView().setBackgroundColor(ui.bg);
        setBarsLight(!ui.dark);
        if (snow != null) root.removeView(snow);
        snow = new SnowView(this, app.prefs, content, ui.dark, 8);
        root.addView(snow, root.indexOfChild(overlay), new FrameLayout.LayoutParams(-1, -1));
        snow.setSnowing(!fullBleed && SnowView.enabled(this, app.prefs));
    }

    void setBarsLight(boolean light) {
        WindowInsetsController c = getWindow().getInsetsController();
        if (c == null) return;
        int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        c.setSystemBarsAppearance(light ? mask : 0, mask);
    }

    void applySecureFlag() {
        if (app.prefs.getBoolean("blockScreenshots", true)) getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }

    void setLanguage(boolean italian) {
        L.it = italian;
        app.prefs.edit().putString("lang", italian ? "it" : "en").apply();
    }

    /** Builds the current screen again (after a theme or language change). */
    Runnable rerenderAction;

    void rerender() {
        if (rerenderAction != null) rerenderAction.run();
    }

    private void applyPadding() {
        int bottom = Math.max(bars.bottom, ime.bottom);
        if (fullBleed) content.setPadding(0, 0, 0, 0);
        else content.setPadding(bars.left, bars.top, bars.right, bottom);
    }

    /** Shows a screen. {@code back} runs on the back gesture (null = leave the app). */
    void setScreen(View view, Runnable back, boolean bleed) {
        currentPin = null;
        hideKeyboard();
        closeSheetNow();
        fullBleed = bleed;
        snow.setSnowing(!bleed && SnowView.enabled(this, app.prefs)); // never over a photo or a video
        backAction = back;
        resizeAction = null;
        applyPadding();
        content.removeAllViews();
        content.addView(view, new FrameLayout.LayoutParams(-1, -1));
        if (!bleed) setBarsLight(!ui.dark);
    }

    ScrollView scroll(LinearLayout body) {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setClipToPadding(false);
        sv.setVerticalScrollBarEnabled(false);
        body.setPadding(ui.dp(22), ui.dp(12), ui.dp(22), ui.dp(28));
        sv.addView(body, new FrameLayout.LayoutParams(-1, -2));
        return sv;
    }

    /** Small top bar: back arrow and title. */
    LinearLayout topBar(String title, Runnable back) {
        LinearLayout bar = ui.row();
        bar.setPadding(ui.dp(4), ui.dp(4), ui.dp(8), ui.dp(4));
        if (back != null) bar.addView(iconButton(R.drawable.ic_back, ui.text, v -> back.run()));
        TextView t = ui.text(title, 18, ui.text, true);
        t.setPadding(ui.dp(back != null ? 4 : 16), 0, 0, 0);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        bar.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        return bar;
    }

    ImageView iconButton(int res, int color, View.OnClickListener click) {
        ImageView b = new ImageView(this);
        b.setImageResource(res);
        b.setColorFilter(color);
        int p = ui.dp(12);
        b.setPadding(p, p, p, p);
        b.setBackground(ui.ripple(ui.shape(Color.TRANSPARENT, 0, 0, 24), 24));
        b.setLayoutParams(new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));
        b.setOnClickListener(click);
        return b;
    }

    void hideKeyboard() {
        View f = getCurrentFocus();
        if (f != null) {
            InputMethodManager imm = getSystemService(InputMethodManager.class);
            if (imm != null) imm.hideSoftInputFromWindow(f.getWindowToken(), 0);
            f.clearFocus();
        }
    }

    void showKeyboard(EditText field) {
        field.requestFocus();
        field.postDelayed(() -> {
            InputMethodManager imm = getSystemService(InputMethodManager.class);
            if (imm != null) imm.showSoftInput(field, InputMethodManager.SHOW_IMPLICIT);
        }, 180);
    }

    // ------------------------------------------------------------------ sheets, messages, progress

    /** Panel sliding up from the bottom. Returns the body to fill. */
    LinearLayout sheet(String title, String subtitle) {
        closeSheetNow();
        FrameLayout scrim = new FrameLayout(this);
        scrim.setBackgroundColor(Color.argb(ui.dark ? 150 : 110, 0, 0, 0));
        scrim.setOnClickListener(v -> closeSheet());
        LinearLayout panel = ui.vertical();
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(ui.surface);
        float r = ui.dp(26);
        bg.setCornerRadii(new float[] {r, r, r, r, 0, 0, 0, 0});
        panel.setBackground(bg);
        panel.setClickable(true);
        panel.setPadding(ui.dp(22), ui.dp(10), ui.dp(22), ui.dp(20) + Math.max(bars.bottom, ime.bottom));
        View grip = new View(this);
        grip.setBackground(ui.shape(ui.line, 0, 0, 3));
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(ui.dp(40), ui.dp(5));
        gp.gravity = Gravity.CENTER_HORIZONTAL;
        gp.setMargins(0, 0, 0, ui.dp(14));
        panel.addView(grip, gp);
        if (title != null) panel.addView(ui.text(title, 20, ui.text, true));
        if (subtitle != null) panel.addView(ui.small(subtitle));
        LinearLayout body = ui.vertical();
        body.setPadding(0, ui.dp(8), 0, 0);
        panel.addView(body);
        ScrollView sv = new ScrollView(this);
        sv.addView(panel);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        lp.topMargin = bars.top + ui.dp(40);
        scrim.addView(sv, lp);
        overlay.addView(scrim, new FrameLayout.LayoutParams(-1, -1));
        sheetView = scrim;
        scrim.setAlpha(0f);
        scrim.animate().alpha(1f).setDuration(180).start();
        sv.setTranslationY(ui.dp(400));
        sv.animate().translationY(0).setDuration(300).setInterpolator(new DecelerateInterpolator(2f)).start();
        return body;
    }

    void onSheetClosed(Runnable r) {
        sheetClosed = r;
    }

    void closeSheet() {
        View s = sheetView;
        if (s == null) return;
        hideKeyboard();
        sheetView = null;
        Runnable done = sheetClosed;
        sheetClosed = null;
        s.animate().alpha(0f).setDuration(160).withEndAction(() -> overlay.removeView(s)).start();
        if (done != null) done.run();
    }

    private void closeSheetNow() {
        if (sheetView != null) {
            overlay.removeView(sheetView);
            sheetView = null;
            sheetClosed = null;
        }
    }

    boolean sheetOpen() {
        return sheetView != null;
    }

    /** Row of a sheet: icon, title, optional hint. */
    LinearLayout sheetAction(int icon, String title, String hint, int tint, Runnable action) {
        LinearLayout row = ui.row();
        row.setPadding(ui.dp(6), ui.dp(12), ui.dp(6), ui.dp(12));
        row.setBackground(ui.ripple(ui.shape(Color.TRANSPARENT, 0, 0, 14), 14));
        row.addView(ui.badge(icon, 42, tint == ui.danger ? ui.dangerSoft : ui.accentSoft, tint, 13));
        LinearLayout labels = ui.vertical();
        labels.setPadding(ui.dp(14), 0, 0, 0);
        labels.addView(ui.text(title, 16, tint == ui.danger ? ui.danger : ui.text, true));
        if (hint != null) {
            TextView h = ui.text(hint, 13, ui.muted, false);
            h.setPadding(0, ui.dp(2), 0, 0);
            labels.addView(h);
        }
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1f));
        row.setOnClickListener(v -> action.run());
        return row;
    }

    private TextView toastView;

    void toast(String message) {
        if (toastView != null) overlay.removeView(toastView);
        TextView t = ui.text(message, 14, ui.dark ? Color.rgb(15, 23, 42) : Color.WHITE, true);
        t.setPadding(ui.dp(18), ui.dp(13), ui.dp(18), ui.dp(13));
        t.setBackground(ui.shape(ui.dark ? Color.rgb(226, 232, 240) : Color.rgb(30, 33, 52), 0, 0, 16));
        t.setElevation(ui.dp(6));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.setMargins(ui.dp(20), 0, ui.dp(20), Math.max(bars.bottom, ime.bottom) + ui.dp(90));
        overlay.addView(t, lp);
        toastView = t;
        t.setAlpha(0f);
        t.setTranslationY(ui.dp(12));
        t.animate().alpha(1f).translationY(0).setDuration(200).start();
        main.postDelayed(() -> {
            if (toastView == t) {
                t.animate().alpha(0f).setDuration(220).withEndAction(() -> overlay.removeView(t)).start();
                toastView = null;
            }
        }, Math.min(6000, 2200 + message.length() * 35L));
    }

    /** Modal progress card with an optional cancel button. */
    final class Busy {
        final FrameLayout scrim = new FrameLayout(MainActivity.this);
        final TextView label;
        final TextView detail;
        final ProgressBar bar;
        volatile boolean cancelled;

        Busy(String title, boolean cancellable) {
            scrim.setBackgroundColor(Color.argb(ui.dark ? 160 : 120, 0, 0, 0));
            scrim.setClickable(true);
            LinearLayout card = ui.card();
            card.setPadding(ui.dp(22), ui.dp(22), ui.dp(22), ui.dp(18));
            label = ui.text(title, 17, ui.text, true);
            card.addView(label);
            detail = ui.text("", 14, ui.muted, false);
            detail.setPadding(0, ui.dp(6), 0, 0);
            card.addView(detail);
            bar = new ProgressBar(MainActivity.this, null, android.R.attr.progressBarStyleHorizontal);
            bar.setMax(1000);
            bar.setIndeterminate(true);
            bar.setProgressTintList(android.content.res.ColorStateList.valueOf(ui.accent));
            bar.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(ui.accent));
            card.addView(bar, ui.top(14));
            if (cancellable) {
                Button cancel = ui.outline(L.t("Cancel", "Annulla"));
                cancel.setOnClickListener(v -> {
                    cancelled = true;
                    cancel.setEnabled(false);
                    detail.setText(L.t("Stopping…", "Interruzione…"));
                });
                card.addView(cancel, ui.top(14));
            }
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER);
            lp.setMargins(ui.dp(28), 0, ui.dp(28), 0);
            scrim.addView(card, lp);
            overlay.addView(scrim, new FrameLayout.LayoutParams(-1, -1));
            scrim.setAlpha(0f);
            scrim.animate().alpha(1f).setDuration(160).start();
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }

        /** From any thread. permille < 0 = unknown. */
        void set(String text, long permille) {
            main.post(() -> {
                if (text != null) detail.setText(text);
                if (permille >= 0) {
                    bar.setIndeterminate(false);
                    bar.setProgress((int) Math.min(1000, permille));
                }
            });
        }

        void done() {
            main.post(() -> {
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                scrim.animate().alpha(0f).setDuration(160).withEndAction(() -> overlay.removeView(scrim)).start();
            });
        }
    }

    // ------------------------------------------------------------------ welcome

    void showWelcome() {
        rerenderAction = this::showWelcome;
        LinearLayout body = ui.vertical();
        body.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout top = ui.row();
        top.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        top.addView(languageSwitch(this::showWelcome));
        body.addView(top, new LinearLayout.LayoutParams(-1, -2));

        DialView dial = new DialView(this, ui);
        int size = Math.min(ui.dp(230), getResources().getDisplayMetrics().widthPixels / 2);
        LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(size, size);
        dp.gravity = Gravity.CENTER_HORIZONTAL;
        dp.setMargins(0, ui.dp(18), 0, ui.dp(22));
        body.addView(dial, dp);
        dial.intro();

        TextView title = ui.text("Vault Safe", 32, ui.text, true);
        title.setGravity(Gravity.CENTER);
        body.addView(title, new LinearLayout.LayoutParams(-1, -2));
        TextView sub = ui.text(L.t("A safe for your files, on this phone only.", "Una cassaforte per i tuoi file, solo su questo telefono."),
            17, ui.muted, false);
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(ui.dp(8), ui.dp(8), ui.dp(8), ui.dp(22));
        body.addView(sub, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout card = ui.card();
        card.addView(feature(R.drawable.ic_lock, L.t("Encrypted before it is saved", "Cifrato prima di essere salvato"),
            L.t("Photos, videos, documents and notes, with AES-256-GCM and Argon2id: the same engine as every Vault Semplice app.",
                "Foto, video, documenti e note, con AES-256-GCM e Argon2id: lo stesso motore di tutte le app Vault Semplice.")));
        card.addView(feature(R.drawable.ic_fingerprint, L.t("Open it your way", "Aprila come preferisci"),
            L.t("Fingerprint or face, PIN, pattern or password.", "Impronta o volto, PIN, sequenza o password.")));
        card.addView(feature(R.drawable.ic_shield, L.t("Nothing leaves the phone", "Niente esce dal telefono"),
            L.t("The app has no internet permission. Backups are encrypted files you keep where you want.",
                "L'app non ha il permesso di usare internet. I backup sono file cifrati che tieni dove vuoi.")));
        body.addView(card, new LinearLayout.LayoutParams(-1, -2));

        Button create = ui.primary(L.t("Create my safe", "Crea la mia cassaforte"));
        create.setOnClickListener(v -> showCreatePassword());
        body.addView(create, ui.top(22));
        Button restore = ui.outline(L.t("Restore a backup", "Ripristina un backup"));
        restore.setOnClickListener(v -> settings.restoreOnNewPhone());
        body.addView(restore, ui.top(10));
        setScreen(scroll(body), null, false);
        ui.animateChildren(body);
    }

    private LinearLayout feature(int icon, String title, String text) {
        LinearLayout row = ui.row();
        row.setGravity(Gravity.TOP);
        row.setPadding(0, ui.dp(6), 0, ui.dp(6));
        row.addView(ui.badge(icon, 40, ui.accentSoft, ui.accent, 12));
        LinearLayout labels = ui.vertical();
        labels.setPadding(ui.dp(14), 0, 0, 0);
        labels.addView(ui.text(title, 16, ui.text, true));
        TextView t = ui.text(text, 14, ui.muted, false);
        t.setPadding(0, ui.dp(3), 0, 0);
        labels.addView(t);
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1f));
        return row;
    }

    /** EN | IT selector. */
    LinearLayout languageSwitch(Runnable after) {
        LinearLayout bar = ui.segmentBar();
        String[] labels = {"EN", "IT"};
        for (int i = 0; i < 2; i++) {
            boolean italian = i == 1;
            Button b = ui.segment(labels[i]);
            b.setMinHeight(ui.dp(36));
            b.setMinimumHeight(ui.dp(36));
            b.setPadding(ui.dp(14), 0, ui.dp(14), 0);
            ui.styleSegment(b, L.it == italian);
            b.setOnClickListener(v -> {
                setLanguage(italian);
                after.run();
            });
            bar.addView(b, new LinearLayout.LayoutParams(-2, -2));
        }
        return bar;
    }

    // ------------------------------------------------------------------ master password

    void showCreatePassword() {
        rerenderAction = this::showCreatePassword;
        LinearLayout body = ui.vertical();
        body.addView(ui.titleBlock(L.t("Master password", "Password principale"),
            L.t("It opens the safe on any phone and restores your backups. Fingerprint, PIN and pattern come next, as faster ways in.",
                "Apre la cassaforte su qualsiasi telefono e ripristina i backup. Impronta, PIN e sequenza arrivano dopo, come accessi rapidi.")));
        EditText pw = ui.field(L.t("Password (at least 10 characters)", "Password (almeno 10 caratteri)"), true, false);
        EditText again = ui.field(L.t("Repeat the password", "Ripeti la password"), true, false);
        body.addView(pw);
        TextView meter = ui.text("", 13, ui.muted, true);
        meter.setPadding(ui.dp(4), ui.dp(8), 0, 0);
        body.addView(meter);
        body.addView(again);
        pw.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(android.text.Editable s) {
                int score = strength(s.toString());
                String[] names = {L.t("Too short", "Troppo corta"), L.t("Weak", "Debole"), L.t("Fair", "Discreta"),
                    L.t("Good", "Buona"), L.t("Strong", "Forte")};
                meter.setText(s.length() == 0 ? "" : names[score]);
                meter.setTextColor(score <= 1 ? ui.danger : score == 2 ? ui.star : ui.ok);
            }
        });

        LinearLayout warn = ui.row();
        warn.setGravity(Gravity.TOP);
        warn.setPadding(ui.dp(14), ui.dp(14), ui.dp(14), ui.dp(14));
        warn.setBackground(ui.shape(ui.starSoft, 0, 0, 16));
        warn.addView(ui.iconView(R.drawable.ic_warning, ui.star, 22));
        TextView wt = ui.text(L.t("Nobody can recover this password, not even Vault Semplice. Write it down somewhere safe.",
            "Nessuno può recuperare questa password, nemmeno Vault Semplice. Scrivila in un posto sicuro."), 14, ui.text, false);
        wt.setPadding(ui.dp(12), 0, 0, 0);
        warn.addView(wt, new LinearLayout.LayoutParams(0, -2, 1f));
        body.addView(warn, ui.top(18));

        TextView status = ui.status();
        body.addView(status);
        Button go = ui.primary(L.t("Create the safe", "Crea la cassaforte"));
        body.addView(go, ui.top(18));
        again.setImeOptions(EditorInfo.IME_ACTION_DONE);
        again.setOnEditorActionListener((v, a, e) -> {
            go.performClick();
            return true;
        });
        go.setOnClickListener(v -> {
            String p = pw.getText().toString();
            if (p.codePointCount(0, p.length()) < Keyring.MIN_PASSWORD) {
                ui.setStatus(status, L.t("The password needs at least 10 characters.", "La password deve avere almeno 10 caratteri."), true);
                return;
            }
            if (!p.equals(again.getText().toString())) {
                ui.setStatus(status, L.t("The two passwords are different.", "Le due password non coincidono."), true);
                return;
            }
            hideKeyboard();
            go.setEnabled(false);
            ui.setStatus(status, L.t("Creating the keys…", "Creo le chiavi…"), false);
            app.cpu.execute(() -> {
                try {
                    store.create(p);
                    main.post(() -> showQuickSetup(true));
                } catch (Exception e) {
                    main.post(() -> {
                        go.setEnabled(true);
                        ui.setStatus(status, L.error(e), true);
                    });
                }
            });
        });
        setScreen(scroll(body), this::showWelcome, false);
        ui.animateChildren(body);
        showKeyboard(pw);
    }

    static int strength(String p) {
        int n = p.codePointCount(0, p.length());
        if (n < Keyring.MIN_PASSWORD) return 0;
        int classes = 0;
        if (p.matches(".*[a-z].*")) classes++;
        if (p.matches(".*[A-Z].*")) classes++;
        if (p.matches(".*[0-9].*")) classes++;
        if (p.matches(".*[^A-Za-z0-9].*")) classes++;
        int score = 1;
        if (n >= 12 && classes >= 2) score = 2;
        if (n >= 14 && classes >= 3 || n >= 18) score = 3;
        if (n >= 16 && classes >= 3 || n >= 24) score = 4;
        return score;
    }

    // ------------------------------------------------------------------ quick unlock methods

    /** After the safe is created (or restored): choose the fast ways in. */
    void showQuickSetup(boolean first) {
        rerenderAction = () -> showQuickSetup(first);
        LinearLayout body = ui.vertical();
        body.addView(ui.titleBlock(L.t("Quick unlock", "Sblocco rapido"),
            L.t("Choose how to open the safe every day. The master password always works too.",
                "Scegli come aprire la cassaforte ogni giorno. La password principale funziona sempre.")));
        int bio = Device.bioState(this);
        if (bio != 2) {
            boolean on = store.keyring.has(Keyring.BIO);
            body.addView(ui.linkRow(R.drawable.ic_fingerprint, L.t("Fingerprint or face", "Impronta o volto"),
                bio == 1 ? L.t("Add a fingerprint in the phone settings first.", "Prima aggiungi un'impronta nelle impostazioni del telefono.")
                    : on ? L.t("Active", "Attivo") : L.t("Fastest: one touch", "Il più veloce: un tocco"),
                v -> {
                    if (bio == 0) enableBio(() -> showQuickSetup(first));
                }), ui.section());
        }
        body.addView(ui.linkRow(R.drawable.ic_dialpad, "PIN",
            store.keyring.has(Keyring.PIN) ? L.t("Active", "Attivo") : L.t("4 to 12 digits", "Da 4 a 12 cifre"),
            v -> showPinSetup(() -> showQuickSetup(first))), ui.section());
        body.addView(ui.linkRow(R.drawable.ic_pattern, L.t("Pattern", "Sequenza"),
            store.keyring.has(Keyring.PAT) ? L.t("Active", "Attivo") : L.t("Join at least 4 dots", "Unisci almeno 4 punti"),
            v -> showPatternSetup(() -> showQuickSetup(first))), ui.section());
        TextView note = ui.small(L.t("PIN and pattern work only on this phone and stop after 5 wrong tries; then the password is needed.",
            "PIN e sequenza funzionano solo su questo telefono e si disattivano dopo 5 tentativi sbagliati; poi serve la password."));
        body.addView(note);
        Button done = ui.primary(first ? L.t("Open my safe", "Apri la mia cassaforte") : L.t("Done", "Fatto"));
        done.setOnClickListener(v -> {
            home.show();
            consumeShare();
        });
        body.addView(done, ui.top(22));
        setScreen(scroll(body), first ? null : () -> home.show(), false);
        ui.animateChildren(body);
    }

    void enableBio(Runnable after) {
        Cipher c;
        try {
            c = Device.bioEncryptCipher();
        } catch (Exception e) {
            toast(L.t("The fingerprint key could not be created on this phone.", "Non è stato possibile creare la chiave dell'impronta su questo telefono."));
            return;
        }
        app.expectingReturn = true;
        Device.prompt(this, L.t("Turn on fingerprint unlock", "Attiva lo sblocco con l'impronta"),
            L.t("Confirm with your fingerprint or face", "Conferma con l'impronta o il volto"), L.t("Cancel", "Annulla"), c,
            new Device.BioResult() {
                @Override
                public void ok(Cipher cipher) {
                    app.expectingReturn = false;
                    byte[] mk = store.masterCopy();
                    try {
                        byte[] ct = cipher.doFinal(mk);
                        store.keyring.setBio(cipher.getIV(), ct);
                        store.saveKeyring();
                        app.prefs.edit().putString("lastMethod", Keyring.BIO).apply();
                        toast(L.t("Fingerprint unlock is on.", "Sblocco con l'impronta attivo."));
                    } catch (Exception e) {
                        toast(L.error(e));
                    } finally {
                        VaultKdf.wipe(mk);
                    }
                    after.run();
                }

                @Override
                public void fail(String message, boolean cancelled) {
                    app.expectingReturn = false;
                    Device.delete(Device.BIO_ALIAS);
                    if (!cancelled && message != null) toast(message);
                }
            });
    }

    void showPinSetup(Runnable done) {
        rerenderAction = () -> showPinSetup(done);
        final String[] first = {null};
        LinearLayout body = ui.vertical();
        body.setGravity(Gravity.CENTER_HORIZONTAL);
        body.addView(topBar("PIN", done), new LinearLayout.LayoutParams(-1, -2));
        TextView title = ui.text(L.t("Choose a PIN", "Scegli un PIN"), 22, ui.text, true);
        title.setGravity(Gravity.CENTER);
        body.addView(title, ui.top(18));
        TextView hint = ui.text(L.t("4 to 12 digits. Avoid dates and 1234.", "Da 4 a 12 cifre. Evita date e 1234."), 14, ui.muted, false);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, ui.dp(6), 0, 0);
        body.addView(hint, new LinearLayout.LayoutParams(-1, -2));
        PinEntry pin = new PinEntry(0);
        body.addView(pin.dots, ui.top(26));
        LinearLayout.LayoutParams kp = new LinearLayout.LayoutParams(-2, -2);
        kp.gravity = Gravity.CENTER_HORIZONTAL;
        kp.topMargin = ui.dp(22);
        body.addView(pin.pad, kp);
        Button next = ui.primary(L.t("Continue", "Continua"));
        next.setEnabled(false);
        next.setAlpha(0.5f);
        body.addView(next, ui.top(20));
        pin.onChange = () -> {
            boolean ok = pin.value.length() >= 4;
            next.setEnabled(ok);
            next.setAlpha(ok ? 1f : 0.5f);
        };
        next.setOnClickListener(v -> {
            String value = pin.value.toString();
            if (first[0] == null) {
                first[0] = value;
                pin.clear();
                title.setText(L.t("Repeat the PIN", "Ripeti il PIN"));
                hint.setText(L.t("Type it once more to confirm.", "Scrivilo ancora una volta per conferma."));
                return;
            }
            if (!first[0].equals(value)) {
                first[0] = null;
                pin.error();
                title.setText(L.t("Choose a PIN", "Scegli un PIN"));
                hint.setText(L.t("The two PINs were different. Start again.", "I due PIN erano diversi. Ricomincia."));
                hint.setTextColor(ui.danger);
                return;
            }
            next.setEnabled(false);
            saveSecret(Keyring.PIN, value, done);
        });
        setScreen(scroll(body), done, false);
        currentPin = pin;
    }

    void showPatternSetup(Runnable done) {
        rerenderAction = () -> showPatternSetup(done);
        final String[] first = {null};
        LinearLayout body = ui.vertical();
        body.setGravity(Gravity.CENTER_HORIZONTAL);
        body.addView(topBar(L.t("Pattern", "Sequenza"), done), new LinearLayout.LayoutParams(-1, -2));
        TextView title = ui.text(L.t("Draw a pattern", "Disegna una sequenza"), 22, ui.text, true);
        title.setGravity(Gravity.CENTER);
        body.addView(title, ui.top(18));
        TextView hint = ui.text(L.t("Join at least 4 dots.", "Unisci almeno 4 punti."), 14, ui.muted, false);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, ui.dp(6), 0, 0);
        body.addView(hint, new LinearLayout.LayoutParams(-1, -2));
        PatternView pv = new PatternView(this, ui);
        int size = Math.min(ui.dp(300), getResources().getDisplayMetrics().widthPixels - ui.dp(60));
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(size, size);
        pp.gravity = Gravity.CENTER_HORIZONTAL;
        pp.topMargin = ui.dp(24);
        body.addView(pv, pp);
        pv.listener = dots -> {
            if (dots.length() < 4) {
                hint.setText(L.t("Join at least 4 dots.", "Unisci almeno 4 punti."));
                hint.setTextColor(ui.danger);
                pv.showError();
                return;
            }
            if (first[0] == null) {
                first[0] = dots;
                pv.showOk();
                main.postDelayed(pv::clear, 350);
                title.setText(L.t("Draw it again", "Disegnala di nuovo"));
                hint.setText(L.t("To confirm.", "Per conferma."));
                hint.setTextColor(ui.muted);
                return;
            }
            if (!first[0].equals(dots)) {
                first[0] = null;
                pv.showError();
                title.setText(L.t("Draw a pattern", "Disegna una sequenza"));
                hint.setText(L.t("The two patterns were different. Start again.", "Le due sequenze erano diverse. Ricomincia."));
                hint.setTextColor(ui.danger);
                return;
            }
            pv.showOk();
            pv.setInputEnabled(false);
            saveSecret(Keyring.PAT, dots, done);
        };
        setScreen(scroll(body), done, false);
    }

    private void saveSecret(String method, String secret, Runnable done) {
        Busy busy = new Busy(L.t("Saving…", "Salvataggio…"), false);
        app.cpu.execute(() -> {
            byte[] mk = store.masterCopy();
            try {
                store.keyring.setSecret(method, mk, secret, device);
                store.saveKeyring();
                app.prefs.edit().putString("lastMethod", method).apply();
                main.post(() -> {
                    busy.done();
                    toast(Keyring.PIN.equals(method) ? L.t("PIN saved.", "PIN salvato.") : L.t("Pattern saved.", "Sequenza salvata."));
                    done.run();
                });
            } catch (Exception e) {
                main.post(() -> {
                    busy.done();
                    toast(L.error(e));
                });
            } finally {
                VaultKdf.wipe(mk);
            }
        });
    }

    /** Number pad with dots. {@code length} > 0: fixed length (unlock), 0: free length (setup). */
    final class PinEntry {
        final StringBuilder value = new StringBuilder();
        final LinearLayout dots = ui.row();
        final LinearLayout pad = ui.vertical();
        final int length;
        Runnable onChange;
        Runnable onComplete;
        ImageView bioButton;
        DialView dial;
        boolean enabled = true;

        PinEntry(int length) {
            this.length = length;
            dots.setGravity(Gravity.CENTER);
            dots.setMinimumHeight(ui.dp(22));
            String[] keys = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "bio", "0", "del"};
            int key = Math.min(ui.dp(76), (getResources().getDisplayMetrics().widthPixels - ui.dp(80)) / 3);
            LinearLayout row = null;
            for (int i = 0; i < keys.length; i++) {
                if (i % 3 == 0) {
                    row = ui.row();
                    pad.addView(row);
                }
                String k = keys[i];
                View v;
                if (k.equals("del")) {
                    ImageView b = new ImageView(MainActivity.this);
                    b.setImageResource(R.drawable.ic_backspace);
                    b.setColorFilter(ui.muted);
                    b.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
                    b.setPadding(key / 3, key / 3, key / 3, key / 3);
                    b.setBackground(ui.ripple(ui.circle(Color.TRANSPARENT), key));
                    b.setOnClickListener(x -> backspace());
                    b.setOnLongClickListener(x -> {
                        clear();
                        return true;
                    });
                    b.setContentDescription(L.t("Delete", "Cancella"));
                    v = b;
                } else if (k.equals("bio")) {
                    ImageView b = new ImageView(MainActivity.this);
                    b.setImageResource(R.drawable.ic_fingerprint);
                    b.setColorFilter(ui.accent);
                    b.setPadding(key / 4, key / 4, key / 4, key / 4);
                    b.setBackground(ui.ripple(ui.circle(Color.TRANSPARENT), key));
                    b.setVisibility(View.INVISIBLE);
                    b.setContentDescription(L.t("Fingerprint", "Impronta"));
                    bioButton = b;
                    v = b;
                } else {
                    TextView b = ui.text(k, 28, ui.text, false);
                    b.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
                    b.setGravity(Gravity.CENTER);
                    b.setBackground(ui.ripple(ui.circle(ui.field), key));
                    b.setOnClickListener(x -> digit(k.charAt(0)));
                    b.setTag(SnowView.KEEP); // keys without snow would show which digits were pressed
                    v = b;
                }
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(key, key);
                lp.setMargins(ui.dp(10), ui.dp(7), ui.dp(10), ui.dp(7));
                row.addView(v, lp);
            }
            drawDots(false);
        }

        void digit(char c) {
            if (!enabled) return;
            int max = length > 0 ? length : 12;
            if (value.length() >= max) return;
            pad.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            value.append(c);
            if (dial != null) dial.turnTo(c - '0', value.length() % 2 == 1);
            drawDots(false);
            if (onChange != null) onChange.run();
            if (length > 0 && value.length() == length && onComplete != null) onComplete.run();
        }

        void backspace() {
            if (!enabled || value.length() == 0) return;
            value.setLength(value.length() - 1);
            if (dial != null) dial.nudge(18f);
            drawDots(false);
            if (onChange != null) onChange.run();
        }

        void clear() {
            VaultKdf.wipe();
            value.setLength(0);
            drawDots(false);
            if (onChange != null) onChange.run();
        }

        void error() {
            pad.performHapticFeedback(HapticFeedbackConstants.REJECT);
            drawDots(true);
            dots.animate().cancel();
            android.animation.ValueAnimator a = android.animation.ValueAnimator.ofFloat(0f, 1f);
            a.setDuration(450);
            a.addUpdateListener(x -> {
                float f = (float) x.getAnimatedValue();
                dots.setTranslationX((float) (Math.sin(f * Math.PI * 6) * (1 - f) * ui.dp(14)));
            });
            a.start();
            main.postDelayed(this::clear, 500);
        }

        void drawDots(boolean error) {
            dots.removeAllViews();
            int count = length > 0 ? length : Math.max(4, value.length());
            for (int i = 0; i < count; i++) {
                View d = new View(MainActivity.this);
                boolean filled = i < value.length();
                int color = error ? ui.danger : ui.accent;
                d.setBackground(filled ? ui.circle(color) : ui.shape(Color.TRANSPARENT, ui.muted, 1.5f, 8));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ui.dp(14), ui.dp(14));
                lp.setMargins(ui.dp(7), 0, ui.dp(7), 0);
                dots.addView(d, lp);
            }
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        // hardware keyboard on the PIN pad
        if (currentPin != null && event.getAction() == KeyEvent.ACTION_DOWN) {
            int code = event.getKeyCode();
            if (code >= KeyEvent.KEYCODE_0 && code <= KeyEvent.KEYCODE_9) {
                currentPin.digit((char) ('0' + code - KeyEvent.KEYCODE_0));
                return true;
            }
            if (code == KeyEvent.KEYCODE_DEL) {
                currentPin.backspace();
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    // ------------------------------------------------------------------ lock screen

    private PinEntry currentPin;
    private DialView lockDial;
    private TextView lockStatus;
    private FrameLayout methodArea;
    private boolean unlocking;

    private String defaultMethod() {
        String last = app.prefs.getString("lastMethod", "");
        Keyring k = store.keyring;
        if ((Keyring.PIN.equals(last) || Keyring.PAT.equals(last)) && k.has(last)) return last;
        if (k.has(Keyring.PIN)) return Keyring.PIN;
        if (k.has(Keyring.PAT)) return Keyring.PAT;
        return Keyring.PW;
    }

    private boolean bioUsable() {
        return store.keyring.has(Keyring.BIO) && Device.bioState(this) == 0;
    }

    void showLock(String method) {
        try {
            store.loadKeyring();
        } catch (Exception e) {
            showBroken(e);
            return;
        }
        if (bioCancel != null) bioCancel.cancel();
        unlocking = false;
        String m = method != null && (Keyring.PW.equals(method) || store.keyring.has(method)) ? method : defaultMethod();
        rerenderAction = () -> showLock(m);
        currentPin = null;

        LinearLayout body = ui.vertical();
        body.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout top = ui.row();
        top.setPadding(ui.dp(4), 0, 0, 0);
        TextView name = ui.text("Vault Safe", 16, ui.muted, true);
        top.addView(name, new LinearLayout.LayoutParams(0, -2, 1f));
        top.addView(languageSwitch(() -> showLock(m)));
        body.addView(top, new LinearLayout.LayoutParams(-1, -2));

        int screenH = getResources().getDisplayMetrics().heightPixels;
        int dialSize = Math.min(ui.dp(Keyring.PW.equals(m) ? 210 : 170), (int) (screenH * (Keyring.PW.equals(m) ? 0.28f : 0.21f)));
        lockDial = new DialView(this, ui);
        LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(dialSize, dialSize);
        dp.gravity = Gravity.CENTER_HORIZONTAL;
        dp.setMargins(0, ui.dp(10), 0, ui.dp(10));
        body.addView(lockDial, dp);

        lockStatus = ui.text("", 15, ui.muted, false);
        lockStatus.setGravity(Gravity.CENTER);
        lockStatus.setMinLines(2);
        body.addView(lockStatus, new LinearLayout.LayoutParams(-1, -2));

        methodArea = new FrameLayout(this);
        body.addView(methodArea, new LinearLayout.LayoutParams(-1, -2));

        // other ways in
        LinearLayout others = ui.row();
        others.setGravity(Gravity.CENTER);
        others.setPadding(0, ui.dp(12), 0, 0);
        if (!Keyring.PIN.equals(m) && store.keyring.has(Keyring.PIN)) others.addView(methodChip(R.drawable.ic_dialpad, "PIN", Keyring.PIN));
        if (!Keyring.PAT.equals(m) && store.keyring.has(Keyring.PAT)) others.addView(methodChip(R.drawable.ic_pattern, L.t("Pattern", "Sequenza"), Keyring.PAT));
        if (!Keyring.PW.equals(m)) others.addView(methodChip(R.drawable.ic_key, L.t("Password", "Password"), Keyring.PW));
        if (bioUsable() && Keyring.PW.equals(m)) {
            LinearLayout chip = methodChip(R.drawable.ic_fingerprint, L.t("Fingerprint", "Impronta"), null);
            chip.setOnClickListener(v -> startBio());
            others.addView(chip);
        }
        body.addView(others, new LinearLayout.LayoutParams(-1, -2));

        lockStatus.setText(lockedMessage(m));
        if (Keyring.PIN.equals(m)) buildPinUnlock();
        else if (Keyring.PAT.equals(m)) buildPatternUnlock();
        else buildPasswordUnlock();

        ScrollView sv = scroll(body);
        body.setPadding(ui.dp(18), ui.dp(8), ui.dp(18), ui.dp(16));
        body.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.CENTER_VERTICAL);
        PinEntry pinPad = currentPin;
        setScreen(sv, () -> moveTaskToBack(true), false);
        currentPin = pinPad;
        if (!Keyring.PW.equals(m)) app.prefs.edit().putString("lastMethod", m).apply();
        lockDial.intro();
        checkLockout();
        if (bioUsable() && method == null && !app.expectingReturn) main.postDelayed(this::startBio, 350);
    }

    private String lockedMessage(String m) {
        if (Keyring.PIN.equals(m)) return L.t("Enter your PIN", "Inserisci il PIN");
        if (Keyring.PAT.equals(m)) return L.t("Draw your pattern", "Disegna la sequenza");
        return L.t("Enter your master password", "Inserisci la password principale");
    }

    private LinearLayout methodChip(int icon, String label, String method) {
        LinearLayout chip = ui.row();
        chip.setPadding(ui.dp(12), ui.dp(8), ui.dp(14), ui.dp(8));
        chip.setBackground(ui.ripple(ui.shape(ui.field, 0, 0, 18), 18));
        chip.addView(ui.iconView(icon, ui.accent, 18));
        TextView t = ui.text(label, 14, ui.text, true);
        t.setPadding(ui.dp(6), 0, 0, 0);
        chip.addView(t);
        if (method != null) chip.setOnClickListener(v -> showLock(method));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMargins(ui.dp(4), 0, ui.dp(4), 0);
        chip.setLayoutParams(lp);
        return chip;
    }

    private void buildPinUnlock() {
        PinEntry pin = new PinEntry(Math.max(4, store.keyring.pinLength()));
        currentPin = pin;
        pin.dial = lockDial;
        LinearLayout box = ui.vertical();
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.addView(pin.dots, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams kp = new LinearLayout.LayoutParams(-2, -2);
        kp.topMargin = ui.dp(14);
        box.addView(pin.pad, kp);
        if (bioUsable()) {
            pin.bioButton.setVisibility(View.VISIBLE);
            pin.bioButton.setOnClickListener(v -> startBio());
        }
        pin.onComplete = () -> {
            String v = pin.value.toString();
            pin.enabled = false;
            unlockWith(Keyring.PIN, v, ok -> {
                pin.enabled = true;
                if (!ok) pin.error();
            });
        };
        methodArea.addView(box, new FrameLayout.LayoutParams(-1, -2));
    }

    private void buildPatternUnlock() {
        PatternView pv = new PatternView(this, ui);
        pv.hidePath = app.prefs.getBoolean("hidePattern", false);
        int size = Math.min(ui.dp(290), getResources().getDisplayMetrics().widthPixels - ui.dp(70));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(size, size, Gravity.CENTER_HORIZONTAL);
        methodArea.addView(pv, lp);
        pv.listener = dots -> {
            if (dots.length() < 4) {
                pv.showError();
                lockStatus.setText(L.t("Join at least 4 dots.", "Unisci almeno 4 punti."));
                return;
            }
            lockDial.nudge(dots.length() * 36f);
            pv.setInputEnabled(false);
            unlockWith(Keyring.PAT, dots, ok -> {
                pv.setInputEnabled(true);
                if (ok) pv.showOk();
                else pv.showError();
            });
        };
    }

    private void buildPasswordUnlock() {
        LinearLayout box = ui.vertical();
        box.setPadding(ui.dp(6), ui.dp(4), ui.dp(6), 0);
        EditText pw = ui.field(L.t("Master password", "Password principale"), true, false);
        pw.setImeOptions(EditorInfo.IME_ACTION_DONE);
        box.addView(pw);
        Button open = ui.primary(L.t("Open", "Apri"));
        box.addView(open, ui.top(14));
        Runnable go = () -> {
            String p = pw.getText().toString();
            if (p.isEmpty()) return;
            hideKeyboard();
            open.setEnabled(false);
            unlockWith(Keyring.PW, p, ok -> {
                open.setEnabled(true);
                if (!ok) pw.selectAll();
            });
        };
        open.setOnClickListener(v -> go.run());
        pw.setOnEditorActionListener((v, a, e) -> {
            go.run();
            return true;
        });
        methodArea.addView(box, new FrameLayout.LayoutParams(-1, -2));
        if (!bioUsable()) showKeyboard(pw);
    }

    private void checkLockout() {
        if (lockTicker != null) main.removeCallbacks(lockTicker);
        long until = store.keyring.lockedUntil();
        long left = until - System.currentTimeMillis();
        setInputsEnabled(left <= 0);
        if (left <= 0) return;
        lockStatus.setTextColor(ui.danger);
        lockStatus.setText(L.t("Too many wrong attempts. Try again in ", "Troppi tentativi sbagliati. Riprova tra ") + L.duration(left + 999));
        lockTicker = this::checkLockoutTick;
        main.postDelayed(lockTicker, 1000);
    }

    private void checkLockoutTick() {
        if (lockStatus == null || !lockStatus.isAttachedToWindow()) return;
        long left = store.keyring.lockedUntil() - System.currentTimeMillis();
        if (left <= 0) {
            setInputsEnabled(true);
            lockStatus.setTextColor(ui.muted);
            lockStatus.setText(L.t("You can try again.", "Puoi riprovare."));
            return;
        }
        lockStatus.setText(L.t("Too many wrong attempts. Try again in ", "Troppi tentativi sbagliati. Riprova tra ") + L.duration(left + 999));
        main.postDelayed(lockTicker, 1000);
    }

    private void setInputsEnabled(boolean on) {
        if (methodArea == null) return;
        methodArea.setAlpha(on ? 1f : 0.35f);
        setEnabledDeep(methodArea, on);
        if (currentPin != null) currentPin.enabled = on;
    }

    private static void setEnabledDeep(View v, boolean on) {
        v.setEnabled(on);
        if (v instanceof PatternView) ((PatternView) v).setInputEnabled(on);
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) setEnabledDeep(g.getChildAt(i), on);
        }
    }

    interface Outcome {
        void done(boolean ok);
    }

    private void unlockWith(String method, String secret, Outcome outcome) {
        if (unlocking) return;
        if (store.keyring.lockedUntil() > System.currentTimeMillis()) {
            checkLockout();
            outcome.done(false);
            return;
        }
        unlocking = true;
        lockDial.setBusy(true);
        lockStatus.setTextColor(ui.muted);
        lockStatus.setText(L.t("Opening…", "Apertura…"));
        app.cpu.execute(() -> {
            byte[] mk = null;
            Exception error = null;
            try {
                mk = Keyring.PW.equals(method) ? store.keyring.openPassword(secret) : store.keyring.openSecret(method, secret, device);
            } catch (Exception e) {
                error = e;
            }
            try {
                store.saveKeyring();
            } catch (Exception ignored) {
            }
            byte[] key = mk;
            Exception err = error;
            main.post(() -> {
                unlocking = false;
                if (key != null) {
                    outcome.done(true);
                    finishUnlock(key);
                } else {
                    outcome.done(false);
                    failedUnlock(method, err);
                }
            });
        });
    }

    private void failedUnlock(String method, Exception e) {
        lockDial.shake();
        lockStatus.setTextColor(ui.danger);
        String code = e instanceof VaultException ? ((VaultException) e).code : "";
        if ("lockedOut".equals(code)) {
            String what = Keyring.PIN.equals(method) ? "PIN" : L.t("pattern", "sequenza");
            toast(L.t("Too many wrong tries: the " + what + " is now off. Use your master password.",
                "Troppi tentativi: " + (Keyring.PIN.equals(method) ? "il PIN è disattivato" : "la sequenza è disattivata") + ". Usa la password principale."));
            main.postDelayed(() -> showLock(Keyring.PW), 700);
            return;
        }
        if (!"auth".equals(code)) {
            lockStatus.setText(L.error(e));
            return;
        }
        if (Keyring.PW.equals(method) && app.prefs.getBoolean("eraseAfter10", false) && store.keyring.fails() >= 10) {
            eraseEverything();
            toast(L.t("10 wrong passwords: the safe was erased, as set in the settings.",
                "10 password sbagliate: la cassaforte è stata cancellata, come previsto nelle impostazioni."));
            return;
        }
        if (Keyring.PW.equals(method)) {
            lockStatus.setText(L.t("Wrong password.", "Password sbagliata."));
        } else {
            int left = store.keyring.attemptsLeft(method);
            String what = Keyring.PIN.equals(method) ? L.t("Wrong PIN", "PIN sbagliato") : L.t("Wrong pattern", "Sequenza sbagliata");
            lockStatus.setText(what + " · " + (left == 1 ? L.t("1 try left", "1 tentativo rimasto") : left + " " + L.t("tries left", "tentativi rimasti")));
        }
        checkLockout();
    }

    void startBio() {
        if (!bioUsable() || unlocking || store.isOpen()) return;
        if (store.keyring.lockedUntil() > System.currentTimeMillis()) return;
        Cipher c;
        try {
            c = Device.bioDecryptCipher(store.keyring.bioIv());
        } catch (Exception e) {
            c = null;
        }
        if (c == null) {
            store.keyring.remove(Keyring.BIO);
            try {
                store.saveKeyring();
            } catch (Exception ignored) {
            }
            toast(L.t("The fingerprints on this phone changed: fingerprint unlock was turned off. Turn it on again in the settings.",
                "Le impronte del telefono sono cambiate: lo sblocco con l'impronta è stato disattivato. Riattivalo dalle impostazioni."));
            showLock(Keyring.PIN.equals(defaultMethod()) ? null : defaultMethod());
            return;
        }
        app.expectingReturn = true;
        bioCancel = Device.prompt(this, L.t("Open Vault Safe", "Apri Vault Safe"), null,
            L.t("Use PIN or password", "Usa PIN o password"), c, new Device.BioResult() {
                @Override
                public void ok(Cipher cipher) {
                    app.expectingReturn = false;
                    try {
                        byte[] mk = cipher.doFinal(store.keyring.bioCiphertext());
                        store.keyring.resetFails();
                        store.saveKeyring();
                        finishUnlock(mk);
                    } catch (Exception e) {
                        lockStatus.setText(L.error(e));
                    }
                }

                @Override
                public void fail(String message, boolean cancelled) {
                    app.expectingReturn = false;
                    if (!cancelled && message != null && lockStatus != null) {
                        lockStatus.setTextColor(ui.danger);
                        lockStatus.setText(message);
                    }
                }
            });
    }

    private void finishUnlock(byte[] mk) {
        if (lockTicker != null) main.removeCallbacks(lockTicker);
        hideKeyboard();
        try {
            store.open(mk);
        } catch (Exception e) {
            lockStatus.setText(L.error(e));
            return;
        } finally {
            VaultKdf.wipe(mk);
        }
        lockStatus.setTextColor(ui.ok);
        lockStatus.setText(L.t("Unlocked", "Sbloccata"));
        methodArea.animate().alpha(0f).setDuration(200).start();
        lockDial.open(() -> {
            home.show();
            content.setAlpha(0f);
            content.setTranslationY(ui.dp(24));
            content.animate().alpha(1f).translationY(0).setDuration(320).setInterpolator(new DecelerateInterpolator(2f)).start();
            home.reportFailedAttempts();
            consumeShare();
        });
    }

    /** Wipes the safe, the keys in the Keystore and the settings tied to it. */
    void eraseEverything() {
        store.erase();
        Thumbs.clear();
        app.clearOut();
        Device.delete(Device.DEVICE_ALIAS);
        Device.delete(Device.BIO_ALIAS);
        app.prefs.edit().remove("lastMethod").remove("eraseAfter10").apply();
        showWelcome();
    }

    private void showBroken(Exception e) {
        LinearLayout body = ui.vertical();
        body.addView(ui.titleBlock(L.t("The safe cannot be read", "La cassaforte non si può leggere"),
            L.t("The key file is damaged. If you have a backup you can restore it after erasing.",
                "Il file delle chiavi è danneggiato. Se hai un backup puoi ripristinarlo dopo aver cancellato.")));
        body.addView(ui.small(L.error(e)));
        Button erase = ui.dangerButton(L.t("Erase and start again", "Cancella e ricomincia"));
        erase.setOnClickListener(v -> eraseEverything());
        body.addView(erase, ui.top(20));
        setScreen(scroll(body), null, false);
    }

    /** Field for passwords used in sheets (export, restore...). */
    EditText passwordField(String hint) {
        EditText f = ui.field(hint, true, false);
        f.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        return f;
    }
}
