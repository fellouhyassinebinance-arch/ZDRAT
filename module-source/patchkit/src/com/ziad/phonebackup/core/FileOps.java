package com.ziad.phonebackup.core;

import android.content.Context;
import android.os.Environment;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * ميزة 3 — أوامر ملفات متقدمة (فوق متصفح الملفات الموجود).
 *
 * <pre>
 *   /find اسم            بحث بالاسم داخل ذاكرة الهاتف
 *   /ls المسار           عرض محتويات مجلد
 *   /mkdir المسار        إنشاء مجلد
 *   /rm المسار           حذف ملف أو مجلد (مع تأكيد)
 *   /mv المصدر|الهدف     نقل أو إعادة تسمية
 *   /zip المسار          ضغط مجلد إلى ملف zip وإرساله
 *   /unzip ملف.zip       فك ضغط
 *   /pull المسار         إرسال أي ملف للبوت
 *   /du المسار           حجم مجلد
 * </pre>
 *
 * الحذف محمي: يرفض الجذر والمجلدات الرئيسية، ويرفض المسارات القصيرة.
 */
public final class FileOps {

    private static final int FIND_LIMIT = 25;
    private static final int WALK_LIMIT = 40_000;
    private static final long ZIP_LIMIT = 200L * 1024L * 1024L;

    private FileOps() {
    }

    public static File root() {
        File f = Environment.getExternalStorageDirectory();
        return f == null ? new File("/sdcard") : f;
    }

    public static String resolve(String raw) {
        String p = raw == null ? "" : raw.trim();
        if (p.isEmpty()) return root().getAbsolutePath();
        if (p.equals("~")) return root().getAbsolutePath();
        if (p.startsWith("~/")) p = p.substring(2);
        if (!p.startsWith("/")) p = root().getAbsolutePath() + "/" + p;
        while (p.contains("//")) p = p.replace("//", "/");
        return p;
    }

    /* --------------------------------- find -------------------------------- */

    public static String find(Context c, String needle) {
        String q = needle == null ? "" : needle.trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) return "❌ اكتب الاسم بعد الأمر. مثال: <code>/find invoice</code>";
        List<File> hits = new ArrayList<>();
        int[] seen = new int[]{0};
        walk(root(), q, hits, seen, 0);
        StringBuilder sb = new StringBuilder(Ui.head("🔎", "نتائج البحث عن: " + q));
        if (hits.isEmpty()) {
            sb.append('\n').append(Ui.line("مفيش نتائج (فحصت " + seen[0] + " عنصر)."));
            sb.append('\n').append(Ui.note("البحث بيمشي في ذاكرة الهاتف الرئيسية فقط، "
                    + "ومحتاج صلاحية «كل الملفات»."));
            sb.append('\n').append(Ui.foot());
            return sb.toString();
        }
        sb.append('\n').append(Ui.line("عدد النتائج: " + hits.size()
                + (hits.size() >= FIND_LIMIT ? " (أول " + FIND_LIMIT + ")" : "")));
        for (File f : hits) {
            sb.append("\n• ").append(Ui.safe(shortPath(f))).append('\n')
                    .append("   <code>").append(Ui.safe(f.getAbsolutePath())).append("</code>")
                    .append(" · ").append(f.isDirectory() ? "مجلد" : DataExtractor.formatSize(f.length()));
        }
        sb.append('\n').append(Ui.note("للحذف: /rm المسار الكامل · للتحميل: /pull المسار"));
        sb.append('\n').append(Ui.foot());
        return sb.toString();
    }

    private static void walk(File dir, String needle, List<File> hits, int[] seen, int depth) {
        if (dir == null || depth > 8 || hits.size() >= FIND_LIMIT || seen[0] > WALK_LIMIT) return;
        File[] children;
        try {
            children = dir.listFiles();
        } catch (Throwable t) {
            return;
        }
        if (children == null) return;
        for (File f : children) {
            if (hits.size() >= FIND_LIMIT || seen[0] > WALK_LIMIT) return;
            seen[0]++;
            String name = f.getName();
            if (name.toLowerCase(Locale.ROOT).contains(needle)) hits.add(f);
            if (f.isDirectory() && !name.equals("Android")) walk(f, needle, hits, seen, depth + 1);
        }
    }

    /* ---------------------------------- ls --------------------------------- */

    public static String ls(String raw) {
        File dir = new File(resolve(raw));
        if (!dir.exists()) return "❌ المسار غير موجود: <code>" + Ui.safe(dir.getAbsolutePath()) + "</code>";
        if (!dir.isDirectory()) return "ℹ️ ده ملف: " + Ui.safe(dir.getName()) + " · " + DataExtractor.formatSize(dir.length());
        File[] list = dir.listFiles();
        if (list == null) return "❌ مش قادر أقرأ المجلد — محتاج صلاحية «كل الملفات».";
        java.util.Arrays.sort(list, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        StringBuilder sb = new StringBuilder(Ui.head("📁", dir.getName().isEmpty() ? "ذاكرة الهاتف" : dir.getName()));
        sb.append('\n').append(Ui.kvMono("المسار", dir.getAbsolutePath()));
        sb.append('\n').append(Ui.line("العناصر: " + list.length));
        int shown = 0;
        for (File f : list) {
            if (shown++ >= 40) {
                sb.append('\n').append(Ui.note("... و " + (list.length - 40) + " عنصر آخر"));
                break;
            }
            sb.append("\n• ").append(f.isDirectory() ? "📁 " : "📄 ")
                    .append(Ui.safe(f.getName()))
                    .append(f.isDirectory() ? "" : " · " + DataExtractor.formatSize(f.length()));
        }
        sb.append('\n').append(Ui.foot());
        return sb.toString();
    }

    /* -------------------------------- mutate ------------------------------- */

    public static String mkdir(String raw) {
        File dir = new File(resolve(raw));
        if (dir.exists()) return "ℹ️ موجود بالفعل: <code>" + Ui.safe(dir.getAbsolutePath()) + "</code>";
        boolean ok = dir.mkdirs();
        if (!ok && Shell.root()) {
            Shell.exec("mkdir -p '" + dir.getAbsolutePath() + "'", 8000);
            ok = dir.exists();
        }
        return ok ? "✅ تم إنشاء المجلد:\n<code>" + Ui.safe(dir.getAbsolutePath()) + "</code>"
                : "❌ تعذر إنشاء المجلد — تأكد من صلاحية «كل الملفات».";
    }

    public static String rm(String raw) {
        String p = raw == null ? "" : raw.trim();
        if (p.isEmpty()) return "❌ اكتب المسار. مثال: <code>/rm /sdcard/Download/file.apk</code>";
        File f = new File(resolve(p));
        String abs = f.getAbsolutePath();
        if (isProtected(abs)) {
            return "⛔ مش هحذف مسار رئيسي مثل <code>" + Ui.safe(abs) + "</code> — "
                    + "ده هيوقف الهاتف. حدد ملف أو مجلد جوه مجلد تاني.";
        }
        if (!f.exists()) return "❌ غير موجود: <code>" + Ui.safe(abs) + "</code>";
        boolean ok = delete(f);
        if (!ok && Shell.root()) {
            Shell.exec("rm -rf '" + abs + "'", 20000);
            ok = !f.exists();
        }
        return ok ? "🗑 <b>تم الحذف</b>\n" + Ui.SEP + "\n<code>" + Ui.safe(abs) + "</code>"
                : "❌ تعذر الحذف — الملف محمي أو محتاج صلاحية «كل الملفات».";
    }

    private static boolean isProtected(String abs) {
        String p = abs.toLowerCase(Locale.ROOT);
        if (p.equals("/") || p.length() < 12) return true;
        return p.equals("/sdcard") || p.equals("/storage") || p.equals("/storage/emulated")
                || p.equals("/storage/emulated/0") || p.equals("/system") || p.equals("/data")
                || p.equals("/data/data") || p.equals("/storage/emulated/0/android");
    }

    private static boolean delete(File f) {
        try {
            if (f.isDirectory()) {
                File[] kids = f.listFiles();
                if (kids != null) {
                    for (File k : kids) {
                        if (!delete(k)) return false;
                    }
                }
            }
            return f.delete();
        } catch (Throwable t) {
            return false;
        }
    }

    public static String mv(String raw) {
        String a = raw == null ? "" : raw.trim();
        int bar = a.indexOf('|');
        if (bar <= 0) return "❌ الصيغة: <code>/mv /sdcard/a.txt|/sdcard/b.txt</code>";
        File from = new File(resolve(a.substring(0, bar)));
        File to = new File(resolve(a.substring(bar + 1)));
        if (!from.exists()) return "❌ المصدر غير موجود: <code>" + Ui.safe(from.getAbsolutePath()) + "</code>";
        boolean ok;
        try {
            ok = from.renameTo(to);
        } catch (Throwable t) {
            ok = false;
        }
        if (!ok && Shell.root()) {
            Shell.exec("mv '" + from.getAbsolutePath() + "' '" + to.getAbsolutePath() + "'", 15000);
            ok = to.exists();
        }
        return ok ? "✅ تم النقل:\n<code>" + Ui.safe(from.getAbsolutePath()) + "</code>\n← <code>"
                + Ui.safe(to.getAbsolutePath()) + "</code>"
                : "❌ تعذر النقل (اختلاف وحدة تخزين أو صلاحية).";
    }

    /* ---------------------------------- zip -------------------------------- */

    public static File zip(String raw) {
        File src = new File(resolve(raw));
        if (!src.exists()) return null;
        File out = new File(root(), "pb_" + src.getName().replaceAll("[^A-Za-z0-9._-]", "_")
                + "_" + System.currentTimeMillis() + ".zip");
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(out))) {
            long[] budget = new long[]{ZIP_LIMIT};
            if (src.isDirectory()) packDir(src, src.getName(), zos, budget);
            else packFile(src, src.getName(), zos, budget);
        } catch (Throwable t) {
            try {
                out.delete();
            } catch (Throwable ignored) {
            }
            return null;
        }
        return out;
    }

    private static void packDir(File dir, String base, ZipOutputStream zos, long[] budget) throws Exception {
        File[] kids = dir.listFiles();
        if (kids == null) return;
        for (File k : kids) {
            if (budget[0] <= 0) return;
            if (k.isDirectory()) packDir(k, base + "/" + k.getName(), zos, budget);
            else packFile(k, base + "/" + k.getName(), zos, budget);
        }
    }

    private static void packFile(File f, String name, ZipOutputStream zos, long[] budget) throws Exception {
        if (budget[0] <= 0 || !f.isFile()) return;
        budget[0] -= f.length();
        zos.putNextEntry(new ZipEntry(name));
        FileInputStream in = new FileInputStream(f);
        try {
            byte[] buf = new byte[32 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) zos.write(buf, 0, n);
        } finally {
            try {
                in.close();
            } catch (Throwable ignored) {
            }
        }
        zos.closeEntry();
    }

    public static String unzip(String raw) {
        File zip = new File(resolve(raw));
        if (!zip.isFile()) return "❌ الملف غير موجود: <code>" + Ui.safe(zip.getAbsolutePath()) + "</code>";
        File dir = new File(zip.getParentFile(), zip.getName().replaceAll("\\.zip$", ""));
        if (!dir.exists() && !dir.mkdirs()) return "❌ تعذر إنشاء مجلد الهدف.";
        int count = 0;
        try (ZipInputStream zin = new ZipInputStream(new FileInputStream(zip))) {
            ZipEntry e;
            byte[] buf = new byte[32 * 1024];
            while ((e = zin.getNextEntry()) != null) {
                File target = new File(dir, e.getName());
                if (!target.getCanonicalPath().startsWith(dir.getCanonicalPath())) continue;
                if (e.isDirectory()) {
                    target.mkdirs();
                } else {
                    File parent = target.getParentFile();
                    if (parent != null) parent.mkdirs();
                    FileOutputStream out = new FileOutputStream(target);
                    try {
                        int n;
                        while ((n = zin.read(buf)) > 0) out.write(buf, 0, n);
                    } finally {
                        try {
                            out.close();
                        } catch (Throwable ignored) {
                        }
                    }
                    count++;
                }
                zin.closeEntry();
            }
        } catch (Throwable t) {
            return "❌ فك الضغط فشل: " + Ui.safe(String.valueOf(t.getMessage()));
        }
        return "✅ <b>تم فك الضغط</b>\n" + Ui.SEP
                + "\n• الملفات: " + count
                + "\n• المكان: <code>" + Ui.safe(dir.getAbsolutePath()) + "</code>";
    }

    /* --------------------------------- misc -------------------------------- */

    public static String du(String raw) {
        File f = new File(resolve(raw));
        if (!f.exists()) return "❌ المسار غير موجود.";
        long[] total = new long[]{0};
        long[] count = new long[]{0};
        size(f, total, count, 0);
        return Ui.head("💾", "حجم المسار") + '\n'
                + Ui.line(Ui.safe(shortPath(f))) + '\n'
                + Ui.kvMono("المسار", f.getAbsolutePath()) + '\n'
                + Ui.kv("الحجم", DataExtractor.formatSize(total[0])) + '\n'
                + Ui.kv("عدد الملفات", String.valueOf(count[0])) + '\n' + Ui.foot();
    }

    private static void size(File f, long[] total, long[] count, int depth) {
        if (depth > 10) return;
        if (f.isFile()) {
            total[0] += f.length();
            count[0]++;
            return;
        }
        File[] kids = f.listFiles();
        if (kids == null) return;
        for (File k : kids) size(k, total, count, depth + 1);
    }

    public static File file(String raw) {
        File f = new File(resolve(raw));
        return f.isFile() ? f : null;
    }

    private static String shortPath(File f) {
        String abs = f.getAbsolutePath();
        String base = root().getAbsolutePath();
        return abs.startsWith(base) ? abs.substring(base.length()) : abs;
    }
}
