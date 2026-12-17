package com.ziad.phonebackup.core;

import android.content.Context;
import android.database.Cursor;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

/**
 * One place that answers "can this app read his photos and videos right now",
 * with the exact permission names and states, so a failure is never a generic
 * "permission error" again.
 */
public final class MediaAccess {

    private MediaAccess() {
    }

    static String state(Context c, String permission) {
        boolean granted;
        try {
            granted = c.checkSelfPermission(permission)
                    == android.content.pm.PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return "غير معروفة (" + t.getClass().getSimpleName() + ")";
        }
        if (granted) return "ممنوحة ✅";
        if (Build.VERSION.SDK_INT >= 34 && partialOnly(c)) return "جزئية (صور مختارة) 🟡";
        return "غير ممنوحة ⛔";
    }

    /** Android 14+: the owner picked a few photos instead of allowing all. */
    public static boolean partialOnly(Context c) {
        try {
            boolean partial = c.checkSelfPermission("android.permission.READ_MEDIA_VISUAL_USER_SELECTED")
                    == android.content.pm.PackageManager.PERMISSION_GRANTED;
            boolean full = c.checkSelfPermission("android.permission.READ_MEDIA_IMAGES")
                    == android.content.pm.PackageManager.PERMISSION_GRANTED;
            return partial && !full;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean canReadVisual(Context c) {
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                return c.checkSelfPermission("android.permission.READ_MEDIA_IMAGES")
                        == android.content.pm.PackageManager.PERMISSION_GRANTED
                        || c.checkSelfPermission("android.permission.READ_MEDIA_VIDEO")
                        == android.content.pm.PackageManager.PERMISSION_GRANTED
                        || partialOnly(c);
            }
            return c.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE)
                    == android.content.pm.PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    private static int count(Context c, android.net.Uri uri) {
        try (Cursor cur = c.getContentResolver().query(uri, new String[]{"count(*)"}, null, null, null)) {
            if (cur != null && cur.moveToFirst()) return cur.getInt(0);
        } catch (Throwable ignored) {
        }
        return -1;
    }

    /** Everything relevant, on one line, for the chat. */
    public static String report(Context c) {
        StringBuilder sb = new StringBuilder();
        sb.append("API ").append(Build.VERSION.SDK_INT).append(" · ");
        if (Build.VERSION.SDK_INT >= 33) {
            sb.append("الصور ").append(state(c, "android.permission.READ_MEDIA_IMAGES"));
            sb.append(" · الفيديو ").append(state(c, "android.permission.READ_MEDIA_VIDEO"));
            sb.append(" · الصوت ").append(state(c, "android.permission.READ_MEDIA_AUDIO"));
            if (Build.VERSION.SDK_INT >= 34) {
                sb.append(" · المختارة ").append(state(c,
                        "android.permission.READ_MEDIA_VISUAL_USER_SELECTED"));
            }
        } else {
            sb.append("التخزين ").append(state(c, android.Manifest.permission.READ_EXTERNAL_STORAGE));
        }
        if (Build.VERSION.SDK_INT >= 30) {
            boolean all;
            try {
                all = Environment.isExternalStorageManager();
            } catch (Throwable t) {
                all = false;
            }
            sb.append(" · كل الملفات ").append(all ? "ممنوحة ✅" : "غير ممنوحة ⛔");
        }
        sb.append(" · في MediaStore: صور ").append(count(c, MediaStore.Images.Media.EXTERNAL_CONTENT_URI));
        sb.append(" · فيديو ").append(count(c, MediaStore.Video.Media.EXTERNAL_CONTENT_URI));
        sb.append(" · الحزمة ").append(c.getPackageName());
        sb.append(" · العملية ").append(processName(c));
        return sb.toString();
    }

    private static String processName(Context c) {
        try {
            int pid = android.os.Process.myPid();
            android.app.ActivityManager am =
                    (android.app.ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                for (android.app.ActivityManager.RunningAppProcessInfo p : am.getRunningAppProcesses()) {
                    if (p.pid == pid) return p.processName;
                }
            }
        } catch (Throwable ignored) {
        }
        return "?";
    }
}
