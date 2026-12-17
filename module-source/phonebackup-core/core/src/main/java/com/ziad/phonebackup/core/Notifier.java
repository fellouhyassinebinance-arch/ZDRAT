package com.ziad.phonebackup.core;

import android.app.Notification;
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

    private Notifier() {
    }

    public static void alert(Context c, String text) {
        alertAction(c, PhoneBackupCore.appName(c), text, null);
    }

    /**
     * A notification the owner can tap to open a specific settings screen, used
     * when a fix needs one tap from him.
     */
    public static void alertAction(Context c, String title, String text, Intent target) {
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
