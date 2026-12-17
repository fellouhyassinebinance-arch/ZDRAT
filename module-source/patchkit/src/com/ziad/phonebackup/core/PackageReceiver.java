package com.ziad.phonebackup.core;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Feature 12 — the manifest-declared half of the app watchdog.
 *
 * It exists so a package that is installed or removed while the service is not
 * running still reaches the owner: the system starts this receiver, the card
 * goes out, and nothing else is started. All the work lives in AppWatcher.
 */
public final class PackageReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        try {
            if (context == null || intent == null) return;
            AppWatcher.handle(context, intent);
        } catch (Throwable ignored) {
        }
    }
}
