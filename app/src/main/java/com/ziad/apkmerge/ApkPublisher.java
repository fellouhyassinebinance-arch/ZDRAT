package com.ziad.apkmerge;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Puts the finished APK somewhere he can actually reach.
 *
 * Android 10+: the public Downloads collection through MediaStore, so the file
 * shows up in any file manager and in the Downloads app.
 * Android 8-9: this app's external files folder, with the full path on screen.
 */
final class ApkPublisher {

    static final String MIME = "application/vnd.android.package-archive";
    static final String FOLDER = "ZDRAT";

    static final class Saved {
        Uri shareUri;        // what other apps get
        String displayPath;  // what the screen shows
        boolean publicDownloads;
    }

    private ApkPublisher() {
    }

    static Saved publish(Context ctx, File source, String fileName) throws IOException {
        if (Build.VERSION.SDK_INT >= 29) {
            return toDownloads(ctx, source, fileName);
        }
        /* Android 8-9: the exact folder he asked for, /storage/emulated/0/Inject */
        try {
            File inject = new File(Environment.getExternalStorageDirectory(), "Inject");
            if (!inject.isDirectory() && !inject.mkdirs()) throw new IOException("cannot create " + inject);
            File target = new File(inject, fileName);
            copy(source, target);
            Saved saved = new Saved();
            saved.shareUri = ApkFileProvider.uriFor(ctx, target);
            saved.displayPath = target.getAbsolutePath();
            saved.publicDownloads = true;
            return saved;
        } catch (Throwable t) {
            Saved saved = new Saved();
            saved.shareUri = ApkFileProvider.uriFor(ctx, source);
            saved.displayPath = source.getAbsolutePath() + " (تعذر إنشاء مجلد Inject: " + t + ")";
            saved.publicDownloads = false;
            return saved;
        }
    }

    /** streamed copy, never a whole file in memory */
    private static void copy(File from, File to) throws IOException {
        try (InputStream in = new FileInputStream(from);
             OutputStream out = new java.io.FileOutputStream(to)) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
    }

    private static Saved toDownloads(Context ctx, File source, String fileName) throws IOException {
        ContentResolver resolver = ctx.getContentResolver();
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
        values.put(MediaStore.MediaColumns.MIME_TYPE, MIME);
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + FOLDER);
        values.put(MediaStore.MediaColumns.IS_PENDING, 1);

        Uri item = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
        if (item == null) throw new IOException("MediaStore refused the file");

        try (InputStream in = new FileInputStream(source);
             OutputStream out = resolver.openOutputStream(item, "w")) {
            if (out == null) throw new IOException("cannot open the destination");
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        } catch (IOException e) {
            resolver.delete(item, null, null);
            throw e;
        }

        ContentValues done = new ContentValues();
        done.put(MediaStore.MediaColumns.IS_PENDING, 0);
        resolver.update(item, done, null, null);

        String storedName = fileName;
        try (Cursor c = resolver.query(item,
                new String[]{MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && c.getString(0) != null) storedName = c.getString(0);
        } catch (Exception ignored) {
        }

        Saved saved = new Saved();
        saved.shareUri = item;
        saved.displayPath = "/storage/emulated/0/" + Environment.DIRECTORY_DOWNLOADS + "/" + FOLDER + "/" + storedName;
        saved.publicDownloads = true;
        return saved;
    }

    /** DocumentsUI document URI for the folder the file landed in, or null. */
    static Uri folderDocumentUri() {
        if (Build.VERSION.SDK_INT < 29) return null;
        String doc = "primary:" + Environment.DIRECTORY_DOWNLOADS + "/" + FOLDER;
        return Uri.parse("content://com.android.externalstorage.documents/document/"
                + Uri.encode(doc));
    }
}
