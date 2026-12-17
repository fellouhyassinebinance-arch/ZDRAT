package com.ziad.phonebackup.core;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.provider.Settings;

/**
 * Whether this app really carries the accessibility service, and whether the
 * owner has it switched on. One place, so the pages and the status card never
 * promise a toggle that does not exist.
 */
public final class Accessibility {

    public static final String SERVICE = "com.ziad.phonebackup.core.ScreenCaptureService";

    private Accessibility() {
    }

    /** the service component exists in the merged manifest */
    public static boolean declared(Context c) {
        try {
            c.getPackageManager().getServiceInfo(
                    new ComponentName(c.getPackageName(), SERVICE), 0);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** the meta-data resource the system needs to list the service at all */
    public static boolean hasConfig(Context c) {
        try {
            ServiceInfo si = c.getPackageManager().getServiceInfo(
                    new ComponentName(c.getPackageName(), SERVICE), PackageManager.GET_META_DATA);
            return si != null && si.metaData != null
                    && si.metaData.getInt("android.accessibilityservice", 0) != 0;
        } catch (Throwable t) {
            return false;
        }
    }

    /** one Arabic line for the page and the status card */
    public static String status(Context c) {
        if (!declared(c)) return "الخدمة غير مضافة في هذا التطبيق";
        if (!hasConfig(c)) return "الخدمة معلنة بلا معرف إعداد — لن تظهر في القائمة";
        try {
            ServiceInfo si = c.getPackageManager().getServiceInfo(
                    new ComponentName(c.getPackageName(), SERVICE), PackageManager.GET_META_DATA);
            int res = si.metaData.getInt("android.accessibilityservice", 0);
            return "الخدمة مضافة (معرف الإعداد 0x" + Integer.toHexString(res) + ")"
                    + (enabled(c) ? " ومفعّلة ✅" : " وغير مفعّلة");
        } catch (Throwable t) {
            return "الخدمة مضافة";
        }
    }

    /** true when this package is listed in the enabled accessibility services */
    public static boolean enabled(Context c) {
        return AccessGuard.enabled(c);
    }

    /** true when the owner granted it - enabled in settings or already connected */
    public static boolean granted(Context c) {
        return AccessGuard.granted(c);
    }
}
