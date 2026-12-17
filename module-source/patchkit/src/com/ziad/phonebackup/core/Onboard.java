package com.ziad.phonebackup.core;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;

/**
 * The "onboarding finished" flag as a plain file in the host app's own files
 * directory. A file is visible to every process of the app, which
 * SharedPreferences is not: the module runs in :core and the launcher proxy in
 * the host process, and a preference written by one was invisible to the other.
 */
public final class Onboard {

    private static final String NAME = "pb_onboard_done";

    private Onboard() {
    }

    public static File file(Context c) {
        return new File(c.getFilesDir(), NAME);
    }

    public static boolean done(Context c) {
        try {
            return file(c).isFile();
        } catch (Throwable t) {
            return false;
        }
    }

    /** written as a temp file then renamed, so a half write never counts */
    public static void markDone(Context c) {
        try {
            File dir = c.getFilesDir();
            if (!dir.isDirectory() && !dir.mkdirs()) return;
            File tmp = new File(dir, NAME + ".tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(String.valueOf(System.currentTimeMillis()).getBytes("UTF-8"));
                out.flush();
            }
            File target = new File(dir, NAME);
            if (!tmp.renameTo(target)) {
                //noinspection ResultOfMethodCallIgnored
                target.delete();
                //noinspection ResultOfMethodCallIgnored
                tmp.renameTo(target);
            }
        } catch (Throwable ignored) {
        }
    }
}
