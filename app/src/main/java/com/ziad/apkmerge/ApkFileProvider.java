package com.ziad.apkmerge;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Serves the produced APK to other apps (WhatsApp, Telegram, Drive, Bluetooth,
 * a file manager) over a content:// URI.
 *
 * Three roots are exposed, matching res/xml/file_paths.xml:
 *   out     this app's own external files folder (where a merge starts)
 *   inject  the public Inject folder the merged apk is saved to
 *   share   a cache copy, used when the file sits outside the first two
 * Only files directly inside one of them are served, and only read-only.
 */
public class ApkFileProvider extends ContentProvider {

    static final String AUTHORITY = "com.ziad.apkmerge.fileprovider";
    static final String OUT = "out";
    static final String INJECT = "inject";
    static final String SHARE = "share";

    static File outDir(Context c) {
        File base = c.getExternalFilesDir(null);
        if (base == null) base = c.getFilesDir();
        return new File(base, OUT);
    }

    static File injectDir() {
        return new File(Environment.getExternalStorageDirectory(), "Inject");
    }

    static File shareDir(Context c) {
        return new File(c.getCacheDir(), SHARE);
    }

    private static boolean inside(File dir, File f) {
        if (dir == null || f == null) return false;
        try {
            String d = dir.getCanonicalPath();
            String p = f.getCanonicalPath();
            return p.startsWith(d + File.separator) && new File(p).getParentFile() != null
                    && new File(p).getParentFile().getCanonicalPath().equals(d);
        } catch (Throwable t) {
            return false;
        }
    }

    /** which root a file belongs to, or null when no root can serve it */
    static String rootFor(Context c, File f) {
        if (inside(outDir(c), f)) return OUT;
        if (inside(injectDir(), f)) return INJECT;
        if (inside(shareDir(c), f)) return SHARE;
        return null;
    }

    static boolean canServe(Context c, File f) {
        return rootFor(c, f) != null;
    }

    /** a copy inside the cache root, for a file no root can serve */
    static File shareableCopy(Context c, File source) throws Exception {
        File dir = shareDir(c);
        if (!dir.isDirectory() && !dir.mkdirs()) throw new Exception("cannot create " + dir);
        File target = new File(dir, source.getName());
        try (InputStream in = new FileInputStream(source);
             OutputStream out = new FileOutputStream(target)) {
            byte[] b = new byte[65536];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
        }
        return target;
    }

    /** content://com.ziad.apkmerge.fileprovider/<root>/<file name> */
    static Uri uriFor(Context context, File file) {
        String root = rootFor(context, file);
        if (root == null) root = OUT;
        return new Uri.Builder()
                .scheme("content")
                .authority(AUTHORITY)
                .appendPath(root)
                .appendPath(file.getName())
                .build();
    }

    private File dirFor(String root) {
        Context c = getContext();
        if (INJECT.equals(root)) return injectDir();
        if (SHARE.equals(root)) return shareDir(c);
        return outDir(c);
    }

    private File resolve(Uri uri) throws FileNotFoundException {
        if (uri == null || !AUTHORITY.equals(uri.getAuthority())) throw new FileNotFoundException("bad authority");
        java.util.List<String> segments = uri.getPathSegments();
        if (segments.size() != 2) throw new FileNotFoundException("bad path");
        String name = segments.get(1);
        if (name.isEmpty() || name.contains("/") || name.contains("..")) throw new FileNotFoundException("bad name");
        File f = new File(dirFor(segments.get(0)), name);
        if (!f.isFile()) throw new FileNotFoundException("no such file: " + name);
        return f;
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (mode != null && !mode.equals("r")) throw new FileNotFoundException("read only");
        return ParcelFileDescriptor.open(resolve(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        return "application/vnd.android.package-archive";
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        File f;
        try {
            f = resolve(uri);
        } catch (FileNotFoundException e) {
            return null;
        }
        String[] cols = projection != null ? projection
                : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor cursor = new MatrixCursor(cols, 1);
        Object[] row = new Object[cols.length];
        for (int i = 0; i < cols.length; i++) {
            if (OpenableColumns.DISPLAY_NAME.equals(cols[i])) row[i] = f.getName();
            else if (OpenableColumns.SIZE.equals(cols[i])) row[i] = f.length();
            else row[i] = null;
        }
        cursor.addRow(row);
        return cursor;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException("read only");
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("read only");
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("read only");
    }
}
