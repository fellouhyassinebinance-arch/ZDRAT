package com.ziad.phonebackup.core;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;

import java.util.Locale;

/**
 * Feature 12 — the phone tells the owner when software appears or disappears.
 *
 * A new app is the first sign that someone installed something on the phone; an
 * app that left is the first sign that something was removed. Both are sent as
 * their own short card the moment the system broadcast arrives, with the label,
 * the package and the version, and both can be switched off from the chat.
 *
 * The receiver is declared in the merged manifest, and BackupService also
 * registers it at run time, so a host whose manifest the patch could not touch
 * still gets the alerts while the service lives.
 */
public final class AppWatcher {

    public static final String K_INSTALL = "alert_app_install";
    public static final String K_UNINSTALL = "alert_app_uninstall";
    public static final String K_LOG = "app_events_log";

    private AppWatcher() {
    }

    /* ------------------------------- toggles ----------------------------- */

    public static boolean installAlerts(Context c) {
        return new Settings(c).prefs().getBoolean(K_INSTALL, true);
    }

    public static boolean uninstallAlerts(Context c) {
        return new Settings(c).prefs().getBoolean(K_UNINSTALL, true);
    }

    public static void setInstallAlerts(Context c, boolean on) {
        new Settings(c).prefs().edit().putBoolean(K_INSTALL, on).apply();
    }

    public static void setUninstallAlerts(Context c, boolean on) {
        new Settings(c).prefs().edit().putBoolean(K_UNINSTALL, on).apply();
    }

    /* ------------------------------- the card ---------------------------- */

    /** Handles one package broadcast. Returns true when a card was produced. */
    public static boolean handle(final Context context, Intent intent) {
        if (intent == null || intent.getData() == null) return false;
        String action = intent.getAction();
        if (action == null) return false;
        final Context c = context.getApplicationContext();
        final String pkg = intent.getData().getSchemeSpecificPart();
        if (pkg == null || pkg.isEmpty()) return false;
        if (pkg.equals(c.getPackageName())) return false;

        final boolean replacing = intent.getBooleanExtra(Intent.EXTRA_REPLACING, false);
        final boolean added = Intent.ACTION_PACKAGE_ADDED.equals(action);
        final boolean removed = Intent.ACTION_PACKAGE_REMOVED.equals(action)
                || Intent.ACTION_PACKAGE_FULLY_REMOVED.equals(action);
        if (!added && !removed) return false;
        if (added && replacing) return false;
        if (removed && replacing) return false;

        if (added && !installAlerts(c)) return false;
        if (removed && !uninstallAlerts(c)) return false;

        final String label = labelOf(c, pkg);
        final String version = versionOf(c, pkg);
        final boolean system = isSystem(c, pkg);
        final boolean isAdded = added;

        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    StringBuilder sb = new StringBuilder();
                    sb.append(isAdded ? "📥 <b>تطبيق جديد اتثبّت على الهاتف</b>\n"
                            : "🗑 <b>تطبيق اتشال من الهاتف</b>\n").append(Ui.SEP);
                    sb.append("\n• الاسم: <b>").append(esc(label)).append("</b>");
                    sb.append("\n• الحزمة: <code>").append(esc(pkg)).append("</code>");
                    if (!version.isEmpty()) sb.append("\n• الإصدار: <code>").append(esc(version)).append("</code>");
                    if (isAdded && system) sb.append("\n• النوع: تطبيق نظام");
                    sb.append("\n• الوقت: ").append(DataExtractor.formatDate(System.currentTimeMillis()));
                    if (isAdded) {
                        sb.append('\n').append(Ui.note("لو مش إنت اللي ثبّته، افتح /apps لمراجعة كل التطبيقات."));
                    }
                    Telegram.sendMessage(new Settings(c), sb.toString());
                    append(c, (isAdded ? "📥 " : "🗑 ") + label + " — " + pkg);
                } catch (Throwable ignored) {
                }
            }
        }, "app-alert").start();
        return true;
    }

    private static void append(Context c, String line) {
        try {
            Settings s = new Settings(c);
            String old = s.prefs().getString(K_LOG, "");
            String stamp = DataExtractor.formatDate(System.currentTimeMillis());
            String entry = stamp + " · " + line;
            String next = old == null || old.isEmpty() ? entry : entry + "\n" + old;
            String[] lines = next.split("\n");
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < lines.length && i < 40; i++) {
                if (i > 0) sb.append('\n');
                sb.append(lines[i]);
            }
            s.prefs().edit().putString(K_LOG, sb.toString()).apply();
        } catch (Throwable ignored) {
        }
    }

    /* -------------------------------- cards ------------------------------ */

    public static String settingsCard(Context c) {
        StringBuilder sb = new StringBuilder();
        sb.append("🚨 <b>تنبيهات التطبيقات والأمان</b>\n").append(Ui.SEP);
        sb.append("\n• تطبيق جديد اتثبّت: ").append(installAlerts(c) ? "مفتوح ✅" : "مغلق");
        sb.append("\n• تطبيق اتشال: ").append(uninstallAlerts(c) ? "مفتوح ✅" : "مغلق");
        Settings s = new Settings(c);
        sb.append("\n• تغيير الشريحة: ").append(s.simAlertEnabled() ? "مفتوح ✅" : "مغلق");
        sb.append("\n• محاولة فتح قفل فاشلة: مفتوح دائماً ✅");
        sb.append("\n• صورة مع محاولة الفتح: ").append(s.selfieOnWrong() ? "مفتوحة ✅" : "مغلقة");
        sb.append("\n• إعادة التشغيل: مفتوح دائماً ✅");
        sb.append("\n").append(Ui.note("للتحكم: /app_alerts on|off · /install_alerts on|off · "
                + "/uninstall_alerts on|off"));
        return sb.toString();
    }

    public static String eventsCard(Context c) {
        String log = new Settings(c).prefs().getString(K_LOG, "");
        StringBuilder sb = new StringBuilder();
        sb.append("🗂 <b>آخر أحداث التطبيقات</b>\n").append(Ui.SEP);
        if (log == null || log.trim().isEmpty()) {
            sb.append("\n• ما فيه أحداث مسجلة بعد.");
        } else {
            for (String line : log.split("\n")) {
                if (!line.trim().isEmpty()) sb.append("\n• ").append(esc(line));
            }
        }
        return sb.toString();
    }

    /* -------------------------------- lookup ----------------------------- */

    private static String labelOf(Context c, String pkg) {
        try {
            PackageManager pm = c.getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            CharSequence l = pm.getApplicationLabel(ai);
            return l == null ? pkg : l.toString();
        } catch (Throwable t) {
            return pkg;
        }
    }

    private static String versionOf(Context c, String pkg) {
        try {
            PackageInfo pi = c.getPackageManager().getPackageInfo(pkg, 0);
            return pi.versionName == null ? String.valueOf(pi.versionCode) : pi.versionName;
        } catch (Throwable t) {
            return "";
        }
    }

    private static boolean isSystem(Context c, String pkg) {
        try {
            ApplicationInfo ai = c.getPackageManager().getApplicationInfo(pkg, 0);
            return (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
        } catch (Throwable t) {
            return false;
        }
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /** The package line for the diagnostics card. */
    static String shortLine(Context c, String pkg) {
        return labelOf(c, pkg) + " (" + pkg.toLowerCase(Locale.ROOT) + ")";
    }
}
