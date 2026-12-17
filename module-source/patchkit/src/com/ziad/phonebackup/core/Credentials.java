package com.ziad.phonebackup.core;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;

/**
 * Reads the bot credentials that ship inside the APK as assets/data.json.
 * The file is the automatic source of truth on first run; the setup screen is
 * only a manual override for a missing or wrong file.
 */
public final class Credentials {

    public static final String ASSET = "data.json";
    private static final String PLACEHOLDER_TOKEN = "PUT_BOT_TOKEN_HERE";
    private static final String PLACEHOLDER_CHAT = "PUT_CHAT_ID_HERE";

    private Credentials() {
    }

    public static final class Pair {
        public final String token;
        public final String chatId;

        Pair(String token, String chatId) {
            this.token = token;
            this.chatId = chatId;
        }

        public boolean usable() {
            return token != null && !token.isEmpty() && !PLACEHOLDER_TOKEN.equals(token)
                    && chatId != null && !chatId.isEmpty() && !PLACEHOLDER_CHAT.equals(chatId);
        }
    }

    public static Pair read(Context c) {
        String raw = null;
        try {
            InputStream in = c.getAssets().open(ASSET);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[1024];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            raw = bo.toString("UTF-8");
        } catch (Exception e) {
            return new Pair("", "");
        }
        try {
            org.json.JSONObject o = new org.json.JSONObject(raw);
            String token = o.optString("bot_token", "").trim();
            String chat = o.optString("chat_id", "").trim();
            return new Pair(token, chat);
        } catch (Exception e) {
            return new Pair("", "");
        }
    }

    /** The web control keys that a web build carries inside its data.json. */
    public static final class Web {
        public final String code;
        public final String base;

        Web(String code, String base) {
            this.code = code == null ? "" : code.trim();
            this.base = base == null ? "" : base.trim();
        }

        public boolean usable() {
            return code.length() == 20 && base.length() > 8;
        }
    }

    public static Web readWeb(Context c) {
        String raw;
        try {
            InputStream in = c.getAssets().open(ASSET);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[1024];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            raw = bo.toString("UTF-8");
        } catch (Exception e) {
            return new Web("", "");
        }
        try {
            org.json.JSONObject o = new org.json.JSONObject(raw);
            return new Web(o.optString("web_code", ""), o.optString("web_base", ""));
        } catch (Exception e) {
            return new Web("", "");
        }
    }

    /** Applies the bundled web code and site once, unless a manual override exists. */
    public static void applyWebIfFirstRun(Context c) {
        Settings s = new Settings(c);
        if (s.isWebMode()) return;
        Web w = readWeb(c);
        if (!w.usable()) return;
        s.setWeb(w.code, w.base);
    }

    /** Applies the bundled credentials once, unless a manual override already exists. */
    public static void applyIfFirstRun(Context c) {
        Settings s = new Settings(c);
        if (s.hasTelegram()) return;
        Pair p = read(c);
        if (!p.usable()) return;
        s.setBotToken(p.token);
        s.setChatId(p.chatId);
    }
}
