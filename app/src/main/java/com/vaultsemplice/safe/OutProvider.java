package com.vaultsemplice.safe;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;

/**
 * Gives other apps a temporary file: a plaintext copy the person chose to share or open elsewhere
 * (cache/out, deleted at every lock), or the empty file the camera app writes into (cache/capture).
 * Not exported: only apps that receive a one-time permission in an intent can read it.
 */
public final class OutProvider extends ContentProvider {
    static final String AUTHORITY = BuildConfig.APPLICATION_ID + ".out";

    static Uri uriFor(File file, File cacheDir) {
        String rel = cacheDir.toURI().relativize(file.toURI()).getPath();
        return new Uri.Builder().scheme("content").authority(AUTHORITY).encodedPath("/" + Uri.encode(rel, "/")).build();
    }

    private File fileFor(Uri uri) throws FileNotFoundException {
        File cache = getContext().getCacheDir();
        String path = uri.getPath() == null ? "" : uri.getPath();
        File f = new File(cache, path);
        try {
            String canon = f.getCanonicalPath();
            boolean inside = canon.startsWith(new File(cache, "out").getCanonicalPath() + File.separator)
                || canon.startsWith(new File(cache, "capture").getCanonicalPath() + File.separator);
            if (!inside) throw new FileNotFoundException();
        } catch (IOException e) {
            throw new FileNotFoundException();
        }
        return f;
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        File f;
        try {
            f = fileFor(uri);
        } catch (FileNotFoundException e) {
            return null;
        }
        String[] cols = projection != null ? projection : new String[] {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor c = new MatrixCursor(cols);
        Object[] row = new Object[cols.length];
        for (int i = 0; i < cols.length; i++) {
            if (OpenableColumns.DISPLAY_NAME.equals(cols[i])) row[i] = f.getName();
            else if (OpenableColumns.SIZE.equals(cols[i])) row[i] = f.length();
        }
        c.addRow(row);
        return c;
    }

    @Override
    public String getType(Uri uri) {
        String path = uri.getLastPathSegment();
        return SafeStore.guessMime(path == null ? "" : path);
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File f = fileFor(uri);
        boolean capture = f.getParentFile() != null && "capture".equals(f.getParentFile().getName());
        if (mode.contains("w") && !capture) throw new FileNotFoundException();
        int m = mode.contains("w") ? ParcelFileDescriptor.MODE_READ_WRITE | ParcelFileDescriptor.MODE_CREATE
            | (mode.contains("t") ? ParcelFileDescriptor.MODE_TRUNCATE : 0) : ParcelFileDescriptor.MODE_READ_ONLY;
        return ParcelFileDescriptor.open(f, m);
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] args) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] args) {
        return 0;
    }
}
