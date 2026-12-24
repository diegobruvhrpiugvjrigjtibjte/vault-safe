package com.vaultsemplice.safe;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Backups and exchange with the other Vault Semplice apps.
 *
 * Safe backup (.vsafe): a ZIP of the files exactly as they are on disk (already encrypted) plus the keyring
 * without the methods tied to this phone. It opens only with the master password, on any phone.
 *
 * Vault files (.vault): one item exported in format 4 with its own password (or for a public key, post-quantum),
 * readable by the website, the CLI and the Windows, macOS, Linux and Android apps.
 */
final class SafeBackup {
    static final String MANIFEST = "vault-safe-backup.json";
    /** Loaded whole in memory by the shared engine: kept well below what a phone can hold. */
    static final long MAX_VAULT_EXPORT = 200L * 1024 * 1024;

    private SafeBackup() {}

    // ------------------------------------------------------------------ .vsafe

    static void write(SafeStore store, OutputStream raw, SafeFile.Progress progress) throws Exception {
        if (!store.isOpen()) throw new VaultException("locked", "The safe is locked.");
        store.saveIndex();
        long total = 0;
        for (SafeStore.Item it : store.items()) total += store.file(it).length();
        ZipOutputStream zip = new ZipOutputStream(raw);
        zip.setLevel(Deflater.NO_COMPRESSION);
        JSONObject manifest = new JSONObject();
        manifest.put("format", "vault-safe-backup");
        manifest.put("version", 1);
        manifest.put("app", "Vault Safe");
        manifest.put("created", System.currentTimeMillis());
        manifest.put("items", store.items().size());
        put(zip, MANIFEST, manifest.toString(2).getBytes(StandardCharsets.UTF_8));
        put(zip, SafeStore.KEYRING, store.keyring.portable().json.toString().getBytes(StandardCharsets.UTF_8));
        put(zip, SafeStore.INDEX, Files.readAllBytes(new File(store.dir, SafeStore.INDEX).toPath()));
        long done = 0;
        byte[] buf = new byte[1 << 16];
        for (SafeStore.Item it : store.items()) {
            File f = store.file(it);
            zip.putNextEntry(new ZipEntry("items/" + f.getName()));
            try (InputStream in = new FileInputStream(f)) {
                int r;
                while ((r = in.read(buf)) > 0) {
                    zip.write(buf, 0, r);
                    done += r;
                }
            }
            zip.closeEntry();
            File t = store.thumbFile(it.id);
            if (t.isFile()) put(zip, "thumbs/" + t.getName(), Files.readAllBytes(t.toPath()));
            if (progress != null && total > 0 && !progress.onProgress(done * 1000 / total)) {
                throw new java.util.concurrent.CancellationException();
            }
        }
        zip.finish();
        zip.flush();
    }

    private static void put(ZipOutputStream zip, String name, byte[] data) throws Exception {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(data);
        zip.closeEntry();
    }

    /** Unpacks a backup into an empty folder; only the expected names are accepted. */
    static void extract(InputStream raw, File into) throws Exception {
        SafeStore.deleteTree(into);
        new File(into, "items").mkdirs();
        new File(into, "thumbs").mkdirs();
        boolean manifest = false;
        boolean keyring = false;
        byte[] buf = new byte[1 << 16];
        try (ZipInputStream zip = new ZipInputStream(new BufferedInputStream(raw))) {
            ZipEntry e;
            while ((e = zip.getNextEntry()) != null) {
                String n = e.getName();
                boolean allowed = n.equals(MANIFEST) || n.equals(SafeStore.KEYRING) || n.equals(SafeStore.INDEX)
                    || n.matches("(items|thumbs)/[0-9a-f]{32}\\.vss");
                if (!allowed || e.isDirectory()) continue;
                File out = new File(into, n);
                try (OutputStream os = new FileOutputStream(out)) {
                    int r;
                    while ((r = zip.read(buf)) > 0) os.write(buf, 0, r);
                }
                if (n.equals(MANIFEST)) manifest = true;
                if (n.equals(SafeStore.KEYRING)) keyring = true;
            }
        } catch (java.util.zip.ZipException e) {
            throw new VaultException("invalid", "This is not a Vault Safe backup.");
        }
        if (!manifest || !keyring) throw new VaultException("invalid", "This is not a Vault Safe backup.");
        JSONObject m = new JSONObject(new String(Files.readAllBytes(new File(into, MANIFEST).toPath()), StandardCharsets.UTF_8));
        if (!"vault-safe-backup".equals(m.optString("format"))) throw new VaultException("invalid", "This is not a Vault Safe backup.");
    }

    /** Opens an unpacked backup with its master password (wrong password: VaultException "auth"). */
    static SafeStore openExtracted(File extracted, String password) throws Exception {
        SafeStore src = new SafeStore(extracted);
        src.loadKeyring();
        byte[] mk = src.keyring.openPassword(password);
        try {
            src.open(mk);
        } finally {
            VaultKdf.wipe(mk);
        }
        return src;
    }

    /**
     * Copies every item of an opened backup into {@code target}, encrypting it again with the target's keys.
     * Items already present (same safe, same id) are skipped. Returns how many were added.
     */
    static int merge(SafeStore src, SafeStore target, SafeFile.Progress progress) throws Exception {
        int added = 0;
        int i = 0;
        java.util.List<SafeStore.Item> list = src.items();
        boolean sameSafe = src.keyring.safeId().equals(target.keyring.safeId());
        for (SafeStore.Item it : list) {
            i++;
            if (sameSafe && target.find(it.id) != null) continue;
            SafeStore.Item copy = SafeStore.Item.fromJson(it.toJson());
            copy.thumb = false;
            byte[] thumb = it.thumb ? src.thumb(it) : null;
            try (SafeFile.Reader r = src.reader(it)) {
                SafeStore.Item added1 = target.add(r.stream(), it.name, it.mime, copy, thumb, null);
                added1.fav = it.fav;
            }
            added++;
            if (progress != null && !progress.onProgress(i * 1000L / list.size())) throw new java.util.concurrent.CancellationException();
        }
        target.saveIndex();
        return added;
    }

    /** New phone: the backup becomes the safe (same master password, PIN and fingerprint to set again). */
    static void adopt(File extracted, File safeDir) throws Exception {
        if (new File(safeDir, SafeStore.KEYRING).exists()) throw new VaultException("invalid", "A safe already exists.");
        safeDir.mkdirs();
        new File(safeDir, "items").mkdirs();
        new File(safeDir, "thumbs").mkdirs();
        for (String sub : new String[] {"items", "thumbs"}) {
            File[] files = new File(extracted, sub).listFiles();
            if (files == null) continue;
            for (File f : files) Files.move(f.toPath(), new File(new File(safeDir, sub), f.getName()).toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        File index = new File(extracted, SafeStore.INDEX);
        if (index.isFile()) Files.move(index.toPath(), new File(safeDir, SafeStore.INDEX).toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        Files.move(new File(extracted, SafeStore.KEYRING).toPath(), new File(safeDir, SafeStore.KEYRING).toPath());
        SafeStore.deleteTree(extracted);
    }

    // ------------------------------------------------------------------ .vault (all Vault Semplice apps)

    static byte[] exportVault(SafeStore store, SafeStore.Item it, String password, String level) throws Exception {
        if (it.size > MAX_VAULT_EXPORT) throw new VaultException("tooLarge", "File too large for a .vault export.");
        byte[] data = store.read(it);
        try {
            return VaultCrypto.encrypt(data, it.name, it.mime, password, level, null, 0);
        } finally {
            VaultKdf.wipe(data);
        }
    }

    static byte[] exportForKey(SafeStore store, SafeStore.Item it, String publicKeyText) throws Exception {
        if (it.size > MAX_VAULT_EXPORT) throw new VaultException("tooLarge", "File too large for a .vault export.");
        PqCrypto.PublicKey key = PqCrypto.importPublicKey(publicKeyText);
        byte[] data = store.read(it);
        try {
            return PqCrypto.encrypt(data, it.name, it.mime, key);
        } finally {
            VaultKdf.wipe(data);
        }
    }

    /** Kind of a file picked for import: "password", "post-quantum" or something the safe does not open. */
    static String vaultKind(byte[] raw) {
        return VaultCrypto.detect(raw).kind;
    }

    /** Opens a password vault of any format (4, 3, 2, 1). */
    static VaultCrypto.DecryptedVault openVault(byte[] raw, String password) throws Exception {
        return VaultCrypto.decrypt(raw, password, 0, null);
    }

    static VaultCrypto.DecryptedVault openPq(byte[] raw, String privateKeyText, String password) throws Exception {
        return PqCrypto.open(raw, privateKeyText, password);
    }
}
