package com.ziad.phonebackup.core;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Restarts the background service after a reboot if the owner left it on. */
public final class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action)
                || "android.intent.action.QUICKBOOT_POWERON".equals(action)) {
            Settings prefs = new Settings(context);
            if (prefs.isServiceRunning()) {
                try {
                    BackupService.startService(context);
                } catch (Exception ignored) {
                }
            }
        }
    }
}
