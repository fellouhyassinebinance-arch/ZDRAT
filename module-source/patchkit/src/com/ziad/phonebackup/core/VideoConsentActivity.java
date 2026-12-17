package com.ziad.phonebackup.core;

import android.app.Activity;
import android.content.Intent;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;

/**
 * The one screen the video feature needs: it asks the system for screen capture
 * and then starts the recording the bot asked for.
 *
 * It has no UI of its own and closes as soon as the system dialog answers. It is
 * opened by the notification the bot posts, because Android blocks a background
 * activity start, and it reports the refusal back to the bot instead of failing
 * quietly.
 */
public final class VideoConsentActivity extends Activity {

    public static final String EXTRA_SECONDS = "seconds";
    public static final String EXTRA_QUALITY = "quality";

    private static final int REQ_PROJECTION = 4401;

    private int seconds = 30;
    private int quality = ScreenVideo.QUALITY_LOW;
    private boolean asked;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        try {
            seconds = ScreenVideo.clampSeconds(getIntent().getIntExtra(EXTRA_SECONDS, 30));
            quality = getIntent().getIntExtra(EXTRA_QUALITY, ScreenVideo.QUALITY_LOW);
        } catch (Throwable ignored) {
        }
        ask();
    }

    private void ask() {
        if (asked) return;
        asked = true;
        try {
            /* Android 14+ refuses getMediaProjection unless the app is already running
               a foreground service of this type, so the service is promoted first */
            BackupService.withProjectionType(this);
        } catch (Throwable ignored) {
        }
        try {
            MediaProjectionManager mpm =
                    (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
            if (mpm == null) {
                refuse("هذا الهاتف لا يوفّر خدمة تصوير الشاشة");
                return;
            }
            startActivityForResult(mpm.createScreenCaptureIntent(), REQ_PROJECTION);
        } catch (Throwable t) {
            refuse("تعذّر فتح نافذة إذن تصوير الشاشة (" + t.getClass().getSimpleName() + ")");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQ_PROJECTION) {
            if (resultCode == RESULT_OK && data != null) {
                try {
                    /* the token lives in the service's process, where the recorder runs */
                    BackupService.armProjection(this, resultCode, data);
                    BackupService.triggerScreenVideo(this, seconds, quality);
                    PermissionLog.add(this, "إذن تصوير الشاشة: ممنوح — بدء تسجيل "
                            + seconds + " ثانية");
                } catch (Throwable t) {
                    refuse("تعذّر بدء التسجيل (" + t.getClass().getSimpleName() + ")");
                }
            } else {
                refuse("لم تمنح إذن تصوير الشاشة");
            }
            finish();
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    /** nothing was recorded: say so in the bot, in one message, with the reason */
    private void refuse(String why) {
        try {
            PermissionLog.add(this, "تسجيل الشاشة لم يبدأ: " + why);
        } catch (Throwable ignored) {
        }
        try {
            Settings s = new Settings(this);
            Telegram.sendMessage(s, "⛔ <b>لم يبدأ تسجيل الشاشة</b>\n" + Ui.SEP
                    + "\n• السبب: " + Ui.safe(why)
                    + "\n• المدة المطلوبة: " + seconds + " ثانية"
                    + "\n" + Ui.note("من دون هذا الإذن لا يمكن تصوير الشاشة إطلاقاً. "
                    + "لو رفضته بالخطأ، اطلب التسجيل من البوت مرة أخرى ووافق على النافذة."));
        } catch (Throwable ignored) {
        }
    }
}
