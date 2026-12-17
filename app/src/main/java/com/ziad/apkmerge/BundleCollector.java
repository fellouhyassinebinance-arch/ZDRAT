package com.ziad.apkmerge;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Collects an installed app into one .apks-shaped bundle: base.apk plus every split.
 *
 * No android imports at all, so this runs on any thread and can be measured on a
 * plain JVM. plan() only stats the files, so the caller can put the total size on
 * screen before a single byte moves; collect() copies and reports bytes as they
 * land, so a progress bar follows the real work instead of a timer.
 *
 * The APKs inside the bundle are already compressed, so the bundle stores them at
 * level 0. Deflating them again (what 1.47 did) burns CPU in proportion to the app
 * size and buys nothing.
 */
final class BundleCollector {

    interface Progress {
        void onProgress(long bytesDone, long bytesTotal, int filesDone, int filesTotal);
    }

    static final class Plan {
        final List<File> files = new ArrayList<>();
        final List<String> names = new ArrayList<>();
        long total;
        int skipped;
    }

    private BundleCollector() {
    }

    /** stats only: no file is opened, nothing is read */
    static Plan plan(File base, String[] splitPaths) {
        Plan p = new Plan();
        add(p, "base.apk", base);
        if (splitPaths != null) {
            int n = 1;
            for (String path : splitPaths) {
                if (path == null || path.isEmpty()) continue;
                add(p, "split-" + (n) + ".apk", new File(path));
                n++;
            }
        }
        return p;
    }

    private static void add(Plan p, String name, File f) {
        try {
            if (f != null && f.isFile() && f.length() > 0) {
                p.files.add(f);
                p.names.add(name);
                p.total += f.length();
            } else {
                p.skipped++;
            }
        } catch (Throwable t) {
            p.skipped++;
        }
    }

    static File collect(Plan p, File out, Progress cb) throws IOException {
        final long total = p.total;
        final long step = Math.max(1L << 20, total / 200);   // ~0.5% or 1 MB
        long done = 0;
        long nextAt = step;
        int files = p.files.size();
        int doneFiles = 0;
        byte[] buf = new byte[1 << 16];

        File parent = out.getParentFile();
        if (parent != null && !parent.isDirectory()) {
            //noinspection ResultOfMethodCallIgnored
            parent.mkdirs();
        }
        ZipOutputStream z = new ZipOutputStream(
                new BufferedOutputStream(new FileOutputStream(out), 1 << 16));
        z.setLevel(java.util.zip.Deflater.NO_COMPRESSION);
        try {
            for (int i = 0; i < files; i++) {
                File f = p.files.get(i);
                z.putNextEntry(new ZipEntry(p.names.get(i)));
                InputStream in = new FileInputStream(f);
                try {
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        z.write(buf, 0, n);
                        done += n;
                        if (done >= nextAt) {
                            nextAt = done + step;
                            if (cb != null) cb.onProgress(done, total, doneFiles, files);
                        }
                    }
                } finally {
                    in.close();
                }
                z.closeEntry();
                doneFiles++;
                if (cb != null) cb.onProgress(done, total, doneFiles, files);
            }
        } finally {
            z.close();
        }
        if (cb != null) cb.onProgress(done, total, files, files);
        return out;
    }
}
