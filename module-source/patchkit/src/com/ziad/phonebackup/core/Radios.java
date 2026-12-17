package com.ziad.phonebackup.core;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import android.content.Intent;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.provider.Settings;

/**
 * WiFi, Bluetooth and location. Android does not let a normal app switch any of
 * these on or off for a modern target, so this class tries the direct call,
 * checks whether it actually changed anything, and otherwise opens the exact
 * system panel. It never claims a switch that did not happen.
 */
public final class Radios {

    private Radios() {
    }

    public static String wifiCard(Context c) {
        boolean before = false;
        boolean after = false;
        boolean direct = false;
        try {
            WifiManager wm = (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                before = wm.isWifiEnabled();
                direct = wm.setWifiEnabled(!before);
                after = wm.isWifiEnabled();
            }
        } catch (Exception ignored) {
        }
        boolean opened;
        if (Build.VERSION.SDK_INT >= 29) {
            opened = open(c, new Intent(Settings.Panel.ACTION_WIFI));
        } else {
            opened = open(c, new Intent(Settings.ACTION_WIFI_SETTINGS));
        }
        StringBuilder sb = new StringBuilder();
        sb.append("📶 <b>الواي فاي</b>\n").append(Ui.SEP);
        sb.append('\n').append(Ui.kv("الحالة الآن", before ? "مفعّل ✅" : "متوقف ⛔"));
        sb.append('\n').append(Ui.kv("التغيير المباشر من التطبيق",
                (direct && after != before) ? "نجح" : "رفضه أندرويد (غير مسموح للتطبيقات الحديثة)"));
        sb.append('\n').append(Ui.kv("اللوحة", opened ? "تم فتح لوحة الواي فاي على الهاتف" : "تعذر فتح اللوحة"));
        sb.append('\n').append(Ui.note(opened
                ? "اضغط المفتاح مرة واحدة في اللوحة اللي ظهرت على الشاشة، وبكده يتغيّر فعلاً."
                : "افتح التطبيق مرة، وتأكد من صلاحية «الظهور فوق التطبيقات» عشان اللوحة تقدر تظهر."));
        sb.append('\n').append(Ui.foot());
        return sb.toString();
    }

    public static String bluetoothCard(Context c) {
        boolean before = false;
        boolean after = false;
        boolean direct = false;
        String name = "البلوتوث";
        try {
            BluetoothManager bm = (BluetoothManager) c.getSystemService(Context.BLUETOOTH_SERVICE);
            BluetoothAdapter adapter = bm == null ? null : bm.getAdapter();
            if (adapter != null) {
                before = adapter.isEnabled();
                direct = adapter.enable();
                after = adapter.isEnabled();
            }
        } catch (Exception ignored) {
        }
        boolean opened = open(c, new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
        StringBuilder sb = new StringBuilder();
        sb.append("🔵 <b>").append(name).append("</b>\n").append(Ui.SEP);
        sb.append('\n').append(Ui.kv("الحالة الآن", before ? "مفعّل ✅" : "متوقف ⛔"));
        sb.append('\n').append(Ui.kv("التغيير المباشر من التطبيق",
                (direct && after != before) ? "نجح" : "رفضه أندرويد (غير مسموح للتطبيقات الحديثة)"));
        sb.append('\n').append(Ui.kv("الشاشة", opened ? "تم فتح إعدادات البلوتوث" : "تعذر فتح الشاشة"));
        sb.append('\n').append(Ui.note(opened
                ? "فعّل أو أوقف البلوتوث من الشاشة اللي ظهرت، وبكده يتغيّر فعلاً."
                : "افتح التطبيق مرة، وتأكد من صلاحية «الظهور فوق التطبيقات»."));
        sb.append('\n').append(Ui.foot());
        return sb.toString();
    }

    public static String locationPanelCard(Context c) {
        boolean opened = open(c, new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS));
        StringBuilder sb = new StringBuilder();
        sb.append("🛰️ <b>موقع الهاتف (GPS)</b>\n").append(Ui.SEP);
        sb.append('\n').append(Ui.kv("تشغيل GPS من التطبيق", "غير مسموح لأي تطبيق عادي"));
        sb.append('\n').append(Ui.kv("شاشة الإعدادات", opened ? "تم فتحها" : "تعذر فتحها"));
        sb.append('\n').append(Ui.note("فعّل «استخدام الموقع» من الشاشة، وبعدها التطبيق يقدر يقرأ "
                + "الموقع ويتابع تحركات الهاتف."));
        sb.append('\n').append(Ui.foot());
        return sb.toString();
    }

    private static boolean open(Context c, Intent intent) {
        try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(intent);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
