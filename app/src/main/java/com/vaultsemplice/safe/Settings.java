package com.vaultsemplice.safe;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Settings: ways in, protection, backups, language and theme. */
final class Settings {
    private final MainActivity a;

    Settings(MainActivity a) {
        this.a = a;
    }

    static String methodName(String m) {
        switch (m == null ? "" : m) {
            case Keyring.PIN: return "PIN";
            case Keyring.PAT: return L.t("pattern", "sequenza");
            case Keyring.BIO: return L.t("fingerprint", "impronta");
            default: return L.t("password", "password");
        }
    }

    void show() {
        a.rerenderAction = this::show;
        Ui ui = a.ui;
        SafeStore store = a.store;
        Keyring k = store.keyring;
        LinearLayout col = ui.vertical();
        col.addView(a.topBar(L.t("Settings", "Impostazioni"), () -> a.home.show()), new LinearLayout.LayoutParams(-1, -2));
        LinearLayout body = ui.vertical();

        // ways in
        body.addView(ui.sectionLabel(L.t("Unlock", "Sblocco")));
        int bio = Device.bioState(a);
        if (bio != 2) {
            LinearLayout card = ui.card();
            card.addView(ui.switchRow(L.t("Fingerprint or face", "Impronta o volto"),
                bio == 1 ? L.t("Add a fingerprint in the phone settings first.", "Prima aggiungi un'impronta nelle impostazioni del telefono.")
                    : L.t("Strong biometrics only. Adding a new fingerprint turns it off.", "Solo biometria sicura. Aggiungere una nuova impronta lo disattiva."),
                k.has(Keyring.BIO), (b, on) -> {
                    if (on && !k.has(Keyring.BIO)) {
                        if (bio == 0) a.enableBio(this::show);
                        else b.setChecked(false);
                    } else if (!on && k.has(Keyring.BIO)) {
                        k.remove(Keyring.BIO);
                        Device.delete(Device.BIO_ALIAS);
                        save();
                    }
                }));
            body.addView(card, ui.section());
        }
        body.addView(methodRow(R.drawable.ic_dialpad, "PIN", Keyring.PIN), ui.section());
        body.addView(methodRow(R.drawable.ic_pattern, L.t("Pattern", "Sequenza"), Keyring.PAT), ui.section());
        body.addView(ui.linkRow(R.drawable.ic_key, L.t("Change master password", "Cambia la password principale"),
            L.t("Your files are not encrypted again: only the key copy changes.", "I file non vengono cifrati di nuovo: cambia solo la copia della chiave."),
            v -> changePassword()), ui.section());

        // protection
        body.addView(ui.sectionLabel(L.t("Protection", "Protezione")));
        LinearLayout prot = ui.card();
        TextView al = ui.text(L.t("Lock automatically", "Blocca automaticamente"), 16, ui.text, true);
        prot.addView(al);
        TextView alh = ui.small(L.t("When you leave the app for longer than this.", "Quando lasci l'app per più di questo tempo."));
        prot.addView(alh);
        long[] values = {0L, 30_000L, 60_000L, 300_000L};
        long current = a.app.autoLockMs();
        int sel = 1;
        for (int i = 0; i < values.length; i++) if (values[i] == current) sel = i;
        LinearLayout bar = ui.choiceBar(new String[] {L.t("At once", "Subito"), "30 s", "1 min", "5 min"}, sel,
            i -> a.app.prefs.edit().putLong("autoLock", values[i]).apply());
        LinearLayout.LayoutParams bp = ui.top(12);
        bp.bottomMargin = ui.dp(8);
        prot.addView(bar, bp);
        prot.addView(ui.divider());
        prot.addView(ui.switchRow(L.t("Lock when the screen turns off", "Blocca quando lo schermo si spegne"), null,
            a.app.prefs.getBoolean("lockOnScreenOff", true), (b, on) -> a.app.prefs.edit().putBoolean("lockOnScreenOff", on).apply()));
        prot.addView(ui.divider());
        prot.addView(ui.switchRow(L.t("Block screenshots", "Blocca gli screenshot"),
            L.t("Also hides the safe in the recent apps.", "Nasconde anche la cassaforte nelle app recenti."),
            a.app.prefs.getBoolean("blockScreenshots", true), (b, on) -> {
                a.app.prefs.edit().putBoolean("blockScreenshots", on).apply();
                a.applySecureFlag();
            }));
        if (k.has(Keyring.PAT)) {
            prot.addView(ui.divider());
            prot.addView(ui.switchRow(L.t("Hide the pattern while drawing", "Nascondi la sequenza mentre la disegni"), null,
                a.app.prefs.getBoolean("hidePattern", false), (b, on) -> a.app.prefs.edit().putBoolean("hidePattern", on).apply()));
        }
        prot.addView(ui.divider());
        prot.addView(ui.switchRow(L.t("Erase after 10 wrong passwords", "Cancella dopo 10 password sbagliate"),
            L.t("Everything in the safe is deleted. Keep a backup.", "Tutto il contenuto viene eliminato. Tieni un backup."),
            a.app.prefs.getBoolean("eraseAfter10", false), (b, on) -> a.app.prefs.edit().putBoolean("eraseAfter10", on).apply()));
        body.addView(prot, ui.section());
        JSONArray log = k.failLog();
        body.addView(ui.linkRow(R.drawable.ic_history, L.t("Wrong attempts", "Tentativi sbagliati"),
            log.length() == 0 ? L.t("None so far", "Nessuno finora") : log.length() + " " + L.t("recorded", "registrati"),
            v -> showLog()), ui.section());

        // backups
        body.addView(ui.sectionLabel(L.t("Backup", "Backup")));
        body.addView(ui.linkRow(R.drawable.ic_backup, L.t("Create a backup", "Crea un backup"),
            L.t("One encrypted .vsafe file. It opens only with the master password, on any phone.",
                "Un file .vsafe cifrato. Si apre solo con la password principale, su qualsiasi telefono."), v -> createBackup()), ui.section());
        body.addView(ui.linkRow(R.drawable.ic_import, L.t("Restore a backup", "Ripristina un backup"),
            L.t("Adds the items of a .vsafe file to this safe.", "Aggiunge a questa cassaforte gli elementi di un file .vsafe."), v -> mergeBackup()), ui.section());

        // look
        body.addView(ui.sectionLabel(L.t("Appearance", "Aspetto")));
        LinearLayout look = ui.card();
        look.addView(ui.text(L.t("Language", "Lingua"), 16, ui.text, true));
        look.addView(ui.choiceBar(new String[] {"English", "Italiano"}, L.it ? 1 : 0, i -> {
            a.setLanguage(i == 1);
            show();
        }), ui.top(10));
        look.addView(ui.text(L.t("Theme", "Tema"), 16, ui.text, true), ui.top(16));
        String theme = a.app.prefs.getString("theme", "system");
        String[] themes = {"system", "light", "dark"};
        int ti = "light".equals(theme) ? 1 : "dark".equals(theme) ? 2 : 0;
        look.addView(ui.choiceBar(new String[] {L.t("System", "Sistema"), L.t("Light", "Chiaro"), L.t("Dark", "Scuro")}, ti, i -> {
            a.app.prefs.edit().putString("theme", themes[i]).apply();
            a.applyTheme();
            show();
        }), ui.top(10));
        look.addView(ui.switchRow(L.t("Snow on the buttons", "Neve sui tasti"),
            L.t("Starts on 1 December and turns itself off after 8 January. You can turn it back on here at any time.", "Parte il 1º dicembre e si spegne da sola dopo l’8 gennaio. Puoi riaccenderla da qui quando vuoi."),
            SnowView.enabled(a, a.app.prefs), (b, on) -> a.snow.choose(on)), ui.top(10));
        body.addView(look, ui.section());

        // about
        body.addView(ui.sectionLabel(L.t("About", "Informazioni")));
        LinearLayout about = ui.card();
        about.addView(ui.text("Vault Safe " + BuildConfig.VERSION_NAME, 16, ui.text, true));
        about.addView(ui.small(L.t(
            "Each file has its own key (HKDF-SHA-256 from the master key) and is encrypted with AES-256-GCM in 256 KB blocks. "
                + "The master key is protected by Argon2id (64 MiB) with your password; PIN and pattern are also tied to this phone's "
                + "Android Keystore. Exports use Vault Semplice format 4 and the post-quantum ML-KEM-1024 + X25519 engine. "
                + "The app has no internet permission.",
            "Ogni file ha la sua chiave (HKDF-SHA-256 dalla chiave principale) ed è cifrato con AES-256-GCM a blocchi da 256 KB. "
                + "La chiave principale è protetta da Argon2id (64 MiB) con la tua password; PIN e sequenza sono legati anche al "
                + "Keystore Android di questo telefono. Le esportazioni usano il formato 4 di Vault Semplice e il motore post-quantum "
                + "ML-KEM-1024 + X25519. L'app non ha il permesso di usare internet.")));
        long total = store.totalSize();
        about.addView(ui.small(L.items(store.items().size()) + " · " + L.size(total)));
        Button site = ui.secondary("safe.vaultsemplice.com");
        site.setOnClickListener(v -> openLink("https://safe.vaultsemplice.com/"));
        about.addView(site, ui.top(14));
        body.addView(about, ui.section());

        // the other app of the family: single encrypted files to send or keep anywhere
        LinearLayout other = ui.card();
        other.addView(ui.text(L.t("Need to send an encrypted file?", "Devi mandare un file cifrato?"), 16, ui.text, true));
        other.addView(ui.small(L.t(
            "The safe keeps files on this phone. To encrypt a single file and send it, or open it on a computer, use Vault Semplice: "
                + "it makes .vault files that this safe can also import.",
            "La cassaforte tiene i file su questo telefono. Per cifrare un singolo file e mandarlo, o aprirlo da un computer, usa "
                + "Vault Semplice: crea file .vault che anche questa cassaforte sa importare.")));
        Button main = ui.secondary(L.t("Get Vault Semplice", "Scarica Vault Semplice"));
        main.setOnClickListener(v -> openLink("https://vaultsemplice.com/download"));
        other.addView(main, ui.top(14));
        body.addView(other, ui.section());

        Button erase = ui.dangerButton(L.t("Erase the safe", "Cancella la cassaforte"));
        erase.setOnClickListener(v -> confirmErase());
        body.addView(erase, ui.top(10));

        col.addView(a.scroll(body), new LinearLayout.LayoutParams(-1, 0, 1f));
        a.setScreen(col, () -> a.home.show(), false);
    }

    private LinearLayout methodRow(int icon, String title, String method) {
        Keyring k = a.store.keyring;
        boolean on = k.has(method);
        return a.ui.linkRow(icon, title, on ? L.t("Active · tap to change or turn off", "Attivo · tocca per cambiarlo o disattivarlo")
            : L.t("Off · tap to set", "Spento · tocca per impostarlo"), v -> {
                if (!on) {
                    if (Keyring.PIN.equals(method)) a.showPinSetup(this::show);
                    else a.showPatternSetup(this::show);
                    return;
                }
                LinearLayout body = a.sheet(title, null);
                body.addView(a.sheetAction(R.drawable.ic_edit, L.t("Change", "Cambia"), null, a.ui.accent, () -> {
                    a.closeSheet();
                    if (Keyring.PIN.equals(method)) a.showPinSetup(this::show);
                    else a.showPatternSetup(this::show);
                }));
                body.addView(a.sheetAction(R.drawable.ic_close, L.t("Turn off", "Disattiva"), null, a.ui.danger, () -> {
                    k.remove(method);
                    save();
                    a.closeSheet();
                    show();
                }));
            });
    }

    private void save() {
        try {
            a.store.saveKeyring();
        } catch (Exception e) {
            a.toast(L.error(e));
        }
    }

    private void changePassword() {
        Ui ui = a.ui;
        LinearLayout body = a.sheet(L.t("Change master password", "Cambia la password principale"),
            L.t("Backups made before keep the old password.", "I backup fatti prima mantengono la vecchia password."));
        EditText old = a.passwordField(L.t("Current password", "Password attuale"));
        EditText pw = a.passwordField(L.t("New password (at least 10 characters)", "Nuova password (almeno 10 caratteri)"));
        EditText again = a.passwordField(L.t("Repeat the new password", "Ripeti la nuova password"));
        body.addView(old);
        body.addView(pw);
        body.addView(again);
        TextView status = ui.status();
        body.addView(status);
        Button go = ui.primary(L.t("Change", "Cambia"));
        body.addView(go, ui.top(14));
        go.setOnClickListener(v -> {
            String o = old.getText().toString();
            String p = pw.getText().toString();
            if (p.codePointCount(0, p.length()) < Keyring.MIN_PASSWORD) {
                ui.setStatus(status, L.t("The password needs at least 10 characters.", "La password deve avere almeno 10 caratteri."), true);
                return;
            }
            if (!p.equals(again.getText().toString())) {
                ui.setStatus(status, L.t("The two passwords are different.", "Le due password non coincidono."), true);
                return;
            }
            go.setEnabled(false);
            ui.setStatus(status, L.t("Checking…", "Controllo…"), false);
            a.app.cpu.execute(() -> {
                byte[] mk = null;
                try {
                    mk = a.store.keyring.openPassword(o);
                    a.store.keyring.setPassword(mk, p);
                    a.store.saveKeyring();
                    a.main.post(() -> {
                        a.closeSheet();
                        a.toast(L.t("Master password changed.", "Password principale cambiata."));
                    });
                } catch (Exception e) {
                    try {
                        a.store.saveKeyring();
                    } catch (Exception ignored) {
                    }
                    a.main.post(() -> {
                        go.setEnabled(true);
                        ui.setStatus(status, "auth".equals(e instanceof VaultException ? ((VaultException) e).code : "")
                            ? L.t("The current password is wrong.", "La password attuale è sbagliata.") : L.error(e), true);
                    });
                } finally {
                    VaultKdf.wipe(mk);
                }
            });
        });
        a.showKeyboard(old);
    }

    private void showLog() {
        Ui ui = a.ui;
        JSONArray log = a.store.keyring.failLog();
        LinearLayout body = a.sheet(L.t("Wrong attempts", "Tentativi sbagliati"),
            L.t("The last 50 wrong attempts with any method.", "Gli ultimi 50 tentativi sbagliati con qualsiasi metodo."));
        if (log.length() == 0) body.addView(ui.text(L.t("None so far.", "Nessuno finora."), 15, ui.muted, false), ui.top(10));
        for (int i = log.length() - 1; i >= 0; i--) {
            JSONObject e = log.optJSONObject(i);
            if (e == null) continue;
            body.addView(ui.text(L.date(e.optLong("t")) + " · " + methodName(e.optString("m")), 15, ui.text, false), ui.top(8));
        }
        if (log.length() > 0) {
            Button clear = ui.outline(L.t("Clear the list", "Svuota l'elenco"));
            clear.setOnClickListener(v -> {
                a.store.keyring.clearFailLog();
                save();
                a.closeSheet();
                show();
            });
            body.addView(clear, ui.top(18));
        }
    }

    private void confirmErase() {
        Ui ui = a.ui;
        LinearLayout body = a.sheet(L.t("Erase the safe?", "Cancellare la cassaforte?"),
            L.t("Every file, note and key is deleted from this phone. Without a backup nothing can be recovered.",
                "Ogni file, nota e chiave viene eliminata da questo telefono. Senza un backup non si recupera nulla."));
        String word = L.t("ERASE", "CANCELLA");
        EditText f = ui.field(L.t("Type " + word + " to confirm", "Scrivi " + word + " per confermare"), false, false);
        body.addView(f);
        Button go = ui.dangerButton(L.t("Erase everything", "Cancella tutto"));
        body.addView(go, ui.top(14));
        go.setOnClickListener(v -> {
            if (!word.equals(f.getText().toString().trim().toUpperCase(Locale.ROOT))) {
                a.toast(L.t("Type " + word + " to confirm.", "Scrivi " + word + " per confermare."));
                return;
            }
            a.closeSheet();
            a.eraseEverything();
        });
    }

    // ------------------------------------------------------------------ backups

    private void createBackup() {
        String day = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new Date());
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/octet-stream");
        i.putExtra(Intent.EXTRA_TITLE, "vault-safe-backup-" + day + ".vsafe");
        a.launch(i, (code, data) -> {
            if (code != Activity.RESULT_OK || data == null || data.getData() == null) return;
            Uri dest = data.getData();
            MainActivity.Busy busy = a.new Busy(L.t("Creating the backup", "Creazione del backup"), true);
            a.app.io.execute(() -> {
                try (OutputStream out = a.getContentResolver().openOutputStream(dest, "wt")) {
                    SafeBackup.write(a.store, out, permille -> {
                        busy.set(null, permille);
                        return !busy.cancelled;
                    });
                    busy.done();
                    a.main.post(() -> a.toast(L.t("Backup saved. Keep it somewhere else too (computer, USB stick).",
                        "Backup salvato. Tienine una copia anche altrove (computer, chiavetta).")));
                } catch (Throwable e) {
                    busy.done();
                    try {
                        android.provider.DocumentsContract.deleteDocument(a.getContentResolver(), dest);
                    } catch (Exception ignored) {
                    }
                    a.main.post(() -> a.toast(e instanceof java.util.concurrent.CancellationException
                        ? L.t("Backup cancelled.", "Backup annullato.") : L.error(e)));
                }
            });
        });
    }

    private interface Opened {
        void run(SafeStore source, File folder) throws Exception;
    }

    /** Picks a .vsafe file, unpacks it into the cache and asks for its master password. */
    private void pickBackup(String button, Opened then) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        Runnable go = () -> a.launch(i, (code, data) -> {
            if (code != Activity.RESULT_OK || data == null || data.getData() == null) return;
            Uri src = data.getData();
            File folder = new File(a.getCacheDir(), "restore");
            MainActivity.Busy busy = a.new Busy(L.t("Reading the backup", "Lettura del backup"), false);
            a.app.io.execute(() -> {
                try (InputStream in = a.getContentResolver().openInputStream(src)) {
                    SafeBackup.extract(in, folder);
                    busy.done();
                    a.main.post(() -> askBackupPassword(folder, button, then));
                } catch (Throwable e) {
                    busy.done();
                    SafeStore.deleteTree(folder);
                    a.main.post(() -> a.toast(L.error(e)));
                }
            });
        });
        go.run();
    }

    private void askBackupPassword(File folder, String button, Opened then) {
        Ui ui = a.ui;
        LinearLayout body = a.sheet(L.t("Backup password", "Password del backup"),
            L.t("The master password the safe had when the backup was made.", "La password principale che aveva la cassaforte quando è stato fatto il backup."));
        a.onSheetClosed(() -> {
            if (folder.exists() && !restoring) SafeStore.deleteTree(folder);
        });
        EditText pw = a.passwordField(L.t("Master password of the backup", "Password principale del backup"));
        body.addView(pw);
        TextView status = ui.status();
        body.addView(status);
        Button go = ui.primary(button);
        body.addView(go, ui.top(14));
        go.setOnClickListener(v -> {
            String p = pw.getText().toString();
            if (p.isEmpty()) return;
            go.setEnabled(false);
            ui.setStatus(status, L.t("Checking…", "Controllo…"), false);
            a.app.cpu.execute(() -> {
                try {
                    SafeStore source = SafeBackup.openExtracted(folder, p);
                    a.main.post(() -> {
                        restoring = true;
                        a.closeSheet();
                        restoring = false;
                        try {
                            then.run(source, folder);
                        } catch (Exception e) {
                            a.toast(L.error(e));
                        }
                    });
                } catch (Throwable e) {
                    a.main.post(() -> {
                        go.setEnabled(true);
                        ui.setStatus(status, L.error(e), true);
                    });
                }
            });
        });
        a.showKeyboard(pw);
    }

    private boolean restoring;

    /** From the welcome screen: the backup becomes this phone's safe. */
    void restoreOnNewPhone() {
        pickBackup(L.t("Restore", "Ripristina"), (source, folder) -> {
            int count = source.items().size();
            byte[] mk = source.masterCopy();
            source.lock();
            try {
                SafeBackup.adopt(folder, a.store.dir);
                a.store.loadKeyring();
                a.store.open(mk);
            } finally {
                VaultKdf.wipe(mk);
            }
            a.toast(L.t(L.items(count) + " restored.", L.items(count) + " ripristinati."));
            a.showQuickSetup(true);
        });
    }

    /** From the settings: adds the backup's items to this safe. */
    private void mergeBackup() {
        pickBackup(L.t("Add to this safe", "Aggiungi a questa cassaforte"), (source, folder) -> {
            MainActivity.Busy busy = a.new Busy(L.t("Restoring", "Ripristino"), true);
            a.app.io.execute(() -> {
                try {
                    int added = SafeBackup.merge(source, a.store, permille -> {
                        busy.set(null, permille);
                        return !busy.cancelled;
                    });
                    busy.done();
                    a.main.post(() -> {
                        a.toast(added == 0 ? L.t("Everything in the backup is already in the safe.", "Tutto il contenuto del backup è già nella cassaforte.")
                            : L.t(L.items(added) + " added.", L.items(added) + " aggiunti."));
                        a.home.show();
                    });
                } catch (Throwable e) {
                    busy.done();
                    a.main.post(() -> {
                        a.toast(L.error(e));
                        a.home.show();
                    });
                } finally {
                    source.lock();
                    SafeStore.deleteTree(folder);
                }
            });
        });
    }

    private void openLink(String url) {
        a.app.expectingReturn = true;
        try {
            a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            a.app.expectingReturn = false;
        }
    }
}
