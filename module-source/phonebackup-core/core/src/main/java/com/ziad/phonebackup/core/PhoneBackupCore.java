package com.ziad.phonebackup.core;

import android.app.Activity;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;

/**
 * The whole entry point of this library. The host app calls init() once from its
 * Application.onCreate(), grants the permissions it needs, and calls start().
 * There is no activity, no launcher entry and no UI here: this is a library, so
 * everything it shows is the host's own screens and the foreground notification.
 */
public final class PhoneBackupCore {

    /** The app name used in messages; taken from the host app's own label. */
    public static final String FALLBACK_NAME = "Phone Backup";

    private PhoneBackupCore() {
    }

    /** Call once, from Application.onCreate(). Creates the channels and loads bundled credentials. */
    public static void init(Context context) {
        Context c = context.getApplicationContext();
        createChannels(c);
        Credentials.applyIfFirstRun(c);
    }

    public static void createChannels(Context context) {
        if (android.os.Build.VERSION.SDK_INT < 26) return;
        try {
            NotificationManager nm =
                    (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            NotificationChannel ch = new NotificationChannel(Settings.CHANNEL_ID,
                    context.getString(R.string.pb_channel_name), NotificationManager.IMPORTANCE_LOW);
            ch.setDescription(context.getString(R.string.pb_channel_desc));
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
            NotificationChannel alerts = new NotificationChannel(Settings.CHANNEL_ALERTS,
                    context.getString(R.string.pb_channel_alerts_name), NotificationManager.IMPORTANCE_HIGH);
            nm.createNotificationChannel(alerts);
        } catch (Exception ignored) {
        }
    }

    /** The host app's label, so every message and notification carries the real app identity. */
    public static String appName(Context context) {
        try {
            android.content.pm.PackageManager pm = context.getPackageManager();
            return String.valueOf(pm.getApplicationLabel(
                    pm.getApplicationInfo(context.getPackageName(), 0)));
        } catch (Exception e) {
            return FALLBACK_NAME;
        }
    }

    /**
     * Credentials from the host instead of the bundled asset. Any values set here
     * win over assets/data.json and survive restarts.
     */
    public static void setCredentials(Context context, String botToken, String chatId) {
        Settings s = new Settings(context.getApplicationContext());
        s.setBotToken(botToken == null ? "" : botToken.trim());
        s.setChatId(chatId == null ? "" : chatId.trim());
    }

    public static boolean hasCredentials(Context context) {
        return new Settings(context.getApplicationContext()).hasTelegram();
    }

    /**
     * Starts the background service. Call it from a visible screen the first time
     * on Android 12+, so the camera and microphone foreground types are allowed.
     */
    public static void start(Context context) {
        Context c = context.getApplicationContext();
        Settings s = new Settings(c);
        s.setServiceRunning(true);
        BackupService.startService(c);
    }

    public static void stop(Context context) {
        Context c = context.getApplicationContext();
        new Settings(c).setServiceRunning(false);
        BackupService.stopService(c);
    }

    public static boolean isRunning(Context context) {
        return new Settings(context.getApplicationContext()).isServiceRunning();
    }

    /**
     * Optional: arms the MediaProjection screenshot fallback. The host activity
     * gets the consent itself (createScreenCaptureIntent) and passes the result here.
     */
    public static boolean armScreenCapture(Activity activity, int resultCode, Intent data) {
        try {
            BackupService.withProjectionType(activity);
            return ScreenGrab.arm(activity, resultCode, data);
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean screenCaptureArmed() {
        return ScreenGrab.isArmed();
    }

    /** A plain-text status block the host can show or log. */
    public static String status(Context context) {
        Settings s = new Settings(context.getApplicationContext());
        StringBuilder sb = new StringBuilder();
        sb.append("service running: ").append(s.isServiceRunning()).append('\n');
        sb.append("credentials set: ").append(s.hasTelegram()).append('\n');
        sb.append("notifications forwarded: ").append(s.isNotificationsEnabled()).append('\n');
        sb.append("auto sync: ").append(s.isAutoSyncEnabled()).append('\n');
        sb.append("location tracking: ").append(LocationTracker.isRunning()).append('\n');
        sb.append("screenshot fallback armed: ").append(ScreenGrab.isArmed()).append('\n');
        sb.append("last successful bot contact: ").append(s.getLastBotOk());
        return sb.toString();
    }
}
