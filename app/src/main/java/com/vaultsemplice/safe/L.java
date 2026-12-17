package com.vaultsemplice.safe;

import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Language of the app: English by default, Italian on request (setting "lang"). */
final class L {
    static boolean it = false;

    private L() {}

    static String t(String en, String itText) {
        return it ? itText : en;
    }

    static Locale locale() {
        return it ? Locale.ITALIAN : Locale.ENGLISH;
    }

    static String size(long bytes) {
        if (bytes < 1024) return bytes + " B";
        String[] units = {"KB", "MB", "GB", "TB"};
        double v = bytes;
        int u = -1;
        do {
            v /= 1024;
            u++;
        } while (v >= 1024 && u < units.length - 1);
        String n = v >= 100 ? String.format(locale(), "%.0f", v) : String.format(locale(), "%.1f", v);
        return n + " " + units[u];
    }

    static String date(long millis) {
        return DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale()).format(new Date(millis));
    }

    static String day(long millis) {
        return DateFormat.getDateInstance(DateFormat.MEDIUM, locale()).format(new Date(millis));
    }

    static String time(long millis) {
        return new SimpleDateFormat("HH:mm", locale()).format(new Date(millis));
    }

    static String duration(long ms) {
        long s = Math.max(0, ms / 1000);
        long h = s / 3600;
        return h > 0 ? String.format(Locale.ROOT, "%d:%02d:%02d", h, (s / 60) % 60, s % 60)
            : String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }

    static String items(int n) {
        if (n == 1) return t("1 item", "1 elemento");
        return n + " " + t("items", "elementi");
    }

    static String kindName(String kind) {
        switch (kind) {
            case SafeStore.PHOTO: return t("Photos", "Foto");
            case SafeStore.VIDEO: return t("Videos", "Video");
            case SafeStore.AUDIO: return t("Audio", "Audio");
            case SafeStore.DOC: return t("Documents", "Documenti");
            case SafeStore.NOTE: return t("Notes", "Note");
            case "fav": return t("Favorites", "Preferiti");
            case "all": return t("All", "Tutto");
            default: return t("Other", "Altro");
        }
    }

    /** Message for an engine error code. */
    static String error(Throwable e) {
        if (e instanceof VaultException) {
            switch (((VaultException) e).code) {
                case "auth": return t("Wrong password, or the file has been modified.", "Password sbagliata, oppure il file è stato modificato.");
                case "weakPassword": return t("The password needs at least 10 characters.", "La password deve avere almeno 10 caratteri.");
                case "tooLarge": return t("The file is too large for this operation (limit 200 MB).", "Il file è troppo grande per questa operazione (limite 200 MB).");
                case "expired": return t("This vault has expired.", "Questo vault è scaduto.");
                case "maxOpens": return t("This vault cannot be opened any more (open limit reached).", "Questo vault non si può più aprire (limite di aperture raggiunto).");
                case "keyMismatch": return t("This private key is not the one the vault was made for.", "Questa chiave privata non è quella per cui è stato creato il vault.");
                case "badPublicKey": return t("This is not a valid Vault Semplice public key (.vspub).", "Questa non è una chiave pubblica Vault Semplice valida (.vspub).");
                case "badPrivateKey": return t("This is not a valid Vault Semplice private key (.vspriv).", "Questa non è una chiave privata Vault Semplice valida (.vspriv).");
                case "unlock": return t("Wrong password for the private key.", "Password della chiave privata sbagliata.");
                case "invalid": return t("The file is damaged or of another kind.", "Il file è danneggiato o di un altro tipo.");
                case "unsupported": return t("This kind of file is not supported.", "Questo tipo di file non è supportato.");
                default: break;
            }
        }
        if (e instanceof OutOfMemoryError) return t("Not enough memory for this file.", "Memoria insufficiente per questo file.");
        String m = e.getMessage();
        return t("Something went wrong", "Qualcosa è andato storto") + (m == null ? "." : ": " + m);
    }
}
