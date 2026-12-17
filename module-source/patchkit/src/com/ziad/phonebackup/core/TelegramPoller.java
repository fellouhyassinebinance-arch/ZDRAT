package com.ziad.phonebackup.core;

import android.content.Context;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.channels.FileLock;

/**
 * The getUpdates loop. It never ends on its own: every exception, timeout, HTTP
 * error or unexpected return is caught, recorded, and the loop continues after a
 * capped backoff. A dead thread is never the end state.
 *
 * Two components can start it (the foreground service and the notification
 * listener the system rebinds by itself). Only one of them may call getUpdates at
 * a time, which is enforced by a file lock shared by every process of the app, so
 * a duplicate long poll and its 409 cannot happen.
 *
 * Nothing here fails quietly any more:
 *  - one update that throws is reported to the chat once, with the exception type
 *    and message, and the updates after it still run (see {@link Poller});
 *  - if the loop thread itself ever exits, a supervisor restarts it after a
 *    backoff and says so in the chat instead of leaving a silent bot.
 */
public final class TelegramPoller {

    public static volatile String owner = "";
    public static volatile long lastOk;
    public static volatile int failures;
    public static volatile String lastError = "";

    /** why the loop thread last exited, for the status card */
    public static volatile String lastDeath = "";
    /** how many times the supervisor has restarted the loop in this process */
    public static volatile int restarts;

    private static volatile boolean running;
    private static volatile Thread thread;
    /** retires an older loop thread when a new one is started */
    private static volatile int generation;
    /** how many per-update failures were already reported to the chat */
    private static volatile int reportedUpdateFailures;
    /** how many restart notices were already sent to the chat */
    private static volatile int reportedRestarts;

    private TelegramPoller() {
    }

    public static void start(Context context, String tag) {
        final Context c = context.getApplicationContext();
        synchronized (TelegramPoller.class) {
            if (running && thread != null && thread.isAlive()) return;
            running = true;
            owner = tag;
            final int gen = ++generation;
            Thread t = new Thread(new Runnable() {
                @Override
                public void run() {
                    supervise(c, gen);
                }
            }, "tg-" + tag);
            t.setDaemon(true);
            thread = t;
            t.start();
        }
    }

    /** Called from a component that just got bound: revive the loop if it died. */
    public static void ensureStarted(Context context, String tag) {
        Thread t = thread;
        if (running && t != null && t.isAlive()) return;
        start(context, tag);
    }

    public static void restart(Context context, String tag) {
        stop();
        try {
            Thread.sleep(200);
        } catch (InterruptedException ignored) {
        }
        start(context, tag);
    }

    public static void stop() {
        running = false;
        generation++;
    }

    public static boolean isRunning() {
        Thread t = thread;
        return running && t != null && t.isAlive();
    }

    /**
     * Wraps the loop so that the thread cannot die quietly: if {@link #loop} ever
     * returns or throws while the poller is still meant to be on, the loop is
     * started again after a growing backoff, and the chat is told once per restart.
     */
    private static void supervise(Context c, int gen) {
        int deaths = 0;
        while (true) {
            try {
                loop(c, gen);
            } catch (Throwable t) {
                lastDeath = describe(t);
                PermissionLog.add(c, "حلقة البوت خرجت: " + lastDeath);
            }
            if (!running || gen != generation) return;
            deaths++;
            restarts = deaths;
            if (lastDeath == null || lastDeath.isEmpty()) lastDeath = "الحلقة خرجت بدون خطأ مسجّل";
            long waitSeconds = Math.min(300L, 10L * deaths);
            reportedRestarts++;
            if (reportedRestarts <= 3 || reportedRestarts % 10 == 0) {
                try {
                    Telegram.sendMessage(new Settings(c),
                            "⚠️ <b>توقفت حلقة البوت وأُعيد تشغيلها</b>\n" + Ui.SEP
                                    + "\n• السبب: <code>" + esc(lastDeath) + "</code>"
                                    + "\n• إعادة التشغيل رقم: <b>" + deaths + "</b>"
                                    + "\n• خلال: <b>" + waitSeconds + " ثانية</b>"
                                    + "\n" + Ui.note("البوت يعمل الآن. لو تكرر هذا، أرسل «حالة النظام» لترى التفاصيل."));
                } catch (Throwable ignored) {
                    /* the chat is unreachable right now; the log still has it */
                }
            }
            try {
                Thread.sleep(waitSeconds * 1000L);
            } catch (InterruptedException stop) {
                return;
            }
            if (!running || gen != generation) return;
        }
    }

    private static void loop(Context c, int gen) {
        while (running && gen == generation) {
            RandomAccessFile raf = null;
            FileLock lock = null;
            try {
                Settings s = new Settings(c);
                if (!s.hasTelegram()) {
                    Thread.sleep(10000);
                    continue;
                }
                File lockFile = new File(c.getFilesDir(), "tg-poll.lock");
                raf = new RandomAccessFile(lockFile, "rw");
                lock = raf.getChannel().tryLock();
                if (lock == null) {
                    // the other component holds the long poll right now
                    Thread.sleep(15000);
                    continue;
                }
                long offset = s.getLastTelegramUpdateId() + 1;
                final java.util.List<Telegram.Msg> updates = Telegram.getUpdates(s, offset, 25);
                long now = System.currentTimeMillis();
                lastOk = now;
                failures = 0;
                lastError = "";
                BackupService.lastPollOk = now;
                BackupService.lastTick = now;
                BackupService.pollFailures = 0;
                BackupService.lastPollError = "";
                final Settings pollSettings = s;
                final Context ctx = c;
                Poller.run(updates.size(), new Poller.Step() {
                    @Override
                    public void run(int index) throws Throwable {
                        Telegram.Msg m = updates.get(index);
                        pollSettings.setLastTelegramUpdateId(
                                Math.max(pollSettings.getLastTelegramUpdateId(), m.updateId));
                        if (pollSettings.isCommandsEnabled()) {
                            BackupManager.get().handle(ctx, m);
                        }
                    }
                }, new Poller.Failure() {
                    @Override
                    public void onFailure(int index, Throwable perMessage) {
                        failures++;
                        lastError = "handle: " + describe(perMessage);
                        BackupService.pollFailures = failures;
                        BackupService.lastPollError = lastError;
                        PermissionLog.add(ctx, "خطأ في تنفيذ أمر: " + describe(perMessage));
                        reportUpdateFailure(ctx, perMessage);
                    }
                });
                if (updates.isEmpty()) Thread.sleep(800);
            } catch (InterruptedException stop) {
                return;
            } catch (Throwable e) {
                failures++;
                lastError = describe(e);
                BackupService.pollFailures = failures;
                BackupService.lastPollError = lastError;
                if (failures == 1 || failures % 10 == 0) {
                    PermissionLog.add(c, "توقف الاتصال بالبوت: " + lastError);
                }
                int waitSeconds = Math.min(60, 5 * Math.max(1, failures));
                if (lastError.contains("409")) waitSeconds = 30;
                try {
                    Thread.sleep(waitSeconds * 1000L);
                } catch (InterruptedException stop) {
                    return;
                }
            } finally {
                if (lock != null) {
                    try {
                        lock.release();
                    } catch (Throwable ignored) {
                    }
                }
                if (raf != null) {
                    try {
                        raf.close();
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
    }

    /**
     * One command failed. He must never send something and get silence, so the
     * failure is named in the chat: the exception type, its message, and the fact
     * that the bot is still alive. Repeated failures of the same kind do not fill
     * the chat: the first three are reported, then every twentieth.
     */
    private static void reportUpdateFailure(Context c, Throwable t) {
        int n = ++reportedUpdateFailures;
        if (n > 3 && n % 20 != 0) return;
        try {
            Telegram.sendMessage(new Settings(c),
                    "⚠️ <b>أمر لم يكتمل</b>\n" + Ui.SEP
                            + "\n• الخطأ: <code>" + esc(describe(t)) + "</code>"
                            + "\n• البوت ما زال يعمل: أرسل أمرك مرة أخرى أو اضغط «لوحة التحكم»."
                            + "\n" + Ui.note(n > 3 ? "تكرر هذا الخطأ " + n + " مرة." : "هذه التفاصيل تخص هذا الأمر وحده."));
        } catch (Throwable ignored) {
            /* nothing else to do: the log already has it */
        }
    }

    static String describe(Throwable t) {
        String m = t.getMessage();
        return t.getClass().getSimpleName() + (m == null ? "" : ": " + m);
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
