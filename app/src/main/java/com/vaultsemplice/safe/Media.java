package com.vaultsemplice.safe;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.pdf.PdfRenderer;
import android.media.ExifInterface;
import android.media.MediaDataSource;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.system.Os;
import android.system.OsConstants;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.InputStream;

/** Reading files picked by the person, making previews, and playing encrypted media. */
final class Media {
    static final int THUMB = 384;

    private Media() {}

    static final class Picked {
        String name;
        String mime;
        long size = -1;
    }

    static Picked describe(Context ctx, Uri uri) {
        Picked p = new Picked();
        ContentResolver cr = ctx.getContentResolver();
        try (Cursor c = cr.query(uri, new String[] {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                if (!c.isNull(0)) p.name = c.getString(0);
                if (!c.isNull(1)) p.size = c.getLong(1);
            }
        } catch (Exception ignored) {
        }
        if (p.name == null) {
            String last = uri.getLastPathSegment();
            p.name = last == null ? "file" : last;
        }
        try {
            p.mime = cr.getType(uri);
        } catch (Exception ignored) {
        }
        if (p.mime == null || p.mime.equals("application/octet-stream")) p.mime = SafeStore.guessMime(p.name);
        return p;
    }

    /** Encrypts one picked file into the safe, with its preview. */
    static SafeStore.Item importUri(Context ctx, SafeStore store, Uri uri, SafeFile.Progress progress) throws Exception {
        Picked p = describe(ctx, uri);
        SafeStore.Item details = new SafeStore.Item();
        String kind = SafeStore.kindOf(p.mime, p.name);
        byte[] thumb = null;
        try {
            if (SafeStore.PHOTO.equals(kind)) thumb = imageThumb(ctx, uri, details);
            else if (SafeStore.VIDEO.equals(kind) || SafeStore.AUDIO.equals(kind)) thumb = mediaThumb(ctx, uri, details);
            else if ("application/pdf".equals(p.mime)) thumb = pdfThumb(ctx, uri);
        } catch (Throwable ignored) {
            // no preview: the file is still imported
        }
        try (InputStream in = ctx.getContentResolver().openInputStream(uri)) {
            if (in == null) throw new java.io.FileNotFoundException(p.name);
            return store.add(in, p.name, p.mime, details, thumb, progress);
        }
    }

    /** Deletes the original after an import, when the app that owns it allows it. */
    static boolean deleteOriginal(Context ctx, Uri uri) {
        try {
            if (DocumentsContract.isDocumentUri(ctx, uri)) return DocumentsContract.deleteDocument(ctx.getContentResolver(), uri);
            if ("file".equals(uri.getScheme())) return new File(uri.getPath()).delete();
            return ctx.getContentResolver().delete(uri, null, null) > 0;
        } catch (Exception e) {
            return false;
        }
    }

    // ------------------------------------------------------------------ previews

    private static byte[] imageThumb(Context ctx, Uri uri, SafeStore.Item details) throws Exception {
        ContentResolver cr = ctx.getContentResolver();
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream in = cr.openInputStream(uri)) {
            BitmapFactory.decodeStream(in, null, bounds);
        }
        int rotation = 0;
        try (InputStream in = cr.openInputStream(uri)) {
            if (in != null) rotation = exifRotation(new ExifInterface(in));
        } catch (Exception ignored) {
        }
        if (bounds.outWidth <= 0) return null;
        boolean swap = rotation == 90 || rotation == 270;
        details.width = swap ? bounds.outHeight : bounds.outWidth;
        details.height = swap ? bounds.outWidth : bounds.outHeight;
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inSampleSize = sample(bounds.outWidth, bounds.outHeight, THUMB);
        Bitmap b;
        try (InputStream in = cr.openInputStream(uri)) {
            b = BitmapFactory.decodeStream(in, null, o);
        }
        if (b == null) return null;
        return jpeg(squareThumb(rotate(b, rotation)));
    }

    static int exifRotation(ExifInterface exif) {
        switch (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            case ExifInterface.ORIENTATION_ROTATE_90: return 90;
            case ExifInterface.ORIENTATION_ROTATE_180: return 180;
            case ExifInterface.ORIENTATION_ROTATE_270: return 270;
            default: return 0;
        }
    }

    static Bitmap rotate(Bitmap b, int degrees) {
        if (degrees == 0) return b;
        Matrix m = new Matrix();
        m.postRotate(degrees);
        Bitmap r = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
        if (r != b) b.recycle();
        return r;
    }

    private static byte[] mediaThumb(Context ctx, Uri uri, SafeStore.Item details) throws Exception {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(ctx, uri);
            return mediaThumb(r, details);
        } finally {
            r.release();
        }
    }

    private static byte[] mediaThumb(MediaMetadataRetriever r, SafeStore.Item details) {
        String dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
        if (dur != null) details.duration = Long.parseLong(dur);
        String w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH);
        String h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
        String rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION);
        if (w != null && h != null) {
            boolean swap = "90".equals(rot) || "270".equals(rot);
            details.width = Integer.parseInt(swap ? h : w);
            details.height = Integer.parseInt(swap ? w : h);
            Bitmap frame = r.getScaledFrameAtTime(Math.min(1_000_000L, details.duration * 500L),
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC, THUMB * 2, THUMB * 2);
            if (frame != null) return jpeg(squareThumb(frame));
        }
        byte[] art = r.getEmbeddedPicture();
        if (art != null) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(art, 0, art.length, o);
            o.inJustDecodeBounds = false;
            o.inSampleSize = sample(o.outWidth, o.outHeight, THUMB);
            Bitmap b = BitmapFactory.decodeByteArray(art, 0, art.length, o);
            if (b != null) return jpeg(squareThumb(b));
        }
        return null;
    }

    private static byte[] pdfThumb(Context ctx, Uri uri) throws Exception {
        try (ParcelFileDescriptor fd = ctx.getContentResolver().openFileDescriptor(uri, "r")) {
            if (fd == null) return null;
            return pdfThumb(fd);
        }
    }

    private static byte[] pdfThumb(ParcelFileDescriptor fd) throws Exception {
        try (PdfRenderer pdf = new PdfRenderer(fd)) {
            if (pdf.getPageCount() == 0) return null;
            try (PdfRenderer.Page page = pdf.openPage(0)) {
                float scale = (float) THUMB / Math.max(page.getWidth(), page.getHeight());
                int bw = Math.max(1, Math.round(page.getWidth() * scale * 1.4f));
                int bh = Math.max(1, Math.round(page.getHeight() * scale * 1.4f));
                Bitmap b = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
                b.eraseColor(Color.WHITE);
                page.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                return jpeg(topThumb(b));
            }
        }
    }

    /** Preview for an item already inside the safe (for example a restored note or a .vault import). */
    static byte[] thumbFromBytes(byte[] data, String kind, String mime, SafeStore.Item details) {
        try {
            if (SafeStore.PHOTO.equals(kind)) {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(data, 0, data.length, o);
                int rotation = 0;
                try {
                    rotation = exifRotation(new ExifInterface(new java.io.ByteArrayInputStream(data)));
                } catch (Exception ignored) {
                }
                boolean swap = rotation == 90 || rotation == 270;
                details.width = swap ? o.outHeight : o.outWidth;
                details.height = swap ? o.outWidth : o.outHeight;
                o.inJustDecodeBounds = false;
                o.inSampleSize = sample(o.outWidth, o.outHeight, THUMB);
                Bitmap b = BitmapFactory.decodeByteArray(data, 0, data.length, o);
                return b == null ? null : jpeg(squareThumb(rotate(b, rotation)));
            }
            if (SafeStore.VIDEO.equals(kind) || SafeStore.AUDIO.equals(kind)) {
                MediaMetadataRetriever r = new MediaMetadataRetriever();
                try {
                    r.setDataSource(new BytesSource(data));
                    return mediaThumb(r, details);
                } finally {
                    r.release();
                }
            }
            if ("application/pdf".equals(mime)) {
                try (ParcelFileDescriptor fd = memoryFile(data, "pdf")) {
                    return pdfThumb(fd);
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    static int sample(int w, int h, int target) {
        int s = 1;
        while (w / (s * 2) >= target && h / (s * 2) >= target) s *= 2;
        return s;
    }

    static Bitmap squareThumb(Bitmap b) {
        int side = Math.min(b.getWidth(), b.getHeight());
        int x = (b.getWidth() - side) / 2;
        int y = (b.getHeight() - side) / 2;
        Bitmap crop = Bitmap.createBitmap(b, x, y, side, side);
        Bitmap out = Bitmap.createScaledBitmap(crop, Math.min(THUMB, side), Math.min(THUMB, side), true);
        if (crop != b) crop.recycle();
        if (out != b) b.recycle();
        return out;
    }

    /** Documents keep their top (title of the first page). */
    static Bitmap topThumb(Bitmap b) {
        int side = Math.min(b.getWidth(), b.getHeight());
        Bitmap crop = Bitmap.createBitmap(b, (b.getWidth() - side) / 2, 0, side, side);
        Bitmap out = Bitmap.createScaledBitmap(crop, Math.min(THUMB, side), Math.min(THUMB, side), true);
        if (crop != b) crop.recycle();
        if (out != b) b.recycle();
        return out;
    }

    static byte[] jpeg(Bitmap b) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.JPEG, 82, out);
        b.recycle();
        return out.toByteArray();
    }

    // ------------------------------------------------------------------ playing from the safe

    /** Feeds MediaPlayer straight from the encrypted file, chunk by chunk (nothing in clear on disk). */
    static final class SafeSource extends MediaDataSource {
        private final SafeFile.Reader reader;

        SafeSource(SafeFile.Reader reader) {
            this.reader = reader;
        }

        @Override
        public int readAt(long position, byte[] buffer, int offset, int size) throws java.io.IOException {
            try {
                return reader.read(position, buffer, offset, size);
            } catch (java.io.IOException e) {
                throw e;
            } catch (Exception e) {
                throw new java.io.IOException(e.getMessage(), e);
            }
        }

        @Override
        public long getSize() {
            return reader.size;
        }

        @Override
        public void close() throws java.io.IOException {
            reader.close();
        }
    }

    static final class BytesSource extends MediaDataSource {
        private final byte[] data;

        BytesSource(byte[] data) {
            this.data = data;
        }

        @Override
        public int readAt(long position, byte[] buffer, int offset, int size) {
            if (position >= data.length) return -1;
            int n = (int) Math.min(size, data.length - position);
            System.arraycopy(data, (int) position, buffer, offset, n);
            return n;
        }

        @Override
        public long getSize() {
            return data.length;
        }

        @Override
        public void close() {
        }
    }

    /**
     * PdfRenderer needs a real file descriptor: the decrypted PDF goes into an anonymous memory file
     * (memfd), never on the storage.
     */
    static ParcelFileDescriptor memoryFile(byte[] data, String name) throws Exception {
        FileDescriptor fd = Os.memfd_create(name, 0);
        try {
            try (FileOutputStream out = new FileOutputStream(fd)) {
                out.write(data);
                out.flush();
                Os.lseek(fd, 0, OsConstants.SEEK_SET);
                return ParcelFileDescriptor.dup(fd);
            }
        } finally {
            try {
                Os.close(fd);
            } catch (Exception ignored) {
            }
        }
    }
}
