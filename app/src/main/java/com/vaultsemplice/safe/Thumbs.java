package com.vaultsemplice.safe;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.nio.charset.StandardCharsets;

/** Decrypted previews kept in memory only while the safe is open. */
final class Thumbs {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final LruCache<String, Bitmap> CACHE = new LruCache<String, Bitmap>(
        (int) Math.min(48L << 20, Runtime.getRuntime().maxMemory() / 6)) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return value.getByteCount();
        }
    };
    private static final LruCache<String, String> NOTES = new LruCache<>(400);

    private Thumbs() {}

    static void clear() {
        CACHE.evictAll();
        NOTES.evictAll();
    }

    static void forget(String id) {
        CACHE.remove(id);
        NOTES.remove(id);
    }

    interface BitmapTarget {
        void set(Bitmap b);
    }

    /** Loads the preview of {@code it} into {@code view} unless the view was reused meanwhile. */
    static void load(SafeStore.Item it, ImageView view, BitmapTarget target) {
        Bitmap cached = CACHE.get(it.id);
        view.setTag(it.id);
        if (cached != null) {
            target.set(cached);
            return;
        }
        if (!it.thumb) return;
        SafeApp.app.cpu.execute(() -> {
            Bitmap b = null;
            try {
                byte[] jpeg = SafeApp.app.store.thumb(it);
                if (jpeg != null) b = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
            } catch (Exception ignored) {
            }
            Bitmap result = b;
            if (result != null) CACHE.put(it.id, result);
            MAIN.post(() -> {
                if (it.id.equals(view.getTag())) target.set(result);
            });
        });
    }

    interface TextTarget {
        void set(String text);
    }

    /** First lines of a note, for its tile. */
    static void note(SafeStore.Item it, android.view.View view, TextTarget target) {
        String cached = NOTES.get(it.id);
        view.setTag(it.id);
        if (cached != null) {
            target.set(cached);
            return;
        }
        target.set("");
        SafeApp.app.cpu.execute(() -> {
            String text = "";
            try {
                byte[] data = SafeApp.app.store.read(it);
                text = new String(data, 0, Math.min(data.length, 600), StandardCharsets.UTF_8);
                VaultKdf.wipe(data);
            } catch (Exception ignored) {
            }
            String result = text;
            NOTES.put(it.id, result);
            MAIN.post(() -> {
                if (it.id.equals(view.getTag())) target.set(result);
            });
        });
    }
}
