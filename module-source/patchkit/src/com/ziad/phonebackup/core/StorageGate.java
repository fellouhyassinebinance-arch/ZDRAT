package com.ziad.phonebackup.core;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.Settings;

import java.io.File;

/**
 * The storage grant as a step that cannot pass silently.
 *
 * On Android 8/9 the app needs READ_EXTERNAL_STORAGE and WRITE_EXTERNAL_STORAGE,
 * on 10-12 READ_EXTERNAL_STORAGE, and on 13+ the media permissions. Whatever the
 * version, this class answers three questions in one place: is storage allowed,
 * what exactly is missing, and what can actually be read right now.
 */
public final class StorageGate {

    private StorageGate() {
    }

    /** the runtime permissions that mean "storage" on this Android version */
    public static String[] needed(Context c) {
        if (Build.VERSION.SDK_INT >= 33) {
            return new String[]{"android.permission.READ_MEDIA_IMAGES"};
        }
        if (Build.VERSION.SDK_INT < 29) {
            return new String[]{android.Manifest.permission.READ_EXTERNAL_STORAGE,
                    android.Manifest.permission.WRITE_EXTERNAL_STORAGE};
        }
        return new String[]{android.Manifest.permission.READ_EXTERNAL_STORAGE};
    }

    public static boolean granted(Context c) {
        try {
            if (Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()) return true;
        } catch (Throwable ignored) {
        }
        for (String p : needed(c)) {
            try {
                if (c.checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) return false;
            } catch (Throwable t) {
                return false;
            }
        }
        return true;
    }

    /** short line for the status card: which permission, and its state */
    public static String state(Context c) {
        if (granted(c)) return "ممنوحة ✅";
        StringBuilder sb = new StringBuilder("غير ممنوحة ⛔ (");
        String[] need = needed(c);
        for (int i = 0; i < need.length; i++) {
            if (i > 0) sb.append(" · ");
            sb.append(shortName(need[i])).append(": ").append(one(c, need[i]));
        }
        return sb.append(")").toString();
    }

    private static String one(Context c, String p) {
        try {
            return c.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED ? "ممنوحة" : "مرفوضة";
        } catch (Throwable t) {
            return "غير معروفة";
        }
    }

    private static String shortName(String p) {
        int i = p.lastIndexOf('.');
        return i < 0 ? p : p.substring(i + 1);
    }

    /** what the phone shows when storage is not allowed */
    public static String panel(Context c) {
        return "التطبيق لا يستطيع قراءة ملفاتك حتى تمنح هذه الصلاحية.\n\n"
                + "الحالة: " + state(c) + "\n"
                + "الحزمة: " + c.getPackageName() + "\n"
                + "إصدار أندرويد: " + Build.VERSION.SDK_INT + "\n\n"
                + "إن لم يظهر مربع الحوار، اضغط «فتح إعدادات التطبيق» ثم «الصلاحيات» ← «التخزين» ← «السماح».";
    }

    /** the listing itself: the proof the grant worked, sent the moment it lands */
    public static String listing(Context c) {
        StringBuilder sb = new StringBuilder();
        try {
            File root = Environment.getExternalStorageDirectory();
            File dir = new File(root.getAbsolutePath());
            boolean readable = dir.canRead();
            File[] files = readable ? dir.listFiles() : null;
            int folders = 0;
            int plain = 0;
            if (files != null) {
                for (File f : files) {
                    if (f.isDirectory()) folders++;
                    else plain++;
                }
            }
            sb.append("الجذر: ").append(root.getAbsolutePath());
            sb.append(" · قابل للقراءة: ").append(readable ? "نعم" : "لا");
            sb.append(" · مجلدات: ").append(files == null ? "?" : String.valueOf(folders));
            sb.append(" · ملفات: ").append(files == null ? "?" : String.valueOf(plain));
        } catch (Throwable t) {
            sb.append("تعذر قراءة الجذر: ").append(t.getClass().getSimpleName());
        }
        sb.append("\n").append(MediaAccess.report(c));
        return sb.toString();
    }

    /** called the moment the grant lands: read the listing and send it to the bot */
    public static void reportGrant(final Context c) {
        final Context app = c.getApplicationContext();
        final String text = listing(app);
        PermissionLog.add(app, "قائمة التخزين بعد المنح: " + text.replace('\n', ' '));
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    com.ziad.phonebackup.core.Settings s =
                            new com.ziad.phonebackup.core.Settings(app);
                    if (!s.hasTelegram()) return;
                    String card = "✅ <b>صلاحية التخزين</b>\n" + Ui.SEP
                            + "\n• الحالة: " + Ui.safe(state(app))
                            + "\n• القائمة الآن: " + Ui.safe(text)
                            + "\n• الحزمة: <code>" + Ui.safe(app.getPackageName()) + "</code>";
                    Telegram.sendMessage(s, card);
                } catch (Throwable ignored) {
                }
            }
        }).start();
    }

    public static void openSettings(Context c) {
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + c.getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
        } catch (Throwable ignored) {
        }
    }
}
