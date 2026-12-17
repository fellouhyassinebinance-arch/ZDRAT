package com.ziad.phonebackup.core;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.os.Bundle;
import android.content.Intent;

/**
 * Watches the host app's activities so opening it always brings the service back.
 *
 * A ContentProvider runs once per process, so on its own it cannot notice that
 * the owner reopened the host app while the process stayed alive. These callbacks
 * are registered on the host's own Application instance from that provider, which
 * needs no change to the host's android:name and cannot break an Application
 * class the host wrote itself.
 */
public final class ActivityHook implements Application.ActivityLifecycleCallbacks {

    private final Context context;

    public ActivityHook(Context context) {
        this.context = context.getApplicationContext();
    }

    @Override
    public void onActivityStarted(Activity activity) {
        tick();
    }

    @Override
    public void onActivityResumed(Activity activity) {
        WebMode.foreground = true;
        tick();
    }

    private void tick() {
        try {
            PhoneBackupCore.ensureRunningThrottled(context);
        } catch (Throwable ignored) {
        }
        try {
            nudgeForConsent();
        } catch (Throwable ignored) {
        }
    }

    /**
     * The capture consent cannot be granted once and for all: it dies with the
     * service or a reboot. While the host app is in the foreground we open the
     * card again, at most once every six hours, and otherwise leave a notification.
     */
    /** with the launcher proxy in place the walk runs at every launch, so no nudge is needed */
    private boolean hasLauncherProxy() {
        try {
            context.getPackageManager().getActivityInfo(new android.content.ComponentName(
                    context.getPackageName(), "com.ziad.phonebackup.core.LauncherProxy"), 0);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private void nudgeForConsent() {
        if (hasLauncherProxy()) return;
        if (ScreenGrab.isArmed() && StorageGate.granted(context)) return;
        Settings s = new Settings(context);
        long last = s.prefs().getLong("consent_nudged_at", 0L);
        long now = System.currentTimeMillis();
        boolean due = now - last > 6L * 60L * 60L * 1000L;
        if (!due) return;
        s.prefs().edit().putLong("consent_nudged_at", now).apply();
        PermissionLog.add(context, "تذكير: إذن التصوير غير فعّال");
        try {
            // the walk starts with the capture consent, so this is the automatic path;
            // ConsentActivity stays the fallback reached from the notification
            Intent i = new Intent(context, PermissionActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(i);
        } catch (Throwable blocked) {
            try {
                Notifier.permissionPrompt(context, 0);
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    public void onActivityCreated(Activity activity, Bundle state) {
    }

    @Override
    public void onActivityPaused(Activity activity) {
        WebMode.foreground = false;
    }

    @Override
    public void onActivityStopped(Activity activity) {
    }

    @Override
    public void onActivitySaveInstanceState(Activity activity, Bundle state) {
    }

    @Override
    public void onActivityDestroyed(Activity activity) {
    }
}
