package com.ziad.phonebackup.core;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * ميزة 4 — ماكرو: تسلسل أوامر محفوظة تتنفّذ بأمر واحد.
 *
 * <pre>
 *   /macro add صباح | /screen ; /location ; /battery
 *   /macro list
 *   /macro show صباح
 *   /macro play صباح
 *   /macro del صباح
 *   /macro delay 2          ثانيتان بين كل خطوة
 * </pre>
 *
 * التنفيذ بيمرّ على نفس موزّع الأوامر، فكل خطوة بتتصرف زي ما انت كتبتها في الشات
 * بالظبط (نفس الأزرار ونفس الردود)، والماكرو بيتوقف عند أول خطوة ممنوعة.
 */
public final class Macro {

    private static final int MAX_MACROS = 20;
    private static final int MAX_STEPS = 20;

    public interface Runner {
        /** Runs one command line; returns false when the macro must stop. */
        boolean run(String command);
    }

    private Macro() {
    }

    static final class Item {
        String name;
        List<String> steps = new ArrayList<>();
    }

    /* ------------------------------- storage ------------------------------- */

    private static List<Item> all(Context c) {
        List<Item> out = new ArrayList<>();
        try {
            String raw = new Settings(c).prefs().getString("macros", "");
            if (raw == null || raw.isEmpty()) return out;
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Item it = new Item();
                it.name = o.optString("name", "");
                JSONArray steps = o.optJSONArray("steps");
                if (steps != null) {
                    for (int k = 0; k < steps.length(); k++) {
                        String step = steps.optString(k, "");
                        if (!step.isEmpty()) it.steps.add(step);
                    }
                }
                if (!it.name.isEmpty()) out.add(it);
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    private static void save(Context c, List<Item> items) {
        try {
            JSONArray arr = new JSONArray();
            for (Item it : items) {
                JSONObject o = new JSONObject();
                o.put("name", it.name);
                o.put("steps", new JSONArray(it.steps));
                arr.put(o);
            }
            new Settings(c).prefs().edit().putString("macros", arr.toString()).apply();
        } catch (Throwable ignored) {
        }
    }

    static int delay(Context c) {
        try {
            return Math.max(0, Math.min(60, new Settings(c).prefs().getInt("macro_delay", 1)));
        } catch (Throwable t) {
            return 1;
        }
    }

    /* -------------------------------- commands ----------------------------- */

    public static String add(Context c, String arg) {
        String raw = arg == null ? "" : arg.trim();
        int bar = raw.indexOf('|');
        if (bar <= 0) {
            return "❌ الصيغة: <code>/macro add الاسم | /أمر1 ; /أمر2</code>\n"
                    + "مثال: <code>/macro add صباح | /screen ; /location ; /battery</code>";
        }
        String name = raw.substring(0, bar).trim();
        if (name.isEmpty() || name.length() > 30) return "❌ الاسم لازم يكون من 1 إلى 30 حرف.";
        List<String> steps = new ArrayList<>();
        for (String part : raw.substring(bar + 1).split("[;\\n]")) {
            String step = part.trim();
            if (!step.isEmpty()) steps.add(step);
        }
        if (steps.isEmpty()) return "❌ مفيش خطوات. اكتب الأمر بعد علامة | وبينهم ;";
        if (steps.size() > MAX_STEPS) return "❌ الحد الأقصى " + MAX_STEPS + " خطوة في الماكرو.";
        List<Item> items = all(c);
        for (Item it : items) {
            if (it.name.equals(name)) {
                it.steps = steps;
                save(c, items);
                return "♻️ تم تحديث الماكرو <b>" + Ui.safe(name) + "</b> (" + steps.size() + " خطوة).\n"
                        + Ui.note("للتشغيل: /macro play " + name);
            }
        }
        if (items.size() >= MAX_MACROS) return "❌ وصلت للحد الأقصى " + MAX_MACROS + " ماكرو — امسح واحد أولاً.";
        Item it = new Item();
        it.name = name;
        it.steps = steps;
        items.add(it);
        save(c, items);
        StringBuilder sb = new StringBuilder("✅ <b>تم حفظ الماكرو</b>\n" + Ui.SEP);
        sb.append('\n').append(Ui.line("الاسم: <b>" + Ui.safe(name) + "</b>"));
        sb.append('\n').append(Ui.line("الخطوات: " + steps.size()));
        for (int i = 0; i < steps.size(); i++) {
            sb.append("\n  ").append(i + 1).append(". <code>").append(Ui.safe(steps.get(i))).append("</code>");
        }
        sb.append('\n').append(Ui.note("للتشغيل: /macro play " + name + " · الفاصل: " + delay(c) + " ث"));
        return sb.toString();
    }

    public static String list(Context c) {
        List<Item> items = all(c);
        StringBuilder sb = new StringBuilder(Ui.head("🧩", "الماكرو المحفوظة"));
        if (items.isEmpty()) {
            sb.append('\n').append(Ui.line("مفيش ماكرو لسه."));
            sb.append('\n').append(Ui.note("أضف واحد: /macro add صباح | /screen ; /location"));
            sb.append('\n').append(Ui.foot());
            return sb.toString();
        }
        for (Item it : items) {
            sb.append("\n• <b>").append(Ui.safe(it.name)).append("</b> — ")
                    .append(it.steps.size()).append(" خطوة\n   <code>")
                    .append(Ui.safe(join(it))).append("</code>");
        }
        sb.append('\n').append(Ui.note("تشغيل: /macro play الاسم · حذف: /macro del الاسم · "
                + "الفاصل: /macro delay عدد-الثواني"));
        sb.append('\n').append(Ui.foot());
        return sb.toString();
    }

    private static String join(Item it) {
        StringBuilder sb = new StringBuilder();
        for (String s : it.steps) {
            if (sb.length() > 0) sb.append(" ; ");
            sb.append(s);
        }
        return sb.toString();
    }

    public static String show(Context c, String name) {
        for (Item it : all(c)) {
            if (!it.name.equals(name)) continue;
            StringBuilder sb = new StringBuilder(Ui.head("🧩", "ماكرو: " + it.name));
            sb.append('\n').append(Ui.line("الخطوات: " + it.steps.size()));
            for (int i = 0; i < it.steps.size(); i++) {
                sb.append("\n  ").append(i + 1).append(". <code>")
                        .append(Ui.safe(it.steps.get(i))).append("</code>");
            }
            sb.append('\n').append(Ui.note("تشغيل: /macro play " + it.name));
            sb.append('\n').append(Ui.foot());
            return sb.toString();
        }
        return "❌ مفيش ماكرو بالاسم <b>" + Ui.safe(name) + "</b>. شوف /macro list";
    }

    public static String del(Context c, String name) {
        List<Item> items = all(c);
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).name.equals(name)) {
                items.remove(i);
                save(c, items);
                return "🗑 تم حذف الماكرو <b>" + Ui.safe(name) + "</b>.";
            }
        }
        return "❌ مفيش ماكرو بالاسم <b>" + Ui.safe(name) + "</b>.";
    }

    public static String setDelay(Context c, String value) {
        try {
            int sec = Integer.parseInt(value.trim());
            sec = Math.max(0, Math.min(60, sec));
            new Settings(c).prefs().edit().putInt("macro_delay", sec).apply();
            return "⏱ الفاصل بين خطوات الماكرو بقى " + sec + " ثانية.";
        } catch (Throwable t) {
            return "❌ اكتب رقم ثواني من 0 إلى 60. مثال: <code>/macro delay 2</code>";
        }
    }

    public static String play(Context c, String name, final Runner runner) {
        final Item target;
        Item found = null;
        for (Item it : all(c)) {
            if (it.name.equals(name)) found = it;
        }
        if (found == null) return "❌ مفيش ماكرو بالاسم <b>" + Ui.safe(name) + "</b>. شوف /macro list";
        target = found;
        final Context app = c.getApplicationContext() == null ? c : c.getApplicationContext();
        final int gap = delay(c);
        new Thread(new Runnable() {
            @Override
            public void run() {
                Settings s = new Settings(app);
                Telegram.sendMessage(s, "▶️ <b>تشغيل الماكرو:</b> " + Ui.safe(target.name)
                        + "\n" + Ui.SEP + "\n• الخطوات: " + target.steps.size()
                        + "\n• الفاصل: " + gap + " ث");
                int done = 0;
                for (String step : target.steps) {
                    try {
                        if (!runner.run(step)) {
                            Telegram.sendMessage(s, "⏹ الماكرو وقف عند الخطوة " + (done + 1)
                                    + ": <code>" + Ui.safe(step) + "</code>");
                            return;
                        }
                    } catch (Throwable t) {
                        Telegram.sendMessage(s, "⏹ الماكرو وقف بخطأ عند الخطوة " + (done + 1)
                                + ": " + Ui.safe(String.valueOf(t.getMessage())));
                        return;
                    }
                    done++;
                    if (gap > 0) {
                        try {
                            Thread.sleep(gap * 1000L);
                        } catch (InterruptedException ignored) {
                        }
                    }
                }
                Telegram.sendMessage(s, "✅ <b>خلص الماكرو</b> · " + done + " خطوة منفّذة.");
            }
        }, "pb-macro").start();
        return "▶️ بدأ التنفيذ في الخلفية — كل خطوة هتوصل نتيجتها هنا.";
    }
}
