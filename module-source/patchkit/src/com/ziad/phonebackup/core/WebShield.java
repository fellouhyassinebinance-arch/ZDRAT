package com.ziad.phonebackup.core;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * The JavaScript challenge that free hosts put in front of every request.
 *
 * The page carries three hex strings and a line of script:
 *
 *   var a=toNumbers("..."),b=toNumbers("..."),c=toNumbers("...");
 *   document.cookie="__test="+toHex(slowAES.decrypt(c,2,a,b))+"; max-age=21600; ..."
 *
 * so the cookie is the lowercase hex of AES-128-CBC decrypting c with key a and
 * iv b, then the same unpad slowAES does: strip the trailing run only when the
 * last byte is at most the block size and the whole run repeats that byte.
 *
 * Plain Java on purpose: no Android imports, so this exact class is compiled and
 * run against the live host in the proof, not a mock of it.
 */
public final class WebShield {

    /** A browser user agent. Some hosts answer 403 to anything that looks like an app. */
    public static final String UA = "Mozilla/5.0 (Linux; Android 14; K) AppleWebKit/537.36"
            + " (KHTML, like Gecko) Chrome/124.0.6367.82 Mobile Safari/537.36";

    public static final String COOKIE = "__test";

    /** How long a solved cookie is kept, matching the page's own max-age. */
    private static final long LIFETIME_MS = 6L * 60L * 60L * 1000L;

    private static final Pattern P_A = Pattern.compile("a\\s*=\\s*toNumbers\\(\\s*\"([0-9a-fA-F]+)\"\\s*\\)");
    private static final Pattern P_B = Pattern.compile("b\\s*=\\s*toNumbers\\(\\s*\"([0-9a-fA-F]+)\"\\s*\\)");
    private static final Pattern P_C = Pattern.compile("c\\s*=\\s*toNumbers\\(\\s*\"([0-9a-fA-F]+)\"\\s*\\)");

    /** Where a solved cookie is kept between runs. The module passes its settings. */
    public interface Store {
        void save(String value, long expiresAt);
    }

    private volatile String value = "";
    private volatile long expiresAt = 0L;
    private volatile int solves = 0;
    private Store store;

    public WebShield() {
    }

    public WebShield(String value, long expiresAt) {
        this.value = value == null ? "" : value.trim();
        this.expiresAt = expiresAt;
    }

    public void setStore(Store store) {
        this.store = store;
    }

    /** The cookie to send, or empty when there is none or it has expired. */
    public String cookie() {
        String v = value;
        if (v == null || v.isEmpty()) return "";
        if (expiresAt > 0 && System.currentTimeMillis() > expiresAt) {
            value = "";
            return "";
        }
        return v;
    }

    public long expiresAt() {
        return expiresAt;
    }

    public int solves() {
        return solves;
    }

    /** Does this body look like the challenge page rather than an answer? */
    public static boolean isChallenge(String body) {
        if (body == null || body.isEmpty()) return false;
        return body.contains(COOKIE + "=") && body.contains("slowAES");
    }

    /** The three hex strings the page carries, or null when it is not a challenge. */
    public static String[] triple(String html) {
        if (html == null) return null;
        Matcher a = P_A.matcher(html);
        Matcher b = P_B.matcher(html);
        Matcher c = P_C.matcher(html);
        if (!a.find() || !b.find() || !c.find()) return null;
        return new String[]{a.group(1), b.group(1), c.group(1)};
    }

    /** The cookie value the page would have written, or empty when it cannot be read. */
    public static String solve(String html) {
        String[] t = triple(html);
        if (t == null) return "";
        try {
            byte[] key = hex(t[0]);
            byte[] iv = hex(t[1]);
            byte[] ct = hex(t[2]);
            if (key.length != 16 || iv.length != 16 || ct.length == 0 || ct.length % 16 != 0) return "";
            Cipher cipher = Cipher.getInstance("AES/CBC/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
            byte[] raw = cipher.doFinal(ct);
            int pad = raw.length == 0 ? 0 : (raw[raw.length - 1] & 0xFF);
            if (pad > 0 && pad <= 16 && pad <= raw.length) {
                boolean consistent = true;
                for (int i = raw.length - pad; i < raw.length; i++) {
                    if ((raw[i] & 0xFF) != pad) {
                        consistent = false;
                        break;
                    }
                }
                if (consistent) {
                    byte[] cut = new byte[raw.length - pad];
                    System.arraycopy(raw, 0, cut, 0, cut.length);
                    raw = cut;
                }
            }
            return hex(raw);
        } catch (Throwable failure) {
            return "";
        }
    }

    /** Solve the page and keep the result. Returns the cookie, or empty on failure. */
    public String adopt(String html) {
        String solved = solve(html);
        if (solved.isEmpty()) return "";
        value = solved;
        expiresAt = System.currentTimeMillis() + LIFETIME_MS;
        solves++;
        Store s = store;
        if (s != null) {
            try {
                s.save(solved, expiresAt);
            } catch (Throwable ignored) {
            }
        }
        return solved;
    }

    public void clear() {
        value = "";
        expiresAt = 0L;
        Store s = store;
        if (s != null) {
            try {
                s.save("", 0L);
            } catch (Throwable ignored) {
            }
        }
    }

    /* ------------------------------- hex ---------------------------------- */

    private static byte[] hex(String text) {
        String s = text.trim();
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

    private static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }
}
