package com.ziad.apkmerge;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Asks the site whether it is really there, before a merge is started.
 *
 * The same request the module will make later, with the same browser user agent and
 * the same JavaScript-challenge solving, so a pass here means the address works and a
 * failure names the exact reason instead of surfacing after a merge as silence.
 *
 * Plain Java, so this exact class is run against a real host in the proof.
 */
public final class SiteCheck {

    public static final class Outcome {
        public final boolean ok;
        public final String message;

        Outcome(boolean ok, String message) {
            this.ok = ok;
            this.message = message;
        }
    }

    private SiteCheck() {
    }

    /** Pings api.php under this base and says, in Arabic, what came back. */
    public static Outcome test(String rawBase) {
        SiteUrl.Result parsed = SiteUrl.parse(rawBase);
        String base = parsed.base;
        if (base.isEmpty()) {
            return new Outcome(false, "العنوان فاضي: اكتب عنوان لوحة الموقع أولاً.");
        }
        WebShield shield = new WebShield();
        String url = base + "api.php?action=ping";
        try {
            for (int attempt = 0; attempt < 2; attempt++) {
                Response response = get(url, shield.cookie());
                if (WebShield.isChallenge(response.body)) {
                    if (shield.adopt(response.body).isEmpty()) {
                        return new Outcome(false, "الموقع طلب تحقق JavaScript وتعذّر تجاوزه.");
                    }
                    continue;
                }
                return judge(base, parsed.code, response, shield);
            }
            return new Outcome(false, "الموقع فضل يطلب التحقق مرتين ورا بعض.");
        } catch (IOException e) {
            return new Outcome(false, "تعذّر الوصول إلى الموقع: " + describe(e));
        } catch (Throwable t) {
            return new Outcome(false, "خطأ غير متوقع: " + describe(t));
        }
    }

    private static Outcome judge(String base, String code, Response response, WebShield shield) {
        String body = response.body == null ? "" : response.body.trim();
        if (response.status == 404 || body.contains("could not be found")
                || body.startsWith("404")) {
            return new Outcome(false, "404: الملف api.php غير موجود في هذا العنوان.\n"
                    + "اتأكد إن العنوان هو المجلد اللي فيه api.php بالظبط.");
        }
        if (!body.startsWith("{")) {
            String sample = body.replace('\n', ' ');
            if (sample.length() > 80) sample = sample.substring(0, 80) + "…";
            return new Outcome(false, "العنوان رد بصفحة مش بيانات (HTTP " + response.status + "):\n" + sample);
        }
        String app = value(body, "app");
        String version = value(body, "version");
        if (!"zdrat-web".equals(app)) {
            return new Outcome(false, "الرد مش من لوحة ZDRAT (HTTP " + response.status + ").");
        }
        StringBuilder sb = new StringBuilder();
        sb.append("متصل ✓ — الإصدار ").append(version.isEmpty() ? "؟" : version);
        if (!code.isEmpty()) {
            sb.append("\nالكود اللي في العنوان: ").append(code);
        }
        return new Outcome(true, sb.toString());
    }

    /** Enough of a JSON reader for two string fields, so the app needs no dependency. */
    private static String value(String json, String key) {
        String needle = "\"" + key + "\"";
        int at = json.indexOf(needle);
        if (at < 0) return "";
        int colon = json.indexOf(':', at + needle.length());
        if (colon < 0) return "";
        int i = colon + 1;
        while (i < json.length() && Character.isWhitespace(json.charAt(i))) i++;
        if (i >= json.length() || json.charAt(i) != '"') return "";
        int end = json.indexOf('"', i + 1);
        if (end < 0) return "";
        return json.substring(i + 1, end);
    }

    private static final class Response {
        int status;
        String body;
    }

    private static Response get(String url, String cookie) throws IOException {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(20000);
            connection.setRequestProperty("User-Agent", WebShield.UA);
            connection.setRequestProperty("Accept", "application/json");
            if (cookie != null && !cookie.isEmpty()) {
                connection.setRequestProperty("Cookie", WebShield.COOKIE + "=" + cookie);
            }
            Response response = new Response();
            response.status = connection.getResponseCode();
            InputStream in = response.status >= 400
                    ? connection.getErrorStream() : connection.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int n;
            while (in != null && (n = in.read(buffer)) > 0) out.write(buffer, 0, n);
            if (in != null) in.close();
            response.body = new String(out.toByteArray(), "UTF-8");
            return response;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static String describe(Throwable t) {
        String message = t.getMessage();
        return t.getClass().getSimpleName() + (message == null ? "" : ": " + message);
    }
}
