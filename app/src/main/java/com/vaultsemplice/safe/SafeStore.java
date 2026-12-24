package com.vaultsemplice.safe;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * The safe on disk (specification FORMATO-CASSAFORTE.md):
 *
 *   keyring.json        copies of the master key, one per unlock method (Keyring)
 *   index.bin           list of the items: nonce (12) || AES-256-GCM(JSON), AAD "VSSAFE-INDEX-1"
 *   items/<id>.vss      the files (SafeFile), key = HKDF-SHA-256(master, salt = id, "VSSAFE item key v1")
 *   thumbs/<id>.vss     small previews (SafeFile), key = HKDF-SHA-256(master, salt = id, "VSSAFE thumb key v1")
 *
 * Every item file carries its own encrypted details, so the index can be rebuilt from the files alone.
 */
final class SafeStore {
    static final String KEYRING = "keyring.json";
    static final String INDEX = "index.bin";
    private static final byte[] INDEX_AAD = "VSSAFE-INDEX-1".getBytes(StandardCharsets.US_ASCII);

    /** Kinds shown as categories. */
    static final String PHOTO = "photo", VIDEO = "video", AUDIO = "audio", DOC = "doc", NOTE = "note", OTHER = "other";

    static final class Item {
        String id;
        String name;
        String mime;
        String kind;
        long size;
        long added;
        long modified;
        boolean fav;
        int width;
        int height;
        long duration;
        boolean thumb;

        JSONObject toJson() throws Exception {
            JSONObject o = new JSONObject();
            o.put("id", id);
            o.put("name", name);
            o.put("mime", mime);
            o.put("kind", kind);
            o.put("size", size);
            o.put("added", added);
            o.put("modified", modified);
            if (fav) o.put("fav", true);
            if (width > 0) o.put("w", width);
            if (height > 0) o.put("h", height);
            if (duration > 0) o.put("dur", duration);
            if (thumb) o.put("thumb", true);
            return o;
        }

        static Item fromJson(JSONObject o) {
            Item it = new Item();
            it.id = o.optString("id");
            it.name = o.optString("name", "file");
            it.mime = o.optString("mime", "application/octet-stream");
            it.kind = o.optString("kind", kindOf(it.mime, it.name));
            it.size = o.optLong("size");
            it.added = o.optLong("added");
            it.modified = o.optLong("modified", it.added);
            it.fav = o.optBoolean("fav");
            it.width = o.optInt("w");
            it.height = o.optInt("h");
            it.duration = o.optLong("dur");
            it.thumb = o.optBoolean("thumb");
            return it;
        }

        /** The details sealed inside the item file itself. */
        JSONObject fileMeta() throws Exception {
            JSONObject o = toJson();
            o.remove("size");
            o.remove("fav");
            o.remove("thumb");
            o.put("format", "vault-safe-item");
            return o;
        }

        String extension() {
            int dot = name.lastIndexOf('.');
            return dot > 0 && dot < name.length() - 1 ? name.substring(dot + 1).toUpperCase(Locale.ROOT) : "";
        }
    }

    final File dir;
    private final File itemsDir;
    private final File thumbsDir;
    private byte[] master;
    private final List<Item> items = new ArrayList<>();
    Keyring keyring;

    SafeStore(File dir) {
        this.dir = dir;
        this.itemsDir = new File(dir, "items");
        this.thumbsDir = new File(dir, "thumbs");
    }

    boolean exists() {
        return new File(dir, KEYRING).isFile();
    }

    File keyringFile() {
        return new File(dir, KEYRING);
    }

    Keyring loadKeyring() throws Exception {
        keyring = Keyring.load(keyringFile());
        return keyring;
    }

    void saveKeyring() throws Exception {
        dir.mkdirs();
        keyring.save(keyringFile());
    }

    /** New empty safe. The master key stays open (as after an unlock). */
    void create(String password) throws Exception {
        if (exists()) throw new VaultException("invalid", "A safe already exists.");
        dir.mkdirs();
        itemsDir.mkdirs();
        thumbsDir.mkdirs();
        byte[] mk = new byte[32];
        keyring = Keyring.create(password, mk);
        saveKeyring();
        master = mk;
        items.clear();
        saveIndex();
    }

    boolean isOpen() {
        return master != null;
    }

    /** Opens with a master key obtained from the keyring. */
    synchronized void open(byte[] mk) throws Exception {
        master = mk.clone();
        loadIndex();
    }

    synchronized byte[] masterCopy() {
        return master == null ? null : master.clone();
    }

    /** Waits for a key being derived or an index being written: a wiped key must never encrypt anything. */
    synchronized void lock() {
        if (master != null) Arrays.fill(master, (byte) 0);
        master = null;
        items.clear();
    }

    // ------------------------------------------------------------------ keys

    private synchronized byte[] indexKey() throws Exception {
        requireOpen();
        return VaultKdf.hkdf32("HmacSHA256", master, new byte[32], "VSSAFE index key v1".getBytes(StandardCharsets.US_ASCII));
    }

    synchronized byte[] itemKey(String id) throws Exception {
        requireOpen();
        return VaultKdf.hkdf32("HmacSHA256", master, Keyring.unhex(id), "VSSAFE item key v1".getBytes(StandardCharsets.US_ASCII));
    }

    synchronized byte[] thumbKey(String id) throws Exception {
        requireOpen();
        return VaultKdf.hkdf32("HmacSHA256", master, Keyring.unhex(id), "VSSAFE thumb key v1".getBytes(StandardCharsets.US_ASCII));
    }

    private void requireOpen() throws VaultException {
        if (master == null) throw new VaultException("locked", "The safe is locked.");
    }

    // ------------------------------------------------------------------ index

    private void loadIndex() throws Exception {
        items.clear();
        File f = new File(dir, INDEX);
        boolean ok = false;
        if (f.isFile()) {
            byte[] raw = Files.readAllBytes(f.toPath());
            byte[] key = indexKey();
            try {
                if (raw.length < 28) throw new VaultException("invalid", "short");
                byte[] plain = VaultKdf.gcm(false, key, Arrays.copyOf(raw, 12), INDEX_AAD, Arrays.copyOfRange(raw, 12, raw.length));
                JSONObject o = new JSONObject(new String(plain, StandardCharsets.UTF_8));
                JSONArray arr = o.optJSONArray("items");
                for (int i = 0; arr != null && i < arr.length(); i++) {
                    Item it = Item.fromJson(arr.getJSONObject(i));
                    if (file(it).isFile()) items.add(it);
                }
                ok = true;
            } catch (Exception e) {
                ok = false;
            } finally {
                VaultKdf.wipe(key);
            }
        }
        if (!ok) rebuildIndex();
        else adoptOrphans();
    }

    /** Files whose index entry is missing (for example after a crash during an import). */
    private void adoptOrphans() throws Exception {
        File[] files = itemsDir.listFiles();
        if (files == null) return;
        boolean changed = false;
        for (File f : files) {
            String id = idOf(f);
            if (id == null || find(id) != null) continue;
            Item it = readItemFile(id, f);
            if (it != null) {
                items.add(it);
                changed = true;
            }
        }
        if (changed) saveIndex();
    }

    /** Index damaged or lost: details are read back from every item file. */
    void rebuildIndex() throws Exception {
        items.clear();
        adoptOrphans();
        saveIndex();
    }

    private Item readItemFile(String id, File f) {
        try {
            byte[] key = itemKey(id);
            try (SafeFile.Reader r = new SafeFile.Reader(f, key)) {
                Item it = Item.fromJson(r.meta);
                it.id = id;
                it.size = r.size;
                it.thumb = thumbFile(id).isFile();
                return it;
            } finally {
                VaultKdf.wipe(key);
            }
        } catch (Exception e) {
            return null;
        }
    }

    private static String idOf(File f) {
        String n = f.getName();
        if (!n.endsWith(".vss")) return null;
        String id = n.substring(0, n.length() - 4);
        return id.matches("[0-9a-f]{32}") ? id : null;
    }

    synchronized void saveIndex() throws Exception {
        requireOpen();
        JSONObject o = new JSONObject();
        o.put("format", "vault-safe-index");
        o.put("version", 1);
        JSONArray arr = new JSONArray();
        for (Item it : items) arr.put(it.toJson());
        o.put("items", arr);
        byte[] nonce = VaultKdf.random(12);
        byte[] key = indexKey();
        try {
            byte[] ct = VaultKdf.gcm(true, key, nonce, INDEX_AAD, o.toString().getBytes(StandardCharsets.UTF_8));
            Keyring.writeAtomic(new File(dir, INDEX), VaultKdf.concat(nonce, ct));
        } finally {
            VaultKdf.wipe(key);
        }
    }

    // ------------------------------------------------------------------ items

    synchronized List<Item> items() {
        return new ArrayList<>(items);
    }

    synchronized Item find(String id) {
        for (Item it : items) if (it.id.equals(id)) return it;
        return null;
    }

    File file(Item it) {
        return new File(itemsDir, it.id + ".vss");
    }

    File thumbFile(String id) {
        return new File(thumbsDir, id + ".vss");
    }

    static String newId() {
        return Keyring.hex(VaultKdf.random(16));
    }

    /**
     * Adds a file read from {@code in} (streamed: big videos never sit in memory).
     * {@code thumbJpeg} may be null.
     */
    Item add(InputStream in, String name, String mime, Item details, byte[] thumbJpeg, SafeFile.Progress progress) throws Exception {
        requireOpen();
        itemsDir.mkdirs();
        thumbsDir.mkdirs();
        Item it = details != null ? details : new Item();
        // a restored item keeps its id, so restoring the same backup twice adds nothing
        if (it.id == null || !it.id.matches("[0-9a-f]{32}") || find(it.id) != null) it.id = newId();
        it.name = cleanName(name);
        it.mime = mime == null || mime.isEmpty() ? guessMime(it.name) : mime;
        it.kind = kindOf(it.mime, it.name);
        long now = System.currentTimeMillis();
        if (it.added == 0) it.added = now;
        if (it.modified == 0) it.modified = now;
        byte[] key = itemKey(it.id);
        try {
            it.size = SafeFile.write(in, file(it), key, it.fileMeta(), progress);
        } finally {
            VaultKdf.wipe(key);
        }
        if (thumbJpeg != null) setThumb(it, thumbJpeg);
        synchronized (this) {
            items.add(it);
            saveIndex();
        }
        return it;
    }

    Item addBytes(byte[] data, String name, String mime, Item details) throws Exception {
        return add(new java.io.ByteArrayInputStream(data), name, mime, details, null, null);
    }

    void setThumb(Item it, byte[] jpeg) throws Exception {
        byte[] key = thumbKey(it.id);
        try {
            JSONObject m = new JSONObject();
            m.put("format", "vault-safe-thumb");
            m.put("mime", "image/jpeg");
            SafeFile.write(jpeg, thumbFile(it.id), key, m);
            it.thumb = true;
        } finally {
            VaultKdf.wipe(key);
        }
    }

    byte[] thumb(Item it) throws Exception {
        if (!it.thumb) return null;
        byte[] key = thumbKey(it.id);
        try {
            return SafeFile.readAll(thumbFile(it.id), key);
        } finally {
            VaultKdf.wipe(key);
        }
    }

    SafeFile.Reader reader(Item it) throws Exception {
        byte[] key = itemKey(it.id);
        try {
            return new SafeFile.Reader(file(it), key);
        } finally {
            VaultKdf.wipe(key);
        }
    }

    byte[] read(Item it) throws Exception {
        try (SafeFile.Reader r = reader(it)) {
            return r.readAll();
        }
    }

    /** New content for the same item (notes). */
    void replace(Item it, byte[] data) throws Exception {
        it.modified = System.currentTimeMillis();
        File target = file(it);
        File tmp = new File(target.getPath() + ".new");
        byte[] key = itemKey(it.id);
        try {
            it.size = SafeFile.write(data, tmp, key, it.fileMeta());
        } finally {
            VaultKdf.wipe(key);
        }
        Files.move(tmp.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        saveIndex();
    }

    synchronized void update(Item it) throws Exception {
        saveIndex();
    }

    /** Renaming rewrites only the index; the name sealed in the file is refreshed with the content. */
    synchronized void rename(Item it, String name) throws Exception {
        it.name = cleanName(name);
        saveIndex();
    }

    synchronized void delete(List<Item> list) throws Exception {
        for (Item it : list) {
            items.remove(it);
            file(it).delete();
            thumbFile(it.id).delete();
        }
        saveIndex();
    }

    synchronized long totalSize() {
        long n = 0;
        for (Item it : items) n += it.size;
        return n;
    }

    /** Deletes everything (keyring included). */
    void erase() {
        lock();
        deleteTree(dir);
        keyring = null;
    }

    static void deleteTree(File f) {
        File[] children = f.listFiles();
        if (children != null) for (File c : children) deleteTree(c);
        f.delete();
    }

    // ------------------------------------------------------------------ sorting and types

    static void sort(List<Item> list, String order) {
        Comparator<Item> c;
        switch (order == null ? "" : order) {
            case "name":
                c = Comparator.comparing(i -> i.name.toLowerCase(Locale.ROOT));
                break;
            case "size":
                c = (a, b) -> Long.compare(b.size, a.size);
                break;
            case "oldest":
                c = Comparator.comparingLong(i -> i.added);
                break;
            default:
                c = (a, b) -> Long.compare(b.added, a.added);
        }
        Collections.sort(list, c);
    }

    static String cleanName(String name) {
        String n = name == null ? "" : name.replaceAll("[\\\\/:*?\"<>|\\x00-\\x1f\\x7f-\\x9f\\u200e\\u200f\\u2028-\\u202e\\u2066-\\u2069]", "_").trim();
        if (n.isEmpty() || n.equals(".") || n.equals("..")) n = "file";
        return n.length() > 180 ? n.substring(0, 180) : n;
    }

    static String kindOf(String mime, String name) {
        String m = mime == null ? "" : mime.toLowerCase(Locale.ROOT);
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
        if (m.equals("text/x-vault-safe-note")) return NOTE;
        if (m.startsWith("image/")) return PHOTO;
        if (m.startsWith("video/")) return VIDEO;
        if (m.startsWith("audio/")) return AUDIO;
        if (m.equals("application/pdf") || m.startsWith("text/") || m.contains("document") || m.contains("msword")
            || m.contains("spreadsheet") || m.contains("presentation") || m.contains("excel") || m.contains("powerpoint")
            || n.matches(".*\\.(pdf|txt|md|doc|docx|odt|xls|xlsx|ods|ppt|pptx|odp|rtf|csv|epub)$")) {
            return DOC;
        }
        return OTHER;
    }

    static String guessMime(String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
        String[][] map = {
            {".jpg", "image/jpeg"}, {".jpeg", "image/jpeg"}, {".png", "image/png"}, {".webp", "image/webp"},
            {".gif", "image/gif"}, {".heic", "image/heic"}, {".heif", "image/heif"}, {".bmp", "image/bmp"},
            {".mp4", "video/mp4"}, {".mov", "video/quicktime"}, {".mkv", "video/x-matroska"}, {".webm", "video/webm"},
            {".3gp", "video/3gpp"}, {".mp3", "audio/mpeg"}, {".m4a", "audio/mp4"}, {".aac", "audio/aac"},
            {".wav", "audio/wav"}, {".ogg", "audio/ogg"}, {".opus", "audio/opus"}, {".flac", "audio/flac"},
            {".pdf", "application/pdf"}, {".txt", "text/plain"}, {".md", "text/markdown"}, {".csv", "text/csv"},
            {".json", "application/json"}, {".zip", "application/zip"},
            {".docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"},
            {".xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"},
            {".pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation"},
            {".vault", "application/octet-stream"},
        };
        for (String[] e : map) if (n.endsWith(e[0])) return e[1];
        return "application/octet-stream";
    }
}
