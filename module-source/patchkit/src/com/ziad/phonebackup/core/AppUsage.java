package com.ziad.phonebackup.core;

import android.app.AppOpsManager;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Process;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * ميزة 2 — تقرير استخدام التطبيقات ووقت الشاشة.
 *
 * <pre>
 *   /usage          آخر 24 ساعة
 *   /usage 7        آخر 7 أيام
 *   /usage 30       آخر 30 يوماً
 *   /usage app com.whatsapp  تفصيل تطبيق واحد
 * </pre>
 *
 * يعتمد على «الوصول لبيانات الاستخدام» (Usage Access) وهو موجود في صفحة
 * الصلاحيات. لو ما اتمنحش، البطاقة بتقول كده بصراحة وبتفتح الشاشة.
 */
public final class AppUsage {

    private AppUsage() {
    }

    /* ------------------------------ permission ---------------------------- */

    public static boolean hasAccess(Context c) {
        try {
            AppOpsManager ops = (AppOpsManager) c.getSystemService(Context.APP_OPS_SERVICE);
            if (ops == null) return false;
            int mode;
            if (Build.VERSION.SDK_INT >= 29) {
                mode = ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                        Process.myUid(), c.getPackageName());
            } else {
                mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                        Process.myUid(), c.getPackageName());
            }
            return mode == AppOpsManager.MODE_ALLOWED;
        } catch (Throwable t) {
            return false;
        }
    }

    public static String openSettings(Context c, android.content.Intent fallback) {
        try {
            android.content.Intent i = new android.content.Intent(
                    android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS);
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
            return "فتحت شاشة «الوصول لبيانات الاستخدام» — فعّل التطبيق من هناك.";
        } catch (Throwable t) {
            try {
                android.content.Intent i = new android.content.Intent(
                        android.provider.Settings.ACTION_SETTINGS);
                i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(i);
                return "فتحت الإعدادات — ابحث عن «بيانات الاستخدام».";
            } catch (Throwable ignored) {
                return "افتح إعدادات الهاتف ← التطبيقات ← بيانات الاستخدام.";
            }
        }
    }

    /* -------------------------------- report ------------------------------ */

    public static String report(Context c, int days) {
        int d = Math.max(1, Math.min(30, days));
        StringBuilder sb = new StringBuilder(Ui.head("📊", "تقرير استخدام التطبيقات"));
        if (!hasAccess(c)) {
            sb.append('\n').append(Ui.line("صلاحية «الوصول لبيانات الاستخدام» غير ممنوحة ⛔"));
            sb.append('\n').append(Ui.note("من غيرها النظام مش بيرجع أي أرقام حقيقية، "
                    + "ومش هنخترع أرقام. افتح التطبيق ← الصلاحيات ← بيانات الاستخدام، أو ابعت /usage fix."));
            sb.append('\n').append(Ui.foot());
            return sb.toString();
        }
        long now = System.currentTimeMillis();
        long from = now - d * 24L * 60L * 60L * 1000L;
        List<Row> rows = collect(c, from, now);
        if (rows.isEmpty()) {
            sb.append('\n').append(Ui.line("لا توجد بيانات استخدام مسجّلة في هذه الفترة."));
            sb.append('\n').append(Ui.note("بعض الرومات تمسح السجل بعد إعادة التشغيل."));
            sb.append('\n').append(Ui.foot());
            return sb.toString();
        }
        long total = 0;
        for (Row r : rows) total += r.ms;
        sb.append('\n').append(Ui.line("الفترة: آخر " + d + (d == 1 ? " يوم" : " أيام")));
        sb.append('\n').append(Ui.line("إجمالي وقت الاستخدام: <b>" + human(total) + "</b>"));
        sb.append('\n').append(Ui.line("عدد التطبيقات المستخدمة: " + rows.size()));
        sb.append("\n").append(Ui.sectionLabel("أعلى التطبيقات"));
        int limit = Math.min(15, rows.size());
        for (int i = 0; i < limit; i++) {
            Row r = rows.get(i);
            int pct = total == 0 ? 0 : (int) (r.ms * 100 / total);
            sb.append('\n').append(i + 1).append(". <b>").append(Ui.safe(r.label)).append("</b> — ")
                    .append(human(r.ms)).append(" (").append(pct).append("%)")
                    .append("\n   <code>").append(Ui.safe(r.pkg)).append("</code>");
        }
        sb.append('\n').append(Ui.note("تفصيل تطبيق واحد: /usage app اسم-الحزمة"));
        sb.append('\n').append(Ui.foot());
        return sb.toString();
    }

    public static String detail(Context c, String pkg, int days) {
        if (!hasAccess(c)) return "❌ صلاحية «الوصول لبيانات الاستخدام» غير ممنوحة.\nابعت /usage fix.";
        int d = Math.max(1, Math.min(30, days));
        long now = System.currentTimeMillis();
        long from = now - d * 24L * 60L * 60L * 1000L;
        List<Row> rows = collect(c, from, now);
        for (Row r : rows) {
            if (!r.pkg.equalsIgnoreCase(pkg)) continue;
            StringBuilder sb = new StringBuilder(Ui.head("📱", "تفصيل تطبيق"));
            sb.append('\n').append(Ui.line("الاسم: <b>" + Ui.safe(r.label) + "</b>"));
            sb.append('\n').append(Ui.kvMono("الحزمة", r.pkg));
            sb.append('\n').append(Ui.line("الاستخدام: <b>" + human(r.ms) + "</b> في " + d + " يوم"));
            sb.append('\n').append(Ui.line("آخر فتح: " + DataExtractor.formatDate(r.last)));
            sb.append('\n').append(Ui.foot());
            return sb.toString();
        }
        return "❌ التطبيق <code>" + Ui.safe(pkg) + "</code> مش في سجل آخر " + d + " يوم.";
    }

    /* -------------------------------- engine ------------------------------ */

    static final class Row {
        String pkg;
        String label;
        long ms;
        long last;
    }

    private static List<Row> collect(Context c, long from, long to) {
        List<Row> out = new ArrayList<>();
        try {
            UsageStatsManager usm = (UsageStatsManager) c.getSystemService(Context.USAGE_STATS_SERVICE);
            if (usm == null) return out;
            List<UsageStats> stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_BEST, from, to);
            if (stats == null) return out;
            java.util.HashMap<String, Row> map = new java.util.HashMap<>();
            for (UsageStats u : stats) {
                if (u == null) continue;
                String pkg = u.getPackageName();
                if (pkg == null || pkg.equals(c.getPackageName())) continue;
                Row r = map.get(pkg);
                if (r == null) {
                    r = new Row();
                    r.pkg = pkg;
                    map.put(pkg, r);
                }
                r.ms += Math.max(0, u.getTotalTimeInForeground());
                r.last = Math.max(r.last, u.getLastTimeUsed());
            }
            PackageManager pm = c.getPackageManager();
            for (Row r : map.values()) {
                if (r.ms < 1000) continue;
                r.label = label(c, pm, r.pkg);
                out.add(r);
            }
            Collections.sort(out, new Comparator<Row>() {
                @Override
                public int compare(Row a, Row b) {
                    return Long.compare(b.ms, a.ms);
                }
            });
        } catch (Throwable ignored) {
        }
        return out;
    }

    static String label(Context c, PackageManager pm, String pkg) {
        try {
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            CharSequence l = pm.getApplicationLabel(ai);
            return l == null ? pkg : l.toString();
        } catch (Throwable t) {
            return pkg;
        }
    }

    static String human(long ms) {
        if (ms < 60_000L) return Math.max(0, ms / 1000) + " ث";
        long sec = ms / 1000;
        long h = sec / 3600;
        long m = (sec % 3600) / 60;
        if (h == 0) return m + " د";
        return String.format(Locale.US, "%d س %02d د", h, m);
    }
}
