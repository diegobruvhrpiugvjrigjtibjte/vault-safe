package com.vaultsemplice.safe;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assume.assumeTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Backups travel between the phone and the computer. This test leaves android.vsafe for desktop/test/core.test.mjs and
 * opens the desktop.vsafe that those tests leave (run them first: cd desktop, npm test).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class BackupInteropTest {
    private static final File DIR = new File("build/safe-vectors");

    @Test
    public void writesABackupForTheComputer() throws Exception {
        DIR.mkdirs();
        SafeStore s = new SafeStore(new File(SafeCoreTest.tempDir("interop"), "safe"));
        s.create("correct horse battery");
        byte[] video = SafeCoreTest.randomBytes(SafeFile.CHUNK * 2 + 99, 7);
        s.add(new ByteArrayInputStream(video), "clip.mp4", "video/mp4", null, null, null);
        s.addBytes("Perché no? è così".getBytes(StandardCharsets.UTF_8), "nota", "text/x-vault-safe-note", null);
        s.addBytes(new byte[0], "empty.txt", "text/plain", null);
        try (FileOutputStream out = new FileOutputStream(new File(DIR, "android.vsafe"))) {
            SafeBackup.write(s, out, null);
        }
        Files.write(new File(DIR, "android-clip.bin").toPath(), video);
    }

    @Test
    public void opensABackupMadeOnTheComputer() throws Exception {
        File backup = new File(DIR, "desktop.vsafe");
        assumeTrue(backup.exists());
        File ex = new File(SafeCoreTest.tempDir("interop"), "ex");
        try (FileInputStream in = new FileInputStream(backup)) {
            SafeBackup.extract(in, ex);
        }
        SafeStore s = SafeBackup.openExtracted(ex, "pass word né 10");
        assertEquals(2, s.items().size());
        int seen = 0;
        for (SafeStore.Item it : s.items()) {
            if (it.name.equals("clip.mp4")) {
                assertArrayEquals(Files.readAllBytes(new File(DIR, "desktop-clip.bin").toPath()), s.read(it));
                assertEquals("video", it.kind);
                seen++;
            } else {
                assertEquals("ciao", new String(s.read(it), StandardCharsets.UTF_8));
                assertEquals("note", it.kind);
                seen++;
            }
        }
        assertEquals(2, seen);
    }
}
