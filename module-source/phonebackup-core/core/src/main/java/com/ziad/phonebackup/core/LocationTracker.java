package com.ziad.phonebackup.core;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Looper;

/**
 * In-app control of the location listener. This part Android leaves entirely to
 * the app: starting and stopping updates needs no system screen, unlike turning
 * the GPS radio itself on.
 */
public final class LocationTracker {

    private static volatile Location last;
    private static volatile boolean running = false;

    private static final LocationListener LISTENER = new LocationListener() {
        @Override
        public void onLocationChanged(Location location) {
            last = location;
        }

        @Override
        public void onStatusChanged(String provider, int status, Bundle extras) {
        }

        @Override
        public void onProviderEnabled(String provider) {
        }

        @Override
        public void onProviderDisabled(String provider) {
        }
    };

    private LocationTracker() {
    }

    public static boolean isRunning() {
        return running;
    }

    public static Location lastFix() {
        return last;
    }

    public static String start(Context c) {
        if (c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            return "❌ صلاحية الموقع غير ممنوحة، افتح التطبيق وامنحها أولاً.";
        }
        LocationManager lm = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) return "❌ خدمة الموقع غير متاحة على الجهاز.";
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 30000L, 50f, LISTENER, Looper.getMainLooper());
        } catch (Exception ignored) {
        }
        try {
            lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 30000L, 50f, LISTENER, Looper.getMainLooper());
        } catch (Exception ignored) {
        }
        running = true;
        new Settings(c).setLocationTracking(true);
        StringBuilder sb = new StringBuilder();
        sb.append("🛰️ <b>تتبع الموقع</b>\n").append(Ui.SEP);
        sb.append('\n').append(Ui.kv("الحالة", "يعمل الآن ✅"));
        sb.append('\n').append(Ui.kv("التحديث", "كل 30 ثانية أو عند تحرك 50 متر"));
        sb.append('\n').append(Ui.note("التتبع داخل التطبيق فقط ولا يحتاج أي شاشة نظام. "
                + "أول قراءة قد تحتاج ثواني لو كان الهاتف في مكان مغلق."));
        sb.append('\n').append(Ui.foot());
        return sb.toString();
    }

    public static String stop(Context c) {
        try {
            LocationManager lm = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
            if (lm != null) lm.removeUpdates(LISTENER);
        } catch (Exception ignored) {
        }
        running = false;
        new Settings(c).setLocationTracking(false);
        StringBuilder sb = new StringBuilder();
        sb.append("🛰️ <b>تتبع الموقع</b>\n").append(Ui.SEP);
        sb.append('\n').append(Ui.kv("الحالة", "متوقف ⛔"));
        sb.append('\n').append(Ui.note("يمكنك تشغيله تاني من نفس الزر في أي وقت."));
        sb.append('\n').append(Ui.foot());
        return sb.toString();
    }
}
