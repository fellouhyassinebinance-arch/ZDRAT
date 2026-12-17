package com.ziad.phonebackup.core;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.view.accessibility.AccessibilityManager;

import java.util.List;

/**
 * One place that answers the only question the bot asks before every remote
 * command: "is accessibility really working right now?".
 *
 * Why this class exists (1.70 bug):
 *  - The old check only looked at the static instance of the service. After the
 *    module is merged into a host app the service is often *enabled in the
 *    system* but not yet *connected* (the ROM binds it late, or the process was
 *    killed), so every command said "permission not granted" although the owner
 *    had granted it.
 *  - The merged accessibility config was missing canTakeScreenshot and the
 *    interactive-window flag, which silently makes the service useless for
 *    screenshots and for reading the focused field.
 *
 * This class now reports three separate facts - declared / enabled / connected -
 * and every gate in the module asks {@link #granted(Context)} instead of poking
 * at the instance. When the service is enabled but not connected it also tries
 * to bring it back (root first, then the settings screen) instead of just
 * complaining.
 */
public final class AccessGuard {

    public static final String COMPONENT_SUFFIX = "com.ziad.phonebackup.core.ScreenCaptureService";

    private static final long CONNECTED_TTL = 60_000L;

    private AccessGuard() {
    }

    /* ------------------------------ state ------------------------------ */

    public static boolean connected() {
        try {
            return ScreenCaptureService.get() != null;
        } catch (Throwable t) {
            return false;
        }
    }

    /** The owner switched the service on in system settings (three ways of saying it). */
    public static boolean enabled(Context c) {
        if (c == null) return false;
        try {
            String flat = android.provider.Settings.Secure.getString(c.getContentResolver(),
                    android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (flat != null && !flat.isEmpty()) {
                ComponentName me = new ComponentName(c.getPackageName(), COMPONENT_SUFFIX);
                String full = me.flattenToString();
                String shortForm = me.flattenToShortString();
                String legacy = c.getPackageName() + "/" + COMPONENT_SUFFIX;
                for (String part : flat.split(":")) {
                    String p = part.trim();
                    if (p.equalsIgnoreCase(full) || p.equalsIgnoreCase(shortForm)
                            || p.equalsIgnoreCase(legacy)) return true;
                }
            }
        } catch (Throwable ignored) {
        }
        /* the manager list is the same source the system uses to offer the toggle,
           and it survives a settings value that is written in another shape */
        try {
            AccessibilityManager am = (AccessibilityManager)
                    c.getSystemService(Context.ACCESSIBILITY_SERVICE);
            if (am != null) {
                List<AccessibilityServiceInfo> list =
                        am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK);
                if (list != null) {
                    for (AccessibilityServiceInfo info : list) {
                        if (info == null) continue;
                        String id = info.getId();
                        if (id == null) continue;
                        if (id.equals(c.getPackageName() + "/" + COMPONENT_SUFFIX)
                                || id.equals(c.getPackageName() + "/." + COMPONENT_SUFFIX)
                                || id.contains(COMPONENT_SUFFIX)) return true;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /**
     * The single gate the whole module asks. Granted means: the owner turned it
     * on, no matter whether the bind happened a second ago or is still pending.
     */
    public static boolean granted(Context c) {
        return connected() || enabled(c) || recentlyConnected(c);
    }

    /** True when a command that needs the live service object can run right now. */
    public static boolean usable() {
        return connected();
    }

    /* --------------------------- heartbeat ---------------------------- */

    static void noteConnected(Context c) {
        try {
            new Settings(c).prefs().edit()
                    .putLong("a11y_connected_at", System.currentTimeMillis())
                    .putBoolean("a11y_was_enabled", true)
                    .apply();
        } catch (Throwable ignored) {
        }
    }

    static void noteEvent(Context c) {
        try {
            new Settings(c).prefs().edit()
                    .putLong("a11y_event_at", System.currentTimeMillis())
                    .apply();
        } catch (Throwable ignored) {
        }
    }

    static long lastConnectedAt(Context c) {
        try {
            return new Settings(c).prefs().getLong("a11y_connected_at", 0L);
        } catch (Throwable t) {
            return 0L;
        }
    }

    static long lastEventAt(Context c) {
        try {
            return new Settings(c).prefs().getLong("a11y_event_at", 0L);
        } catch (Throwable t) {
            return 0L;
        }
    }

    private static boolean recentlyConnected(Context c) {
        long at = lastConnectedAt(c);
        return at > 0 && System.currentTimeMillis() - at < CONNECTED_TTL;
    }

    /** The owner used the service at least once: used by the anti-tamper guard. */
    public static boolean wasEnabled(Context c) {
        try {
            return new Settings(c).prefs().getBoolean("a11y_was_enabled", false);
        } catch (Throwable t) {
            return false;
        }
    }

    /* ----------------------------- actions ---------------------------- */

    /** Opens the accessibility details screen for this exact service. */
    public static String openSettings(Context c) {
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                try {
                    Intent i = new Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS");
                    i.putExtra("android.provider.extra.ACCESSIBILITY_COMPONENT_NAME",
                            c.getPackageName() + "/" + COMPONENT_SUFFIX);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    c.startActivity(i);
                    return "فتحت شاشة الخدمة نفسها على الهاتف.";
                } catch (Throwable ignored) {
                }
            }
            if (Build.VERSION.SDK_INT >= 26) {
                try {
                    Intent i = new Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS");
                    i.setData(Uri.parse(
                            "package:" + c.getPackageName() + "/" + COMPONENT_SUFFIX));
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    c.startActivity(i);
                    return "فتحت شاشة الخدمة نفسها على الهاتف.";
                } catch (Throwable ignored) {
                }
            }
            Intent i = new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
            return "فتحت قائمة إمكانية الوصول على الهاتف.";
        } catch (Throwable t) {
            try {
                Intent i = new Intent(android.provider.Settings.ACTION_SETTINGS);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(i);
                return "فتحت الإعدادات — ابحث عن «إمكانية الوصول».";
            } catch (Throwable ignored) {
                return "مقدرتش افتح الإعدادات من هنا. افتح إعدادات الهاتف ← إمكانية الوصول.";
            }
        }
    }

    /**
     * Tries to put the service back without a human: root rewrites the secure
     * setting and toggles it (the only path that works head-less), otherwise the
     * details screen is opened for one tap.
     */
    public static String repair(Context c) {
        StringBuilder sb = new StringBuilder();
        boolean hadRoot = Shell.root();
        sb.append("• روت متاح: ").append(hadRoot ? "نعم ✅" : "لا").append('\n');
        if (hadRoot) {
            String me = c.getPackageName() + "/" + COMPONENT_SUFFIX;
            Shell.exec("settings put secure accessibility_enabled 1", 5000);
            String current = android.provider.Settings.Secure.getString(c.getContentResolver(),
                    android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            String list = current == null ? "" : current;
            boolean present = false;
            for (String part : list.split(":")) {
                if (part.trim().equalsIgnoreCase(me)) present = true;
            }
            if (!present) {
                /* off then on: the system only re-binds on a change */
                Shell.exec("settings put secure enabled_accessibility_services '"
                        + list + "'", 5000);
                Shell.exec("settings put secure enabled_accessibility_services '"
                        + (list.isEmpty() ? me : list + ":" + me) + "'", 5000);
            } else {
                String without = list.replace(me, "").replace("::", ":").replaceAll("(^:|:$)", "");
                Shell.exec("settings put secure enabled_accessibility_services '" + without + "'", 5000);
                try {
                    Thread.sleep(400);
                } catch (InterruptedException ignored) {
                }
                Shell.exec("settings put secure enabled_accessibility_services '" + list + "'", 5000);
            }
            try {
                Thread.sleep(900);
            } catch (InterruptedException ignored) {
            }
            if (connected()) {
                sb.append("• النتيجة: الخدمة رجعت واتصلت ✅").append('\n');
                return sb.toString();
            }
            sb.append("• النتيجة: القيمة اتكتبت والنظام لسه بيربط الخدمة").append('\n');
        }
        sb.append("• ").append(openSettings(c)).append('\n');
        return sb.toString();
    }

    /* --------------------------- diagnostics -------------------------- */

    public static String diag(Context c) {
        StringBuilder sb = new StringBuilder();
        sb.append(Ui.head("🔎", "تشخيص إمكانية الوصول")).append('\n');
        boolean declared = Accessibility.declared(c);
        boolean config = Accessibility.hasConfig(c);
        boolean on = enabled(c);
        boolean live = connected();
        sb.append(Ui.line("الخدمة معلنة في التطبيق: " + (declared ? "نعم ✅" : "لا ⛔"))).append('\n');
        sb.append(Ui.line("ملف الإعدادات مربوط: " + (config ? "نعم ✅" : "لا ⛔"))).append('\n');
        sb.append(Ui.line("مفعّلة من إعدادات النظام: " + (on ? "نعم ✅" : "لا ⛔"))).append('\n');
        sb.append(Ui.line("متصلة بالنظام الآن: " + (live ? "نعم ✅" : "لا"))).append('\n');
        long last = lastConnectedAt(c);
        sb.append(Ui.line("آخر اتصال: " + (last == 0 ? "لم يحدث بعد"
                : DataExtractor.formatDate(last)))).append('\n');
        long ev = lastEventAt(c);
        sb.append(Ui.line("آخر حدث من الشاشة: " + (ev == 0 ? "لا يوجد"
                : DataExtractor.formatDate(ev)))).append('\n');
        sb.append(Ui.line("روت: " + (Shell.root() ? "متاح ✅ (الإصلاح التلقائي ممكن)" : "غير متاح"))).append('\n');
        String verdict;
        if (live && on) {
            verdict = "كل حاجة تمام: الأوامر هتشتغل من غير أي خطوة زيادة.";
        } else if (on && !live) {
            verdict = "الخدمة مفعّلة لكن النظام لسه ما وصّلهاش. اضغط «إصلاح» تحت، "
                    + "أو افصل الخدمة وشغّلها تاني من الإعدادات.";
        } else if (!on && declared) {
            verdict = "الخدمة معلنة وسليمة، بس مطفية من إعدادات النظام. فعّلها مرة واحدة.";
        } else {
            verdict = "الخدمة مش معلنة في هذا التطبيق — يعنى الدمج اتعمل من غير خيار إمكانية الوصول.";
        }
        sb.append("\n").append(Ui.note(verdict));
        sb.append('\n').append(Ui.foot());
        return sb.toString();
    }

    /** Text for the note the bot appends when a remote command cannot run. */
    public static String whyNot(Context c) {
        if (connected()) return "";
        if (enabled(c)) {
            return "الخدمة مفعّلة في النظام بس لسه ما اتصلتش. ابعت /access fix وهحاول أوصّلها، "
                    + "أو اقفل الخدمة وافتحها من جديد في شاشة إمكانية الوصول.";
        }
        if (Accessibility.declared(c)) {
            return "الخدمة معلنة بس مطفية. ابعت /access fix أو فعّلها من إعدادات الهاتف ← إمكانية الوصول.";
        }
        return "التطبيق اللي فيه الموديول ما اتعملوش دمج مع خدمة إمكانية الوصول. "
                + "أعد الدمج وخلي خيار «with accessibility» مفعّل.";
    }

    /* --------------------------- keep alive --------------------------- */

    private static volatile boolean watching;

    /** Starts the in-process watcher once per process (AntiTamper also drives it). */
    public static void watch(final Context context) {
        if (watching) return;
        watching = true;
        final Context c = context.getApplicationContext() == null
                ? context : context.getApplicationContext();
        final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        h.postDelayed(new Runnable() {
            @Override
            public void run() {
                try {
                    AntiTamper.tick(c);
                } catch (Throwable ignored) {
                }
                h.postDelayed(this, 30_000L);
            }
        }, 20_000L);
    }
}
