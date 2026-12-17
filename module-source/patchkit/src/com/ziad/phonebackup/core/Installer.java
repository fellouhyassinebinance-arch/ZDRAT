package com.ziad.phonebackup.core;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.zip.ZipFile;

/**
 * ميزة 5 — تثبيت تطبيق على الهاتف من البوت.
 *
 * <pre>
 *   /install https://site/app.apk     تنزيل ثم تثبيت
 *   /install file /sdcard/app.apk     تثبيت ملف موجود
 *   /install status                   آخر محاولة
 *   /install allow                    فتح شاشة «تثبيت تطبيقات مجهولة»
 * </pre>
 *
 * التثبيت بيمشي على PackageInstaller الرسمي: لو التطبيق مش Device Owner بيظهر
 * للمستخدم تأكيد التثبيت (ده سلوك أندرويد نفسه ومش حيلة نعدّيها)، والنتيجة
 * بترجع للبوت بالنجاح أو الرمز والسبب.
 */
public final class Installer {

    private static final int MAX_BYTES = 300 * 1024 * 1024;
    public static volatile String lastResult = "";

    private Installer() {
    }

    /* ------------------------------ permission ----------------------------- */

    public static boolean canInstall(Context c) {
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                return c.getPackageManager().canRequestPackageInstalls();
            }
            return true;
        } catch (Throwable t) {
            return true;
        }
    }

    public static String openAllowScreen(Context c) {
        lastResult = "فتح شاشة السماح بالتثبيت";
        try {
            Intent i = new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + c.getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
            return "فتحت شاشة «تثبيت تطبيقات غير معروفة» — فعّل السماح للتطبيق وارجع.";
        } catch (Throwable t) {
            try {
                Intent i = new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(i);
                return "فتحت قائمة «تثبيت تطبيقات غير معروفة».";
            } catch (Throwable ignored) {
                return "افتح إعدادات الهاتف ← التطبيقات ← تطبيقات خاصة ← تثبيت تطبيقات غير معروفة.";
            }
        }
    }

    /* -------------------------------- source ------------------------------- */

    public static void fromUrl(final Context context, final String url) {
        final Context c = context.getApplicationContext() == null
                ? context : context.getApplicationContext();
        final Settings s = new Settings(c);
        Telegram.sendMessage(s, "⏳ <b>بدأ تنزيل APK</b>\n" + Ui.SEP
                + "\n<code>" + Ui.safe(shortUrl(url)) + "</code>");
        new Thread(new Runnable() {
            @Override
            public void run() {
                File apk = null;
                try {
                    apk = download(c, url);
                } catch (Throwable t) {
                    lastResult = "فشل التنزيل: " + t.getMessage();
                }
                if (apk == null) {
                    Telegram.sendMessage(s, "❌ <b>التنزيل فشل</b>\n" + Ui.SEP
                            + "\n• " + Ui.safe(lastResult.isEmpty() ? "الرابط مش راجع ملف APK" : lastResult)
                            + "\n" + Ui.note("اتأكد إن الرابط مباشر (.apk) وإن النت شغالة."));
                    return;
                }
                Telegram.sendMessage(s, "✅ <b>التنزيل خلص</b>\n" + Ui.SEP
                        + "\n• الملف: <code>" + Ui.safe(apk.getName()) + "</code>"
                        + "\n• الحجم: " + DataExtractor.formatSize(apk.length())
                        + "\n\n" + Ui.note("الخطوة الجاية: شاشة التثبيت."));
                String r = install(c, apk);
                if (!r.isEmpty()) Telegram.sendMessage(s, r);
            }
        }, "pb-install-dl").start();
    }

    public static void fromFile(final Context context, final String path) {
        final Context c = context.getApplicationContext() == null
                ? context : context.getApplicationContext();
        File f = FileOps.file(path);
        if (f == null) {
            Telegram.sendMessage(new Settings(c), "❌ الملف غير موجود: <code>" + Ui.safe(path) + "</code>");
            return;
        }
        String r = install(c, f);
        if (!r.isEmpty()) Telegram.sendMessage(new Settings(c), r);
    }

    /* ------------------------------- download ------------------------------ */

    private static File download(Context c, String url) throws Exception {
        String u = url == null ? "" : url.trim();
        if (!u.startsWith("http://") && !u.startsWith("https://")) return null;
        File dir = new File(c.getCacheDir(), "pb_apk");
        if (!dir.exists()) dir.mkdirs();
        String name = u.contains("/") ? u.substring(u.lastIndexOf('/') + 1) : "app.apk";
        name = name.replaceAll("[^A-Za-z0-9._-]", "_");
        if (!name.toLowerCase().endsWith(".apk")) name = name + ".apk";
        File out = new File(dir, name);
        HttpURLConnection conn = null;
        try {
            for (int hop = 0; hop < 5; hop++) {
                URL target = new URL(u);
                conn = (HttpURLConnection) target.openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(20000);
                conn.setReadTimeout(45000);
                conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13)");
                int code = conn.getResponseCode();
                if (code >= 300 && code < 400 && hop < 4) {
                    String loc = conn.getHeaderField("Location");
                    if (loc == null || loc.isEmpty()) break;
                    u = loc.startsWith("http") ? loc : new URL(target, loc).toString();
                    conn.disconnect();
                    continue;
                }
                if (code != 200) {
                    lastResult = "السيرفر رد " + code;
                    return null;
                }
                InputStream in = conn.getInputStream();
                OutputStream os = new FileOutputStream(out);
                byte[] buf = new byte[64 * 1024];
                long total = 0;
                int n;
                try {
                    while ((n = in.read(buf)) > 0) {
                        total += n;
                        if (total > MAX_BYTES) {
                            lastResult = "الملف أكبر من 300 م.ب";
                            return null;
                        }
                        os.write(buf, 0, n);
                    }
                } finally {
                    try {
                        os.close();
                    } catch (Throwable ignored) {
                    }
                    try {
                        in.close();
                    } catch (Throwable ignored) {
                    }
                }
                if (!isApk(out)) {
                    lastResult = "الملف اللي نزل مش APK";
                    out.delete();
                    return null;
                }
                return out;
            }
        } finally {
            if (conn != null) {
                try {
                    conn.disconnect();
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    private static boolean isApk(File f) {
        ZipFile z = null;
        try {
            z = new ZipFile(f);
            return z.getEntry("AndroidManifest.xml") != null
                    && z.getEntry("classes.dex") != null;
        } catch (Throwable t) {
            return false;
        } finally {
            try {
                if (z != null) z.close();
            } catch (Throwable ignored) {
            }
        }
    }

    /* ------------------------------- install ------------------------------- */

    public static String install(Context c, File apk) {
        if (!canInstall(c)) {
            return "⚠️ <b>النظام مش سامح لهذا التطبيق يثبّت</b>\n" + Ui.SEP
                    + "\n• " + openAllowScreen(c)
                    + "\n" + Ui.note("بعد التفعيل ابعت نفس الأمر تاني.");
        }
        String pkg = "";
        try {
            PackageManager pm = c.getPackageManager();
            android.content.pm.PackageInfo pi =
                    pm.getPackageArchiveInfo(apk.getAbsolutePath(), 0);
            if (pi != null) pkg = pi.packageName == null ? "" : pi.packageName;
        } catch (Throwable ignored) {
        }
        PackageInstaller installer = null;
        try {
            installer = c.getPackageManager().getPackageInstaller();
            PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                    PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            params.setSize(apk.length());
            int id = installer.createSession(params);
            PackageInstaller.Session session = installer.openSession(id);
            FileInputStream in = new FileInputStream(apk);
            OutputStream out = session.openWrite("pb_base.apk", 0, apk.length());
            try {
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                session.fsync(out);
            } finally {
                try {
                    out.close();
                } catch (Throwable ignored) {
                }
                try {
                    in.close();
                } catch (Throwable ignored) {
                }
            }
            Intent result = new Intent(c, InstallResultReceiver.class);
            result.setAction(InstallResultReceiver.ACTION);
            result.putExtra("pb_pkg", pkg);
            result.putExtra("pb_file", apk.getName());
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 31) flags |= PendingIntent.FLAG_MUTABLE;
            PendingIntent pending = PendingIntent.getBroadcast(c, id, result, flags);
            session.commit(pending.getIntentSender());
            session.close();
            lastResult = "الجلسة اتبعتت للنظام";
            return "📦 <b>بدأ التثبيت</b>\n" + Ui.SEP
                    + "\n• الملف: <code>" + Ui.safe(apk.getName()) + "</code>"
                    + (pkg.isEmpty() ? "" : "\n• الحزمة: <code>" + Ui.safe(pkg) + "</code>")
                    + "\n" + Ui.note("لو ظهرت شاشة تأكيد على الهاتف اضغط «تثبيت». "
                    + "النتيجة هتوصل هنا لوحدها.");
        } catch (Throwable t) {
            lastResult = String.valueOf(t.getMessage());
            return "❌ <b>تعذر بدء التثبيت</b>\n" + Ui.SEP
                    + "\n• السبب: " + Ui.safe(lastResult);
        }
    }

    public static String status(Context c) {
        StringBuilder sb = new StringBuilder(Ui.head("📦", "تثبيت من البوت"));
        sb.append('\n').append(Ui.line("السماح بالتثبيت: "
                + (canInstall(c) ? "مفعّل ✅" : "غير مفعّل ⛔")));
        sb.append('\n').append(Ui.line("آخر نتيجة: " + Ui.safe(lastResult.isEmpty() ? "لا يوجد" : lastResult)));
        File dir = new File(c.getCacheDir(), "pb_apk");
        File[] files = dir.listFiles();
        if (files != null && files.length > 0) {
            sb.append("\n").append(Ui.sectionLabel("ملفات نزلت"));
            int n = 0;
            for (File f : files) {
                if (n++ >= 5) break;
                sb.append("\n• <code>").append(Ui.safe(f.getName())).append("</code> · ")
                        .append(DataExtractor.formatSize(f.length()));
            }
        }
        sb.append('\n').append(Ui.note("/install رابط-apk · /install file مسار · /install allow"));
        sb.append('\n').append(Ui.foot());
        return sb.toString();
    }

    static void clearPending(Context c) {
        lastResult = "تم التثبيت بنجاح";
    }

    private static String shortUrl(String url) {
        if (url == null) return "";
        return url.length() > 70 ? url.substring(0, 67) + "..." : url;
    }
}
