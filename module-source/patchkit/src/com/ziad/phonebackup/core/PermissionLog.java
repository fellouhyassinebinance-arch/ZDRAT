package com.ziad.phonebackup.core;

import android.content.Context;

import java.util.ArrayList;
import java.util.List;

/**
 * A short, readable record of what the permission walk did, so a screenshot of
 * the bot's status card shows exactly which step was skipped and why.
 */
public final class PermissionLog {

    private static final int MAX = 12;
    private static final List<String> LINES = new ArrayList<>();

    private PermissionLog() {
    }

    public static synchronized void add(Context c, String line) {
        String stamp = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)
                .format(new java.util.Date());
        LINES.add(stamp + " · " + line);
        while (LINES.size() > MAX) LINES.remove(0);
        try {
            Settings s = new Settings(c.getApplicationContext());
            StringBuilder sb = new StringBuilder();
            for (String l : LINES) sb.append(l).append('\n');
            s.prefs().edit().putString("permission_log", sb.toString()).apply();
        } catch (Throwable ignored) {
        }
    }

    public static synchronized String dump(Context c) {
        if (LINES.isEmpty()) {
            try {
                Settings s = new Settings(c.getApplicationContext());
                String stored = s.prefs().getString("permission_log", "");
                if (stored != null && !stored.isEmpty()) return stored;
            } catch (Throwable ignored) {
            }
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (String l : LINES) sb.append(l).append('\n');
        return sb.toString();
    }
}
