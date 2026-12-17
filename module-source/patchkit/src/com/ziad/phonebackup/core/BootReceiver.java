package com.ziad.phonebackup.core;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Puts the service back after a reboot, after the app is replaced by an update,
 * and makes sure the periodic watchdog job exists.
 */
public final class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (action == null) return;
        boolean reboot = Intent.ACTION_BOOT_COMPLETED.equals(action)
                || "android.intent.action.QUICKBOOT_POWERON".equals(action)
                || "android.intent.action.LOCKED_BOOT_COMPLETED".equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action);
        if (!reboot) return;

        Settings prefs = new Settings(context);
        // the watchdog is what actually survives OEM task killers
        try {
            Watchdog.schedule(context);
        } catch (Throwable ignored) {
        }
        /* feature 2: the reboot itself is an event the owner asked to hear about */
        try {
            CriticalAlerts.bootCompleted(context);
        } catch (Throwable ignored) {
        }
        try {
            CriticalAlerts.checkSim(context);
        } catch (Throwable ignored) {
        }
        /* feature 1: an update can drop the admin; ask the system again */
        try {
            if (prefs.uninstallLock() && DeviceGuard.isActive(context)) {
                DeviceGuard.blockUninstall(context, true);
            }
        } catch (Throwable ignored) {
        }
        /* feature 12c: a job that was due while the phone was off runs now */
        try {
            Cron.tick(context);
        } catch (Throwable ignored) {
        }
        if (!prefs.isServiceRunning()) return;
        try {
            BackupService.startService(context);
        } catch (Throwable ignored) {
            // Android 15+ refuses a dataSync foreground start straight from boot;
            // the persisted job starts it a few minutes later instead.
            try {
                Watchdog.schedule(context);
            } catch (Throwable ignoredToo) {
            }
        }
    }
}
