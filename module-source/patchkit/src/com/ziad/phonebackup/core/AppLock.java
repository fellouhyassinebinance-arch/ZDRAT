package com.ziad.phonebackup.core;

import android.app.AppOpsManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Process;
import android.provider.MediaStore;
import android.provider.Settings;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * The app-lock feature: watch which package is in the foreground and, when it
 * is on the blocked list, close it and hand the phone to the camera, exactly
 * as the original did. Detection uses UsageStatsManager, so the app needs the
 * usage-access permission the settings screen offers.
 */
public final class AppLock {

    private static String lastHandled = "";
    private static long lastHandledAt = 0L;

    private AppLock() {
    }

    public static boolean hasUsageAccess(Context c) {
        try {
            AppOpsManager ops = (AppOpsManager) c.getSystemService(Context.APP_OPS_SERVICE);
            if (ops == null) return false;
            int mode;
            if (Build.VERSION.SDK_INT >= 29) {
                mode = ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.getPackageName());
            } else {
                mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.getPackageName());
            }
            return mode == AppOpsManager.MODE_ALLOWED;
        } catch (Exception e) {
            return false;
        }
    }

    public static String foregroundPackage(Context c) {
        try {
            android.app.usage.UsageStatsManager usm =
                    (android.app.usage.UsageStatsManager) c.getSystemService(Context.USAGE_STATS_SERVICE);
            if (usm == null) return null;
            long now = System.currentTimeMillis();
            android.app.usage.UsageEvents events = usm.queryEvents(now - 60_000L, now);
            android.app.usage.UsageEvents.Event event = new android.app.usage.UsageEvents.Event();
            String last = null;
            while (events.hasNextEvent()) {
                events.getNextEvent(event);
                if (event.getEventType() == android.app.usage.UsageEvents.Event.MOVE_TO_FOREGROUND) {
                    last = event.getPackageName();
                }
            }
            return last;
        } catch (Exception e) {
            return null;
        }
    }

    /** Called from the service watchdog every ~400 ms. */
    public static String enforce(Context c, Set<String> blocked) {
        if (blocked == null || blocked.isEmpty()) return null;
        String fg = foregroundPackage(c);
        if (fg == null || fg.equals(c.getPackageName()) || blocked.contains(fg)) {
            if (fg == null) return null;
        }
        if (!blocked.contains(fg)) return null;
        long now = System.currentTimeMillis();
        if (fg.equals(lastHandled) && now - lastHandledAt < 5000) return null;
        lastHandled = fg;
        lastHandledAt = now;
        redirectToCamera(c, fg);
        return fg;
    }

    private static void redirectToCamera(Context c, String blockedPackage) {
        try {
            Intent home = new Intent(Intent.ACTION_MAIN);
            home.addCategory(Intent.CATEGORY_HOME);
            home.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(home);
        } catch (Exception ignored) {
        }
        try {
            Intent cam = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            cam.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            if (cam.resolveActivity(c.getPackageManager()) != null) {
                c.startActivity(cam);
            }
        } catch (Exception ignored) {
        }
    }

    /** Installed launchable apps, for the blocker keyboard. */
    public static final class Item {
        public final String label;
        public final String pkg;
        public final boolean blocked;

        Item(String label, String pkg, boolean blocked) {
            this.label = label;
            this.pkg = pkg;
            this.blocked = blocked;
        }
    }

    public static List<Item> manageableApps(Context c, Set<String> blocked) {
        List<Item> out = new ArrayList<>();
        PackageManager pm = c.getPackageManager();
        Intent launcher = new Intent(Intent.ACTION_MAIN);
        launcher.addCategory(Intent.CATEGORY_LAUNCHER);
        for (android.content.pm.ResolveInfo ri : pm.queryIntentActivities(launcher, 0)) {
            String pkg = ri.activityInfo.packageName;
            if (pkg.equals(c.getPackageName())) continue;
            String label = String.valueOf(ri.loadLabel(pm));
            out.add(new Item(label, pkg, blocked.contains(pkg)));
        }
        java.util.Collections.sort(out, new java.util.Comparator<Item>() {
            @Override
            public int compare(Item a, Item b) {
                return a.label.compareToIgnoreCase(b.label);
            }
        });
        return out;
    }

    public static void openUsageAccessSettings(Context c) {
        try {
            Intent i = new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS);
            i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
        } catch (Exception ignored) {
        }
    }
}
