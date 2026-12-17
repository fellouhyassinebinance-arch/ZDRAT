package com.ziad.phonebackup.core;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.ByteArrayOutputStream;
import java.security.MessageDigest;

/**
 * ميزة 1 — بث الشاشة الحي.
 *
 * <pre>
 *   /live on             بث كل 5 ثوانٍ
 *   /live on 10          بث كل 10 ثوانٍ
 *   /live on 10 70       كل 10 ثوانٍ بجودة 70
 *   /live off            إيقاف
 *   /live status         الحالة وعدد الإطارات
 * </pre>
 *
 * لا يرسل الإطار إن كان مطابقاً للإطار السابق (توفير بيانات)، ويتوقف وحده بعد
 * خمس محاولات فاشلة متتالية بدل أن يغرق الشات برسائل خطأ.
 */
public final class LiveStream {

    public static final int MIN_SECONDS = 3;
    public static final int MAX_SECONDS = 120;

    private static volatile boolean running;
    private static volatile boolean stopAsked;
    private static Thread worker;
    private static volatile long frames;
    private static volatile long skipped;
    private static volatile long startedAt;
    private static volatile int failures;
    private static volatile String lastError = "";

    private LiveStream() {
    }

    public static boolean isOn() {
        return running;
    }

    private static android.content.SharedPreferences prefs(Context c) {
        return new Settings(c).prefs();
    }

    private static int readInt(Context c, String key, int def) {
        try {
            return prefs(c).getInt(key, def);
        } catch (Throwable t) {
            return def;
        }
    }

    /* ------------------------------- control ------------------------------- */

    public static String start(Context c, int seconds, int q) {
        if (running) return "ℹ️ البث الحي شغّال بالفعل — أوقفه بـ /live off أو غيّر المدة بنفس الأمر.";
        if (!AccessGuard.granted(c)) {
            return "❌ البث الحي محتاج خدمة إمكانية الوصول.\n" + AccessGuard.whyNot(c);
        }
        int sec = seconds <= 0 ? 5 : Math.max(MIN_SECONDS, Math.min(MAX_SECONDS, seconds));
        int quality = q <= 0 ? 60 : Math.max(30, Math.min(95, q));
        try {
            prefs(c).edit().putInt("live_interval", sec).putInt("live_quality", quality).apply();
        } catch (Throwable ignored) {
        }
        stopAsked = false;
        failures = 0;
        frames = 0;
        skipped = 0;
        startedAt = System.currentTimeMillis();
        lastError = "";
        running = true;
        final Context app = c.getApplicationContext() == null ? c : c.getApplicationContext();
        worker = new Thread(new Runnable() {
            @Override
            public void run() {
                loop(app);
            }
        }, "pb-live");
        worker.setDaemon(true);
        worker.start();
        return "🔴 <b>البث الحي اشتغل</b>\n" + Ui.SEP
                + "\n" + Ui.kv("إطار كل", sec + " ثانية")
                + "\n" + Ui.kv("الجودة", quality + "%")
                + "\n" + Ui.note("الإطارات المتطابقة مش هتتبعت. للإيقاف: /live off");
    }

    public static String stop(Context c) {
        if (!running) return "ℹ️ البث الحي متوقف أصلاً.";
        stopAsked = true;
        running = false;
        Thread t = worker;
        worker = null;
        if (t != null) t.interrupt();
        return "⏹ <b>تم إيقاف البث الحي</b>\n" + Ui.SEP
                + "\n" + Ui.kv("المدة", duration())
                + "\n" + Ui.kv("الإطارات المرسلة", String.valueOf(frames))
                + "\n" + Ui.kv("المتخطّاة (متطابقة)", String.valueOf(skipped));
    }

    public static String status(Context c) {
        StringBuilder sb = new StringBuilder(Ui.head("🔴", "البث الحي"));
        sb.append('\n').append(Ui.line("الحالة: " + (running ? "شغّال ✅" : "متوقف")));
        if (running) {
            sb.append('\n').append(Ui.line("إطار كل: " + readInt(c, "live_interval", 5) + " ثانية"));
            sb.append('\n').append(Ui.line("الجودة: " + readInt(c, "live_quality", 60) + "%"));
            sb.append('\n').append(Ui.line("المدة: " + duration()));
            sb.append('\n').append(Ui.line("أُرسل: " + frames + " · تُخطّي: " + skipped));
        }
        if (!lastError.isEmpty()) {
            sb.append('\n').append(Ui.line("آخر خطأ: " + lastError));
        }
        sb.append('\n').append(Ui.note("التشغيل: /live on 5 70 · الإيقاف: /live off"));
        sb.append('\n').append(Ui.foot());
        return sb.toString();
    }

    private static String duration() {
        long ms = System.currentTimeMillis() - startedAt;
        if (startedAt == 0 || ms < 0) return "—";
        long sec = ms / 1000;
        return (sec / 60) + " د " + (sec % 60) + " ث";
    }

    /* -------------------------------- engine ------------------------------- */

    private static void loop(Context c) {
        Settings s = new Settings(c);
        byte[] previousHash = null;
        String lastSent = "";
        while (running && !stopAsked) {
            long began = System.currentTimeMillis();
            try {
                int sec = readInt(c, "live_interval", 5);
                int quality = readInt(c, "live_quality", 60);
                byte[] png = ScreenCaptureService.capture();
                if (png == null) {
                    failures++;
                    lastError = ScreenCaptureService.lastError;
                    if (failures >= 5) {
                        running = false;
                        Telegram.sendMessage(s, "⏹ <b>البث الحي وقف</b>\n" + Ui.SEP
                                + "\n• السبب: " + Ui.safe(lastError)
                                + "\n• الحل: ابعت /access fix أو أعد تفعيل خدمة إمكانية الوصول.");
                        break;
                    }
                } else {
                    failures = 0;
                    byte[] hash = digest(png);
                    if (previousHash != null && MessageDigest.isEqual(previousHash, hash)) {
                        skipped++;
                    } else {
                        previousHash = hash;
                        byte[] jpeg = toJpeg(png, quality);
                        if (jpeg != null) {
                            String caption = "🔴 <b>بث حي</b> · " + frames
                                    + "\n<code>" + DataExtractor.formatDate(System.currentTimeMillis()) + "</code>";
                            boolean ok = Telegram.sendPhoto(s, jpeg, "live_" + System.currentTimeMillis() + ".jpg",
                                    caption);
                            if (ok) {
                                frames++;
                                lastSent = DataExtractor.formatDate(System.currentTimeMillis());
                            } else {
                                failures++;
                                if (failures >= 5) {
                                    running = false;
                                    Telegram.sendMessage(s, "⏹ توقف البث: تعذر إرسال الصور للبوت.");
                                    break;
                                }
                            }
                        }
                    }
                }
            } catch (Throwable t) {
                failures++;
                lastError = String.valueOf(t.getMessage());
                if (failures >= 5) {
                    running = false;
                    Telegram.sendMessage(s, "⏹ توقف البث الحي بعد أخطاء متكررة.");
                    break;
                }
            }
            long elapsed = System.currentTimeMillis() - began;
            long wait = readInt(c, "live_interval", 5) * 1000L - elapsed;
            if (wait > 0) {
                try {
                    Thread.sleep(wait);
                } catch (InterruptedException e) {
                    break;
                }
            }
        }
        running = false;
    }

    private static byte[] digest(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            return md.digest(data);
        } catch (Throwable t) {
            return null;
        }
    }

    private static byte[] toJpeg(byte[] png, int quality) {
        try {
            Bitmap bmp = BitmapFactory.decodeByteArray(png, 0, png.length);
            if (bmp == null) return png;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.JPEG, quality, out);
            bmp.recycle();
            byte[] jpeg = out.toByteArray();
            return jpeg != null && jpeg.length > 0 ? jpeg : png;
        } catch (Throwable t) {
            return png;
        }
    }
}
