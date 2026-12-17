package com.ziad.apkmerge;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * The codes this device has produced, kept on the phone itself.
 *
 * One record per merge that generated a code: the code, the host app's label, its
 * package, the APK path it was merged from and when it happened. SharedPreferences
 * survives restarts and app updates, so the list is still there after the host app
 * is updated or reinstalled. Nothing here needs the site: the list renders offline.
 */
public final class CodeHistory {

    private static final String PREFS = "code_history";
    private static final String KEY = "entries";
    private static final int MAX = 200;

    public static final class Entry {
        public String code = "";
        public String label = "";
        public String packageName = "";
        public String path = "";
        public String base = "";
        public long at = 0L;

        /** the panel link for this code, built from the base this merge used */
        public String panelLink() {
            String b = base == null ? "" : base.trim();
            if (b.isEmpty()) b = SiteUrl.baked();
            if (!b.endsWith("/")) b = b + "/";
            return b + "panel.php?code=" + code;
        }
    }

    private CodeHistory() {
    }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Records a merge. A repeat of the same code replaces the older record. */
    public static synchronized void add(Context c, String code, String label,
                                        String packageName, String path, String base) {
        if (code == null || code.trim().isEmpty()) return;
        List<Entry> list = list(c);
        Entry entry = new Entry();
        entry.code = code.trim();
        entry.label = label == null ? "" : label.trim();
        entry.packageName = packageName == null ? "" : packageName.trim();
        entry.path = path == null ? "" : path.trim();
        entry.base = base == null ? "" : base.trim();
        entry.at = System.currentTimeMillis();
        List<Entry> kept = new ArrayList<Entry>();
        kept.add(entry);
        for (Entry old : list) {
            if (old.code.equals(entry.code)) continue;
            kept.add(old);
        }
        while (kept.size() > MAX) kept.remove(kept.size() - 1);
        save(c, kept);
    }

    /** Newest first. */
    public static synchronized List<Entry> list(Context c) {
        List<Entry> out = new ArrayList<Entry>();
        String raw = prefs(c).getString(KEY, "");
        if (raw == null || raw.isEmpty()) return out;
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                Entry e = new Entry();
                e.code = o.optString("code", "");
                e.label = o.optString("label", "");
                e.packageName = o.optString("package", "");
                e.path = o.optString("path", "");
                e.base = o.optString("base", "");
                e.at = o.optLong("at", 0L);
                if (!e.code.isEmpty()) out.add(e);
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    private static void save(Context c, List<Entry> list) {
        JSONArray arr = new JSONArray();
        for (Entry e : list) {
            JSONObject o = new JSONObject();
            try {
                o.put("code", e.code);
                o.put("label", e.label);
                o.put("package", e.packageName);
                o.put("path", e.path);
                o.put("base", e.base);
                o.put("at", e.at);
            } catch (Throwable ignored) {
            }
            arr.put(o);
        }
        prefs(c).edit().putString(KEY, arr.toString()).apply();
    }

    public static synchronized void clear(Context c) {
        prefs(c).edit().remove(KEY).apply();
    }
}
