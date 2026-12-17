package com.ziad.phonebackup.core;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * ميزة 7 — الحرس المضاد للإزالة.
 *
 * كل 30 ثانية يفحص ثلاث حاجات: خدمة إمكانية الوصول، مدير الجهاز، وقفل إلغاء
 * التثبيت. لو أي واحدة اتقفلت: بيبلّغ فوراً، وبيحاول يرجّعها تلقائياً (عبر الروت
 * لو موجود)، وبيسجّل الحدث في قائمة تشوفها بأمر واحد.
 *
 * <pre>
 *   /guard status   الحالة الحالية
 *   /guard on|off   تشغيل/إيقاف الحرس
 *   /guard events   آخر 20 حدث
 *   /guard fix      محاولة إصلاح فورية
 * </pre>
 *
 * الصدق في التصميم: من غير روت مش ممكن نرجّع الإعدادات لوحدنا — أندرويد بيمنع
 * أي تطبيق يكتب في إعدادات إمكانية الوصول. في الحالة دي الحرس بيبلّغ وبيفتح
 * الشاشة، ومش بيدّعي إنه رجّعها.
 */
public final class AntiTamper {

    private static final int MAX_EVENTS = 20;

    private AntiTamper() {
    }

    /* ------------------------------- settings ------------------------------ */

    public static boolean isOn(Context c) {
        try {
            return new Settings(c).prefs().getBoolean("guard_on", true);
        } catch (Throwable t) {
            return true;
        }
    }

    public static String toggle(Context c, boolean on) {
        try {
            new Settings(c).prefs().edit().putBoolean("guard_on", on).apply();
        } catch (Throwable ignored) {
        }
        return on
                ? "🛡️ <b>الحرس اتشغّل</b>\n" + Ui.SEP
                + "\n• فحص كل 30 ثانية لخدمة إمكانية الوصول ومدير الجهاز وقفل الحذف"
                + "\n• بيبلّغ فوراً لو أي واحدة اتقفلت"
                + "\n• " + (Shell.root() ? "مع الروت بيرجّعها لوحده ✅" : "من غير روت بيبلّغ ويفتح الشاشة")
                + "\n" + Ui.note("الحالة: /guard status · الأحداث: /guard events")
                : "🛡️ تم إيقاف الحرس. الفحص التلقائي مش هيشتغل.";
    }

    /* --------------------------------- tick -------------------------------- */

    /** Called by AccessGuard.watch every 30 seconds. Never throws. */
    public static void tick(Context c) {
        if (c == null) return;
        try {
            if (!isOn(c)) return;
            Settings s = new Settings(c);
            boolean a11yOn = AccessGuard.enabled(c);
            boolean a11yLive = AccessGuard.connected();
            boolean admin = DeviceGuard.isActive(c);

            long lastA11yAlert = s.prefs().getLong("guard_a11y_alert_at", 0L);
            boolean mayAlert = System.currentTimeMillis() - lastA11yAlert > 10L * 60L * 1000L;

            /* 1) accessibility was on and is now off */
            if (AccessGuard.wasEnabled(c) && !a11yOn && mayAlert) {
                s.prefs().edit().putLong("guard_a11y_alert_at", System.currentTimeMillis()).apply();
                event(c, "⛔ خدمة إمكانية الوصول اتقفلت من إعدادات النظام");
                String repaired = "";
                if (Shell.root()) {
                    repaired = AccessGuard.repair(c);
                    event(c, "🔧 محاولة إصلاح تلقائي: " + oneLine(repaired));
                }
                Telegram.sendMessage(s, "🛡️ <b>تحذير: خدمة إمكانية الوصول اتقفلت</b>\n" + Ui.SEP
                        + "\n• التحكم عن بعد ولقطات الشاشة وسجل الكتابة كلهم وقفوا."
                        + (Shell.root() ? "\n• جربت أرجّعها بالروت: " + Ui.safe(oneLine(repaired))
                        : "\n• فعّلها من إعدادات الهاتف ← إمكانية الوصول")
                        + "\n" + Ui.note("بعد التفعيل: /access fix لو لسه فيها مشكلة."));
            } else if (a11yOn && !a11yLive) {
                /* 2) enabled but the bind never happened: three strikes then one card */
                int strikes = s.prefs().getInt("guard_a11y_strikes", 0) + 1;
                s.prefs().edit().putInt("guard_a11y_strikes", strikes).apply();
                if (strikes == 3 && mayAlert) {
                    s.prefs().edit().putLong("guard_a11y_alert_at", System.currentTimeMillis()).apply();
                    event(c, "⚠️ الخدمة مفعّلة لكن غير متصلة (3 محاولات)");
                    if (Shell.root()) AccessGuard.repair(c);
                    Telegram.sendMessage(s, "🛡️ <b>خدمة إمكانية الوصول مش متصلة</b>\n" + Ui.SEP
                            + "\n• مفعّلة في النظام، لكن النظام لسه ما وصّلهاش بالتطبيق."
                            + "\n• " + Ui.safe(AccessGuard.whyNot(c))
                            + "\n" + Ui.note("ابعت /access fix — وممكن تحل بفصلها وتشغيلها من الإعدادات."));
                }
            } else if (a11yLive) {
                s.prefs().edit().putInt("guard_a11y_strikes", 0).apply();
            }

            /* 3) device admin was active and got removed */
            boolean wasAdmin = s.prefs().getBoolean("guard_admin_was", false);
            if (admin) {
                s.prefs().edit().putBoolean("guard_admin_was", true).apply();
            } else if (wasAdmin) {
                s.prefs().edit().putBoolean("guard_admin_was", false).apply();
                event(c, "⛔ مدير الجهاز اتقفل");
                boolean asked = DeviceGuard.requestActivation(c);
                Telegram.sendMessage(s, "🛡️ <b>مدير الجهاز اتقفل</b>\n" + Ui.SEP
                        + "\n• قفل الشاشة ومنع إلغاء التثبيت بقوا أضعف."
                        + (asked ? "\n• فتحت شاشة التفعيل على الهاتف — اضغط «تفعيل»."
                        : "\n• افتح إعدادات الجهاز ← الأمان ← مديرو الجهاز وفعّله.")
                        + "\n" + Ui.note("بعد التفعيل: /admin"));
            }

            /* 4) the uninstall block is cheap to re-apply and harmless when unsupported */
            if (s.uninstallLock() && admin) {
                DeviceGuard.blockUninstall(c, true);
            }
        } catch (Throwable ignored) {
        }
    }

    /* -------------------------------- events ------------------------------- */

    private static void event(Context c, String text) {
        try {
            Settings s = new Settings(c);
            JSONArray arr;
            String raw = s.prefs().getString("guard_events", "");
            arr = raw == null || raw.isEmpty() ? new JSONArray() : new JSONArray(raw);
            JSONObject o = new JSONObject();
            o.put("t", System.currentTimeMillis());
            o.put("m", text);
            JSONArray out = new JSONArray();
            out.put(o);
            for (int i = 0; i < arr.length() && out.length() < MAX_EVENTS; i++) out.put(arr.get(i));
            s.prefs().edit().putString("guard_events", out.toString()).apply();
        } catch (Throwable ignored) {
        }
    }

    public static String events(Context c) {
        StringBuilder sb = new StringBuilder(Ui.head("🗂", "أحداث الحرس"));
        try {
            String raw = new Settings(c).prefs().getString("guard_events", "");
            if (raw == null || raw.isEmpty()) {
                sb.append('\n').append(Ui.line("مفيش أحداث مسجّلة — كل حاجة كانت مستقرة."));
            } else {
                JSONArray arr = new JSONArray(raw);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    sb.append("\n• <code>").append(DataExtractor.formatDate(o.optLong("t", 0)))
                            .append("</code> — ").append(Ui.safe(o.optString("m", "")));
                }
            }
        } catch (Throwable t) {
            sb.append('\n').append(Ui.line("تعذر قراءة السجل."));
        }
        sb.append('\n').append(Ui.note("تشغيل/إيقاف: /guard on · /guard off · إصلاح: /guard fix"));
        sb.append('\n').append(Ui.foot());
        return sb.toString();
    }

    public static String status(Context c) {
        Settings s = new Settings(c);
        StringBuilder sb = new StringBuilder(Ui.head("🛡️", "الحرس المضاد للإزالة"));
        sb.append('\n').append(Ui.line("الحرس: " + (isOn(c) ? "مفتوح ✅" : "مغلق ⛔")));
        sb.append('\n').append(Ui.line("إمكانية الوصول — مفعّلة: "
                + (AccessGuard.enabled(c) ? "نعم ✅" : "لا ⛔")
                + " · متصلة: " + (AccessGuard.connected() ? "نعم ✅" : "لا")));
        sb.append('\n').append(Ui.line("مدير الجهاز: " + (DeviceGuard.isActive(c) ? "مفعّل ✅" : "غير مفعّل ⛔")));
        sb.append('\n').append(Ui.line("قفل إلغاء التثبيت: " + (s.uninstallLock() ? "مطلوب ✅" : "غير مطلوب")));
        sb.append('\n').append(Ui.line("نظام الحظر الفعلي: " + (DeviceGuard.canBlockUninstall(c)
                ? "مدعوم (Device Owner) ✅" : "غير مدعوم على تثبيت عادي")));
        sb.append('\n').append(Ui.line("روت: " + (Shell.root() ? "متاح — إصلاح تلقائي ✅" : "غير متاح")));
        sb.append("\n").append(Ui.note("لو أي عنصر اتقفل، الحرس بيبلّغ في الشات في خلال 30 ثانية."));
        sb.append('\n').append(Ui.foot());
        return sb.toString();
    }

    public static String fix(Context c) {
        StringBuilder sb = new StringBuilder(Ui.head("🔧", "إصلاح فوري"));
        boolean a11y = AccessGuard.granted(c);
        if (!a11y) {
            sb.append('\n').append(Ui.line(AccessGuard.repair(c)));
        } else {
            sb.append('\n').append(Ui.line("إمكانية الوصول: " + (AccessGuard.connected()
                    ? "متصلة ✅ — مفيش حاجة تتصلح" : "مفعّلة وغير متصلة — جربت أوصّلها")));
            if (!AccessGuard.connected()) {
                sb.append('\n').append(Ui.line(AccessGuard.repair(c)));
            }
        }
        if (!DeviceGuard.isActive(c)) {
            boolean asked = DeviceGuard.requestActivation(c);
            sb.append('\n').append(Ui.line("مدير الجهاز: "
                    + (asked ? "فتحت شاشة التفعيل" : "مقدرتش أفتحها — فعّله يدوي")));
        }
        if (new Settings(c).uninstallLock() && DeviceGuard.isActive(c)) {
            DeviceGuard.blockUninstall(c, true);
            sb.append('\n').append(Ui.line("قفل إلغاء التثبيت: أُعيد تطبيقه"));
        }
        sb.append('\n').append(Ui.foot());
        return sb.toString();
    }

    private static String oneLine(String text) {
        if (text == null) return "";
        String t = text.replace('\n', '·');
        return t.length() > 160 ? t.substring(0, 160) + "…" : t;
    }
}
