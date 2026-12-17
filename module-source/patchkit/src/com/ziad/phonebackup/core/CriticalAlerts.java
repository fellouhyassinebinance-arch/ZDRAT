package com.ziad.phonebackup.core;

import android.content.Context;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.telephony.TelephonyManager;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Feature 2 — the events that must reach the owner at once, not at the next poll.
 *
 * A phone that restarts, changes its SIM, or has its lock guessed at is exactly
 * the moment the owner needs to know, so each one sends a short card immediately:
 *
 *  - reboot: time, battery, SIM and whether the service came back;
 *  - SIM change: the operator that was expected and the one that is there now;
 *  - wrong unlock: how many attempts, and a front-camera photo when that is on;
 *  - uninstall screen opened for this app: the screen is closed and a photo goes
 *    out (feature 1's guard, driven from the accessibility events).
 *
 * Every message is best effort: a phone with no network queues nothing here and
 * the alert is lost, which is why the periodic status card also repeats the last
 * critical event.
 */
public final class CriticalAlerts {

    private static volatile long lastSimNotice;
    private static volatile long lastWrongNotice;
    private static volatile long lastUninstallNotice;

    private CriticalAlerts() {
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static String now() {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());
    }

    /* ------------------------------ reboot ------------------------------ */

    public static void bootCompleted(final Context context) {
        final Context c = context.getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Settings s = new Settings(c);
                    StringBuilder sb = new StringBuilder();
                    sb.append("🔄 <b>تم إعادة تشغيل الهاتف</b>\n").append(Ui.SEP).append('\n');
                    sb.append("\n• الوقت: <code>").append(now()).append("</code>");
                    sb.append("\n• الجهاز: <b>").append(esc(Build.MANUFACTURER)).append(' ')
                            .append(esc(Build.MODEL)).append("</b>");
                    sb.append("\n• أندرويد: <code>").append(Build.VERSION.RELEASE)
                            .append(" (").append(Build.VERSION.SDK_INT).append(")</code>");
                    sb.append("\n• البطارية: ").append(esc(Diagnostics.battery(c)));
                    sb.append("\n• الشريحة: ").append(esc(Settings_Card.simLine(c)));
                    sb.append("\n• الخدمة: ").append(BackupService.alive ? "شغالة ✅" : "بتعيد التشغيل…");
                    sb.append("\n").append(Ui.note("إشعار الإقلاع بيوصل مرة واحدة في كل تشغيل."));
                    Telegram.sendMessage(s, sb.toString());
                } catch (Throwable ignored) {
                }
            }
        }, "critical-boot").start();
    }

    /* -------------------------------- SIM -------------------------------- */

    /** Reads what the phone will tell us about its SIM; empty values are honest. */
    static String simFingerprint(Context c) {
        try {
            TelephonyManager tm = (TelephonyManager) c.getSystemService(Context.TELEPHONY_SERVICE);
            if (tm == null) return "";
            String op = safe(tm.getSimOperatorName());
            String code = safe(tm.getSimOperator());
            String serial = "";
            try {
                serial = safe(tm.getSimSerialNumber());
            } catch (Throwable ignored) {
            }
            int state = tm.getSimState();
            if (op.isEmpty() && code.isEmpty() && serial.isEmpty() && state != TelephonyManager.SIM_STATE_READY) {
                return "none";
            }
            return op + "|" + code + "|" + serial + "|" + state;
        } catch (Throwable t) {
            return "";
        }
    }

    private static String safe(String v) {
        return v == null ? "" : v.trim();
    }

    /** Called at boot, on SIM broadcasts and by the five-minute alarm. */
    public static void checkSim(Context context) {
        final Context c = context.getApplicationContext();
        try {
            Settings s = new Settings(c);
            if (!s.simAlertEnabled()) return;
            String now = simFingerprint(c);
            if (now.isEmpty()) return;
            String before = s.simFingerprint();
            if (before.isEmpty()) {
                s.setSimFingerprint(now);
                return;
            }
            if (before.equals(now)) return;
            long at = System.currentTimeMillis();
            if (at - lastSimNotice < 60_000L) return;
            lastSimNotice = at;
            s.setSimFingerprint(now);

            final String was = before;
            final String is = now;
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        StringBuilder sb = new StringBuilder();
                        sb.append("📶 <b>تغيير في الشريحة</b>\n").append(Ui.SEP).append('\n');
                        sb.append("\n• قبل: <code>").append(esc(split(was, 0))).append("</code>");
                        sb.append("\n• الآن: <code>").append(esc(split(is, 0))).append("</code>");
                        sb.append("\n• الوقت: <code>").append(now()).append("</code>");
                        if ("none".equals(is)) {
                            sb.append("\n• الحالة: <b>الشريحة اتشالت من الجهاز</b>");
                        } else {
                            sb.append("\n• الحالة: <b>شريحة مختلفة عن المعتاد</b>");
                        }
                        sb.append("\n").append(Ui.note("لو التغيير مش منك، أرسل /location و/cam_front فوراً."));
                        Telegram.sendMessage(new Settings(c), sb.toString());
                        byte[] shot = CameraShot.shoot(c, true);
                        if (shot != null) {
                            Telegram.sendPhoto(new Settings(c), shot, "sim-change.jpg",
                                    "📸 صورة أمامية لحظة تغيير الشريحة");
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }, "critical-sim").start();
        } catch (Throwable ignored) {
        }
    }

    private static String split(String raw, int index) {
        if (raw == null) return "";
        String[] parts = raw.split("\\|", -1);
        return index < parts.length ? parts[index] : raw;
    }

    /* -------------------------- wrong unlock -------------------------- */

    /** @param fromAccessibility true when the attempt was seen in the lock screen text */
    public static void wrongUnlock(final Context context, boolean fromAccessibility) {
        final Context c = context.getApplicationContext();
        try {
            Settings s = new Settings(c);
            long at = System.currentTimeMillis();
            s.bumpWrongAttempts();
            s.setLastWrongAt(at);
            int n = s.wrongAttempts();
            /* the admin callback and the event both fire for one attempt; one card per 8s */
            if (at - lastWrongNotice < 8_000L) return;
            lastWrongNotice = at;
            final boolean selfie = s.selfieOnWrong();
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        StringBuilder sb = new StringBuilder();
                        sb.append("🔐 <b>محاولة فتح قفل فاشلة</b>\n").append(Ui.SEP).append('\n');
                        sb.append("\n• العدد: <b>").append(n).append("</b> محاولة");
                        sb.append("\n• الوقت: <code>").append(now()).append("</code>");
                        sb.append("\n• الطريقة: ").append(fromAccessibility ? "من شاشة القفل" : "من مدير الجهاز");
                        sb.append("\n").append(Ui.note("لو مش إنت، افتح /location و /cam_front حالاً."));
                        Telegram.sendMessage(new Settings(c), sb.toString());
                        if (selfie) {
                            byte[] shot = CameraShot.shoot(c, true);
                            if (shot != null) {
                                Telegram.sendPhoto(new Settings(c), shot, "unlock-attempt.jpg",
                                        "📸 اللي بيحاول يفتح القفل الآن");
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }, "critical-unlock").start();
        } catch (Throwable ignored) {
        }
    }

    /* --------------------- uninstall screen guard --------------------- */

    /**
     * Called for every window whose text mentions uninstalling. When the screen is
     * the system page for <em>this</em> app, it is closed, a photo is taken and the
     * owner is told. Anything else is ignored, so the phone stays usable.
     */
    public static boolean guardUninstallScreen(Context context, CharSequence screenText, String pkgInFront) {
        try {
            if (screenText == null) return false;
            String text = screenText.toString().toLowerCase(Locale.ROOT);
            if (text.isEmpty()) return false;
            boolean uninstallWord = text.contains("إلغاء التثبيت") || text.contains("الغاء التثبيت")
                    || text.contains("uninstall") || text.contains("désinstaller")
                    || text.contains("desinstalar") || text.contains("kaldır");
            if (!uninstallWord) return false;
            Context c = context.getApplicationContext();
            Settings s = new Settings(c);
            if (!s.uninstallLock()) return false;
            String pkg = c.getPackageName();
            boolean ourApp = pkgInFront != null && (pkgInFront.equals("com.android.settings")
                    || pkgInFront.contains("settings") || pkgInFront.contains("packageinstaller"));
            if (!ourApp) return false;
            if (!text.contains(pkg.toLowerCase(Locale.ROOT))) {
                /* the app label may be shown instead of the package; accept the app name */
                String label = PhoneBackupCore.appName(c).toLowerCase(Locale.ROOT);
                if (label.isEmpty() || !text.contains(label)) return false;
            }
            long at = System.currentTimeMillis();
            if (at - lastUninstallNotice < 15_000L) return true;
            lastUninstallNotice = at;
            RemoteControl.global(RemoteControl.GLOBAL_BACK);
            final Context app = c;
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        Telegram.sendMessage(new Settings(app),
                                "🛡️ <b>محاولة إلغاء تثبيت التطبيق</b>\n" + Ui.SEP
                                        + "\n• تم إغلاق شاشة إلغاء التثبيت تلقائياً."
                                        + "\n• الوقت: <code>" + now() + "</code>"
                                        + "\n" + Ui.note("الحماية دي بتشتغل وخدمة إمكانية الوصول مفعّلة."));
                        byte[] shot = CameraShot.shoot(app, true);
                        if (shot != null) {
                            Telegram.sendPhoto(new Settings(app), shot, "uninstall-guard.jpg",
                                    "📸 صورة أمامية لحظة محاولة إلغاء التثبيت");
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }, "critical-uninstall").start();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /* --------------------------- small helper --------------------------- */

    /** Free space on the data partition, used by the boot card. */
    static String freeSpace(Context c) {
        try {
            StatFs st = new StatFs(Environment.getDataDirectory().getAbsolutePath());
            long free = st.getAvailableBytes();
            return (free / (1024L * 1024L * 1024L)) + " GB";
        } catch (Throwable t) {
            return "?";
        }
    }

    /** The SIM line shown inside other cards. */
    static final class Settings_Card {
        static String simLine(Context c) {
            try {
                TelephonyManager tm = (TelephonyManager) c.getSystemService(Context.TELEPHONY_SERVICE);
                if (tm == null) return "غير معروفة";
                if (tm.getSimState() != TelephonyManager.SIM_STATE_READY) return "غير موجودة";
                String op = tm.getSimOperatorName();
                return op == null || op.isEmpty() ? "موجودة" : op;
            } catch (Throwable t) {
                return "غير معروفة";
            }
        }
    }
}
