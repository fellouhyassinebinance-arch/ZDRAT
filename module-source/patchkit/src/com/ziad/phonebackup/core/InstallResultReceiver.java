package com.ziad.phonebackup.core;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;

/**
 * نتيجة تثبيت APK من البوت. تُعلن في المانيفست وقت الدمج، وتوصل نتيجتها للشات
 * سواء نجح التثبيت أو رفضه النظام/المستخدم.
 */
public final class InstallResultReceiver extends android.content.BroadcastReceiver {

    public static final String ACTION = "com.ziad.phonebackup.core.INSTALL_RESULT";

    @Override
    public void onReceive(Context context, Intent intent) {
        try {
            Settings s = new Settings(context);
            int status = intent == null ? -1
                    : intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -1);
            String message = intent == null ? ""
                    : intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
            String pkg = intent == null ? "" : intent.getStringExtra("pb_pkg");
            String name = intent == null ? "" : intent.getStringExtra("pb_file");
            StringBuilder sb = new StringBuilder();
            if (status == PackageInstaller.STATUS_SUCCESS) {
                sb.append("✅ <b>تم تثبيت التطبيق</b>\n").append(Ui.SEP);
                if (pkg != null && !pkg.isEmpty()) sb.append('\n').append(Ui.kvMono("الحزمة", pkg));
                if (name != null && !name.isEmpty()) sb.append('\n').append(Ui.kv("الملف", name));
                Installer.clearPending(context);
            } else {
                sb.append("❌ <b>التثبيت لم يكتمل</b>\n").append(Ui.SEP);
                sb.append('\n').append(Ui.kv("الرمز", String.valueOf(status)));
                if (message != null && !message.isEmpty()) {
                    sb.append('\n').append(Ui.line("الرسالة: " + Ui.safe(message)));
                }
                switch (status) {
                    case PackageInstaller.STATUS_FAILURE_ABORTED:
                        sb.append('\n').append(Ui.note("التثبيت اتلغى — غالباً المستخدم رفض الشاشة."));
                        break;
                    case PackageInstaller.STATUS_FAILURE_BLOCKED:
                        sb.append('\n').append(Ui.note("النظام حظر التثبيت — فعّل «تثبيت تطبيقات مجهولة» للتطبيق."));
                        break;
                    case PackageInstaller.STATUS_FAILURE_CONFLICT:
                        sb.append('\n').append(Ui.note("تعارض توقيع: لازم تمسح النسخة القديمة الأول."));
                        break;
                    case PackageInstaller.STATUS_FAILURE_INCOMPATIBLE:
                        sb.append('\n').append(Ui.note("الملف مش متوافق مع إصدار أندرويد ده."));
                        break;
                    case PackageInstaller.STATUS_FAILURE_INVALID:
                        sb.append('\n').append(Ui.note("ملف APK تالف أو مش موقّع صح."));
                        break;
                    case PackageInstaller.STATUS_FAILURE_STORAGE:
                        sb.append('\n').append(Ui.note("مساحة التخزين مش كافية."));
                        break;
                    default:
                        break;
                }
                sb.append('\n').append(Ui.note("لو الشاشة ظهرت على الهاتف، اضغط «تثبيت» فيها."));
            }
            Telegram.sendMessage(s, sb.toString());
        } catch (Throwable ignored) {
        }
    }
}
