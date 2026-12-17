package com.ziad.apkmerge;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Turns an APK bundle into one APK, on the device, with no network and no tools.
 *
 * A bundle (.apks, .apkm, .xapk, or a plain zip) is a zip of APKs: one base plus
 * splits. The base carries the manifest, the resources and usually the code; the
 * splits carry extra code, native libraries, and configuration resources.
 *
 * What this does:
 *   base.apk          kept whole (its manifest, resources and code are the app)
 *   split classes*.dex  added to the base, renumbered so no name collides
 *   split lib/**        added, first copy wins
 *   split resources     NOT added: a split's resource table cannot be folded into
 *                       the base's without aapt2, so those splits are listed as
 *                       dropped with the reason, and the app falls back to the
 *                       resources the base already has
 *
 * The result is signed with our own key: a rebuilt APK cannot keep the original
 * signature. The merge engine then runs on it unchanged.
 */
public final class BundleConverter {

    public static final String NOT_A_BUNDLE = "not_a_bundle";
    public static final String NO_BASE = "no_base";
    public static final String PACKAGE_MISMATCH = "package_mismatch";
    public static final String MANIFEST_UNREADABLE = "manifest_unreadable";
    public static final String SIGN_FAILED = "sign_failed";
    public static final String IO_ERROR = "io_error";

    public interface Progress {
        /** step is a short id: open, scan, base, splits, write, sign, done */
        void onStep(String step, int percent);
    }

    public static final class Result {
        public File apk;
        public String packageName;
        public int minSdk;
        public int versionCode;
        public String versionName;
        public String baseEntry;
        public String launcher;
        public int dexCount;
        public long size;
        public String sha256;
        /** splits whose code or libraries were folded in */
        public final List<String> used = new ArrayList<>();
        /** splits left out, each "name — reason" */
        public final List<String> dropped = new ArrayList<>();
    }

    private BundleConverter() {
    }

    /** true when the name is one of the bundle shapes */
    public static boolean isBundle(String name) {
        if (name == null) return false;
        String n = name.toLowerCase(Locale.ROOT);
        return n.endsWith(".apks") || n.endsWith(".apkm") || n.endsWith(".xapk")
                || n.endsWith(".zip");
    }

    private static final class Part {
        File file;
        String entryName;
        String pkg;
        String split;
        int minSdk;
        int versionCode;
        String versionName;
        boolean launcher;
    }

    public static Result convert(File bundle, File outApk, File workDir, SigningKey key,
                                 Progress progress) throws Exception {
        Progress p = progress == null ? (step, pct) -> { } : progress;
        Result r = new Result();
        File temp = new File(workDir, "bundle-parts");
        deleteTree(temp);
        if (!temp.mkdirs() && !temp.isDirectory()) {
            throw new MergeCore.Refused(IO_ERROR, "تعذّر إنشاء مجلد العمل: " + temp);
        }

        List<Part> parts = new ArrayList<>();
        try (ZipFile zip = new ZipFile(bundle)) {
            p.onStep("open", 4);
            int index = 0;
            Enumeration<? extends ZipEntry> en = zip.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                if (e.isDirectory()) continue;
                String n = e.getName();
                if (!n.toLowerCase(Locale.ROOT).endsWith(".apk")) continue;
                if (n.startsWith("META-INF/")) continue;
                File out = new File(temp, "part-" + (index++) + ".apk");
                copy(zip.getInputStream(e), out);
                Part part = new Part();
                part.file = out;
                part.entryName = n;
                readManifest(part);
                parts.add(part);
            }
            if (parts.isEmpty()) {
                throw new MergeCore.Refused(NOT_A_BUNDLE,
                        "الملف لا يحتوي على أي APK داخله — ليست حزمة تطبيق");
            }
            p.onStep("scan", 18);
        } catch (MergeCore.Refused e) {
            throw e;
        } catch (IOException e) {
            throw new MergeCore.Refused(IO_ERROR, "تعذّرت قراءة الحزمة: " + e.getMessage());
        }

        Part base = null;
        for (Part part : parts) {
            if (part.split == null || part.split.isEmpty()) {
                if (base == null || looksLikeBase(part.entryName)) base = part;
            }
        }
        if (base == null) {
            throw new MergeCore.Refused(NO_BASE,
                    "الحزمة فيها سبلتس فقط بلا base.apk — لا يمكن بناؤها في APK واحد");
        }
        for (Part part : parts) {
            if (part.pkg != null && base.pkg != null && !part.pkg.equals(base.pkg)) {
                throw new MergeCore.Refused(PACKAGE_MISMATCH,
                        "الحزمة تحتوي تطبيقين مختلفين: " + base.pkg + " و" + part.pkg);
            }
        }
        p.onStep("base", 30);

        r.baseEntry = base.entryName;
        r.packageName = base.pkg;
        r.minSdk = base.minSdk;
        r.versionCode = base.versionCode;
        r.versionName = base.versionName;
        r.launcher = base.launcher ? "present" : "missing";

        Set<String> names = new LinkedHashSet<>();
        Map<String, String> added = new HashMap<>();
        int nextDex = 1;
        ZipBuilder zb = new ZipBuilder(outApk);
        try {
            try (ZipFile baseZip = new ZipFile(base.file)) {
                Enumeration<? extends ZipEntry> en = baseZip.entries();
                while (en.hasMoreElements()) {
                    ZipEntry e = en.nextElement();
                    String n = e.getName();
                    if (e.isDirectory()) continue;
                    if (isSignature(n)) continue;
                    byte[] data = read(baseZip.getInputStream(e));
                    zb.add(n, data, true);
                    names.add(n);
                    if (n.startsWith("classes") && n.endsWith(".dex")) {
                        int idx = dexIndex(n);
                        if (idx >= nextDex) nextDex = idx + 1;
                    }
                }
            }
            p.onStep("splits", 52);

            for (Part part : parts) {
                if (part == base) continue;
                boolean usedAny = false;
                try (ZipFile splitZip = new ZipFile(part.file)) {
                    Enumeration<? extends ZipEntry> en = splitZip.entries();
                    while (en.hasMoreElements()) {
                        ZipEntry e = en.nextElement();
                        if (e.isDirectory()) continue;
                        String n = e.getName();
                        if (isSignature(n) || n.equals("AndroidManifest.xml")
                                || n.equals("resources.arsc") || n.startsWith("res/")) continue;
                        if (n.startsWith("classes") && n.endsWith(".dex")) {
                            String target = nextDex <= 1 ? "classes.dex"
                                    : "classes" + nextDex + ".dex";
                            while (names.contains(target)) {
                                nextDex++;
                                target = "classes" + nextDex + ".dex";
                            }
                            zb.add(target, read(splitZip.getInputStream(e)), false);
                            names.add(target);
                            nextDex++;
                            usedAny = true;
                            continue;
                        }
                        if (n.startsWith("lib/")) {
                            if (names.contains(n)) continue;
                            zb.add(n, read(splitZip.getInputStream(e)), false);
                            names.add(n);
                            usedAny = true;
                        }
                    }
                }
                if (usedAny) {
                    r.used.add(part.entryName);
                } else {
                    r.dropped.add(part.entryName + " — موارد/تكوين فقط، لا كود ولا مكتبات");
                }
                added.put(part.entryName, usedAny ? "used" : "dropped");
            }
            p.onStep("write", 74);
        } finally {
            zb.close();
        }

        int dexCount = 0;
        for (String n : names) {
            if (n.startsWith("classes") && n.endsWith(".dex")) dexCount++;
        }
        r.dexCount = dexCount;
        r.size = outApk.length();
        r.sha256 = sha256(outApk);

        p.onStep("sign", 82);
        try {
            MergeCore.signOnly(outApk, key);
        } catch (Throwable t) {
            throw new MergeCore.Refused(SIGN_FAILED, "تعذّر توقيع الملف الناتج: " + t);
        }
        r.size = outApk.length();
        r.sha256 = sha256(outApk);
        r.apk = outApk;
        deleteTree(temp);
        p.onStep("done", 100);
        return r;
    }

    /** classes.dex is 1, classes2.dex is 2, and so on */
    private static int dexIndex(String name) {
        if (!name.startsWith("classes") || !name.endsWith(".dex")) return 0;
        String mid = name.substring("classes".length(), name.length() - ".dex".length());
        if (mid.isEmpty()) return 1;
        try {
            return Integer.parseInt(mid);
        } catch (NumberFormatException e) {
            return 1;
        }
    }

    private static boolean looksLikeBase(String entryName) {
        String n = entryName.toLowerCase(Locale.ROOT);
        return n.endsWith("base.apk") || n.endsWith("base-master.apk") || n.contains("/base.");
    }

    private static boolean isSignature(String n) {
        String u = n.toUpperCase(Locale.ROOT);
        return u.equals("META-INF/MANIFEST.MF") || u.endsWith(".SF") || u.endsWith(".RSA")
                || u.endsWith(".DSA") || u.endsWith(".EC") || u.startsWith("META-INF/")
                && (u.contains("STAMP") || u.contains("BNDLTOOL") || u.contains("COM.ANDROID"));
    }

    /** package, split name, version and launcher presence, read from the APK itself */
    private static void readManifest(Part part) throws MergeCore.Refused {
        try (ZipFile zip = new ZipFile(part.file)) {
            ZipEntry m = zip.getEntry("AndroidManifest.xml");
            if (m == null) {
                throw new MergeCore.Refused(MANIFEST_UNREADABLE,
                        part.entryName + ": لا يحتوي AndroidManifest.xml");
            }
            byte[] xml = read(zip.getInputStream(m));
            Axml.Element root = Axml.parse(xml);
            part.pkg = root.attr("package");
            String split = root.attr("split");
            part.split = split == null ? "" : split;
            Axml.Element sdk = root.child("uses-sdk");
            part.minSdk = intAttr(sdk, "minSdkVersion", 0);
            part.versionCode = intAttr(root, "versionCode", 0);
            part.versionName = root.attr("versionName");
            Axml.Element app = root.child("application");
            if (app != null) {
                for (Axml.Element e : app.children) {
                    String name = e.attr("name");
                    if (name == null) continue;
                    if (!e.name.equals("activity") && !e.name.equals("activity-alias")) continue;
                    for (Axml.Element f : e.children) {
                        if (!f.name.equals("intent-filter")) continue;
                        boolean main = false;
                        boolean launcher = false;
                        for (Axml.Element a : f.children) {
                            String v = a.attr("name");
                            if ("android.intent.action.MAIN".equals(v)) main = true;
                            if ("android.intent.category.LAUNCHER".equals(v)) launcher = true;
                        }
                        if (main && launcher) part.launcher = true;
                    }
                }
            }
        } catch (MergeCore.Refused e) {
            throw e;
        } catch (Throwable t) {
            throw new MergeCore.Refused(MANIFEST_UNREADABLE,
                    part.entryName + ": مانيفست غير مقروء (" + t.getClass().getSimpleName() + ")");
        }
    }

    private static int intAttr(Axml.Element e, String name, int def) {
        if (e == null) return def;
        String v = e.attr(name);
        if (v == null) return def;
        try {
            return Integer.parseInt(v.trim());
        } catch (NumberFormatException t) {
            return def;
        }
    }

    private static byte[] read(InputStream in) throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[1 << 16];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close();
        return out.toByteArray();
    }

    private static void copy(InputStream in, File to) throws IOException {
        try (FileOutputStream out = new FileOutputStream(to)) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        } finally {
            in.close();
        }
    }

    private static String sha256(File f) {
        try (InputStream in = new java.io.FileInputStream(f)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest()) sb.append(String.format(Locale.US, "%02x", b));
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    private static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }
}
