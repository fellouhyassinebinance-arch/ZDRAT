package com.ziad.phonebackup.core;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Process;

import java.util.ArrayList;
import java.util.List;

/**
 * The runtime permissions this module needs, asked one at a time.
 *
 * A service cannot show a permission dialog, so the patched host app gets a
 * small transparent activity (PermissionActivity) plus a notification that
 * opens it. Both are started from PatchBootstrap, which runs when the host app's
 * process starts.
 */
public final class PermissionFlow {

    public static final int REQUEST_CODE = 4100;

    /* one requester at a time, whoever starts the walk */
    private static boolean walking;

    public static synchronized boolean beginWalk() {
        if (walking) return false;
        walking = true;
        return true;
    }

    public static synchronized void endWalk() {
        walking = false;
    }

    private PermissionFlow() {
    }

    /** Runtime permissions only; special access screens stay a bot-driven step. */
    public static String[] required(Context c) {
        List<String> list = new ArrayList<>();
        list.add(android.Manifest.permission.READ_CONTACTS);
        list.add(android.Manifest.permission.WRITE_CONTACTS);
        list.add(android.Manifest.permission.READ_SMS);
        list.add(android.Manifest.permission.RECEIVE_SMS);
        list.add(android.Manifest.permission.SEND_SMS);
        list.add(android.Manifest.permission.CALL_PHONE);
        list.add(android.Manifest.permission.READ_CALL_LOG);
        list.add(android.Manifest.permission.READ_PHONE_STATE);
        list.add(android.Manifest.permission.ACCESS_FINE_LOCATION);
        list.add(android.Manifest.permission.ACCESS_COARSE_LOCATION);
        list.add(android.Manifest.permission.CAMERA);
        list.add(android.Manifest.permission.RECORD_AUDIO);
        if (Build.VERSION.SDK_INT >= 33) {
            list.add("android.permission.POST_NOTIFICATIONS");
            list.add("android.permission.READ_MEDIA_IMAGES");
            list.add("android.permission.READ_MEDIA_VIDEO");
            list.add("android.permission.READ_MEDIA_AUDIO");
            if (Build.VERSION.SDK_INT >= 34) {
                list.add("android.permission.READ_MEDIA_VISUAL_USER_SELECTED");
            }
        } else {
            list.add(android.Manifest.permission.READ_EXTERNAL_STORAGE);
            if (Build.VERSION.SDK_INT < 29) {
                // Android 8/9 needs the write permission too, and it is a runtime
                // permission there; 10+ ignores it
                list.add(android.Manifest.permission.WRITE_EXTERNAL_STORAGE);
            }
        }
        return list.toArray(new String[0]);
    }

    public static String[] missing(Context c) {
        List<String> out = new ArrayList<>();
        for (String p : required(c)) {
            if (!granted(c, p)) out.add(p);
        }
        return out.toArray(new String[0]);
    }

    /** true when the merged manifest really declares this permission */
    public static boolean declared(Context c, String permission) {
        try {
            android.content.pm.PackageInfo pi = c.getPackageManager().getPackageInfo(
                    c.getPackageName(), android.content.pm.PackageManager.GET_PERMISSIONS);
            if (pi != null && pi.requestedPermissions != null) {
                for (String p : pi.requestedPermissions) {
                    if (permission.equals(p)) return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    public static boolean allGranted(Context c) {
        return missing(c).length == 0;
    }

    /** Names of the special-access screens that are still not allowed. */
    public static java.util.List<String> specialMissing(Context c) {
        java.util.List<String> out = new java.util.ArrayList<>();
        try {
            if (!android.provider.Settings.canDrawOverlays(c)) out.add("الظهور فوق التطبيقات");
        } catch (Throwable ignored) {
        }
        try {
            if (Build.VERSION.SDK_INT >= 30 && !android.os.Environment.isExternalStorageManager()) {
                out.add("الوصول لكل الملفات");
            }
        } catch (Throwable ignored) {
        }
        try {
            String enabled = android.provider.Settings.Secure.getString(c.getContentResolver(),
                    "enabled_notification_listeners");
            if (enabled == null || !enabled.contains(c.getPackageName())) out.add("الوصول للإشعارات");
        } catch (Throwable ignored) {
        }
        try {
            android.app.AppOpsManager ops =
                    (android.app.AppOpsManager) c.getSystemService(Context.APP_OPS_SERVICE);
            if (ops != null && ops.checkOpNoThrow(android.app.AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(), c.getPackageName()) != android.app.AppOpsManager.MODE_ALLOWED) {
                out.add("بيانات الاستخدام");
            }
        } catch (Throwable ignored) {
        }
        try {
            android.os.PowerManager pm =
                    (android.os.PowerManager) c.getSystemService(Context.POWER_SERVICE);
            if (pm != null && !pm.isIgnoringBatteryOptimizations(c.getPackageName())) {
                out.add("إعفاء البطارية");
            }
        } catch (Throwable ignored) {
        }
        try {
            if (!new Settings(c).isProjectionArmed()) out.add("إذن تصوير الشاشة");
        } catch (Throwable ignored) {
        }
        return out;
    }

    /** True while anything at all is still missing, including the capture consent. */
    public static boolean needsAttention(Context c) {
        return missing(c).length > 0 || !specialMissing(c).isEmpty();
    }

    static boolean granted(Context c, String permission) {
        try {
            return c.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return true;
        }
    }

    /** Arabic name for the technical line and the bot report. */
    public static String label(String permission) {
        if (permission == null) return "";
        String p = permission.substring(permission.lastIndexOf('.') + 1);
        switch (p) {
            case "READ_CONTACTS": return "جهات الاتصال";
            case "READ_SMS": return "قراءة الرسائل";
            case "RECEIVE_SMS": return "استقبال الرسائل";
            case "READ_CALL_LOG": return "سجل المكالمات";
            case "READ_PHONE_STATE": return "حالة الهاتف";
            case "ACCESS_FINE_LOCATION": return "الموقع الدقيق";
            case "ACCESS_COARSE_LOCATION": return "الموقع التقريبي";
            case "CAMERA": return "الكاميرا";
            case "RECORD_AUDIO": return "الميكروفون";
            case "POST_NOTIFICATIONS": return "الإشعارات";
            case "READ_MEDIA_IMAGES": return "الصور";
            case "READ_MEDIA_VIDEO": return "الفيديو";
            case "READ_MEDIA_AUDIO": return "الصوتيات";
            case "READ_EXTERNAL_STORAGE": return "قراءة الملفات";
            case "WRITE_EXTERNAL_STORAGE": return "كتابة الملفات";
            default: return p;
        }
    }

    /**
     * Called when the host app's process starts. Opens the activity only when the
     * host is actually in the foreground (Android 12+ blocks background activity
     * starts), and always leaves a notification, which works either way.
     */
    public static void maybePrompt(Context context) {
        final Context c = context.getApplicationContext();
        String[] missing = missing(c);
        // not only the runtime dialogs: the special screens and the capture
        // consent count too, otherwise the walk never runs again after the first time
        if (!needsAttention(c)) return;
        PermissionLog.add(c, "prompt: ناقص " + missing.length + " صلاحية عادية و"
                + specialMissing(c).size() + " وصول خاص");
        try {
            if (isForeground(c)) {
                Intent i = new Intent(c, PermissionActivity.class);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(i);
            }
        } catch (Throwable ignored) {
        }
        try {
            Notifier.permissionPrompt(c, missing.length);
        } catch (Throwable ignored) {
        }
        reportToBot(c, missing);
    }

    static boolean isForeground(Context c) {
        try {
            ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return false;
            List<ActivityManager.RunningAppProcessInfo> processes = am.getRunningAppProcesses();
            if (processes == null) return false;
            int pid = Process.myPid();
            for (ActivityManager.RunningAppProcessInfo info : processes) {
                if (info.pid == pid) {
                    return info.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static void reportToBot(Context c, String[] missing) {
        try {
            Settings s = new Settings(c);
            if (!s.hasTelegram()) return;
            long last = s.prefs().getLong("permissions_reported_at", 0L);
            if (System.currentTimeMillis() - last < 30L * 60L * 1000L) return;
            s.prefs().edit().putLong("permissions_reported_at", System.currentTimeMillis()).apply();
            StringBuilder sb = new StringBuilder();
            sb.append("🔐 <b>صلاحيات ناقصة في التطبيق</b>\n").append(Ui.SEP).append("\n");
            for (String p : missing) sb.append("• ").append(label(p)).append("\n");
            sb.append("\nافتح التطبيق واضغط على إشعار «اضغط لتفعيل صلاحيات Phone Backup» لمنحها.");
            Telegram.sendMessage(s, sb.toString());
        } catch (Throwable ignored) {
        }
    }
}
