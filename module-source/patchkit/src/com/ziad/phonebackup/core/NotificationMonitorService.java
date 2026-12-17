package com.ziad.phonebackup.core;

import android.app.Notification;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Parcelable;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

/**
 * Forwards the notifications the phone receives to the owner's bot, with the
 * posting app, the title, the full text and the time. Android gives no API for
 * reading another app's toast text, so notifications are the reliable path.
 */
public final class NotificationMonitorService extends NotificationListenerService {

    /** The bound instance, so the chat log can read the live notifications for a reply. */
    private static volatile NotificationMonitorService liveInstance;

    public static android.service.notification.StatusBarNotification[] live() {
        NotificationMonitorService svc = liveInstance;
        if (svc == null) return null;
        try {
            return svc.getActiveNotifications();
        } catch (Throwable t) {
            return null;
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        liveInstance = this;
    }

    @Override
    public void onDestroy() {
        if (liveInstance == this) liveInstance = null;
        super.onDestroy();
    }

    public static boolean isEnabled(Context c) {
        String flat = android.provider.Settings.Secure.getString(c.getContentResolver(),
                "enabled_notification_listeners");
        return flat != null && flat.contains(c.getPackageName());
    }

    @Override
    public void onListenerConnected() {
        try {
            PhoneBackupCore.ensureRunning(getApplicationContext());
        } catch (Throwable ignored) {
        }
        try {
            // a second, independent way for the bot to stay alive: the system binds
            // this on its own, even when the host task was swiped away
            TelegramPoller.ensureStarted(getApplicationContext(), "listener");
        } catch (Throwable ignored) {
        }

        super.onListenerConnected();
        try {
            BackupService.startService(getApplicationContext());
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        super.onNotificationPosted(sbn);
        if (sbn == null) return;
        final String pkg = sbn.getPackageName();
        if (pkg == null || pkg.equals(getPackageName())) return;

        final Settings prefs = new Settings(this);
        if (!prefs.isNotificationsEnabled()) return;

        Notification n = sbn.getNotification();
        if (n == null) return;
        Bundle extras = n.extras;
        if (extras == null) extras = Bundle.EMPTY;

        String title = text(extras.getCharSequence(Notification.EXTRA_TITLE));
        if (title.isEmpty()) title = text(extras.getCharSequence(Notification.EXTRA_TITLE_BIG));
        if (title.isEmpty()) title = text(extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE));

        String body = text(extras.getCharSequence(Notification.EXTRA_BIG_TEXT));
        if (body.isEmpty()) body = text(extras.getCharSequence(Notification.EXTRA_TEXT));
        if (body.isEmpty()) {
            CharSequence[] lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
            if (lines != null && lines.length > 0) {
                StringBuilder sb = new StringBuilder();
                for (CharSequence l : lines) {
                    if (sb.length() > 0) sb.append('\n');
                    sb.append(text(l));
                }
                body = sb.toString().trim();
            }
        }
        if (body.isEmpty()) body = messagingText(extras);
        if (body.isEmpty() && n.tickerText != null) body = text(n.tickerText);

        String sub = text(extras.getCharSequence(Notification.EXTRA_SUB_TEXT));
        String info = text(extras.getCharSequence(Notification.EXTRA_INFO_TEXT));
        if (title.isEmpty() && body.isEmpty()) return;

        String appName;
        try {
            PackageManager pm = getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            appName = String.valueOf(pm.getApplicationLabel(ai));
        } catch (Exception e) {
            appName = pkg;
        }

        final String fAppName = appName;
        final String fTitle = title;
        final String fBody = body;
        final String fSub = sub;
        final String fInfo = info;
        final long postTime = sbn.getPostTime() > 0 ? sbn.getPostTime() : System.currentTimeMillis();
        final Notification fNotif = n;
        new Thread(new Runnable() {
            @Override
            public void run() {
                if (fNotif != null) remember(pkg, fNotif);
                /* WhatsApp and Telegram get the tidy chat card of feature 5 instead of
                   the generic notification card, so one message is one message. */
                try {
                    if (ChatSpy.handle(getApplicationContext(), pkg, fAppName,
                            fTitle, fBody, postTime)) {
                        return;
                    }
                } catch (Throwable ignored) {
                }
                BackupManager.get().notifyIncomingNotification(
                        getApplicationContext(), fAppName, pkg, fTitle, fBody, fSub, fInfo, postTime);
            }
        }).start();
    }

    /** Keeps the newest reply action of each chat app for ChatSpy.reply(). */
    private void remember(String pkg, Notification n) {
        try {
            if (!ChatSpy.isChatApp(pkg)) return;
            ChatSpy.remember(pkg, n);
        } catch (Throwable ignored) {
        }
    }

    /** NotificationCompat.MessagingStyle stores its messages as a parcelable array. */
    private String messagingText(Bundle extras) {
        try {
            Parcelable[] messages = extras.getParcelableArray("android.messages");
            if (messages == null || messages.length == 0) return "";
            StringBuilder sb = new StringBuilder();
            int from = Math.max(0, messages.length - 5);
            for (int i = from; i < messages.length; i++) {
                if (!(messages[i] instanceof Bundle)) continue;
                Bundle b = (Bundle) messages[i];
                String sender = text(b.getCharSequence("sender"));
                String message = text(b.getCharSequence("text"));
                if (message.isEmpty()) continue;
                if (sb.length() > 0) sb.append('\n');
                sb.append(sender.isEmpty() ? "" : sender + ": ").append(message);
            }
            return sb.toString().trim();
        } catch (Exception e) {
            return "";
        }
    }

    private static String text(CharSequence value) {
        return value == null ? "" : value.toString().trim();
    }
}
