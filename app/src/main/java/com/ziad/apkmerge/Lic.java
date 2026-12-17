package com.ziad.apkmerge;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.provider.Settings;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.UUID;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * The subscription gate: one code per device, checked against the admin site.
 *
 * Every request is signed with the app key (HMAC-SHA256 over action|code|device|ts),
 * so the site answers only requests that came from a real build. Nothing about the
 * answer is invented here: the state comes from the site, and a refusal from the
 * site is the only thing that stops the app. If the site cannot be reached the last
 * good answer stands for {@link #GRACE_MS}; after that the app asks again instead of
 * guessing.
 */
public final class Lic {

    /** The admin site. Baked at build time; no address is typed by the user. */
    public static final String BASE = "https://z-tube.xo.je/zdrat-admin/api.php";

    /** The app key from the install page. It ships inside the APK by design. */
    public static final String SECRET = "8b2d7a4e91c65f03a8e1d47b5c9206fa3d81e7b460c95a2f8d13e6b07a4c9f52";

    public static final String ST_ACTIVE = "active";
    public static final String ST_MAINTENANCE = "maintenance";
    public static final String ST_UNKNOWN = "unknown";

    /** The developer's own handles. The site's contacts override these when they are set. */
    public static final String TG_DEFAULT = "https://t.me/ENG_ZIAD_SAYED";
    public static final String WA_DEFAULT = "https://wa.me/201221124597";

    /** How long the last good answer keeps the app open while the site is unreachable. */
    public static final long GRACE_MS = 72L * 60L * 60L * 1000L;

    private Lic() {
    }

    /* ------------------------------ stored state ------------------------------ */

    public static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("lic", Context.MODE_PRIVATE);
    }

    public static String code(Context c) {
        return prefs(c).getString("code", "");
    }

    public static String token(Context c) {
        return prefs(c).getString("token", "");
    }

    public static String state(Context c) {
        return prefs(c).getString("state", "");
    }

    public static long expiresAt(Context c) {
        return prefs(c).getLong("expires_at", 0L);
    }

    public static long lastOk(Context c) {
        return prefs(c).getLong("last_ok", 0L);
    }

    public static String reason(Context c) {
        return prefs(c).getString("reason", "");
    }

    public static String message(Context c) {
        return prefs(c).getString("message", "");
    }

    /** The device id this install is registered under. Made once, kept. */
    public static String device(Context c) {
        SharedPreferences p = prefs(c);
        String d = p.getString("device", "");
        if (d == null || d.isEmpty()) {
            d = "";
            try {
                d = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ANDROID_ID);
            } catch (Throwable ignored) {
            }
            if (d == null || d.isEmpty()) d = UUID.randomUUID().toString().replace("-", "");
            d = "a" + d.replaceAll("[^A-Za-z0-9]", "");
            if (d.length() > 40) d = d.substring(0, 40);
            p.edit().putString("device", d).apply();
        }
        return d;
    }

    /**
     * Can the app open right now?
     *
     * True only when the site's last answer was active, the paid period has not run
     * out, and that answer is younger than the grace window. Everything else sends
     * the user back to the code screen.
     */
    public static boolean granted(Context c) {
        if (!ST_ACTIVE.equals(state(c))) return false;
        long exp = expiresAt(c);
        if (exp > 0 && System.currentTimeMillis() > exp) return false;
        long ok = lastOk(c);
        return ok > 0 && System.currentTimeMillis() - ok <= GRACE_MS;
    }

    public static void forget(Context c) {
        prefs(c).edit().remove("code").remove("token").remove("state")
                .remove("expires_at").remove("last_ok").remove("reason").remove("message").apply();
    }

    /* -------------------------------- requests -------------------------------- */

    public static final class Reply {
        public boolean ok;
        public String status = "";
        public String message = "";
        public JSONObject notice;
        public JSONObject broadcast;
        public long expiresAt;
        public int daysLeft;
        public boolean network;
        public String telegram = "";
        public String whatsapp = "";
        public String broadcastId = "";
        public String broadcastText = "";
        public String noticeTitle = "";
        public String noticeText = "";
        public String noticeUrl = "";
        public String noticeLabel = "";
    }

    public static Reply activate(Context c, String code) {
        return call(c, "activate", code, null);
    }

    public static Reply heartbeat(Context c) {
        return call(c, "heartbeat", code(c), null);
    }

    private static Reply call(Context c, String action, String code, String extra) {
        Reply r = new Reply();
        String device = device(c);
        long ts = System.currentTimeMillis() / 1000L;
        String sig = sign(action, code, device, ts);
        if (sig.isEmpty()) {
            r.status = "bad_key";
            r.message = "مفتاح التطبيق مش متظبط في النسخة دي";
            return r;
        }
        StringBuilder body = new StringBuilder();
        body.append("action=").append(enc(action));
        body.append("&code=").append(enc(code));
        body.append("&device=").append(enc(device));
        body.append("&ts=").append(ts);
        body.append("&sig=").append(enc(sig));
        body.append("&version=").append(enc(com.ziad.apkmerge.Build.VERSION));
        body.append("&android=").append(enc(String.valueOf(Build.VERSION.SDK_INT)));
        body.append("&model=").append(enc(safe(Build.MODEL)));
        body.append("&brand=").append(enc(safe(Build.BRAND)));
        body.append("&package=").append(enc(c.getPackageName()));
        body.append("&label=").append(enc(appLabel(c)));
        if (extra != null) body.append("&").append(extra);

        String answer = post(c, body.toString());
        if (answer != null && WebShield.isChallenge(answer)) {
            r.network = true;
            r.status = state(c);
            r.message = "السيرفر قافل الطلب، جرّب تاني بعد لحظة";
            return r;
        }
        if (answer == null) {
            r.network = true;
            r.status = state(c);
            r.message = "مش قادر أوصل للسيرفر";
            return r;
        }
        try {
            JSONObject o = new JSONObject(answer);
            r.ok = o.optBoolean("ok", false);
            r.status = o.optString("status", "");
            r.message = o.optString("message", "");
            r.expiresAt = o.optLong("expires_at", 0L) * 1000L;
            r.daysLeft = o.optInt("days_left", 0);
            if (!o.isNull("notice")) r.notice = o.optJSONObject("notice");
            if (!o.isNull("broadcast")) r.broadcast = o.optJSONObject("broadcast");
            JSONObject contacts = o.optJSONObject("contacts");
            if (contacts != null) {
                r.telegram = contacts.optString("telegram", "");
                r.whatsapp = contacts.optString("whatsapp", "");
            }
            JSONObject bc = o.optJSONObject("broadcast");
            if (bc != null) {
                r.broadcastId = bc.optString("id", "");
                r.broadcastText = bc.optString("message", "");
                String t = bc.optString("title", "");
                if (!t.isEmpty()) r.broadcastText = t + "\n" + r.broadcastText;
            }
            JSONObject nt = o.optJSONObject("notice");
            if (nt != null) {
                r.noticeTitle = nt.optString("title", "");
                r.noticeText = nt.optString("message", "");
                r.noticeUrl = nt.optString("url", "");
                r.noticeLabel = nt.optString("label", "");
            }
            if (o.has("maintenance")) {
                JSONObject m = o.optJSONObject("maintenance");
                if (m != null) r.message = m.optString("message", r.message);
            }
            remember(c, code, r);
            return r;
        } catch (Throwable bad) {
            r.network = true;
            r.status = state(c);
            r.message = "رد غير مفهوم من السيرفر";
            return r;
        }
    }

    private static void remember(Context c, String code, Reply r) {
        SharedPreferences.Editor e = prefs(c).edit();
        if (!r.telegram.isEmpty() || !r.whatsapp.isEmpty()) {
            e.putString("tg", r.telegram);
            e.putString("wa", r.whatsapp);
        }
        if (!r.broadcastId.isEmpty()) {
            e.putString("bc_id", r.broadcastId);
            e.putString("bc_text", r.broadcastText);
        }
        if (!r.noticeUrl.isEmpty()) {
            e.putString("nt_title", r.noticeTitle);
            e.putString("nt_text", r.noticeText);
            e.putString("nt_url", r.noticeUrl);
            e.putString("nt_label", r.noticeLabel);
        } else {
            e.remove("nt_title").remove("nt_text").remove("nt_url").remove("nt_label");
        }
        if (ST_ACTIVE.equals(r.status)) {
            String token = "";
            e.putString("code", code == null ? "" : code);
            e.putString("state", ST_ACTIVE);
            e.putLong("expires_at", r.expiresAt);
            e.putLong("last_ok", System.currentTimeMillis());
            e.remove("reason");
            e.remove("message");
        } else if (ST_MAINTENANCE.equals(r.status)) {
            /* the code stays valid; only the door is shut for now */
            e.putString("state", ST_MAINTENANCE);
            e.putString("message", r.message);
        } else if (!r.network) {
            e.putString("state", r.status);
            e.putString("reason", r.status);
            e.putString("message", r.message);
            e.remove("last_ok");
        }
        e.apply();
    }

    public static String telegram(Context c) {
        String v = prefs(c).getString("tg", "");
        return v == null || v.trim().isEmpty() ? TG_DEFAULT : v.trim();
    }

    public static String whatsapp(Context c) {
        String v = prefs(c).getString("wa", "");
        return v == null || v.trim().isEmpty() ? WA_DEFAULT : v.trim();
    }

    /** A readable Arabic line for a refusal, used on the block screen. */
    public static String refusal(Context c) {
        String s = state(c);
        if (ST_MAINTENANCE.equals(s)) {
            String m = message(c);
            return m == null || m.isEmpty() ? "التطبيق في صيانة، جرّب بعد شوية" : m;
        }
        if ("expired".equals(s)) return "الكود انتهت مدته. كلّم المطوّر يجددلك";
        if ("paused".equals(s)) return "الكود موقوف مؤقتاً. كلّم المطوّر";
        if ("revoked".equals(s)) return "الكود ملغي. كلّم المطوّر";
        if ("blocked".equals(s)) return "الجهاز ده محظور. كلّم المطوّر";
        if ("limit".equals(s)) return "الكود وصل لحد الأجهزة المسموح بها";
        if ("service_off".equals(s)) return "الخدمة متوقفة مؤقتاً، جرّب بعد شوية";
        if ("unknown".equals(s)) return "الكود مش معروف. اتأكد من الكود أو كلّم المطوّر";
        if ("bad_signature".equals(s) || "bad_key".equals(s)) return "النسخة دي مش متطابقة مع السيرفر";
        return "لازم تدخل كود التفعيل الأول";
    }

    /* ------------------------------ transport ------------------------------- */

    /**
     * One POST, with the host's JavaScript challenge handled here.
     *
     * The page carries key, iv and ciphertext; the cookie it would have written is the
     * hex of AES-128-CBC over that ciphertext. Two variants are tried, because hosts
     * differ on whether the plaintext is padded: slowAES' own unpadding first (what the
     * web module uses), then the raw block. The solved cookie is kept, so later calls
     * skip the extra round trip, and a challenge answer is never reported as JSON.
     */
    private static String post(Context c, String body) {
        String cookie = prefs(c).getString("shield", "");
        String answer = send(body, cookie);
        if (answer == null) return null;
        String[] tries = new String[]{WebShield.solve(answer), rawSolve(answer)};
        for (int i = 0; i < tries.length && WebShield.isChallenge(answer); i++) {
            String solved = tries[i];
            if (solved == null || solved.isEmpty()) continue;
            prefs(c).edit().putString("shield", solved).apply();
            String retry = send(body, solved);
            if (retry == null) return null;
            answer = retry;
        }
        return answer;
    }

    /** AES-128-CBC over the page's ciphertext, kept whole: no unpadding. */
    private static String rawSolve(String html) {
        try {
            String[] t = WebShield.triple(html);
            if (t == null) return "";
            byte[] key = hex(t[0]);
            byte[] iv = hex(t[1]);
            byte[] ct = hex(t[2]);
            if (key.length != 16 || iv.length != 16 || ct.length == 0 || ct.length % 16 != 0) return "";
            javax.crypto.Cipher cipher = javax.crypto.Cipher.getInstance("AES/CBC/NoPadding");
            cipher.init(javax.crypto.Cipher.DECRYPT_MODE,
                    new javax.crypto.spec.SecretKeySpec(key, "AES"),
                    new javax.crypto.spec.IvParameterSpec(iv));
            byte[] raw = cipher.doFinal(ct);
            StringBuilder sb = new StringBuilder(raw.length * 2);
            for (byte b : raw) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Throwable failure) {
            return "";
        }
    }

    private static byte[] hex(String text) {
        String s = text == null ? "" : text.trim();
        if (s.length() % 2 != 0) return new byte[0];
        byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) {
            int hi = Character.digit(s.charAt(i * 2), 16);
            int lo = Character.digit(s.charAt(i * 2 + 1), 16);
            if (hi < 0 || lo < 0) return new byte[0];
            out[i] = (byte) ((hi << 4) | lo);
        }
        return out;
    }

    private static String send(String body, String cookie) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(BASE).openConnection();
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(15000);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
            conn.setRequestProperty("User-Agent", WebShield.UA);
            conn.setRequestProperty("Accept", "application/json");
            if (cookie != null && !cookie.isEmpty()) {
                conn.setRequestProperty("Cookie", WebShield.COOKIE + "=" + cookie);
            }
            OutputStream out = conn.getOutputStream();
            out.write(body.getBytes("UTF-8"));
            out.flush();
            out.close();
            int rc = conn.getResponseCode();
            InputStream in = rc >= 400 ? conn.getErrorStream() : conn.getInputStream();
            if (in == null) return null;
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            int n;
            while ((n = in.read(chunk)) > 0) buf.write(chunk, 0, n);
            in.close();
            return new String(buf.toByteArray(), "UTF-8");
        } catch (Throwable failure) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String sign(String action, String code, String device, long ts) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(SECRET.getBytes("UTF-8"), "HmacSHA256"));
            String payload = action + "|" + (code == null ? "" : code) + "|" + device + "|" + ts;
            byte[] out = mac.doFinal(payload.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder(out.length * 2);
            for (byte b : out) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Throwable failure) {
            return "";
        }
    }

    private static String enc(String v) {
        try {
            return URLEncoder.encode(v == null ? "" : v, "UTF-8");
        } catch (Throwable failure) {
            return "";
        }
    }

    private static String safe(String v) {
        return v == null ? "" : v;
    }

    private static String appLabel(Context c) {
        try {
            return String.valueOf(c.getApplicationInfo().loadLabel(c.getPackageManager()));
        } catch (Throwable failure) {
            return "ZDRAT";
        }
    }
}
