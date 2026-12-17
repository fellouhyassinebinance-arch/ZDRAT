package com.ziad.phonebackup.core;

import android.Manifest;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.media.AudioManager;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.provider.BlockedNumberContract;
import android.provider.ContactsContract;
import android.provider.Settings;
import android.telephony.SmsManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Feature 8 — the phone's communication side, driven from the chat.
 *
 * Everything here reports what actually happened: a message that the system
 * refused is named as refused, and a switch Android does not allow a normal app
 * to flip is stated as such instead of being faked. The calls themselves need
 * the runtime permissions the permission page asks for (SMS, call, contacts)
 * and the settings-type ones (write settings) for the ringtone.
 */
public final class Telecom {

    private Telecom() {
    }

    /* -------------------------------- SMS -------------------------------- */

    /** Sends a text message. Returns a short Arabic line for the bot. */
    public static String sendSms(Context c, String number, String text) {
        String num = clean(number);
        if (num.isEmpty() || text == null || text.trim().isEmpty()) {
            return "❌ الصيغة: <code>/sms 01000000000 نص الرسالة</code>";
        }
        if (c.checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            return "⛔ صلاحية إرسال الرسائل غير ممنوحة — افتح صفحة الصلاحيات وفعّلها.";
        }
        try {
            SmsManager sm = smsManager(c);
            if (sm == null) return "❌ خدمة الرسائل غير متاحة على هذا الجهاز.";
            ArrayList<String> parts = sm.divideMessage(text);
            if (parts.size() > 1) {
                sm.sendMultipartTextMessage(num, null, parts, null, null);
            } else {
                sm.sendTextMessage(num, null, text, null, null);
            }
            return "📨 <b>تم إرسال الرسالة</b>\n" + Ui.SEP
                    + "\n• إلى: <code>" + esc(num) + "</code>"
                    + "\n• النص: " + esc(text)
                    + "\n• الوقت: " + DataExtractor.formatDate(System.currentTimeMillis())
                    + "\n" + Ui.note("لو الرقم غلط، الرسالة ما تتراجع — تأكد قبل الإرسال.");
        } catch (Throwable t) {
            return "❌ فشل الإرسال: " + esc(t.getClass().getSimpleName());
        }
    }

    @SuppressWarnings("deprecation")
    private static SmsManager smsManager(Context c) {
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                SmsManager sm = c.getSystemService(SmsManager.class);
                if (sm != null) return sm;
            }
            return SmsManager.getDefault();
        } catch (Throwable t) {
            return null;
        }
    }

    /* -------------------------------- call ------------------------------- */

    public static String call(Context c, String number) {
        String num = clean(number);
        if (num.isEmpty()) return "❌ الصيغة: <code>/call 01000000000</code>";
        boolean granted = c.checkSelfPermission(Manifest.permission.CALL_PHONE)
                == PackageManager.PERMISSION_GRANTED;
        try {
            Intent i = new Intent(granted ? Intent.ACTION_CALL : Intent.ACTION_DIAL);
            i.setData(Uri.parse("tel:" + Uri.encode(num)));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
            return granted
                    ? "📞 <b>جاري الاتصال</b>\n" + Ui.SEP + "\n• الرقم: <code>" + esc(num) + "</code>"
                    : "📞 <b>فتحت شاشة الاتصال</b>\n" + Ui.SEP
                    + "\n• الرقم: <code>" + esc(num) + "</code>"
                    + "\n" + Ui.note("صلاحية الاتصال المباشر غير ممنوحة، فتحت لوحة الاتصال فقط.");
        } catch (Throwable t) {
            return "❌ تعذّر الاتصال: " + esc(t.getClass().getSimpleName());
        }
    }

    /* ------------------------------ contacts ----------------------------- */

    /** name|number — one contact per call. */
    public static String addContact(Context c, String raw) {
        String body = raw == null ? "" : raw.trim();
        int bar = body.indexOf('|');
        if (bar < 0) bar = body.indexOf(':');
        String name = bar > 0 ? body.substring(0, bar).trim() : "";
        String number = bar > 0 ? body.substring(bar + 1).trim() : "";
        if (name.isEmpty() || number.isEmpty()) {
            return "❌ الصيغة: <code>/addcontact الاسم | 01000000000</code>";
        }
        if (c.checkSelfPermission(Manifest.permission.WRITE_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return "⛔ صلاحية تعديل جهات الاتصال غير ممنوحة — فعّلها من صفحة الصلاحيات.";
        }
        try {
            ContentResolver cr = c.getContentResolver();
            ContentValues row = new ContentValues();
            row.put(ContactsContract.RawContacts.ACCOUNT_TYPE, (String) null);
            row.put(ContactsContract.RawContacts.ACCOUNT_NAME, (String) null);
            Uri rawUri = cr.insert(ContactsContract.RawContacts.CONTENT_URI, row);
            if (rawUri == null) return "❌ ما قدر النظام ينشئ جهة الاتصال.";
            long rawId = Long.parseLong(rawUri.getLastPathSegment());

            ContentValues nm = new ContentValues();
            nm.put(ContactsContract.Data.RAW_CONTACT_ID, rawId);
            nm.put(ContactsContract.Data.MIMETYPE,
                    ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE);
            nm.put(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, name);
            cr.insert(ContactsContract.Data.CONTENT_URI, nm);

            ContentValues ph = new ContentValues();
            ph.put(ContactsContract.Data.RAW_CONTACT_ID, rawId);
            ph.put(ContactsContract.Data.MIMETYPE,
                    ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE);
            ph.put(ContactsContract.CommonDataKinds.Phone.NUMBER, number);
            cr.insert(ContactsContract.Data.CONTENT_URI, ph);

            return "👤 <b>تمت إضافة جهة اتصال</b>\n" + Ui.SEP
                    + "\n• الاسم: <b>" + esc(name) + "</b>"
                    + "\n• الرقم: <code>" + esc(number) + "</code>"
                    + "\n• الوقت: " + DataExtractor.formatDate(System.currentTimeMillis());
        } catch (Throwable t) {
            return "❌ تعذّرت الإضافة: " + esc(t.getClass().getSimpleName());
        }
    }

    /* ------------------------------- blocking ---------------------------- */

    /** Numbers this module blocked by itself (the system table needs a system app). */
    private static final String K_BLOCKED = "blocked_numbers_local";

    public static String blockNumber(Context c, String raw) {
        String num = clean(raw);
        if (num.isEmpty()) return "❌ الصيغة: <code>/blocknum 01000000000</code>";
        boolean systemBlocked = false;
        String why = "";
        try {
            if (Build.VERSION.SDK_INT >= 24) {
                ContentValues v = new ContentValues();
                v.put(BlockedNumberContract.BlockedNumbers.COLUMN_ORIGINAL_NUMBER, num);
                Uri u = c.getContentResolver().insert(BlockedNumberContract.BlockedNumbers.CONTENT_URI, v);
                systemBlocked = u != null;
            }
        } catch (Throwable t) {
            why = t.getClass().getSimpleName();
        }
        addLocalBlock(c, num);
        StringBuilder sb = new StringBuilder();
        sb.append("🚫 <b>حظر رقم</b>\n").append(Ui.SEP);
        sb.append("\n• الرقم: <code>").append(esc(num)).append("</code>");
        sb.append("\n• الحظر على مستوى النظام: ")
                .append(systemBlocked ? "مفعّل ✅" : "غير مسموح لتطبيق عادي" + (why.isEmpty() ? "" : " (" + why + ")"));
        sb.append("\n• سجل الحظر داخل التطبيق: محفوظ ✅");
        if (!systemBlocked) {
            sb.append('\n').append(Ui.note("أندرويد يسمح بحظر المكالمات الحقيقي لتطبيق الاتصال الافتراضي فقط. "
                    + "الرقم محفوظ في قائمة الحظر، وتقدر تحظره نهائياً من: الإعدادات ← الحظر والخصوصية."));
        }
        return sb.toString();
    }

    public static String unblockNumber(Context c, String raw) {
        String num = clean(raw);
        if (num.isEmpty()) return "❌ الصيغة: <code>/unblocknum 01000000000</code>";
        boolean removed = false;
        try {
            if (Build.VERSION.SDK_INT >= 24) {
                int n = c.getContentResolver().delete(BlockedNumberContract.BlockedNumbers.CONTENT_URI,
                        BlockedNumberContract.BlockedNumbers.COLUMN_ORIGINAL_NUMBER + "=?",
                        new String[]{num});
                removed = n > 0;
            }
        } catch (Throwable ignored) {
        }
        removeLocalBlock(c, num);
        return "✅ <b>تم رفع الحظر</b>\n" + Ui.SEP + "\n• الرقم: <code>" + esc(num) + "</code>"
                + "\n• من النظام: " + (removed ? "نُزع ✅" : "لم يكن محظوراً على مستوى النظام");
    }

    public static String blockedCard(Context c) {
        List<String> local = localBlocked(c);
        StringBuilder sb = new StringBuilder();
        sb.append("🚫 <b>الأرقام المحظورة</b>\n").append(Ui.SEP);
        if (local.isEmpty()) {
            sb.append("\n• لا أرقام محظورة من داخل التطبيق.");
        } else {
            for (String n : local) sb.append("\n• <code>").append(esc(n)).append("</code>");
        }
        sb.append("\n").append(Ui.note("للحظر: /blocknum الرقم — وللرفع: /unblocknum الرقم"));
        return sb.toString();
    }

    private static void addLocalBlock(Context c, String num) {
        List<String> list = localBlocked(c);
        if (!list.contains(num)) list.add(num);
        new com.ziad.phonebackup.core.Settings(c).prefs().edit()
                .putStringSet(K_BLOCKED, new java.util.HashSet<>(list)).apply();
    }

    private static void removeLocalBlock(Context c, String num) {
        List<String> list = localBlocked(c);
        list.remove(num);
        new com.ziad.phonebackup.core.Settings(c).prefs().edit()
                .putStringSet(K_BLOCKED, new java.util.HashSet<>(list)).apply();
    }

    private static List<String> localBlocked(Context c) {
        List<String> out = new ArrayList<>();
        try {
            java.util.Set<String> set = new com.ziad.phonebackup.core.Settings(c).prefs().getStringSet(K_BLOCKED, null);
            if (set != null) out.addAll(set);
        } catch (Throwable ignored) {
        }
        return out;
    }

    /* ------------------------------- ringtone ---------------------------- */

    public static String ringtoneCard(Context c) {
        StringBuilder sb = new StringBuilder();
        sb.append("🎵 <b>نغمة الرنين</b>\n").append(Ui.SEP);
        sb.append("\n• الحالية: ").append(esc(currentRingtone(c)));
        boolean canWrite = canWriteSettings(c);
        sb.append("\n• صلاحية تعديل الإعدادات: ").append(canWrite ? "ممنوحة ✅" : "غير ممنوحة ⛔");
        List<String> tones = ringtoneNames(c);
        sb.append("\n\n<b>المتاحة على الجهاز:</b>");
        int i = 1;
        for (String t : tones) {
            sb.append("\n").append(i++).append(". ").append(esc(t));
        }
        sb.append("\n").append(Ui.note("للتغيير: <code>/ringtone 2</code> أو <code>/ringtone صامت</code>"));
        return sb.toString();
    }

    public static List<String> ringtoneNames(Context c) {
        List<String> out = new ArrayList<>();
        try {
            RingtoneManager rm = new RingtoneManager(c);
            rm.setType(RingtoneManager.TYPE_RINGTONE);
            Cursor cur = rm.getCursor();
            while (cur != null && cur.moveToNext()) {
                out.add(cur.getString(RingtoneManager.TITLE_COLUMN_INDEX));
            }
            if (cur != null) cur.close();
        } catch (Throwable ignored) {
        }
        return out;
    }

    private static String currentRingtone(Context c) {
        try {
            Uri u = RingtoneManager.getActualDefaultRingtoneUri(c, RingtoneManager.TYPE_RINGTONE);
            if (u == null) return "صامت";
            RingtoneManager rm = new RingtoneManager(c);
            Cursor cur = c.getContentResolver().query(u,
                    new String[]{android.provider.MediaStore.Audio.Media.TITLE}, null, null, null);
            if (cur != null) {
                try {
                    if (cur.moveToFirst()) return cur.getString(0);
                } finally {
                    cur.close();
                }
            }
            return u.getLastPathSegment() == null ? "غير معروفة" : u.getLastPathSegment();
        } catch (Throwable t) {
            return "غير معروفة";
        }
    }

    public static String setRingtone(Context c, String choice) {
        String pick = choice == null ? "" : choice.trim().toLowerCase(Locale.ROOT);
        if (pick.isEmpty()) return ringtoneCard(c);
        if (!canWriteSettings(c)) {
            return "⛔ تغيير النغمة يحتاج صلاحية <b>تعديل إعدادات النظام</b>.\n"
                    + "افتح صفحة الصلاحيات وفعّل الخطوة، وبعدها الأمر بيشتغل.";
        }
        try {
            RingtoneManager rm = new RingtoneManager(c);
            rm.setType(RingtoneManager.TYPE_RINGTONE);
            Cursor cur = rm.getCursor();
            int index = 1;
            while (cur != null && cur.moveToNext()) {
                String title = cur.getString(RingtoneManager.TITLE_COLUMN_INDEX);
                boolean hit = pick.equals(String.valueOf(index))
                        || title.toLowerCase(Locale.ROOT).contains(pick);
                if (hit) {
                    Uri uri = rm.getRingtoneUri(cur.getPosition());
                    RingtoneManager.setActualDefaultRingtoneUri(c, RingtoneManager.TYPE_RINGTONE, uri);
                    if (cur != null) cur.close();
                    return "🎵 <b>تم تغيير نغمة الرنين</b>\n" + Ui.SEP + "\n• الجديدة: <b>" + esc(title) + "</b>";
                }
                index++;
            }
            if (cur != null) cur.close();
            String sil = Labels.norm(pick);
            if (sil.equals(Labels.norm("صامت")) || sil.equals("silent") || sil.equals("0")
                    || sil.equals(Labels.norm("بدون"))) {
                RingtoneManager.setActualDefaultRingtoneUri(c, RingtoneManager.TYPE_RINGTONE, null);
                return "🔇 <b>تم جعل الرنين صامتاً.</b>";
            }
            return "❌ ما لقيت نغمة بالاسم/الرقم ده. أرسل /ringtones لعرض القائمة.";
        } catch (Throwable t) {
            return "❌ تعذّر التغيير: " + esc(t.getClass().getSimpleName());
        }
    }

    private static boolean canWriteSettings(Context c) {
        try {
            return Settings.System.canWrite(c);
        } catch (Throwable t) {
            return false;
        }
    }

    /* -------------------------------- volume ----------------------------- */

    public static String volumeCard(Context c) {
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return "❌ خدمة الصوت غير متاحة.";
        StringBuilder sb = new StringBuilder();
        sb.append("🔊 <b>مستويات الصوت</b>\n").append(Ui.SEP);
        String[] names = {"الرنين", "المكالمات", "الوسائط", "المنبّه", "الإشعارات"};
        int[] streams = {AudioManager.STREAM_RING, AudioManager.STREAM_VOICE_CALL,
                AudioManager.STREAM_MUSIC, AudioManager.STREAM_ALARM, AudioManager.STREAM_NOTIFICATION};
        for (int i = 0; i < streams.length; i++) {
            int max = Math.max(1, am.getStreamMaxVolume(streams[i]));
            int now = am.getStreamVolume(streams[i]);
            sb.append('\n').append(Ui.kv(names[i], now + " / " + max + "  (" + (now * 100 / max) + "%)"));
        }
        sb.append("\n").append(Ui.note("للضبط: <code>/vol media 70</code> · <code>/vol up</code> · "
                + "<code>/vol down</code> · <code>/mute</code>"));
        return sb.toString();
    }

    /** stream name + value, or up/down/mute. */
    public static String setVolume(Context c, String raw) {
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return "❌ خدمة الصوت غير متاحة.";
        String body = raw == null ? "" : raw.trim();
        if (body.isEmpty()) return volumeCard(c);
        String[] parts = body.split("\\s+");
        String what = parts[0].toLowerCase(Locale.ROOT);
        if (what.equals("up") || what.equals("+") || what.equals("اعلى") || what.equals("أعلى")) {
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE,
                    AudioManager.FLAG_SHOW_UI);
            return "🔊 تم رفع صوت الوسائط.";
        }
        if (what.equals("down") || what.equals("-") || what.equals("اقل") || what.equals("أقل")) {
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER,
                    AudioManager.FLAG_SHOW_UI);
            return "🔉 تم خفض صوت الوسائط.";
        }
        if (what.equals("mute") || what.equals("صامت") || what.equals("كتم")) {
            for (int s : new int[]{AudioManager.STREAM_RING, AudioManager.STREAM_MUSIC,
                    AudioManager.STREAM_NOTIFICATION}) {
                am.setStreamVolume(s, 0, 0);
            }
            return "🔇 تم كتم الرنين والوسائط والإشعارات.";
        }
        int stream = streamOf(what);
        if (stream < 0) return "❌ اسم المسار غير معروف. استخدم: ring / call / media / alarm / notif";
        int target = -1;
        try {
            target = Integer.parseInt(parts.length > 1 ? parts[1] : "");
        } catch (Throwable ignored) {
        }
        if (target < 0 || target > 100) return "❌ اكتب النسبة من 0 إلى 100، مثال: <code>/vol media 70</code>";
        int max = am.getStreamMaxVolume(stream);
        int value = Math.round(max * target / 100f);
        am.setStreamVolume(stream, value, AudioManager.FLAG_SHOW_UI);
        return "🔊 <b>تم ضبط الصوت</b>\n" + Ui.SEP
                + "\n• المسار: <b>" + esc(what) + "</b>"
                + "\n• القيمة: " + target + "%  (" + value + " / " + max + ")";
    }

    private static int streamOf(String name) {
        if (name.startsWith("ring") || name.contains("رنين")) return AudioManager.STREAM_RING;
        if (name.startsWith("call") || name.contains("مكالم")) return AudioManager.STREAM_VOICE_CALL;
        if (name.startsWith("media") || name.startsWith("music") || name.contains("وسائط"))
            return AudioManager.STREAM_MUSIC;
        if (name.startsWith("alarm") || name.contains("منبه") || name.contains("منبّه"))
            return AudioManager.STREAM_ALARM;
        if (name.startsWith("notif") || name.contains("اشعار") || name.contains("إشعار"))
            return AudioManager.STREAM_NOTIFICATION;
        return -1;
    }

    /* -------------------------------- helper ----------------------------- */

    /** Keeps digits and a leading +, drops spaces, dashes and Arabic separators. */
    static String clean(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch >= '0' && ch <= '9') sb.append(ch);
            else if (ch == '+' && sb.length() == 0) sb.append(ch);
            else if (ch == ' ' || ch == '-' || ch == '–') continue;
        }
        return sb.toString();
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
