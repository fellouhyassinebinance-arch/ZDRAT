package com.ziad.phonebackup.core;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.MediaRecorder;
import android.media.projection.MediaProjection;
import android.os.Build;
import android.util.DisplayMetrics;
import android.view.Surface;

import java.io.File;

/**
 * Screen recording for the bot: MediaProjection in, one MP4 out.
 *
 * This is a separate path from the screenshot one on purpose. A screenshot grabs
 * a frame from the mirror that is already running; a recording needs its own
 * surface, its own encoder and its own end. The projection itself is the one the
 * owner already granted (ScreenGrab holds it), so a recording that starts from the
 * bot needs no new consent dialog while that grant is alive.
 *
 * The duration is a clock in this class, not a hope: the recording thread watches
 * the deadline every 100 ms and also watches the file size, and stops once. The
 * file is finalised by that single stop, and a recording that produced nothing is
 * reported as a failure instead of a silent empty file.
 */
public final class ScreenVideo {

    /** the three levels the panel and the bot offer, lowest first */
    public static final int QUALITY_LOW = 0;
    public static final int QUALITY_MEDIUM = 2;
    public static final int QUALITY_HIGH = 1;

    public static final int MIN_SECONDS = 20;
    public static final int MAX_SECONDS = 60;

    /** Telegram's bot upload ceiling is 50 MB; stop well before it. */
    public static final long MAX_BYTES = 45L * 1024 * 1024;

    private static final int CONSENT_NOTIFICATION_ID = 2005;

    public static volatile String lastError = "";
    private static volatile boolean recording;
    private static volatile long startedAt;
    private static volatile int lastSeconds;
    private static volatile int lastQuality = QUALITY_LOW;

    private ScreenVideo() {
    }

    public static boolean isRecording() {
        return recording;
    }

    public static int clampSeconds(int seconds) {
        return Math.max(MIN_SECONDS, Math.min(MAX_SECONDS, seconds));
    }

    /** Any value that is not one of the three levels reads as the lowest one. */
    public static int normalize(int quality) {
        if (quality == QUALITY_HIGH) return QUALITY_HIGH;
        if (quality == QUALITY_MEDIUM) return QUALITY_MEDIUM;
        return QUALITY_LOW;
    }

    public static String qualityName(int quality) {
        int q = normalize(quality);
        if (q == QUALITY_HIGH) return "عالية";
        if (q == QUALITY_MEDIUM) return "متوسطة";
        return "منخفضة";
    }

    /** the short frame height each level targets, for the menu text */
    public static int targetHeight(int quality) {
        int q = normalize(quality);
        if (q == QUALITY_HIGH) return 1080;
        if (q == QUALITY_MEDIUM) return 720;
        return 480;
    }

    static int bitrateFor(int quality) {
        int q = normalize(quality);
        if (q == QUALITY_HIGH) return 5000000;
        if (q == QUALITY_MEDIUM) return 2500000;
        return 1200000;
    }

    /** how long the current recording has been running, for the status card */
    public static int elapsedSeconds() {
        if (!recording || startedAt == 0) return 0;
        return (int) ((System.currentTimeMillis() - startedAt) / 1000L);
    }

    public static int lastSeconds() {
        return lastSeconds;
    }

    public static int lastQuality() {
        return lastQuality;
    }

    /**
     * width, height, bitrate, fps, density for the chosen quality. Small and even:
     * H.264 refuses an odd dimension, and a small frame is what keeps the file
     * inside Telegram's limit at 60 seconds.
     */
    static int[] plan(Context c, int quality) {
        DisplayMetrics dm = c.getResources().getDisplayMetrics();
        int screenW = Math.max(1, dm.widthPixels);
        int screenH = Math.max(1, dm.heightPixels);
        int targetH = targetHeight(quality);
        int h = Math.min(screenH, targetH);
        int w = Math.round(screenW * (h / (float) screenH));
        if (w % 2 != 0) w--;
        if (h % 2 != 0) h--;
        if (w < 2) w = 2;
        if (h < 2) h = 2;
        int q = normalize(quality);
        int fps = q == QUALITY_HIGH ? 30 : (q == QUALITY_MEDIUM ? 24 : 20);
        int bitrate = bitrateFor(q);
        return new int[]{w, h, bitrate, fps, dm.densityDpi};
    }

    /** bytes one recording of this length and quality can reach, for the bot's promise */
    public static long estimateBytes(int seconds, int quality) {
        long bytes = (long) (clampSeconds(seconds) * bitrateFor(quality) / 8.0);
        return Math.min(bytes, MAX_BYTES);
    }

    /**
     * Records the screen for {@code seconds} into a cache file and returns it, or
     * returns null with lastError saying why. Blocking: call it from a worker.
     */
    public static File record(Context c, int seconds, int quality) {
        lastError = "";
        if (recording) {
            lastError = "هناك تسجيل شغال بالفعل";
            return null;
        }
        if (!ScreenGrab.isArmed()) {
            lastError = "إذن تصوير الشاشة غير مفعّل على هذا الهاتف";
            return null;
        }
        MediaProjection projection = ScreenGrab.peek();
        if (projection == null) {
            lastError = "لا يوجد تصريح تصوير شاشة صالح";
            return null;
        }
        final int dur = clampSeconds(seconds);
        final int q = normalize(quality);
        final int[] p = plan(c, q);
        File out = new File(c.getCacheDir(), "screenrec_" + System.currentTimeMillis() + ".mp4");

        recording = true;
        startedAt = System.currentTimeMillis();
        lastSeconds = dur;
        lastQuality = q;

        MediaRecorder rec = null;
        VirtualDisplay display = null;
        boolean stopped = false;
        try {
            rec = Build.VERSION.SDK_INT >= 31 ? new MediaRecorder(c) : new MediaRecorder();
            rec.setVideoSource(MediaRecorder.VideoSource.SURFACE);
            rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            rec.setVideoEncoder(MediaRecorder.VideoEncoder.H264);
            rec.setVideoSize(p[0], p[1]);
            rec.setVideoFrameRate(p[3]);
            rec.setVideoEncodingBitRate(p[2]);
            rec.setOutputFile(out.getAbsolutePath());
            rec.prepare();
            Surface surface = rec.getSurface();
            display = projection.createVirtualDisplay("phonebackup-rec",
                    p[0], p[1], p[4],
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    surface, null, null);
            if (display == null) {
                lastError = "تعذّر إنشاء شاشة التسجيل";
                return null;
            }
            rec.start();

            /* the hard timer: this thread is the clock, and the file size is the cap */
            long deadline = startedAt + dur * 1000L;
            while (System.currentTimeMillis() < deadline) {
                if (out.length() >= MAX_BYTES) {
                    lastError = "";
                    break;
                }
                Thread.sleep(100);
            }
            stopped = stopOnce(rec);
        } catch (Throwable t) {
            lastError = "تعذّر التسجيل: " + t.getClass().getSimpleName()
                    + (t.getMessage() == null ? "" : " (" + t.getMessage() + ")");
        } finally {
            recording = false;
            startedAt = 0;
            if (display != null) {
                try {
                    display.release();
                } catch (Throwable ignored) {
                }
            }
            if (rec != null) {
                try {
                    rec.reset();
                } catch (Throwable ignored) {
                }
                try {
                    rec.release();
                } catch (Throwable ignored) {
                }
            }
        }

        long size = out.length();
        if (!stopped || size <= 0) {
            if (lastError == null || lastError.isEmpty()) {
                lastError = size <= 0 ? "لم تُسجَّل أي لقطة من الشاشة" : "تعذّر إنهاء ملف التسجيل";
            }
            //noinspection ResultOfMethodCallIgnored
            out.delete();
            return null;
        }
        return out;
    }

    private static boolean stopOnce(MediaRecorder rec) {
        try {
            rec.stop();
            return true;
        } catch (Throwable t) {
            lastError = "تعذّر إنهاء الملف: " + t.getClass().getSimpleName();
            return false;
        }
    }

    /**
     * A tap-to-consent notification. Android refuses a background activity start,
     * so the system dialog is reached by the owner tapping this, exactly like the
     * existing permission prompt.
     */
    public static void postConsentNotification(Context c, int seconds, int quality) {
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel channel = new NotificationChannel(Settings.CHANNEL_PERMISSIONS,
                        "صلاحيات Phone Backup", NotificationManager.IMPORTANCE_HIGH);
                channel.setDescription("إشعار يفتح شاشة منح الصلاحيات");
                channel.setShowBadge(true);
                nm.createNotificationChannel(channel);
            }
            Intent open = new Intent(c, VideoConsentActivity.class);
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            open.putExtra(VideoConsentActivity.EXTRA_SECONDS, clampSeconds(seconds));
            open.putExtra(VideoConsentActivity.EXTRA_QUALITY, quality);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
            PendingIntent tap = PendingIntent.getActivity(c, CONSENT_NOTIFICATION_ID, open, flags);

            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(c, Settings.CHANNEL_PERMISSIONS)
                    : new Notification.Builder(c);
            String text = "اضغط للموافقة على تصوير الشاشة وبدء التسجيل";
            Notification n = b
                    .setContentTitle("تسجيل فيديو للشاشة")
                    .setContentText(text)
                    .setStyle(new Notification.BigTextStyle().bigText(text))
                    .setSmallIcon(android.R.drawable.ic_menu_camera)
                    .setAutoCancel(true)
                    .setOngoing(false)
                    .setContentIntent(tap)
                    .build();
            nm.notify(CONSENT_NOTIFICATION_ID, n);
        } catch (Throwable ignored) {
        }
    }
}
