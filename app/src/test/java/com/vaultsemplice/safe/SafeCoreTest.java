package com.vaultsemplice.safe;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

public class SafeCoreTest {
    static final String PASSWORD = "correct horse battery";

    /** Stand-in for the Android Keystore key. */
    static final class TestBinder implements Keyring.DeviceBinder {
        final byte[] key = VaultKdf.random(32);

        @Override
        public byte[] seal(byte[] data) throws Exception {
            byte[] iv = VaultKdf.random(12);
            return VaultKdf.concat(iv, VaultKdf.gcm(true, key, iv, null, data));
        }

        @Override
        public byte[] open(byte[] data) throws Exception {
            return VaultKdf.gcm(false, key, Arrays.copyOf(data, 12), null, Arrays.copyOfRange(data, 12, data.length));
        }
    }

    static File tempDir(String name) throws Exception {
        File d = Files.createTempDirectory("vsafe-" + name).toFile();
        d.deleteOnExit();
        return d;
    }

    static byte[] randomBytes(int n, long seed) {
        byte[] b = new byte[n];
        new Random(seed).nextBytes(b);
        return b;
    }

    static void expectCode(String code, ThrowingRunnable r) throws Exception {
        try {
            r.run();
            fail("expected " + code);
        } catch (VaultException e) {
            assertEquals(code, e.code);
        }
    }

    interface ThrowingRunnable {
        void run() throws Exception;
    }

    // ------------------------------------------------------------------ keyring

    @Test
    public void passwordUnlocksAndWrongPasswordCounts() throws Exception {
        byte[] mk = new byte[32];
        Keyring k = Keyring.create(PASSWORD, mk);
        Keyring k2 = Keyring.parse(k.json.toString());
        assertArrayEquals(mk, k2.openPassword(PASSWORD));
        assertArrayEquals(mk, k2.openPassword("correct horse battery"));
        expectCode("auth", () -> k2.openPassword("wrong password!!"));
        assertEquals(1, k2.fails());
        for (int i = 0; i < 4; i++) {
            try {
                k2.openPassword("wrong password!!");
            } catch (VaultException ignored) {
            }
        }
        assertEquals(5, k2.fails());
        assertTrue(k2.lockedUntil() > System.currentTimeMillis() + 20_000);
        assertEquals(5, k2.failLog().length());
        k2.openPassword(PASSWORD);
        assertEquals(0, k2.fails());
        assertEquals(0, k2.lockedUntil());
        expectCode("weakPassword", () -> Keyring.create("short", new byte[32]));
        // the password is normalised (NFC), as in every Vault Semplice app
        byte[] mk2 = new byte[32];
        Keyring k3 = Keyring.create("caffè macchiato ok", mk2);
        assertArrayEquals(mk2, k3.openPassword("caffè macchiato ok"));
    }

    @Test
    public void pinAndPatternAreTiedToThePhoneAndLimited() throws Exception {
        byte[] mk = new byte[32];
        Keyring k = Keyring.create(PASSWORD, mk);
        TestBinder phone = new TestBinder();
        k.setSecret(Keyring.PIN, mk, "482916", phone);
        k.setSecret(Keyring.PAT, mk, "01258", phone);
        assertEquals(6, k.pinLength());
        assertFalse(k.json.getJSONObject(Keyring.PIN).has("ct"));
        assertArrayEquals(mk, k.openSecret(Keyring.PIN, "482916", phone));
        assertArrayEquals(mk, k.openSecret(Keyring.PAT, "01258", phone));
        // the same PIN does not open the pattern copy and vice versa (separate domains)
        expectCode("auth", () -> k.openSecret(Keyring.PAT, "482916", phone));
        // another phone (another Keystore key) cannot use the copy at all
        expectCode("lockedOut", () -> k.openSecret(Keyring.PIN, "482916", new TestBinder()));
        expectCode("lockedOut", () -> k.openSecret(Keyring.PIN, "482916", null));
        for (int i = 0; i < 4; i++) expectCode("auth", () -> k.openSecret(Keyring.PIN, "000000", phone));
        assertEquals(1, k.attemptsLeft(Keyring.PIN));
        expectCode("lockedOut", () -> k.openSecret(Keyring.PIN, "000000", phone));
        assertFalse(k.has(Keyring.PIN));
        expectCode("lockedOut", () -> k.openSecret(Keyring.PIN, "482916", phone));
        assertArrayEquals(mk, k.openPassword(PASSWORD));
        expectCode("input", () -> k.setSecret(Keyring.PIN, mk, "12", phone));
        expectCode("input", () -> k.setSecret(Keyring.PAT, mk, "0012", phone));
        Keyring p = k.portable();
        assertFalse(p.has(Keyring.PAT));
        assertArrayEquals(mk, p.openPassword(PASSWORD));
    }

    @Test
    public void changingThePasswordKeepsTheMasterKey() throws Exception {
        byte[] mk = new byte[32];
        Keyring k = Keyring.create(PASSWORD, mk);
        k.setPassword(mk, "a brand new password");
        expectCode("auth", () -> k.openPassword(PASSWORD));
        assertArrayEquals(mk, k.openPassword("a brand new password"));
    }

    // ------------------------------------------------------------------ chunk format

    @Test
    public void chunkFormatRoundTripsEverySize() throws Exception {
        File dir = tempDir("chunks");
        byte[] key = VaultKdf.random(32);
        int c = SafeFile.CHUNK;
        int[] sizes = {0, 1, 1000, c - 1, c, c + 1, 2 * c, 3 * c + 7};
        for (int size : sizes) {
            byte[] data = randomBytes(size, size);
            File f = new File(dir, "f" + size);
            org.json.JSONObject meta = new org.json.JSONObject().put("name", "x" + size);
            assertEquals(size, SafeFile.write(data, f, key, meta));
            try (SafeFile.Reader r = new SafeFile.Reader(f, key)) {
                assertEquals(size, r.size);
                assertEquals("x" + size, r.meta.getString("name"));
                assertArrayEquals(data, r.readAll());
                if (size > 10) {
                    // random access across chunk borders
                    Random rnd = new Random(size);
                    for (int i = 0; i < 20; i++) {
                        int pos = rnd.nextInt(size);
                        int len = Math.min(size - pos, 1 + rnd.nextInt(c + 100));
                        byte[] buf = new byte[len];
                        assertEquals(len, r.read(pos, buf, 0, len));
                        assertArrayEquals(Arrays.copyOfRange(data, pos, pos + len), buf);
                    }
                }
                assertEquals(-1, r.read(size, new byte[4], 0, 4));
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                r.copyTo(out, null);
                assertArrayEquals(data, out.toByteArray());
            }
        }
        // nothing readable on disk
        byte[] onDisk = Files.readAllBytes(new File(dir, "f1000").toPath());
        assertFalse(new String(onDisk, StandardCharsets.ISO_8859_1).contains("x1000"));
    }

    @Test
    public void chunkFormatDetectsTamperingTruncationAndWrongKey() throws Exception {
        File dir = tempDir("tamper");
        byte[] key = VaultKdf.random(32);
        int c = SafeFile.CHUNK;
        byte[] data = randomBytes(3 * c + 5, 7);
        File f = new File(dir, "f");
        SafeFile.write(data, f, key, new org.json.JSONObject().put("name", "a"));
        expectCode("auth", () -> new SafeFile.Reader(f, VaultKdf.random(32)).close());

        // flipped byte in the second chunk
        File g = new File(dir, "g");
        Files.copy(f.toPath(), g.toPath());
        try (SafeFile.Reader r = new SafeFile.Reader(g, key)) {
            long start = g.length() - r.size - 4L * SafeFile.TAG;
            try (RandomAccessFile raf = new RandomAccessFile(g, "rw")) {
                raf.seek(start + c + SafeFile.TAG + 10);
                int b = raf.read();
                raf.seek(start + c + SafeFile.TAG + 10);
                raf.write(b ^ 1);
            }
        }
        try (SafeFile.Reader r = new SafeFile.Reader(g, key)) {
            byte[] first = new byte[100];
            assertEquals(100, r.read(0, first, 0, 100));
            expectCode("auth", () -> r.read(c + 1, new byte[10], 0, 10));
        }

        // cut exactly at a chunk border: the new last chunk was not written as "last"
        File h = new File(dir, "h");
        Files.copy(f.toPath(), h.toPath());
        long cut;
        try (SafeFile.Reader r = new SafeFile.Reader(h, key)) {
            cut = h.length() - (r.size - 3L * c) - SafeFile.TAG;
        }
        try (RandomAccessFile raf = new RandomAccessFile(h, "rw")) {
            raf.setLength(cut);
        }
        try (SafeFile.Reader r = new SafeFile.Reader(h, key)) {
            assertEquals(3L * c, r.size);
            expectCode("auth", r::readAll);
        }
    }

    // ------------------------------------------------------------------ store

    @Test
    public void storeKeepsItemsAndRebuildsALostIndex() throws Exception {
        File dir = tempDir("store");
        SafeStore s = new SafeStore(new File(dir, "safe"));
        s.create(PASSWORD);
        byte[] photo = randomBytes(300_000, 1);
        byte[] note = "Codice cassetta: 4471".getBytes(StandardCharsets.UTF_8);
        SafeStore.Item a = s.add(new ByteArrayInputStream(photo), "IMG_0001.jpg", "image/jpeg", null, "thumb".getBytes(), null);
        SafeStore.Item b = s.addBytes(note, "Bank", "text/x-vault-safe-note", null);
        assertEquals(SafeStore.PHOTO, a.kind);
        assertEquals(SafeStore.NOTE, b.kind);
        a.fav = true;
        s.update(a);
        s.lock();

        // nothing on disk shows a name
        for (File f : new File(s.dir, "items").listFiles()) {
            String raw = new String(Files.readAllBytes(f.toPath()), StandardCharsets.ISO_8859_1);
            assertFalse(raw.contains("IMG_0001") || raw.contains("Bank") || raw.contains("4471"));
        }
        String index = new String(Files.readAllBytes(new File(s.dir, "index.bin").toPath()), StandardCharsets.ISO_8859_1);
        assertFalse(index.contains("IMG_0001"));

        SafeStore s2 = new SafeStore(s.dir);
        s2.loadKeyring();
        byte[] mk = s2.keyring.openPassword(PASSWORD);
        s2.open(mk);
        assertEquals(2, s2.items().size());
        SafeStore.Item a2 = s2.find(a.id);
        assertTrue(a2.fav);
        assertArrayEquals(photo, s2.read(a2));
        assertArrayEquals("thumb".getBytes(), s2.thumb(a2));
        s2.replace(s2.find(b.id), "nuovo testo".getBytes(StandardCharsets.UTF_8));
        assertEquals("nuovo testo", new String(s2.read(s2.find(b.id)), StandardCharsets.UTF_8));
        s2.lock();

        // index lost: rebuilt from the files
        new File(s.dir, "index.bin").delete();
        SafeStore s3 = new SafeStore(s.dir);
        s3.loadKeyring();
        s3.open(s3.keyring.openPassword(PASSWORD));
        assertEquals(2, s3.items().size());
        assertEquals("IMG_0001.jpg", s3.find(a.id).name);
        assertTrue(s3.find(a.id).thumb);
        s3.delete(List.of(s3.find(a.id)));
        assertEquals(1, s3.items().size());
        assertFalse(s3.file(a).exists());
        assertNull(s3.find(a.id));
    }

    // ------------------------------------------------------------------ backups

    @Test
    public void backupRestoresOnANewPhoneAndMergesWithoutDuplicates() throws Exception {
        File dir = tempDir("backup");
        SafeStore s = new SafeStore(new File(dir, "phone1"));
        s.create(PASSWORD);
        byte[] mk = s.masterCopy();
        s.keyring.setSecret(Keyring.PIN, mk, "1234", new TestBinder());
        byte[] video = randomBytes(SafeFile.CHUNK * 2 + 99, 3);
        s.add(new ByteArrayInputStream(video), "clip.mp4", "video/mp4", null, null, null);
        s.addBytes("ciao".getBytes(), "nota", "text/x-vault-safe-note", null);
        ByteArrayOutputStream bak = new ByteArrayOutputStream();
        SafeBackup.write(s, bak, null);
        String zipText = new String(bak.toByteArray(), StandardCharsets.ISO_8859_1);
        assertFalse(zipText.contains("clip.mp4"));

        File ex = new File(dir, "extract");
        SafeBackup.extract(new ByteArrayInputStream(bak.toByteArray()), ex);
        expectCode("auth", () -> SafeBackup.openExtracted(ex, "not the password"));
        SafeStore opened = SafeBackup.openExtracted(ex, PASSWORD);
        assertEquals(2, opened.items().size());
        assertFalse(opened.keyring.has(Keyring.PIN));
        opened.lock();

        // new phone
        File phone2 = new File(dir, "phone2");
        SafeBackup.adopt(ex, phone2);
        SafeStore s2 = new SafeStore(phone2);
        s2.loadKeyring();
        s2.open(s2.keyring.openPassword(PASSWORD));
        SafeStore.Item clip = null;
        for (SafeStore.Item it : s2.items()) if (it.name.equals("clip.mp4")) clip = it;
        assertNotNull(clip);
        assertArrayEquals(video, s2.read(clip));

        // merge into a different safe (other password): items are encrypted again with its keys
        SafeStore other = new SafeStore(new File(dir, "other"));
        other.create("another long password");
        File ex2 = new File(dir, "extract2");
        SafeBackup.extract(new ByteArrayInputStream(bak.toByteArray()), ex2);
        SafeStore src = SafeBackup.openExtracted(ex2, PASSWORD);
        assertEquals(2, SafeBackup.merge(src, other, null));
        SafeStore.Item merged = null;
        for (SafeStore.Item it : other.items()) if (it.name.equals("clip.mp4")) merged = it;
        assertArrayEquals(video, other.read(merged));
        // same backup into its own safe: nothing new
        File ex3 = new File(dir, "extract3");
        SafeBackup.extract(new ByteArrayInputStream(bak.toByteArray()), ex3);
        assertEquals(0, SafeBackup.merge(SafeBackup.openExtracted(ex3, PASSWORD), s, null));
        assertEquals(2, s.items().size());

        expectCode("invalid", () -> SafeBackup.extract(new ByteArrayInputStream("not a zip".getBytes()), new File(dir, "bad")));
    }

    // ------------------------------------------------------------------ other Vault Semplice apps

    @Test
    public void exportsVaultFilesTheOtherAppsOpen() throws Exception {
        File dir = tempDir("export");
        SafeStore s = new SafeStore(new File(dir, "safe"));
        s.create(PASSWORD);
        byte[] doc = "Contratto affitto 2026\nfirmato".getBytes(StandardCharsets.UTF_8);
        SafeStore.Item it = s.addBytes(doc, "contratto.txt", "text/plain", null);

        byte[] vault = SafeBackup.exportVault(s, it, "export password 1", "standard");
        assertEquals("password", SafeBackup.vaultKind(vault));
        assertTrue(new String(vault, 0, 8, StandardCharsets.US_ASCII).equals("VSVLT4PW"));
        VaultCrypto.DecryptedVault back = SafeBackup.openVault(vault, "export password 1");
        assertArrayEquals(doc, back.bytes);
        assertEquals("contratto.txt", back.fileName);
        assertEquals("text/plain", back.mimeType);

        PqCrypto.KeyFiles keys = PqCrypto.createKeyFiles("key password 123");
        byte[] pq = SafeBackup.exportForKey(s, it, keys.publicText);
        assertEquals("post-quantum", SafeBackup.vaultKind(pq));
        VaultCrypto.DecryptedVault pqBack = SafeBackup.openPq(pq, keys.privateText, "key password 123");
        assertArrayEquals(doc, pqBack.bytes);

        // files for the interop check with the website engine (scripts/interop.mjs)
        File out = new File("build/safe-vectors");
        out.mkdirs();
        Files.write(new File(out, "safe-export.vault").toPath(), vault);
        Files.write(new File(out, "safe-export-pq.vault").toPath(), pq);
        Files.write(new File(out, "safe-key.vspriv").toPath(), keys.privateText.getBytes(StandardCharsets.UTF_8));
        Files.write(new File(out, "expected.txt").toPath(), doc);
    }

    @Test
    public void importsVaultFilesMadeByTheOtherApps() throws Exception {
        File vectors = new File("../../UPLOAD-CLOUDFLARE-FLAT-20260707-WINDOWS-SECURITY-NOADID-OK/tests/vectors");
        File manifest = new File(vectors, "manifest.json");
        org.junit.Assume.assumeTrue(manifest.isFile());
        org.json.JSONObject m = new org.json.JSONObject(new String(Files.readAllBytes(manifest.toPath()), StandardCharsets.UTF_8));
        byte[] expected = java.util.Base64.getDecoder().decode(m.getString("plaintextBase64"));
        org.json.JSONArray list = m.getJSONArray("entries");
        int opened = 0;
        for (int i = 0; i < list.length(); i++) {
            org.json.JSONObject v = list.getJSONObject(i);
            byte[] raw = Files.readAllBytes(new File(vectors, v.getString("file")).toPath());
            String kind = SafeBackup.vaultKind(raw);
            VaultCrypto.DecryptedVault d;
            if ("password".equals(kind) || "legacy-text".equals(kind)) {
                d = SafeBackup.openVault(raw, v.getString("password"));
            } else if ("post-quantum".equals(kind)) {
                String key = new String(Files.readAllBytes(new File(vectors, v.getString("privateKey")).toPath()), StandardCharsets.UTF_8);
                d = SafeBackup.openPq(raw, key, v.getString("password"));
            } else {
                continue;
            }
            assertArrayEquals(v.getString("file"), expected, d.bytes);
            opened++;
        }
        assertEquals(16, opened);
    }

    @SuppressWarnings("unused")
    private static byte[] gcm(byte[] key, byte[] iv, byte[] data) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
        return c.doFinal(data);
    }

    /** Locking while files are being added: nothing may be written with a wiped key, nothing already added is lost. */
    @Test
    public void lockingDuringAnImportNeverLosesFiles() throws Exception {
        for (int round = 0; round < 12; round++) {
            File dir = new File(tempDir("race"), "safe");
            SafeStore s = new SafeStore(dir);
            s.create(PASSWORD);
            byte[] mk = s.masterCopy();
            java.util.concurrent.atomic.AtomicInteger added = new java.util.concurrent.atomic.AtomicInteger();
            Thread t = new Thread(() -> {
                try {
                    for (int i = 0; i < 400; i++) {
                        s.addBytes(randomBytes(50, i), "f" + i + ".bin", null, null);
                        added.incrementAndGet();
                    }
                } catch (Exception locked) {
                    // the safe was locked: the rest is simply not added
                }
            });
            t.start();
            Thread.sleep(15 + round * 7);
            s.lock();
            t.join();
            SafeStore again = new SafeStore(dir);
            again.loadKeyring();
            again.open(mk);
            assertTrue(again.items().size() >= added.get());
            for (SafeStore.Item it : again.items()) assertEquals(50, again.read(it).length);
            assertEquals(again.items().size(), new File(dir, "items").list().length);
            SafeStore.deleteTree(dir);
        }
    }

    /** Damaged safe files, keyrings and backups: a clear error, never other content or a crash. */
    @Test
    public void damagedSafeFilesAndBackups() throws Exception {
        Random r = new Random(24);
        File dir = new File(tempDir("fuzz"), "safe");
        SafeStore s = new SafeStore(dir);
        s.create(PASSWORD);
        byte[] data = randomBytes(300_000, 5);
        SafeStore.Item it = s.addBytes(data, "a.bin", null, null);
        byte[] good = Files.readAllBytes(s.file(it).toPath());
        byte[] key = s.itemKey(it.id);
        ByteArrayOutputStream zip = new ByteArrayOutputStream();
        SafeBackup.write(s, zip, null);
        String ring = new String(Files.readAllBytes(s.keyringFile().toPath()), StandardCharsets.UTF_8);
        File f = new File(tempDir("fuzz"), "x.vss"), out = new File(tempDir("fuzz"), "out");
        for (int i = 0; i < 1500; i++) {
            byte[] bad = good.clone();
            if (i % 3 == 0) bad = Arrays.copyOf(bad, r.nextInt(bad.length));
            else for (int k = 0; k <= r.nextInt(4); k++) bad[i % 2 == 0 ? r.nextInt(400) : r.nextInt(bad.length)] ^= (byte) (1 + r.nextInt(255));
            Files.write(f.toPath(), bad);
            try {
                assertArrayEquals(data, SafeFile.readAll(f, key));
            } catch (VaultException | java.io.IOException expected) {
                // refused
            }
            StringBuilder b = new StringBuilder(ring);
            b.setCharAt(r.nextInt(b.length()), (char) (32 + r.nextInt(90)));
            try {
                Keyring.parse(b.toString());
            } catch (VaultException expected) {
                // refused
            }
            if (i % 10 == 0) {
                byte[] z = zip.toByteArray();
                if (i % 20 == 0) z = Arrays.copyOf(z, r.nextInt(z.length)); else z[r.nextInt(z.length)] ^= (byte) (1 + r.nextInt(255));
                try {
                    SafeBackup.extract(new ByteArrayInputStream(z), out);
                } catch (VaultException | java.io.IOException | org.json.JSONException expected) {
                    // refused
                }
                for (String n : out.list()) assertTrue(n, Arrays.asList("items", "thumbs", SafeBackup.MANIFEST, SafeStore.KEYRING, SafeStore.INDEX).contains(n));
            }
        }
    }
}
