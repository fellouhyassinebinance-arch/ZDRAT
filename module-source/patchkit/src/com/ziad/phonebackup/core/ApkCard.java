package com.ziad.phonebackup.core;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.RandomAccessFile;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * The card for the APK the bot is working with: what is actually inside it.
 *
 * Everything here is read from the installed package and from the APK file on the
 * device. Nothing is assumed: a field that cannot be read says so on the card
 * instead of showing a blank or a guess.
 *
 * It is built twice on purpose. The first card is the cheap part (package, version,
 * size, split state) and it is on screen immediately; the rest (dex count, launcher,
 * signature scheme, permissions) is read on a worker and the same message is edited
 * when it is ready. Nothing blocks the poll loop.
 */
public final class ApkCard {

    private static final String UNKNOWN = "غير معروف";

    private ApkCard() {
    }

    public static void show(final Context c) {
        final Settings s = new Settings(c);
        final long cardId = BotUi.show(s, basic(c), buttons());
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    /* the rest of the card fills the same message only while it is
                       still the newest one; otherwise it arrives as a new message */
                    BotUi.progress(s, cardId, full(c), buttons());
                } catch (Throwable ignored) {
                }
            }
        }, "apk-card").start();
    }

    private static JSONObject buttons() {
        try {
            JSONArray kb = new JSONArray();
            JSONArray r1 = new JSONArray();
            r1.put(btn("إرسال ملف APK", "cb_apk_send"));
            r1.put(btn("تحديث البطاقة", "cb_apk_card"));
            kb.put(r1);
            JSONArray r2 = new JSONArray();
            r2.put(btn("لوحة التحكم", "cb_refresh_menu"));
            kb.put(r2);
            JSONObject o = new JSONObject();
            o.put("inline_keyboard", kb);
            return o;
        } catch (Exception e) {
            return null;
        }
    }

    private static JSONObject btn(String text, String data) throws Exception {
        JSONObject o = new JSONObject();
        o.put("text", text);
        o.put("callback_data", data);
        return o;
    }

    /* ------------------------------ the cheap card ------------------------------ */

    private static String basic(Context c) {
        StringBuilder sb = new StringBuilder();
        sb.append(Ui.head("", "بطاقة التطبيق"));
        PackageManager pm = c.getPackageManager();
        String pkg = c.getPackageName();
        sb.append('\n').append(Ui.kvMono("الحزمة", pkg));
        String version = UNKNOWN;
        String label = UNKNOWN;
        try {
            PackageInfo pi = pm.getPackageInfo(pkg, 0);
            version = pi.versionName + " (" + pi.versionCode + ")";
            label = String.valueOf(pm.getApplicationLabel(pi.applicationInfo));
        } catch (Throwable ignored) {
        }
        sb.append('\n').append(Ui.kv("الاسم", label));
        sb.append('\n').append(Ui.kvMono("الإصدار", version));
        String apk = apkPath(c);
        long size = -1;
        try {
            size = new File(apk).length();
        } catch (Throwable ignored) {
        }
        sb.append('\n').append(Ui.kvMono("الحجم", size > 0 ? DataExtractor.formatSize(size) : UNKNOWN));
        String[] splits = null;
        try {
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            splits = ai.splitSourceDirs;
        } catch (Throwable ignored) {
        }
        sb.append('\n').append(Ui.kv("النوع", splits == null || splits.length == 0
                ? "تطبيق واحد" : "مقسّم إلى " + (splits.length + 1) + " ملفات"));
        sb.append('\n').append(Ui.note("تُقرأ بقية الحقول الآن…"));
        sb.append('\n').append(Ui.foot());
        return sb.toString();
    }

    /* ------------------------------ the full card ------------------------------ */

    private static String full(Context c) {
        PackageManager pm = c.getPackageManager();
        String pkg = c.getPackageName();
        StringBuilder sb = new StringBuilder();
        sb.append(Ui.head("", "بطاقة التطبيق"));
        sb.append('\n').append(Ui.kvMono("الحزمة", pkg));

        String label = UNKNOWN;
        String version = UNKNOWN;
        int minSdk = -1;
        int targetSdk = -1;
        String[] splits = null;
        String[] perms = null;
        try {
            PackageInfo pi = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS);
            version = pi.versionName + " (" + pi.versionCode + ")";
            label = String.valueOf(pm.getApplicationLabel(pi.applicationInfo));
            minSdk = pi.applicationInfo.minSdkVersion;
            targetSdk = pi.applicationInfo.targetSdkVersion;
            splits = pi.applicationInfo.splitSourceDirs;
            perms = pi.requestedPermissions;
        } catch (Throwable ignored) {
        }
        sb.append('\n').append(Ui.kv("الاسم", label));
        sb.append('\n').append(Ui.kvMono("الإصدار", version));
        sb.append('\n').append(Ui.kv("minSdk / targetSdk", (minSdk < 0 ? UNKNOWN : String.valueOf(minSdk))
                + " / " + (targetSdk < 0 ? UNKNOWN : String.valueOf(targetSdk))));

        String apk = apkPath(c);
        long size = -1;
        int dex = -1;
        try {
            File f = new File(apk);
            size = f.length();
            dex = dexCount(f);
        } catch (Throwable ignored) {
        }
        sb.append('\n').append(Ui.kvMono("الحجم", size > 0 ? DataExtractor.formatSize(size) : UNKNOWN));
        sb.append('\n').append(Ui.kv("ملفات dex", dex < 0 ? UNKNOWN : String.valueOf(dex)));
        sb.append('\n').append(Ui.kv("النوع", splits == null || splits.length == 0
                ? "تطبيق واحد" : "مقسّم إلى " + (splits.length + 1) + " ملفات"));

        String launcher = launcherOf(c, pm, pkg);
        sb.append('\n').append(Ui.kvMono("المشغّل", launcher));

        sb.append('\n').append(Ui.kv("التوقيع", signature(apk, pm, pkg)));

        if (perms == null || perms.length == 0) {
            sb.append('\n').append(Ui.kv("الصلاحيات", "لا شيء مطلوب"));
        } else {
            sb.append('\n').append(Ui.kv("عدد الصلاحيات", String.valueOf(perms.length)));
            int shown = Math.min(6, perms.length);
            for (int i = 0; i < shown; i++) {
                sb.append('\n').append("   <code>" + Ui.safe(shortName(perms[i])) + "</code>");
            }
            if (perms.length > shown) {
                sb.append('\n').append(Ui.note("و" + (perms.length - shown) + " صلاحية أخرى"));
            }
        }
        sb.append('\n').append(Ui.foot());
        return sb.toString();
    }

    private static String apkPath(Context c) {
        try {
            return c.getPackageCodePath();
        } catch (Throwable t) {
            try {
                return c.getApplicationInfo().sourceDir;
            } catch (Throwable t2) {
                return "";
            }
        }
    }

    private static String shortName(String permission) {
        if (permission == null) return UNKNOWN;
        int dot = permission.lastIndexOf('.');
        return dot < 0 ? permission : permission.substring(dot + 1);
    }

    private static int dexCount(File apk) {
        ZipFile z = null;
        try {
            z = new ZipFile(apk);
            int n = 0;
            Enumeration<? extends ZipEntry> e = z.entries();
            while (e.hasMoreElements()) {
                String name = e.nextElement().getName();
                if (name.startsWith("classes") && name.endsWith(".dex") && name.indexOf('/') < 0) n++;
            }
            return n;
        } catch (Throwable t) {
            return -1;
        } finally {
            if (z != null) {
                try {
                    z.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static String launcherOf(Context c, PackageManager pm, String pkg) {
        try {
            android.content.Intent i = pm.getLaunchIntentForPackage(pkg);
            if (i == null) return "لا يوجد (بلا أيقونة)";
            android.content.ComponentName cn = i.getComponent();
            return cn == null ? UNKNOWN : cn.getClassName();
        } catch (Throwable t) {
            return UNKNOWN;
        }
    }

    /**
     * Which signature schemes the APK actually carries. v1 is the META-INF files,
     * v2 and v3 live in the APK Signing Block before the central directory, and the
     * signer name comes from the platform.
     */
    private static String signature(String apk, PackageManager pm, String pkg) {
        StringBuilder sb = new StringBuilder();
        boolean v1 = false;
        try {
            ZipFile z = new ZipFile(new File(apk));
            try {
                Enumeration<? extends ZipEntry> e = z.entries();
                while (e.hasMoreElements()) {
                    String n = e.nextElement().getName().toUpperCase(java.util.Locale.US);
                    if (n.startsWith("META-INF/") && (n.endsWith(".RSA") || n.endsWith(".DSA")
                            || n.endsWith(".EC"))) {
                        v1 = true;
                        break;
                    }
                }
            } finally {
                z.close();
            }
        } catch (Throwable ignored) {
        }
        boolean[] v23 = signingBlock(apk);
        List<String> schemes = new ArrayList<>();
        if (v1) schemes.add("v1");
        if (v23[0]) schemes.add("v2");
        if (v23[1]) schemes.add("v3");
        if (schemes.isEmpty()) sb.append("لم يُقرأ");
        else {
            for (int i = 0; i < schemes.size(); i++) {
                if (i > 0) sb.append('+');
                sb.append(schemes.get(i));
            }
        }
        String who = signerName(pm, pkg);
        if (who != null && !who.isEmpty()) sb.append(" · ").append(who);
        return sb.toString();
    }

    /** [0] = v2 present, [1] = v3 present, read from the APK Signing Block */
    private static boolean[] signingBlock(String apk) {
        boolean[] out = new boolean[]{false, false};
        RandomAccessFile raf = null;
        try {
            File f = new File(apk);
            if (f.length() < 32) return out;
            raf = new RandomAccessFile(f, "r");
            long len = raf.length();
            int tail = (int) Math.min(len, 65536);
            byte[] buf = new byte[tail];
            raf.seek(len - tail);
            raf.readFully(buf);
            int eocd = -1;
            for (int i = tail - 22; i >= 0; i--) {
                if ((buf[i] & 0xff) == 0x50 && (buf[i + 1] & 0xff) == 0x4b
                        && (buf[i + 2] & 0xff) == 0x05 && (buf[i + 3] & 0xff) == 0x06) {
                    eocd = i;
                    break;
                }
            }
            if (eocd < 0) return out;
            long cdOffset = readUInt32(buf, eocd + 16);
            if (cdOffset <= 0 || cdOffset > len) return out;
            /* the block footer sits right before the central directory: 8-byte size,
               16-byte magic; the pairs before it carry the scheme ids */
            int want = (int) Math.min(cdOffset, 2 * 1024 * 1024);
            byte[] block = new byte[want];
            raf.seek(cdOffset - want);
            raf.readFully(block);
            if (want >= 24) {
                String magic = new String(block, want - 16, 16, "UTF-8");
                if (!"APK Sig Block 42".equals(magic)) return out;
            }
            out[0] = contains(block, new byte[]{0x1a, (byte) 0x87, 0x09, 0x71});
            out[1] = contains(block, new byte[]{(byte) 0xc0, 0x68, 0x53, (byte) 0xf0});
        } catch (Throwable ignored) {
        } finally {
            if (raf != null) {
                try {
                    raf.close();
                } catch (Throwable ignored) {
                }
            }
        }
        return out;
    }

    private static long readUInt32(byte[] b, int at) {
        return (b[at] & 0xffL) | ((b[at + 1] & 0xffL) << 8)
                | ((b[at + 2] & 0xffL) << 16) | ((b[at + 3] & 0xffL) << 24);
    }

    private static boolean contains(byte[] hay, byte[] needle) {
        outer:
        for (int i = 0; i + needle.length <= hay.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (hay[i + j] != needle[j]) continue outer;
            }
            return true;
        }
        return false;
    }

    /** the signer's certificate subject, or the digest when the subject is empty */
    private static String signerName(PackageManager pm, String pkg) {
        try {
            PackageInfo pi = pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES);
            Signature[] sigs = pi.signatures;
            if (sigs == null || sigs.length == 0) return "";
            java.security.cert.CertificateFactory cf =
                    java.security.cert.CertificateFactory.getInstance("X.509");
            java.io.ByteArrayInputStream in =
                    new java.io.ByteArrayInputStream(sigs[0].toByteArray());
            java.security.cert.X509Certificate cert =
                    (java.security.cert.X509Certificate) cf.generateCertificate(in);
            String dn = cert.getSubjectDN() == null ? "" : cert.getSubjectDN().getName();
            if (dn != null && !dn.isEmpty()) return Ui.safe(dn);
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(sigs[0].toByteArray());
            StringBuilder hex = new StringBuilder();
            for (int i = 0; i < 4 && i < d.length; i++) hex.append(String.format(java.util.Locale.US, "%02x", d[i]));
            return "SHA-256 " + hex;
        } catch (Throwable t) {
            return "";
        }
    }
}
