package com.vaultsemplice.safe;

import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Holds the safe while it is open. Locking wipes the master key, the previews in memory and every
 * temporary file shared with other apps.
 */
public final class SafeApp extends Application {
    static SafeApp app;

    SafeStore store;
    SharedPreferences prefs;
    /** Imports, exports and backups (one at a time, in order). */
    final ExecutorService io = Executors.newSingleThreadExecutor();
    /** Previews and unlocking. */
    final ExecutorService cpu = Executors.newFixedThreadPool(3);
    /** When the app went to the background (0 = in front). */
    long backgroundSince;
    /** True while a system screen we opened (file picker, camera, biometric) is in front. */
    boolean expectingReturn;
    Runnable onLocked;

    @Override
    public void onCreate() {
        super.onCreate();
        app = this;
        prefs = getSharedPreferences("settings", MODE_PRIVATE);
        L.it = "it".equals(prefs.getString("lang", "en"));
        store = new SafeStore(new File(getFilesDir(), "safe"));
        clearOut();
        registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (prefs.getBoolean("lockOnScreenOff", true) && store.isOpen()) lock();
            }
        }, new IntentFilter(Intent.ACTION_SCREEN_OFF));
    }

    /** Auto-lock delay in milliseconds (0 = as soon as the app leaves the screen). */
    long autoLockMs() {
        return prefs.getLong("autoLock", 30_000L);
    }

    void lock() {
        store.lock();
        Thumbs.clear();
        clearOut();
        Runnable r = onLocked;
        if (r != null) r.run();
    }

    /** Folder of the plaintext copies given to other apps (deleted at every lock). */
    File outDir() {
        return new File(getCacheDir(), "out");
    }

    void clearOut() {
        SafeStore.deleteTree(outDir());
        SafeStore.deleteTree(new File(getCacheDir(), "capture"));
        SafeStore.deleteTree(new File(getCacheDir(), "restore"));
        SafeStore.deleteTree(new File(getCacheDir(), "pdf"));
    }
}
