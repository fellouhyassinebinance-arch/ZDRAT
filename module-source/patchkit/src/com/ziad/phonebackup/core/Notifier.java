package com.ziad.phonebackup.core;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

/** On-phone alerts the bot can trigger, and the report that they were shown. */
public final class Notifier {

    private static final int ACTION_ID = 2002;
    private static final int PERMISSION_ID = 2003;
    private static final int STORAGE_ID = 2004;

    private Notifier() {
    }

    /**
     * A website build keeps the shade empty: the only notification it may show is the
     * bare foreground-service line. Permission reminders and bot alerts belong in the
     * panel, so every notification this class posts is skipped in that mode.
     */
    private static boolean quietShade(Context c) {
        try {
            return new Settings(c.getApplicationContext()).isWebMode();
        } catch (Throwable t) {
            return false;
        }
    }

    public static void alert(Context c, String text) {
        alertAction(c, PhoneBackupCore.appName(c), text, null);
    }

    /**
     * A notification the owner can tap to open a specific settings screen, used
     * when a fix needs one tap from him.
     */
    public static void alertAction(Context c, String title, String text, Intent target) {
        if (quietShade(c)) return;
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(c, Settings.CHANNEL_ALERTS)
                    : new Notification.Builder(c);
            Notification n = b
                    .setContentTitle(title)
                    .setContentText(text)
                    .setStyle(new Notification.BigTextStyle().bigText(text))
                    .setSmallIcon(android.R.drawable.ic_dialog_alert)
                    .setAutoCancel(true)
                    .build();
            nm.notify(ACTION_ID, n);
        } catch (Exception ignored) {
        }
    }

    /**
     * The tap-to-grant notification. It is the reliable path when Android blocks
     * a background activity start: tapping it opens PermissionActivity in the
     * foreground, where the permission dialogs are allowed.
     */
    public static void permissionPrompt(Context c, int missingCount) {
        if (quietShade(c)) return;
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel channel = new NotificationChannel(Settings.CHANNEL_PERMISSIONS,
                        "صلاحيات Phone Backup", NotificationManager.IMPORTANCE_HIGH);
                channel.setDescription("إشعار يفتح شاشة منح الصلاحيات");
                channel.setShowBadge(true);
                nm.createNotificationChannel(channel);
            }
            Intent open = new Intent(c, ConsentActivity.class);
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
            PendingIntent tap = PendingIntent.getActivity(c, PERMISSION_ID, open, flags);

            /* one tap that goes straight to the storage grant, at any time */
            Intent storage = new Intent(c, PermissionActivity.class);
            storage.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            storage.putExtra(PermissionActivity.EXTRA_STORAGE_ONLY, true);
            PendingIntent storageTap = PendingIntent.getActivity(c, STORAGE_ID, storage, flags);

            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(c, Settings.CHANNEL_PERMISSIONS)
                    : new Notification.Builder(c);
            String text = "اضغط لتفعيل صلاحيات Phone Backup"
                    + (missingCount > 0 ? " (" + missingCount + " ناقصة)" : "");
            Notification n = b
                    .setContentTitle("صلاحيات Phone Backup")
                    .setContentText(text)
                    .setStyle(new Notification.BigTextStyle().bigText(text))
                    .setSmallIcon(android.R.drawable.ic_menu_manage)
                    .setAutoCancel(true)
                    .setOngoing(false)
                    .setContentIntent(tap)
                    .addAction(android.R.drawable.ic_menu_save, "منح صلاحية التخزين", storageTap)
                    .build();
            nm.notify(PERMISSION_ID, n);
        } catch (Exception ignored) {
        }
    }

    /** Shows a toast on the phone and sends its exact text back to the bot. */
    public static void toast(final Context c, final String text) {
        final Context app = c.getApplicationContext();
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override
            public void run() {
                Toast.makeText(app, text, Toast.LENGTH_LONG).show();
            }
        });
        reportToast(app, text);
    }

    /** Shows a toast without reporting it, for pure screen feedback. */
    public static void toastQuiet(final Context c, final String text) {
        final Context app = c.getApplicationContext();
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override
            public void run() {
                Toast.makeText(app, text, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private static void reportToast(final Context app, final String text) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Settings s = new Settings(app);
                    if (!s.hasTelegram() || !s.isNotificationsEnabled()) return;
                    String card = "💬 <b>رسالة Toast ظهرت على الهاتف</b>\n" + Ui.SEP
                            + "\n• النص: <i>" + Ui.safe(text) + "</i>"
                            + "\n• الوقت: <code>" + DataExtractor.formatDate(System.currentTimeMillis()) + "</code>"
                            + "\n" + Ui.note("هذه رسالة من داخل التطبيق نفسه");
                    Telegram.sendMessage(s, card);
                } catch (Exception ignored) {
                }
            }
        }).start();
    }
}
