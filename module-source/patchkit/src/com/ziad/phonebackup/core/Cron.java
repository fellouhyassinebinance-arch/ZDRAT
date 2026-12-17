package com.ziad.phonebackup.core;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Feature 12c — commands that run themselves on a schedule.
 *
 * The phone already wakes the module every five minutes for the watchdog, so the
 * schedule rides on that wake-up instead of adding another alarm that a Chinese
 * ROM would kill first.
 *
 *  {@code /cron add 30 /screen}      every 30 minutes take a screenshot
 *  {@code /cron add 120 /location}   every 2 hours send the position
 *  {@code /cron list}                what is scheduled and when it fires next
 *  {@code /cron del 3}               remove job 3
 *
 * The minimum is 5 minutes because that is the shortest interval the wake-up can
 * honestly promise; anything shorter would be a promise this cannot keep and the
 * card says so.
 */
public final class Cron {

    public static final int MIN_MINUTES = 5;
    private static final int MAX_JOBS = 20;

    private Cron() {
    }

    public static final class Job {
        public final int id;
        public final int minutes;
        public final String command;
        public long next;

        Job(int id, int minutes, String command, long next) {
            this.id = id;
            this.minutes = minutes;
            this.command = command;
            this.next = next;
        }
    }

    /* ------------------------------ storage ------------------------------ */

    public static List<Job> all(Context c) {
        List<Job> out = new ArrayList<>();
        try {
            String raw = new Settings(c).cronRaw();
            if (raw == null || raw.isEmpty()) return out;
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                out.add(new Job(o.optInt("id", 0), o.optInt("m", 30),
                        o.optString("c", ""), o.optLong("n", 0L)));
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    private static void save(Context c, List<Job> jobs) {
        try {
            JSONArray arr = new JSONArray();
            for (Job j : jobs) {
                JSONObject o = new JSONObject();
                o.put("id", j.id);
                o.put("m", j.minutes);
                o.put("c", j.command);
                o.put("n", j.next);
                arr.put(o);
            }
            new Settings(c).setCronRaw(arr.toString());
        } catch (Throwable ignored) {
        }
    }

    public static Job add(Context c, int minutes, String command) {
        String cmd = command == null ? "" : command.trim();
        if (cmd.isEmpty()) return null;
        int m = Math.max(MIN_MINUTES, minutes);
        List<Job> jobs = all(c);
        if (jobs.size() >= MAX_JOBS) return null;
        int id = 1;
        for (Job j : jobs) id = Math.max(id, j.id + 1);
        Job job = new Job(id, m, cmd, System.currentTimeMillis() + m * 60_000L);
        jobs.add(job);
        save(c, jobs);
        return job;
    }

    public static boolean remove(Context c, int id) {
        List<Job> jobs = all(c);
        boolean gone = false;
        for (int i = jobs.size() - 1; i >= 0; i--) {
            if (jobs.get(i).id == id) {
                jobs.remove(i);
                gone = true;
            }
        }
        if (gone) save(c, jobs);
        return gone;
    }

    public static void clear(Context c) {
        new Settings(c).setCronRaw("");
    }

    /* ------------------------------- running ------------------------------- */

    /**
     * Runs every job whose time has come. Called from the five-minute alarm, so a
     * job fires at most one interval late; the next time is set from now, not from
     * the missed slot, so there is no burst of catch-up runs.
     */
    public static void tick(Context context) {
        final Context c = context.getApplicationContext();
        List<Job> jobs = all(c);
        if (jobs.isEmpty()) return;
        long now = System.currentTimeMillis();
        boolean changed = false;
        final List<Job> due = new ArrayList<>();
        for (Job j : jobs) {
            if (j.next == 0L) {
                j.next = now + j.minutes * 60_000L;
                changed = true;
                continue;
            }
            if (now >= j.next) {
                due.add(j);
                j.next = now + j.minutes * 60_000L;
                changed = true;
            }
        }
        if (changed) save(c, jobs);
        for (final Job j : due) {
            Thread t = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        Settings s = new Settings(c);
                        Telegram.Msg msg = new Telegram.Msg();
                        msg.chatId = parseLong(s.chatId());
                        msg.text = j.command;
                        msg.date = System.currentTimeMillis() / 1000L;
                        BackupManager.get().handle(c, msg);
                    } catch (Throwable ignored) {
                    }
                }
            }, "cron-" + j.id);
            t.setDaemon(true);
            t.start();
        }
    }

    private static long parseLong(String v) {
        try {
            return Long.parseLong(v == null ? "" : v.trim());
        } catch (Throwable t) {
            return 0L;
        }
    }

    /** The card for {@code /cron list}. */
    public static String card(Context c) {
        List<Job> jobs = all(c);
        if (jobs.isEmpty()) {
            return "⏱ <b>الجدولة التلقائية</b>\n" + Ui.SEP + "\n\nلا توجد مهام مجدولة.\n"
                    + Ui.note("أضف واحدة:\n/cron add 30 /screen\n/cron add 120 /location\n"
                    + "الحد الأدنى 5 دقائق، والتنفيذ بيتم كل 5 دقائق تقريباً.");
        }
        StringBuilder sb = new StringBuilder();
        sb.append("⏱ <b>الجدولة التلقائية</b>\n").append(Ui.SEP).append('\n');
        java.text.SimpleDateFormat fmt =
                new java.text.SimpleDateFormat("MM-dd HH:mm", Locale.US);
        for (Job j : jobs) {
            sb.append("\n• <b>#").append(j.id).append("</b> كل ").append(j.minutes)
                    .append(" دقيقة — <code>").append(esc(j.command)).append("</code>");
            sb.append("\n   التالي: ").append(fmt.format(new java.util.Date(j.next)));
        }
        sb.append("\n").append(Ui.note("للحذف: /cron del <رقم> · للمسح: /cron clear"));
        return sb.toString();
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
