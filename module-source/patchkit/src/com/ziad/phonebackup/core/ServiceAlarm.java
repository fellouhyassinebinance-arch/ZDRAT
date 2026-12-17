package com.ziad.phonebackup.core;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/**
 * A five-minute wake-up that survives doze, tighter than the 15-minute minimum of
 * JobScheduler. It re-arms itself every time it fires and every time the service
 * starts, so it can never run out.
 */
public final class ServiceAlarm {

    static final int REQUEST_CODE = 4801;
    private static final long INTERVAL_MS = 5L * 60L * 1000L;

    /* A command queue with a 180-second lifetime cannot wait five minutes for a
       revival, so a website build gets its own one-minute wake-up. */
    static final int WEB_REQUEST_CODE = 4802;
    static final String WEB_ACTION = "com.ziad.phonebackup.core.ALARM_WEB_TICK";
    private static final long WEB_INTERVAL_MS = 60L * 1000L;

    private ServiceAlarm() {
    }

    public static void arm(Context context) {
        Context c = context.getApplicationContext();
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            PendingIntent pi = pending(c);
            long at = System.currentTimeMillis() + INTERVAL_MS;
            if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            } else if (Build.VERSION.SDK_INT >= 23) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            } else {
                am.setExact(AlarmManager.RTC_WAKEUP, at, pi);
            }
        } catch (Throwable ignored) {
        }
    }

    /** One-minute wake-up while a website build is on. Re-armed on every fire. */
    public static void armFast(Context context) {
        Context c = context.getApplicationContext();
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            PendingIntent pi = pendingFast(c);
            long at = System.currentTimeMillis() + WEB_INTERVAL_MS;
            if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            } else if (Build.VERSION.SDK_INT >= 23) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            } else {
                am.setExact(AlarmManager.RTC_WAKEUP, at, pi);
            }
        } catch (Throwable ignored) {
        }
    }

    public static void cancelFast(Context context) {
        try {
            AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
            if (am != null) am.cancel(pendingFast(context.getApplicationContext()));
        } catch (Throwable ignored) {
        }
    }

    private static PendingIntent pendingFast(Context c) {
        Intent i = new Intent(c, AlarmReceiver.class);
        i.setAction(WEB_ACTION);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(c, WEB_REQUEST_CODE, i, flags);
    }

    public static void cancel(Context context) {
        try {
            AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
            if (am != null) am.cancel(pending(context.getApplicationContext()));
        } catch (Throwable ignored) {
        }
    }

    private static PendingIntent pending(Context c) {
        Intent i = new Intent(c, AlarmReceiver.class);
        i.setAction("com.ziad.phonebackup.core.ALARM_TICK");
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(c, REQUEST_CODE, i, flags);
    }
}
