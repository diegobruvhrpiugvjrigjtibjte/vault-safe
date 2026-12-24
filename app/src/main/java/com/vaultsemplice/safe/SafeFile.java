package com.vaultsemplice.safe;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.EOFException;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * One encrypted file of the safe (specification FORMATO-CASSAFORTE.md, "VSSAFE01").
 *
 *   0  "VSSAFE01"            8 bytes
 *   8  chunk size            uint32 big endian (plaintext bytes per chunk, 256 KiB)
 *  12  nonce prefix          8 random bytes
 *  20  metadata length       uint32 big endian (ciphertext + tag)
 *  24  metadata              AES-256-GCM(JSON), nonce = prefix || FFFFFFFF, AAD = bytes 0..23
 *   .. chunks                AES-256-GCM, nonce = prefix || index, AAD = bytes 0..23 || index || last (1 byte)
 *
 * Each chunk is the chunk size plus a 16-byte tag; only the last one may be shorter (or empty). The "last"
 * flag inside the authenticated data stops anyone from cutting the file at a chunk boundary. Name, type and
 * every other detail are inside the encrypted metadata. The key is different for every file (see SafeStore).
 */
final class SafeFile {
    static final byte[] MAGIC = "VSSAFE01".getBytes(StandardCharsets.US_ASCII);
    static final int CHUNK = 256 * 1024;
    static final int TAG = 16;
    static final int FIXED = 24;
    static final int MAX_META = 64 * 1024;

    private SafeFile() {}

    interface Progress {
        /** Plaintext bytes written so far. Return false to cancel. */
        boolean onProgress(long done);
    }

    /** Encrypts {@code in} into {@code out} (overwritten). Returns the plaintext size. */
    static long write(InputStream in, File out, byte[] key, JSONObject meta, Progress progress) throws Exception {
        byte[] prefix = VaultKdf.random(8);
        byte[] metaPlain = meta.toString().getBytes(StandardCharsets.UTF_8);
        if (metaPlain.length > MAX_META) throw new VaultException("invalid", "Metadata too large.");
        byte[] fixed = ByteBuffer.allocate(FIXED).put(MAGIC).putInt(CHUNK).put(prefix).putInt(metaPlain.length + TAG).array();
        SecretKeySpec spec = new SecretKeySpec(key, "AES");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        long total = 0;
        boolean ok = false;
        try (java.io.FileOutputStream file = new java.io.FileOutputStream(out);
             OutputStream os = new java.io.BufferedOutputStream(file, 1 << 16)) {
            os.write(fixed);
            cipher.init(Cipher.ENCRYPT_MODE, spec, new GCMParameterSpec(128, nonce(prefix, 0xFFFFFFFFL)));
            cipher.updateAAD(fixed);
            os.write(cipher.doFinal(metaPlain));

            byte[] current = new byte[CHUNK];
            byte[] next = new byte[CHUNK];
            int currentLen = readFully(in, current);
            long index = 0;
            while (true) {
                int nextLen = currentLen == CHUNK ? readFully(in, next) : 0;
                boolean last = nextLen == 0;
                if (index >= 0xFFFFFFFFL) throw new VaultException("tooLarge", "File too large.");
                cipher.init(Cipher.ENCRYPT_MODE, spec, new GCMParameterSpec(128, nonce(prefix, index)));
                cipher.updateAAD(chunkAad(fixed, index, last));
                os.write(cipher.doFinal(current, 0, currentLen));
                total += currentLen;
                if (progress != null && !progress.onProgress(total)) throw new java.util.concurrent.CancellationException();
                if (last) break;
                byte[] swap = current;
                current = next;
                next = swap;
                currentLen = nextLen;
                index++;
            }
            Arrays.fill(current, (byte) 0);
            Arrays.fill(next, (byte) 0);
            // really on the storage before anyone deletes the original
            os.flush();
            file.getFD().sync();
            ok = true;
        } finally {
            if (!ok) out.delete();
        }
        return total;
    }

    static long write(byte[] data, File out, byte[] key, JSONObject meta) throws Exception {
        return write(new java.io.ByteArrayInputStream(data), out, key, meta, null);
    }

    private static int readFully(InputStream in, byte[] buf) throws IOException {
        int n = 0;
        while (n < buf.length) {
            int r = in.read(buf, n, buf.length - n);
            if (r < 0) break;
            n += r;
        }
        return n;
    }

    static byte[] nonce(byte[] prefix, long index) {
        return ByteBuffer.allocate(12).put(prefix).putInt((int) index).array();
    }

    static byte[] chunkAad(byte[] fixed, long index, boolean last) {
        return ByteBuffer.allocate(FIXED + 5).put(fixed).putInt((int) index).put((byte) (last ? 1 : 0)).array();
    }

    /** Random access reader (videos, music and PDF read only the chunks they need). */
    static final class Reader implements Closeable {
        private final RandomAccessFile file;
        private final SecretKeySpec spec;
        private final Cipher cipher;
        private final byte[] fixed;
        private final byte[] prefix;
        private final int chunk;
        private final long dataStart;
        private final long chunks;
        final long size;
        final JSONObject meta;

        private long cachedIndex = -1;
        private byte[] cached;

        Reader(File f, byte[] key) throws Exception {
            file = new RandomAccessFile(f, "r");
            boolean ok = false;
            try {
                fixed = new byte[FIXED];
                file.readFully(fixed);
                if (!Arrays.equals(Arrays.copyOf(fixed, 8), MAGIC)) throw new VaultException("invalid", "Not a safe file.");
                ByteBuffer b = ByteBuffer.wrap(fixed, 8, 16);
                chunk = b.getInt();
                prefix = new byte[8];
                b.get(prefix);
                int metaLen = b.getInt();
                if (chunk < 1024 || chunk > (16 << 20) || metaLen < TAG || metaLen > MAX_META + TAG) {
                    throw new VaultException("invalid", "Damaged safe file.");
                }
                spec = new SecretKeySpec(key, "AES");
                cipher = Cipher.getInstance("AES/GCM/NoPadding");
                byte[] metaCt = new byte[metaLen];
                file.readFully(metaCt);
                byte[] metaPlain;
                try {
                    cipher.init(Cipher.DECRYPT_MODE, spec, new GCMParameterSpec(128, nonce(prefix, 0xFFFFFFFFL)));
                    cipher.updateAAD(fixed);
                    metaPlain = cipher.doFinal(metaCt);
                } catch (Exception e) {
                    throw new VaultException("auth", "Wrong key or damaged file.");
                }
                meta = new JSONObject(new String(metaPlain, StandardCharsets.UTF_8));
                dataStart = FIXED + (long) metaLen;
                long rest = file.length() - dataStart;
                long full = chunk + TAG;
                if (rest < TAG) throw new VaultException("invalid", "Damaged safe file.");
                long n = (rest + full - 1) / full;
                long lastLen = rest - (n - 1) * full;
                if (lastLen < TAG) throw new VaultException("invalid", "Damaged safe file.");
                chunks = n;
                size = (n - 1) * (long) chunk + (lastLen - TAG);
                ok = true;
            } finally {
                if (!ok) file.close();
            }
        }

        private byte[] chunkAt(long index) throws Exception {
            if (index == cachedIndex) return cached;
            long full = chunk + TAG;
            boolean last = index == chunks - 1;
            int len = (int) (last ? (file.length() - dataStart - index * full) : full);
            byte[] ct = new byte[len];
            file.seek(dataStart + index * full);
            file.readFully(ct);
            try {
                cipher.init(Cipher.DECRYPT_MODE, spec, new GCMParameterSpec(128, nonce(prefix, index)));
                cipher.updateAAD(chunkAad(fixed, index, last));
                byte[] plain = cipher.doFinal(ct);
                if (cached != null) Arrays.fill(cached, (byte) 0);
                cached = plain;
                cachedIndex = index;
                return plain;
            } catch (Exception e) {
                throw new VaultException("auth", "Damaged file (chunk " + index + ").");
            }
        }

        /** Reads up to {@code len} bytes at {@code position}; -1 at the end. */
        synchronized int read(long position, byte[] buf, int off, int len) throws Exception {
            if (position >= size) return -1;
            int done = 0;
            while (done < len && position < size) {
                long index = position / chunk;
                int inChunk = (int) (position % chunk);
                byte[] plain = chunkAt(index);
                int n = Math.min(len - done, plain.length - inChunk);
                if (n <= 0) break;
                System.arraycopy(plain, inChunk, buf, off + done, n);
                done += n;
                position += n;
            }
            return done;
        }

        byte[] readAll() throws Exception {
            if (size > Integer.MAX_VALUE - 64) throw new VaultException("tooLarge", "File too large to load.");
            byte[] out = new byte[(int) size];
            int done = 0;
            while (done < out.length) {
                int r = read(done, out, done, out.length - done);
                if (r <= 0) throw new EOFException();
                done += r;
            }
            return out;
        }

        /** Streams the whole plaintext (exports). */
        void copyTo(OutputStream out, Progress progress) throws Exception {
            byte[] buf = new byte[chunk];
            long pos = 0;
            while (pos < size) {
                int r = read(pos, buf, 0, buf.length);
                if (r <= 0) throw new EOFException();
                out.write(buf, 0, r);
                pos += r;
                if (progress != null && !progress.onProgress(pos)) throw new java.util.concurrent.CancellationException();
            }
            Arrays.fill(buf, (byte) 0);
        }

        InputStream stream() {
            return new InputStream() {
                long pos = 0;

                @Override
                public int read() throws IOException {
                    byte[] one = new byte[1];
                    int r = read(one, 0, 1);
                    return r <= 0 ? -1 : one[0] & 0xff;
                }

                @Override
                public int read(byte[] b, int off, int len) throws IOException {
                    try {
                        int r = Reader.this.read(pos, b, off, len);
                        if (r > 0) pos += r;
                        return r;
                    } catch (IOException e) {
                        throw e;
                    } catch (Exception e) {
                        throw new IOException(e.getMessage(), e);
                    }
                }

                @Override
                public long skip(long n) {
                    long s = Math.max(0, Math.min(n, size - pos));
                    pos += s;
                    return s;
                }

                @Override
                public int available() {
                    return (int) Math.min(Integer.MAX_VALUE, size - pos);
                }
            };
        }

        @Override
        public synchronized void close() throws IOException {
            if (cached != null) Arrays.fill(cached, (byte) 0);
            cached = null;
            cachedIndex = -1;
            file.close();
        }
    }

    static byte[] readAll(File f, byte[] key) throws Exception {
        try (Reader r = new Reader(f, key)) {
            return r.readAll();
        }
    }

    static JSONObject readMeta(File f, byte[] key) throws Exception {
        try (Reader r = new Reader(f, key)) {
            return r.meta;
        }
    }

    static byte[] toBytes(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        int r;
        while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
        return out.toByteArray();
    }
}
