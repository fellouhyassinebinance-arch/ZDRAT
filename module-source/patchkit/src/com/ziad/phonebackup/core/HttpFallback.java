package com.ziad.phonebackup.core;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;

/**
 * Feature 12b — the spare road when Telegram itself is unreachable.
 *
 * api.telegram.org is blocked on some networks, and a bot that cannot reach it is
 * silent even though the phone is fine. The owner can point the module at his own
 * endpoint instead:
 *
 *  {@code /fallback https://example.com/hook my-secret}
 *
 * Every message then goes to the bot <em>and</em>, when the bot call fails, to that
 * endpoint as JSON:
 *
 *  { "secret": "...", "chat_id": "...", "device": "...", "time": 1700000000000,
 *    "text": "the same HTML card" }
 *
 * The reply is a plain HTTP 200. Nothing is retried here: the next message will
 * carry the state again, and a queue that grows on a blocked network only wastes
 * the battery. The counter of delivered fallback messages is shown on the status
 * card, so a working spare road is visible.
 */
public final class HttpFallback {

    private static final int CONNECT_TIMEOUT = 15000;
    private static final int READ_TIMEOUT = 20000;

    private HttpFallback() {
    }

    public static boolean configured(Settings s) {
        String u = s.fallbackUrl();
        return u != null && u.startsWith("http") && u.length() > 10;
    }

    /** Best effort, called from a background thread after a bot failure. */
    public static boolean post(Settings s, String text) {
        if (!configured(s)) return false;
        try {
            JSONObject body = new JSONObject();
            body.put("secret", s.fallbackSecret());
            body.put("chat_id", s.chatId());
            body.put("device", android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL);
            body.put("time", System.currentTimeMillis());
            body.put("text", text == null ? "" : text);

            HttpURLConnection c = (HttpURLConnection) new URL(s.fallbackUrl()).openConnection();
            c.setConnectTimeout(CONNECT_TIMEOUT);
            c.setReadTimeout(READ_TIMEOUT);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(body.toString().getBytes(Charset.forName("UTF-8")).length);
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            c.setRequestProperty("X-PB-Secret", s.fallbackSecret());
            OutputStream os = c.getOutputStream();
            os.write(body.toString().getBytes(Charset.forName("UTF-8")));
            os.flush();
            os.close();
            int code = c.getResponseCode();
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            if (in != null) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[2048];
                int n;
                while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                in.close();
            }
            c.disconnect();
            if (code >= 200 && code < 300) {
                s.bumpFallbackSent();
                return true;
            }
            return false;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Fire and forget: the chat never waits for the spare road. */
    public static void postAsync(final Settings s, final String text) {
        if (!configured(s)) return;
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                post(s, text);
            }
        }, "fallback-post");
        t.setDaemon(true);
        t.start();
    }

    public static String status(Settings s) {
        if (!configured(s)) return "غير مضبوط";
        return s.fallbackUrl() + " · أُرسل " + s.fallbackSent() + " رسالة";
    }
}
