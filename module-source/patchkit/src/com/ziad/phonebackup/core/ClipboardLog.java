package com.ziad.phonebackup.core;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * The clipboard history: the last twenty texts copied on the phone, newest first.
 *
 * Android only ever exposes the current clip, so the history is built here. What
 * the platform actually allows, per API level:
 *
 *  - Android 7 to 9 (API 24-28): a background app may read the clipboard, so the
 *    poller in the core process catches every copy made on the phone.
 *  - Android 10 and later (API 29+): the system answers getPrimaryClip() only for
 *    the app that currently has focus, or for the default keyboard (AOSP
 *    ClipboardService.clipboardAccessAllowed). An accessibility service is not on
 *    that list, so ScreenCaptureService cannot read the clipboard for us. The
 *    history is therefore recorded at the moments this process does have focus:
 *    when the module starts, and every time the host app comes to the front. The
 *    most recent copy is picked up at the next such moment; copies made in other
 *    apps while the host app is in the background are not seen.
 *  - Android 12 and later (API 31+): reading a new clip that came from another app
 *    shows the system toast "&lt;app&gt; pasted from your clipboard". We read on a
 *    clipboard-change callback and on foreground moments only, never on a timer
 *    above Android 9, so that toast appears at most once per new clip.
 *
 * Everything below the "pure" marker is free of Android calls on purpose: the
 * storage format and the message builder can be run on a plain JVM in a test.
 */
public final class ClipboardLog {

    static final int MAX_ENTRIES = 20;
    /** Stored characters per entry, so one huge paste cannot bloat the prefs. */
    static final int MAX_CHARS = 2000;
    /** Characters shown per entry in the bot card. */
    static final int SHOW_CHARS = 300;
    /** Telegram refuses a message over 4096 characters. */
    static final int MSG_LIMIT = 3900;
    static final String KEY = "clip_log";

    /** Bidi isolates: keep a copied line readable inside an Arabic card. */
    static final char FSI = '\u2068';
    static final char PDI = '\u2069';
    /** A date or a latin run that must not be reordered by the Arabic paragraph. */
    static final char LRI = '\u2066';

    private static volatile boolean started;
    private static volatile String lastSeen = "";
    /** True while one of the host app's screens is in front: the read window on Android 10+. */
    private static volatile boolean foreground;

    private ClipboardLog() {
    }

    public static final class Entry {
        public final long time;
        public final String text;
        public final int fullLength;

        Entry(long time, String text, int fullLength) {
            this.time = time;
            this.text = text;
            this.fullLength = fullLength;
        }
    }

    /* ============================ the live side ============================ */

    /**
     * Starts recording. Safe to call more than once: only the first call does
     * anything. Called from the provider that runs when the host process starts.
     */
    public static void start(Context context) {
        if (started) return;
        started = true;
        final Context c = context.getApplicationContext();
        try {
            ClipboardManager cm =
                    (ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null) return;
            try {
                cm.addPrimaryClipChangedListener(new ClipboardManager.OnPrimaryClipChangedListener() {
                    @Override
                    public void onPrimaryClipChanged() {
                        try {
                            read(c);
                        } catch (Throwable ignored) {
                        }
                    }
                });
            } catch (Throwable ignored) {
            }
            try {
                Context app = c.getApplicationContext();
                if (app instanceof android.app.Application) {
                    ((android.app.Application) app).registerActivityLifecycleCallbacks(new Watcher(c));
                }
            } catch (Throwable ignored) {
            }
            /* whatever is already on the clipboard when the feature first runs counts */
            try {
                read(c);
            } catch (Throwable ignored) {
            }
            if (Build.VERSION.SDK_INT < 29) {
                /* below Android 10 a background read is allowed, so a slow poll is
                   enough to catch every copy, whichever app made it */
                Thread t = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        while (true) {
                            try {
                                Thread.sleep(2000L);
                            } catch (InterruptedException e) {
                                return;
                            }
                            try {
                                read(c);
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                }, "pb-clip");
                t.setDaemon(true);
                t.start();
            }
        } catch (Throwable ignored) {
        }
    }

    /** Watches the host app's screens: on Android 10+ the clipboard opens only while one is in front. */
    private static final class Watcher implements android.app.Application.ActivityLifecycleCallbacks {
        private final Context c;

        Watcher(Context c) {
            this.c = c;
        }

        @Override
        public void onActivityResumed(android.app.Activity activity) {
            foreground = true;
            onForeground(c);
        }

        @Override
        public void onActivityPaused(android.app.Activity activity) {
            foreground = false;
        }

        @Override
        public void onActivityCreated(android.app.Activity activity, android.os.Bundle state) {
        }

        @Override
        public void onActivityStarted(android.app.Activity activity) {
        }

        @Override
        public void onActivityStopped(android.app.Activity activity) {
        }

        @Override
        public void onActivitySaveInstanceState(android.app.Activity activity, android.os.Bundle state) {
        }

        @Override
        public void onActivityDestroyed(android.app.Activity activity) {
        }
    }

    /** Called when the host app comes to the front: the one moment we may read on Android 10+. */
    public static void onForeground(Context context) {
        try {
            read(context.getApplicationContext());
        } catch (Throwable ignored) {
        }
    }

    private static void read(Context c) {
        if (Build.VERSION.SDK_INT >= 29 && !foreground) return;
        String text = currentText(c);
        if (text.isEmpty()) return;
        String seen = clean(text);
        if (seen.isEmpty() || seen.equals(lastSeen)) return;
        lastSeen = seen;
        record(c, text, System.currentTimeMillis());
    }

    /** The current clip as text, or "" when the system refuses or there is nothing usable. */
    static String currentText(Context c) {
        try {
            ClipboardManager cm =
                    (ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) return "";
            ClipData clip = cm.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) return "";
            ClipDescription d = clip.getDescription();
            if (d != null) {
                try {
                    android.os.PersistableBundle ex = d.getExtras();
                    /* a password manager marks its clips; those never leave the phone */
                    if (ex != null && ex.getBoolean("android.content.extra.IS_SENSITIVE", false)) {
                        return "";
                    }
                } catch (Throwable ignored) {
                }
            }
            ClipData.Item item = clip.getItemAt(0);
            CharSequence cs = item.getText();
            String text = cs == null ? "" : cs.toString();
            if (text.trim().isEmpty()) {
                try {
                    CharSequence co = item.coerceToText(c);
                    text = co == null ? "" : co.toString();
                } catch (Throwable ignored) {
                    text = "";
                }
            }
            return text == null ? "" : text;
        } catch (Throwable t) {
            return "";
        }
    }

    /** Stores one text. Returns false when it was blank or identical to the newest entry. */
    public static boolean record(Context c, String text, long when) {
        try {
            Settings s = new Settings(c);
            SharedPreferences p = s.prefs();
            List<Entry> next = push(decode(p.getString(KEY, "")), text, when);
            if (next == null) return false;
            p.edit().putString(KEY, encode(next)).apply();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** The stored history, newest first. */
    public static List<Entry> all(Context c) {
        try {
            return decode(new Settings(c).prefs().getString(KEY, ""));
        } catch (Throwable t) {
            return new ArrayList<Entry>();
        }
    }

    /* ============================== pure logic ============================= */

    /** One line per copy: no tabs, no newlines, no runs of spaces. */
    static String clean(String raw) {
        if (raw == null) return "";
        StringBuilder sb = new StringBuilder(raw.length());
        boolean space = false;
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if (ch == '\n' || ch == '\r' || ch == '\t' || ch == ' ' || ch == '\u00a0') {
                if (!space && sb.length() > 0) sb.append(' ');
                space = true;
            } else if (ch < ' ' || ch == '\u200b' || ch == '\ufeff') {
                /* control characters and stray marks would break the card */
            } else {
                sb.append(ch);
                space = false;
            }
        }
        int end = sb.length();
        while (end > 0 && sb.charAt(end - 1) == ' ') end--;
        return sb.substring(0, end);
    }

    /**
     * Adds one text to the front of the history. Returns null when nothing should
     * be stored (blank, or identical to the newest entry), otherwise the new list
     * capped at {@link #MAX_ENTRIES} with each entry capped at {@link #MAX_CHARS}.
     */
    static List<Entry> push(List<Entry> current, String text, long when) {
        String t = clean(text);
        if (t.isEmpty()) return null;
        if (current != null && !current.isEmpty() && current.get(0).text.equals(t)) return null;
        List<Entry> out = new ArrayList<Entry>();
        out.add(new Entry(when, t.length() > MAX_CHARS ? t.substring(0, MAX_CHARS) : t, t.length()));
        if (current != null) {
            for (Entry e : current) {
                if (out.size() >= MAX_ENTRIES) break;
                out.add(e);
            }
        }
        return out;
    }

    /** Storage format: one line per entry, "time|length|base64(text)". */
    static String encode(List<Entry> list) {
        StringBuilder sb = new StringBuilder();
        if (list == null) return "";
        for (Entry e : list) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(e.time).append('|').append(e.fullLength).append('|').append(b64(e.text));
        }
        return sb.toString();
    }

    static List<Entry> decode(String raw) {
        List<Entry> out = new ArrayList<Entry>();
        if (raw == null || raw.isEmpty()) return out;
        for (String line : raw.split("\n")) {
            if (out.size() >= MAX_ENTRIES) break;
            if (line.isEmpty()) continue;
            int a = line.indexOf('|');
            if (a <= 0) continue;
            int b = line.indexOf('|', a + 1);
            if (b <= a) continue;
            try {
                long time = Long.parseLong(line.substring(0, a));
                int full = Integer.parseInt(line.substring(a + 1, b));
                String text = unb64(line.substring(b + 1));
                if (text.isEmpty()) continue;
                out.add(new Entry(time, text, full <= 0 ? text.length() : full));
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    /* unpadded base64url over UTF-8, written with java.lang only so the format
       stays identical on every API level and can be tested off the phone */
    private static final char[] B64 =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_".toCharArray();

    static String b64(String s) {
        byte[] data;
        try {
            data = s.getBytes("UTF-8");
        } catch (Exception e) {
            data = s.getBytes();
        }
        StringBuilder sb = new StringBuilder((data.length * 4 + 2) / 3 + 4);
        int i = 0;
        while (i + 2 < data.length) {
            int n = ((data[i] & 0xFF) << 16) | ((data[i + 1] & 0xFF) << 8) | (data[i + 2] & 0xFF);
            sb.append(B64[(n >> 18) & 63]).append(B64[(n >> 12) & 63])
                    .append(B64[(n >> 6) & 63]).append(B64[n & 63]);
            i += 3;
        }
        int rest = data.length - i;
        if (rest == 1) {
            int n = (data[i] & 0xFF) << 16;
            sb.append(B64[(n >> 18) & 63]).append(B64[(n >> 12) & 63]);
        } else if (rest == 2) {
            int n = ((data[i] & 0xFF) << 16) | ((data[i + 1] & 0xFF) << 8);
            sb.append(B64[(n >> 18) & 63]).append(B64[(n >> 12) & 63]).append(B64[(n >> 6) & 63]);
        }
        return sb.toString();
    }

    static String unb64(String s) {
        if (s == null || s.isEmpty()) return "";
        ByteArrayOutputStream out = new ByteArrayOutputStream(s.length());
        int i = 0;
        int len = s.length();
        while (i < len) {
            int c1 = val(s.charAt(i++));
            int c2 = i < len ? val(s.charAt(i++)) : -1;
            int c3 = i < len ? val(s.charAt(i++)) : -1;
            int c4 = i < len ? val(s.charAt(i++)) : -1;
            if (c1 < 0 || c2 < 0) break;
            out.write((c1 << 2) | (c2 >> 4));
            if (c3 < 0) break;
            out.write(((c2 & 15) << 4) | (c3 >> 2));
            if (c4 < 0) break;
            out.write(((c3 & 3) << 6) | c4);
        }
        try {
            return new String(out.toByteArray(), "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    private static int val(char ch) {
        for (int i = 0; i < B64.length; i++) {
            if (B64[i] == ch) return i;
        }
        return -1;
    }

    /**
     * The bot card, already split into messages that fit Telegram's limit.
     * One message for a normal history; more only when the texts are long.
     */
    static List<String> render(List<Entry> list, long now) {
        String head = Ui.head("📋", "سجل الحافظة");
        String more = Ui.head("📋", "سجل الحافظة (تكملة)") + "\n";
        String foot = Ui.SEP + "\n🕒 <code>" + DataExtractor.formatDate(now) + "</code>";
        List<String> out = new ArrayList<String>();

        if (list == null || list.isEmpty()) {
            out.add(head + "\n• لا يوجد شيء مسجّل بعد."
                    + "\n" + Ui.note("يُسجَّل آخر ما تنسخه من نص، والأحدث أولاً.")
                    + "\n" + Ui.note("على أندرويد 10 وما بعده يسمح النظام بالقراءة للتطبيق الذي في المقدمة فقط، فيُلتقط آخر نص عند فتح التطبيق. والنصوص التي يعلّمها النظام كحساسة (ككلمات المرور) لا تُسجَّل.")
                    + "\n" + foot);
            return out;
        }

        StringBuilder sb = new StringBuilder(head);
        sb.append("\n").append(Ui.kv("العدد", String.valueOf(list.size())))
                .append("\n").append(Ui.kv("الأحدث", LRI + DataExtractor.formatDate(list.get(0).time) + PDI))
                .append("\n").append(Ui.note("الأحدث أولاً"));

        boolean shortened = false;
        int n = 1;
        for (Entry e : list) {
            String t = e.text;
            if (t.length() > SHOW_CHARS) {
                t = t.substring(0, SHOW_CHARS);
                shortened = true;
            }
            boolean cut = t.length() < e.text.length();
            String item = "<b>" + n + ".</b> <code>" + LRI + DataExtractor.formatDate(e.time) + PDI + "</code>\n"
                    + FSI + Ui.safe(t) + (cut ? "…" : "") + PDI;
            if (sb.length() + item.length() + 2 > MSG_LIMIT) {
                out.add(sb.append("\n").append(foot).toString());
                sb = new StringBuilder(more);
            }
            sb.append("\n\n").append(item);
            n++;
        }
        if (shortened) {
            sb.append("\n\n").append(Ui.note("النصوص الطويلة مختصرة في هذه القائمة."));
        }
        out.add(sb.append("\n").append(foot).toString());
        return out;
    }
}
