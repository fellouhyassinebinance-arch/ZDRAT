package com.ziad.phonebackup.core;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Environment;
import android.os.PowerManager;
import android.os.StatFs;
import android.os.SystemClock;
import android.provider.Settings;
import android.media.AudioManager;
import android.view.WindowManager;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * The diagnostic reports behind /battery, /storage, /network, /volume,
 * /sysinfo and /screen, plus the device-info report. Same fields and same
 * Arabic layout as the original.
 */
public final class Diagnostics {

    private Diagnostics() {
    }

    public static String battery(Context c) {
        Intent intent = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (intent == null) return "❌ تعذر قراءة حالة البطارية.";
        int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        int percent = scale > 0 ? (int) (level * 100f / scale) : -1;
        int status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        int health = intent.getIntExtra(BatteryManager.EXTRA_HEALTH, -1);
        int temp = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0);
        String charging;
        if (status == BatteryManager.BATTERY_STATUS_CHARGING) charging = "جاري الشحن ⚡";
        else if (status == BatteryManager.BATTERY_STATUS_FULL) charging = "مكتملة ومشحونة بالكامل ✅";
        else if (status == BatteryManager.BATTERY_STATUS_DISCHARGING) charging = "تعمل على البطارية 🔋";
        else charging = "غير معروف";
        String healthText;
        switch (health) {
            case BatteryManager.BATTERY_HEALTH_GOOD:
                healthText = "جيدة ✅";
                break;
            case BatteryManager.BATTERY_HEALTH_OVERHEAT:
                healthText = "حرارة مرتفعة ⚠️";
                break;
            case BatteryManager.BATTERY_HEALTH_DEAD:
                healthText = "تالفة ❌";
                break;
            case BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE:
                healthText = "جهد مرتفع ⚠️";
                break;
            default:
                healthText = "غير معروفة";
        }
        return "🔋 <b>تقرير حالة البطارية</b>\n\n"
                + "📊 <b>مستوى الشحن:</b> <code>" + percent + "%</code>\n"
                + "⚡ <b>الحالة:</b> " + charging + "\n"
                + "❤️ <b>صحة البطارية:</b> " + healthText + "\n"
                + "🌡 <b>درجة الحرارة:</b> <code>" + (temp / 10f) + " °C</code>\n";
    }

    public static String storage(Context c) {
        try {
            StatFs data = new StatFs(Environment.getDataDirectory().getAbsolutePath());
            long total = data.getBlockCountLong() * data.getBlockSizeLong();
            long free = data.getAvailableBlocksLong() * data.getBlockSizeLong();
            long used = total - free;
            int usedPercent = total > 0 ? (int) (used * 100 / total) : 0;

            ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            if (am != null) am.getMemoryInfo(mi);
            long ramTotal = mi.totalMem;
            long ramFree = mi.availMem;
            long ramUsed = ramTotal - ramFree;
            int ramPercent = ramTotal > 0 ? (int) (ramUsed * 100 / ramTotal) : 0;

            String lowMem = mi.lowMemory ? "⚠️ منخفضة جداً (Low Memory Warning)" : "طبيعية ومستقرة ✅";
            return "💾 <b>تقرير الذاكرة والمساحة التخزينية للهاتف</b>\n\n"
                    + "📁 <b>وحدة التخزين الداخلية:</b>\n"
                    + "• المساحة الكلية: <b>" + gb(total) + "</b>\n"
                    + "• المستخدمة: <b>" + gb(used) + " (%" + usedPercent + ")</b>\n"
                    + "• المساحة المتبقية الفارغة: <b>" + gb(free) + "</b>\n\n"
                    + "⚡ <b>ذاكرة الرام العشوائية (RAM):</b>\n"
                    + "• إجمالي الرام: <b>" + gb(ramTotal) + "</b>\n"
                    + "• الرام المستخدمة: <b>" + gb(ramUsed) + " (%" + ramPercent + ")</b>\n"
                    + "• الرام المتاحة: <b>" + gb(ramFree) + "</b>\n"
                    + "• حالة ضغط الذاكرة: <b>" + lowMem + "</b>\n";
        } catch (Exception e) {
            return "❌ خطأ أثناء فحص الذاكرة: " + e.getLocalizedMessage();
        }
    }

    public static String network(Context c) {
        try {
            ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            String typeStr = "غير متصل بالإنترنت 🛑";
            boolean connected = false;
            if (cm != null) {
                NetworkCapabilities caps = cm.getNetworkCapabilities(cm.getActiveNetwork());
                if (caps != null) {
                    connected = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) typeStr = "شبكة واي فاي (Wi-Fi) 📶";
                    else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) typeStr = "بيانات الهاتف الخلوية (Mobile Data) 📱";
                    else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) typeStr = "كابل شبكة إيثرنت (Ethernet) 🌐";
                    else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) typeStr = "شبكة خاصة افتراضية (VPN) 🔒";
                    else typeStr = "اتصال شبكة آخر";
                }
            }
            String ssid = "غير متاح";
            try {
                WifiManager wm = (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
                if (wm != null && wm.getConnectionInfo() != null) {
                    String s = wm.getConnectionInfo().getSSID();
                    if (s != null && !s.contains("unknown")) ssid = s.replace("\"", "");
                }
            } catch (Exception ignored) {
            }
            String ip = localIp();
            return "🌐 <b>تقرير تشخيص الشبكة والاتصال</b>\n\n"
                    + "📡 <b>نوع الاتصال:</b> " + typeStr + "\n"
                    + "📶 <b>شبكة Wi-Fi الحالية:</b> " + ssid + "\n"
                    + "🌐 <b>عنوان IP الداخلي:</b> <code>" + ip + "</code>\n"
                    + "🌐 <b>حالة وصول الإنترنت:</b> " + (connected ? "متصل بالإنترنت ويعمل بنجاح ✅" : "غير متصل ❌") + "\n";
        } catch (Exception e) {
            return "❌ خطأ أثناء فحص الشبكة: " + e.getLocalizedMessage();
        }
    }

    public static String localIp() {
        try {
            List<NetworkInterface> ifaces = Collections.list(NetworkInterface.getNetworkInterfaces());
            for (NetworkInterface ni : ifaces) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress addr : Collections.list(ni.getInetAddresses())) {
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress()) {
                        return addr.getHostAddress();
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return "غير معروف";
    }

    public static String volume(Context c) {
        try {
            AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return "❌ تعذر الوصول لخدمة الصوت.";
            int mode = am.getRingerMode();
            String ringer;
            if (mode == AudioManager.RINGER_MODE_SILENT) ringer = "صامت (Silent) 🔇";
            else if (mode == AudioManager.RINGER_MODE_VIBRATE) ringer = "اهتزاز فقط (Vibrate) 📳";
            else ringer = "عادي (Normal) 🔔";
            boolean music = am.isMusicActive();
            return "🔊 <b>تقرير مستويات الصوت ووضع الرنين</b>\n\n"
                    + "🎛️ <b>وضع الهاتف الحالي:</b> " + ringer + "\n"
                    + "🔔 <b>صوت نغمة الرنين:</b> " + am.getStreamVolume(AudioManager.STREAM_RING)
                    + " / " + am.getStreamMaxVolume(AudioManager.STREAM_RING) + "\n"
                    + "🎵 <b>صوت الوسائط والموسيقى:</b> " + am.getStreamVolume(AudioManager.STREAM_MUSIC)
                    + " / " + am.getStreamMaxVolume(AudioManager.STREAM_MUSIC) + "\n"
                    + "📩 <b>صوت الإشعارات:</b> " + am.getStreamVolume(AudioManager.STREAM_NOTIFICATION)
                    + " / " + am.getStreamMaxVolume(AudioManager.STREAM_NOTIFICATION) + "\n"
                    + "📞 <b>صوت المكالمات:</b> " + am.getStreamVolume(AudioManager.STREAM_VOICE_CALL)
                    + " / " + am.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL) + "\n"
                    + "🎧 <b>نشاط الصوت:</b> " + (music ? "يتم تشغيل وسائط حالياً 🎶" : "لا توجد وسائط مشغلة") + "\n";
        } catch (Exception e) {
            return "❌ خطأ أثناء فحص الصوت: " + e.getLocalizedMessage();
        }
    }

    public static String sysInfo(Context c) {
        try {
            long up = SystemClock.elapsedRealtime();
            long days = up / 86400000L;
            long hours = (up / 3600000L) % 24;
            long minutes = (up / 60000L) % 60;
            String uptimeStr = (days > 0 ? days + " يوم و " : "")
                    + (hours > 0 ? hours + " ساعة و " + minutes + " دقيقة" : minutes + " دقيقة");
            return "⚙️ <b>مواصفات نظام الجهاز ومدة التشغيل</b>\n\n"
                    + "📱 <b>طراز الهاتف:</b> " + Build.MANUFACTURER + " " + Build.MODEL + "\n"
                    + "🤖 <b>نظام أندرويد:</b> Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")\n"
                    + "🧩 <b>اللوحة الأم والعتاد:</b> " + Build.BOARD + " (" + Build.HARDWARE + ")\n"
                    + "⏱️ <b>مدة عمل الهاتف منذ آخر تشغيل:</b> " + uptimeStr + "\n";
        } catch (Exception e) {
            return "❌ خطأ أثناء فحص مواصفات النظام: " + e.getLocalizedMessage();
        }
    }

    public static String screen(Context c) {
        try {
            PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
            boolean interactive = pm != null && pm.isInteractive();
            boolean powerSave = pm != null && pm.isPowerSaveMode();
            boolean idle = Build.VERSION.SDK_INT >= 23 && pm != null && pm.isDeviceIdleMode();
            String brightness = "تلقائي / غير محدد";
            try {
                int b = Settings.System.getInt(c.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS);
                brightness = String.valueOf(b);
            } catch (Exception ignored) {
            }
            String timeout = "غير محدد";
            try {
                int sec = Settings.System.getInt(c.getContentResolver(), Settings.System.SCREEN_OFF_TIMEOUT) / 1000;
                timeout = sec >= 60 ? (sec / 60) + " دقيقة" : sec + " ثانية";
            } catch (Exception ignored) {
            }
            return "🖥️ <b>تقرير حالة شاشة الهاتف والطاقة</b>\n\n"
                    + "💡 <b>حالة الشاشة الحالية:</b> " + (interactive ? "الشاشة مضاءة ونشطة الآن 🟢" : "الشاشة مقفلة / في وضع السكون 💤") + "\n"
                    + "☀️ <b>نسبة سطوع الشاشة:</b> " + brightness + "\n"
                    + "⏳ <b>مهلة إطفاء الشاشة التلقائي:</b> " + timeout + "\n"
                    + "🔋 <b>وضع توفير الطاقة (Battery Saver):</b> " + (powerSave ? "مفعل 🟡" : "معطل ⚪") + "\n"
                    + "🛌 <b>وضع السكون العميق (Doze Mode):</b> " + (idle ? "نشط 🌙" : "غير نشط") + "\n";
        } catch (Exception e) {
            return "❌ خطأ أثناء فحص الشاشة: " + e.getLocalizedMessage();
        }
    }

    public static String deviceInfo(Context c, String title) {
        Intent intent = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int level = intent == null ? -1 : intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = intent == null ? 100 : intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        int percent = scale > 0 ? (int) (level * 100f / scale) : -1;
        int status = intent == null ? -1 : intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        String charging = status == BatteryManager.BATTERY_STATUS_CHARGING ? "جاري الشحن ⚡"
                : status == BatteryManager.BATTERY_STATUS_FULL ? "مكتملة ✅" : "تعمل على البطارية 🔋";
        int temp = intent == null ? 0 : intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0);

        StatFs data = new StatFs(Environment.getDataDirectory().getAbsolutePath());
        long total = data.getBlockCountLong() * data.getBlockSizeLong();
        long free = data.getAvailableBlocksLong() * data.getBlockSizeLong();
        long used = total - free;
        int usedPercent = total > 0 ? (int) (used * 100 / total) : 0;

        ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        if (am != null) am.getMemoryInfo(mi);

        String resolution;
        try {
            WindowManager wm = (WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
            android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
            wm.getDefaultDisplay().getMetrics(dm);
            resolution = dm.widthPixels + " x " + dm.heightPixels;
        } catch (Exception e) {
            resolution = "غير معروف";
        }

        long up = SystemClock.elapsedRealtime();
        String uptime = (up / 86400000L) + " يوم و " + ((up / 3600000L) % 24) + " ساعة و " + ((up / 60000L) % 60) + " دقيقة";

        String appVersion;
        try {
            appVersion = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (Exception e) {
            appVersion = "2.0";
        }

        StringBuilder sb = new StringBuilder();
        sb.append("🤖 <b>Phone Backup</b>\n");
        sb.append(title).append('\n').append(Ui.SEP);

        sb.append(Ui.sectionLabel("الجهاز والموديل"));
        sb.append('\n').append(Ui.kv("الشركة المصنعة", Build.MANUFACTURER));
        sb.append('\n').append(Ui.kv("الموديل", Build.MODEL));
        sb.append('\n').append(Ui.kv("الاسم الرمزي", Build.DEVICE));
        sb.append('\n').append(Ui.kv("الماركة", Build.BRAND));

        sb.append(Ui.sectionLabel("نظام التشغيل"));
        sb.append('\n').append(Ui.kv("أندرويد", "Android " + Build.VERSION.RELEASE
                + " (API " + Build.VERSION.SDK_INT + ")"));
        sb.append('\n').append(Ui.kv("إصدار التطبيق", "v" + appVersion));
        sb.append('\n').append(Ui.kv("مدة عمل الجهاز", uptime));

        sb.append(Ui.sectionLabel("الشبكة"));
        sb.append('\n').append(Ui.kv("IP الداخلي", localIp()));

        sb.append(Ui.sectionLabel("البطارية"));
        sb.append('\n').append(Ui.kv("الشحن", percent + "%"));
        sb.append('\n').append(Ui.kv("الحالة", charging));
        sb.append('\n').append(Ui.kv("الحرارة", (temp / 10f) + " °C"));

        sb.append(Ui.sectionLabel("الذاكرة والتخزين"));
        sb.append('\n').append(Ui.kv("مساحة الهاتف", gb(free) + " فارغة من " + gb(total)
                + " (" + usedPercent + "% مستخدم)"));
        sb.append('\n').append(Ui.kv("الرام", gb(mi.availMem) + " متاحة من " + gb(mi.totalMem)));
        sb.append('\n').append(Ui.kv("دقة الشاشة", resolution));

        sb.append('\n').append(Ui.foot());
        return sb.toString();
    }

    public static String appLabel(Context c, String pkg) {
        try {
            PackageManager pm = c.getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            return String.valueOf(pm.getApplicationLabel(ai));
        } catch (Exception e) {
            return pkg;
        }
    }

    private static String gb(long bytes) {
        return String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024 * 1024));
    }
}
