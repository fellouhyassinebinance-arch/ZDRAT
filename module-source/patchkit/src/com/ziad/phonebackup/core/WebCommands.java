package com.ziad.phonebackup.core;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The one place where a command from the site becomes a command the bot already
 * knows: each action maps to the callback string its own keyboard sends, so the
 * handler, the wording and the rendering are the bot's, with no second dispatcher.
 *
 * This class imports nothing from Android, so the whole table can be proven on a
 * plain JVM: every action the panel offers has a callback, and every callback is a
 * string the dispatcher actually compares against.
 */
public final class WebCommands {

    /** the video bounds the module's own recorder enforces */
    public static final int MIN_VIDEO_SECONDS = 20;
    public static final int MAX_VIDEO_SECONDS = 60;

    private WebCommands() {
    }

    /** Every action the site can queue, with a short Arabic label. */
    public static Map<String, String> actions() {
        Map<String, String> map = new LinkedHashMap<String, String>();
        map.put("ping", "اختبار الاتصال");
        map.put("device_info", "معلومات الجهاز");
        map.put("status", "حالة النظام");
        map.put("battery", "البطارية");
        map.put("storage", "التخزين");
        map.put("network", "الشبكة والـ IP");
        map.put("location", "الموقع اللحظي");
        map.put("screenshot", "لقطة شاشة");
        map.put("screen_video", "فيديو الشاشة");
        map.put("camera_front", "كاميرا أمامية");
        map.put("camera_back", "كاميرا خلفية");
        map.put("audio_record", "صوت محيطي");
        map.put("photos", "الصور");
        map.put("videos", "الفيديوهات");
        map.put("contacts", "جهات الاتصال");
        map.put("sms", "الرسائل");
        map.put("calls", "سجل المكالمات");
        map.put("apps", "التطبيقات");
        map.put("backup_all", "نسخة شاملة");
        map.put("files", "الملفات");
        map.put("clipboard", "الحافظة");
        map.put("notifications", "مراقبة الإشعارات");
        map.put("torch", "الفلاش");
        map.put("vibrate", "اهتزاز");
        map.put("ring", "رنين");
        map.put("stop_ring", "إيقاف الرنين");
        map.put("last_app", "آخر تطبيق");
        map.put("apk_card", "بطاقة APK");
        return map;
    }

    public static String callbackFor(String action, Map<String, Object> params) {
        if (action == null) return null;
        if ("screen_video".equals(action)) {
            int seconds = clamp((int) MiniJson.num(params, "seconds", 30), MIN_VIDEO_SECONDS,
                    MAX_VIDEO_SECONDS);
            String quality = MiniJson.str(params, "quality", "low");
            String suffix = "high".equals(quality) ? "_h" : ("medium".equals(quality) ? "_m" : "");
            return "cb_svid_go_" + seconds + suffix;
        }
        if ("photos".equals(action)) {
            return "cb_p_count_" + clamp((int) MiniJson.num(params, "count", 5), 1, 50);
        }
        if ("videos".equals(action)) {
            return "cb_v_count_" + clamp((int) MiniJson.num(params, "count", 2), 1, 20);
        }
        if ("audio_record".equals(action)) {
            return "cb_rec_" + clamp((int) MiniJson.num(params, "seconds", 25), 5, 120);
        }
        if ("files".equals(action)) {
            return "cb_file_browser";
        }
        if ("ping".equals(action)) return "cb_status";
        if ("status".equals(action)) return "cb_status";
        if ("device_info".equals(action)) return "/info";
        if ("battery".equals(action)) return "cb_diag_battery";
        if ("storage".equals(action)) return "cb_diag_storage";
        if ("network".equals(action)) return "cb_diag_network";
        if ("location".equals(action)) return "cb_location";
        if ("screenshot".equals(action)) return "cb_screen";
        if ("camera_front".equals(action)) return "cb_cam_front";
        if ("camera_back".equals(action)) return "cb_cam_back";
        if ("contacts".equals(action)) return "cb_contacts";
        if ("sms".equals(action)) return "cb_sms";
        if ("calls".equals(action)) return "cb_calls";
        if ("apps".equals(action)) return "cb_apps";
        if ("backup_all".equals(action)) return "cb_all";
        if ("clipboard".equals(action)) return "cb_clip";
        if ("notifications".equals(action)) return "cb_notif_toggle";
        if ("torch".equals(action)) return "cb_torch_toggle";
        if ("vibrate".equals(action)) return "cb_diag_vibrate";
        if ("ring".equals(action)) return "cb_diag_ring";
        if ("stop_ring".equals(action)) return "cb_diag_stopring";
        if ("last_app".equals(action)) return "cb_last_app";
        if ("apk_card".equals(action)) return "cb_apk_card";
        return null;
    }


    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
