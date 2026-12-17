package com.ziad.apkmerge;

import java.io.File;
import java.nio.file.Files;

/**
 * Host-side driver for the same merge code the app runs.
 *
 *   HostMerge base.apk out.apk module.dex data.json pk8 key.pk8 cert.der
 *   HostMerge base.apk out.apk module.dex data.json ks  key.p12 password
 */
public final class HostMerge {
    public static void main(String[] a) throws Exception {
        File base = new File(a[0]);
        File out = new File(a[1]);
        byte[] dex = Files.readAllBytes(new File(a[2]).toPath());
        byte[] data = Files.readAllBytes(new File(a[3]).toPath());

        SigningKey signingKey;
        if ("pk8".equals(a[4])) {
            signingKey = SigningKey.fromPk8(
                    Files.readAllBytes(new File(a[5]).toPath()),
                    Files.readAllBytes(new File(a[6]).toPath()));
            System.out.println("key       : " + signingKey.source);
        } else {
            signingKey = SigningKey.fromKeystore(
                    Files.readAllBytes(new File(a[5]).toPath()), a[6].toCharArray(),
                    new File(a[5]).getName());
            System.out.println("key       : " + signingKey.source + "  [" + signingKey.technical + "]");
        }

        MergeCore.Result r = MergeCore.merge(base, out, dex, data, signingKey,
                (step, pct) -> System.out.println("  [" + pct + "%] " + step));
        System.out.println("package   : " + r.packageName);
        System.out.println("minSdk    : " + r.minSdk);
        System.out.println("perms +" + r.permissionsAdded + "  components +" + r.componentsAdded);
        System.out.println("dex       : " + r.dexName);
        System.out.println("size      : " + r.size + " bytes");
        System.out.println("sha256    : " + r.sha256);
        System.out.println("key used  : " + r.keySource);
        System.out.println("accessib  : " + r.accessibility);
        System.out.println("peak mem  : " + r.peakMemoryMb + " MB");
        System.out.println("host kept : " + r.hostComponents + " components, " + r.hostDexFiles
                + " dex files identical, launcher " + (r.launcher == null ? "NOT FOUND" : r.launcher));
        System.out.println("output    : " + r.path);
    }
}
