package com.vaultsemplice.safe;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;

/**
 * Keys of the safe (file keyring.json, specification FORMATO-CASSAFORTE.md).
 *
 * Everything is encrypted with one random 32-byte master key. The keyring keeps several copies of that
 * key, each locked by one unlock method:
 *   pw  - master password, Argon2id 64 MiB / 3 passes + AES-256-GCM (always present, works on any phone);
 *   pin - PIN, Argon2id 32 MiB / 2 passes + AES-256-GCM, then sealed again with a key of this phone's
 *         Android Keystore (copying the file elsewhere is useless), 5 attempts then it is deleted;
 *   pat - pattern, same as the PIN;
 *   bio - fingerprint or face, AES-256-GCM with a Keystore key that needs strong biometrics.
 * Changing a method only re-locks the master key: the files are never encrypted again.
 */
final class Keyring {
    static final String PW = "pw";
    static final String PIN = "pin";
    static final String PAT = "pat";
    static final String BIO = "bio";
    static final int SECRET_ATTEMPTS = 5;
    static final int MIN_PASSWORD = 10;

    static final VaultKdf.Argon2 PASSWORD_COST = new VaultKdf.Argon2(65536, 3, 1);
    static final VaultKdf.Argon2 SECRET_COST = new VaultKdf.Argon2(32768, 2, 1);

    /** Second lock with a key that never leaves this phone (Android Keystore). */
    interface DeviceBinder {
        byte[] seal(byte[] data) throws Exception;

        byte[] open(byte[] data) throws Exception;
    }

    final JSONObject json;

    private Keyring(JSONObject json) {
        this.json = json;
    }

    // ------------------------------------------------------------------ create / load / save

    /** New safe: returns the keyring; the fresh master key is written into {@code masterOut} (32 bytes). */
    static Keyring create(String password, byte[] masterOut) throws Exception {
        checkPassword(password);
        byte[] mk = VaultKdf.random(32);
        System.arraycopy(mk, 0, masterOut, 0, 32);
        JSONObject o = new JSONObject();
        o.put("format", "vault-safe-keyring");
        o.put("version", 1);
        o.put("safeId", hex(VaultKdf.random(16)));
        o.put("created", System.currentTimeMillis());
        Keyring k = new Keyring(o);
        k.setPassword(mk, password);
        VaultKdf.wipe(mk);
        return k;
    }

    static Keyring parse(String text) throws VaultException {
        try {
            JSONObject o = new JSONObject(text);
            if (!"vault-safe-keyring".equals(o.optString("format")) || o.optInt("version") != 1 || !o.has(PW)) {
                throw new VaultException("invalid", "Not a Vault Safe keyring.");
            }
            return new Keyring(o);
        } catch (VaultException e) {
            throw e;
        } catch (Exception e) {
            throw new VaultException("invalid", "Damaged keyring.");
        }
    }

    static Keyring load(File file) throws Exception {
        return parse(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
    }

    void save(File file) throws Exception {
        writeAtomic(file, json.toString().getBytes(StandardCharsets.UTF_8));
    }

    static void writeAtomic(File file, byte[] bytes) throws Exception {
        File tmp = new File(file.getPath() + ".tmp");
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(tmp)) {
            out.write(bytes);
            out.getFD().sync();
        }
        try {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception e) {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    String safeId() {
        return json.optString("safeId");
    }

    /** Copy without the methods tied to this phone (for backups and restores). */
    Keyring portable() throws Exception {
        JSONObject o = new JSONObject(json.toString());
        o.remove(PIN);
        o.remove(PAT);
        o.remove(BIO);
        o.remove("fails");
        o.remove("lockUntil");
        o.remove("log");
        return new Keyring(o);
    }

    // ------------------------------------------------------------------ methods

    boolean has(String method) {
        return json.has(method);
    }

    void remove(String method) {
        if (!PW.equals(method)) json.remove(method);
    }

    static void checkPassword(String password) throws VaultException {
        if (password == null || password.codePointCount(0, password.length()) < MIN_PASSWORD) {
            throw new VaultException("weakPassword", "The password needs at least " + MIN_PASSWORD + " characters.");
        }
    }

    void setPassword(byte[] mk, String password) throws Exception {
        checkPassword(password);
        json.put(PW, wrap(PW, mk, VaultKdf.nfc(password), PASSWORD_COST, null));
    }

    byte[] openPassword(String password) throws Exception {
        try {
            byte[] mk = unwrap(PW, json.getJSONObject(PW), VaultKdf.nfc(password), null);
            resetFails();
            return mk;
        } catch (VaultException e) {
            if ("auth".equals(e.code)) addFail(PW, System.currentTimeMillis());
            throw e;
        }
    }

    /** PIN (digits) or pattern (dots 0..8 in order). */
    void setSecret(String method, byte[] mk, String secret, DeviceBinder binder) throws Exception {
        checkSecret(method, secret);
        JSONObject w = wrap(method, mk, method + ":" + secret, SECRET_COST, binder);
        w.put("left", SECRET_ATTEMPTS);
        if (PIN.equals(method)) w.put("length", secret.length());
        json.put(method, w);
    }

    static void checkSecret(String method, String secret) throws VaultException {
        if (PIN.equals(method)) {
            if (secret == null || !secret.matches("[0-9]{4,12}")) throw new VaultException("input", "The PIN has 4 to 12 digits.");
        } else if (PAT.equals(method)) {
            if (secret == null || !secret.matches("[0-8]{4,9}") || secret.chars().distinct().count() != secret.length()) {
                throw new VaultException("input", "The pattern joins at least 4 dots.");
            }
        } else {
            throw new VaultException("input", "Unknown method.");
        }
    }

    /**
     * Wrong secret: one attempt less; at zero the method is deleted (code "lockedOut") and only the
     * password opens the safe. The caller must save the keyring after every call.
     */
    byte[] openSecret(String method, String secret, DeviceBinder binder) throws Exception {
        JSONObject w = json.optJSONObject(method);
        if (w == null) throw new VaultException("lockedOut", "Method not active.");
        try {
            byte[] mk = unwrap(method, w, method + ":" + secret, binder);
            w.put("left", SECRET_ATTEMPTS);
            resetFails();
            return mk;
        } catch (VaultException e) {
            if (!"auth".equals(e.code)) throw e;
            addFail(method, System.currentTimeMillis());
            int left = w.optInt("left", SECRET_ATTEMPTS) - 1;
            if (left <= 0) {
                json.remove(method);
                throw new VaultException("lockedOut", "Too many attempts.");
            }
            w.put("left", left);
            throw new VaultException("auth", "Wrong " + method + ".");
        }
    }

    int attemptsLeft(String method) {
        JSONObject w = json.optJSONObject(method);
        return w == null ? 0 : w.optInt("left", SECRET_ATTEMPTS);
    }

    int pinLength() {
        JSONObject w = json.optJSONObject(PIN);
        return w == null ? 0 : w.optInt("length", 0);
    }

    /** Biometric copy: encrypted on the phone by a Keystore cipher after the fingerprint. */
    void setBio(byte[] iv, byte[] ciphertext) throws Exception {
        JSONObject w = new JSONObject();
        w.put("iv", VaultKdf.b64(iv));
        w.put("ct", VaultKdf.b64(ciphertext));
        json.put(BIO, w);
    }

    byte[] bioIv() throws VaultException {
        return VaultKdf.unb64(json.optJSONObject(BIO).optString("iv"), 64);
    }

    byte[] bioCiphertext() throws VaultException {
        return VaultKdf.unb64(json.optJSONObject(BIO).optString("ct"), 256);
    }

    // ------------------------------------------------------------------ failed attempts

    /** Consecutive wrong attempts with any method (reset by a correct unlock). */
    int fails() {
        return json.optInt("fails", 0);
    }

    /** After 5 wrong passwords: wait 30 s, then 1, 2, 4... minutes, at most one hour. */
    long lockedUntil() {
        return json.optLong("lockUntil", 0);
    }

    void addFail(String method, long now) throws Exception {
        int fails = fails() + 1;
        json.put("fails", fails);
        if (fails >= 5) {
            long wait = Math.min(3600_000L, 30_000L << Math.min(fails - 5, 7));
            json.put("lockUntil", now + wait);
        }
        JSONArray log = json.optJSONArray("log");
        if (log == null) log = new JSONArray();
        JSONObject entry = new JSONObject();
        entry.put("t", now);
        entry.put("m", method);
        log.put(entry);
        while (log.length() > 50) log.remove(0);
        json.put("log", log);
    }

    void resetFails() {
        json.remove("fails");
        json.remove("lockUntil");
    }

    /** Failed attempts not yet shown to the owner. */
    JSONArray failLog() {
        JSONArray log = json.optJSONArray("log");
        return log == null ? new JSONArray() : log;
    }

    void clearFailLog() {
        json.remove("log");
    }

    long lastSeenLog() {
        return json.optLong("logSeen", 0);
    }

    void markLogSeen(long time) throws Exception {
        json.put("logSeen", time);
    }

    // ------------------------------------------------------------------ wrapping

    private byte[] aad(String method) {
        return ("VSSAFE-WRAP-1:" + method + ":" + safeId()).getBytes(StandardCharsets.UTF_8);
    }

    private JSONObject wrap(String method, byte[] mk, String secret, VaultKdf.Argon2 cost, DeviceBinder binder) throws Exception {
        byte[] salt = VaultKdf.random(16);
        byte[] nonce = VaultKdf.random(12);
        byte[] kek = VaultKdf.argon2id(secret, salt, cost);
        try {
            byte[] ct = VaultKdf.gcm(true, kek, nonce, aad(method), mk);
            JSONObject w = new JSONObject();
            w.put("kdf", "argon2id");
            w.put("m", cost.memorySize);
            w.put("t", cost.iterations);
            w.put("p", cost.parallelism);
            w.put("salt", VaultKdf.b64(salt));
            if (binder != null) {
                w.put("device", VaultKdf.b64(binder.seal(VaultKdf.concat(nonce, ct))));
            } else {
                w.put("nonce", VaultKdf.b64(nonce));
                w.put("ct", VaultKdf.b64(ct));
            }
            return w;
        } finally {
            VaultKdf.wipe(kek);
        }
    }

    private byte[] unwrap(String method, JSONObject w, String secret, DeviceBinder binder) throws Exception {
        int m = w.optInt("m"), t = w.optInt("t"), p = w.optInt("p");
        if (m < 8192 || m > 262144 || t < 1 || t > 10 || p < 1 || p > 4) throw new VaultException("invalid", "Damaged keyring.");
        byte[] salt = VaultKdf.unb64(w.optString("salt"), 64);
        byte[] nonce;
        byte[] ct;
        if (w.has("device")) {
            if (binder == null) throw new VaultException("lockedOut", "This method works only on the phone that created it.");
            byte[] sealed;
            try {
                sealed = binder.open(VaultKdf.unb64(w.optString("device"), 512));
            } catch (Exception e) {
                throw new VaultException("lockedOut", "The phone key is no longer available.");
            }
            if (sealed.length != 12 + 32 + 16) throw new VaultException("invalid", "Damaged keyring.");
            nonce = Arrays.copyOfRange(sealed, 0, 12);
            ct = Arrays.copyOfRange(sealed, 12, sealed.length);
        } else {
            nonce = VaultKdf.unb64(w.optString("nonce"), 64);
            ct = VaultKdf.unb64(w.optString("ct"), 256);
        }
        byte[] kek = VaultKdf.argon2id(secret, salt, new VaultKdf.Argon2(m, t, p));
        try {
            byte[] mk = VaultKdf.gcm(false, kek, nonce, aad(method), ct);
            if (mk.length != 32) throw new VaultException("invalid", "Damaged keyring.");
            return mk;
        } catch (VaultException e) {
            throw e;
        } catch (Exception e) {
            throw new VaultException("auth", "Wrong secret.");
        } finally {
            VaultKdf.wipe(kek);
        }
    }

    static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) sb.append(String.format("%02x", b & 0xff));
        return sb.toString();
    }

    static byte[] unhex(String text) throws VaultException {
        if (text == null || text.length() % 2 != 0 || !text.matches("[0-9a-f]*")) throw new VaultException("invalid", "Bad id.");
        byte[] out = new byte[text.length() / 2];
        for (int i = 0; i < out.length; i++) out[i] = (byte) Integer.parseInt(text.substring(i * 2, i * 2 + 2), 16);
        return out;
    }
}
