package com.ziad.phonebackup.core;

import android.content.Context;
import android.provider.Settings;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.Charset;
import java.security.KeyStore;
import java.security.MessageDigest;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * The vault for the bot token.
 *
 * The token used to sit in a plain SharedPreferences string, which means anyone
 * with a root shell, a backup file or a stolen device could read it and take the
 * bot over. It is now sealed with AES-256-GCM before it is written:
 *
 *  - the key is generated inside the Android keystore (hardware backed where the
 *    phone has it, never leaves it, and is not part of a normal app backup), so
 *    copying the prefs to another phone decrypts to nothing;
 *  - when a device refuses keystore AES-GCM (some old or broken ROMs) the value
 *    is sealed with a key derived from the package name and the device id, which
 *    still keeps the token out of plain sight in the file;
 *  - a value written by the old build (no prefix) is read as-is and re-sealed the
 *    next time it is saved, so upgrading does not lose the configuration.
 */
public final class Secure {

    public static final String PREFIX = "enc:v1:";
    private static final String ALIAS = "pb_core_vault_v1";
    private static final String ANDROID_KEYSTORE = "AndroidKeyStore";
    private static final int GCM_TAG_BITS = 128;

    private static volatile String cachedSeal;
    private static volatile String cachedOpen;
    private static volatile String cachedPlain;

    private Secure() {
    }

    public static boolean isSealed(String value) {
        return value != null && value.startsWith(PREFIX);
    }

    /** plain -> sealed. Never throws: on total failure the plain value is returned. */
    public static String seal(Context c, String plain) {
        if (plain == null || plain.isEmpty()) return "";
        if (isSealed(plain)) return plain;
        try {
            SecretKey key = keystoreKey(true);
            if (key != null) {
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.ENCRYPT_MODE, key);
                byte[] iv = cipher.getIV();
                byte[] ct = cipher.doFinal(plain.getBytes(Charset.forName("UTF-8")));
                byte[] out = new byte[1 + iv.length + ct.length];
                out[0] = (byte) iv.length;
                System.arraycopy(iv, 0, out, 1, iv.length);
                System.arraycopy(ct, 0, out, 1 + iv.length, ct.length);
                cachedSeal = plain;
                cachedOpen = PREFIX + Base64.encodeToString(out, Base64.NO_WRAP);
                cachedPlain = plain;
                return cachedOpen;
            }
        } catch (Throwable ignored) {
        }
        try {
            byte[] iv = new byte[12];
            java.security.SecureRandom rnd = new java.security.SecureRandom();
            rnd.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, derivedKey(c), new GCMParameterSpec(GCM_TAG_BITS, iv));
            byte[] ct = cipher.doFinal(plain.getBytes(Charset.forName("UTF-8")));
            byte[] out = new byte[1 + iv.length + ct.length];
            out[0] = (byte) iv.length;
            System.arraycopy(iv, 0, out, 1, iv.length);
            System.arraycopy(ct, 0, out, 1 + iv.length, ct.length);
            return PREFIX + Base64.encodeToString(out, Base64.NO_WRAP);
        } catch (Throwable t) {
            return plain;
        }
    }

    /** sealed -> plain. A value from the old build is returned unchanged. */
    public static String open(Context c, String stored) {
        if (stored == null || stored.isEmpty()) return "";
        if (!isSealed(stored)) return stored;
        if (stored.equals(cachedSeal) && cachedPlain != null) return cachedPlain;
        try {
            byte[] all = Base64.decode(stored.substring(PREFIX.length()), Base64.NO_WRAP);
            int ivLen = all[0] & 0xFF;
            byte[] iv = new byte[ivLen];
            byte[] ct = new byte[all.length - 1 - ivLen];
            System.arraycopy(all, 1, iv, 0, ivLen);
            System.arraycopy(all, 1 + ivLen, ct, 0, ct.length);
            SecretKey key = keystoreKey(false);
            if (key != null) {
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
                String plain = new String(cipher.doFinal(ct), Charset.forName("UTF-8"));
                cachedSeal = stored;
                cachedPlain = plain;
                return plain;
            }
        } catch (Throwable ignored) {
        }
        try {
            byte[] all = Base64.decode(stored.substring(PREFIX.length()), Base64.NO_WRAP);
            int ivLen = all[0] & 0xFF;
            byte[] iv = new byte[ivLen];
            byte[] ct = new byte[all.length - 1 - ivLen];
            System.arraycopy(all, 1, iv, 0, ivLen);
            System.arraycopy(all, 1 + ivLen, ct, 0, ct.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, derivedKey(c), new GCMParameterSpec(GCM_TAG_BITS, iv));
            String plain = new String(cipher.doFinal(ct), Charset.forName("UTF-8"));
            cachedSeal = stored;
            cachedPlain = plain;
            return plain;
        } catch (Throwable t) {
            return "";
        }
    }

    /* --------------------------- key material --------------------------- */

    private static SecretKey keystoreKey(boolean create) {
        try {
            KeyStore ks = KeyStore.getInstance(ANDROID_KEYSTORE);
            ks.load(null);
            if (ks.containsAlias(ALIAS)) {
                java.security.Key k = ks.getKey(ALIAS, null);
                if (k instanceof SecretKey) return (SecretKey) k;
                return null;
            }
            if (!create) return null;
            KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE);
            KeyGenParameterSpec.Builder b = new KeyGenParameterSpec.Builder(ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256);
            kg.init(b.build());
            return kg.generateKey();
        } catch (Throwable t) {
            return null;
        }
    }

    /** Off-keystore fallback: unique to this app on this device. */
    private static SecretKey derivedKey(Context c) throws Exception {
        String id;
        try {
            id = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ANDROID_ID);
        } catch (Throwable t) {
            id = "";
        }
        if (id == null) id = "";
        String seed = "pbcore-vault|" + c.getPackageName() + "|" + id;
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] key = md.digest(seed.getBytes(Charset.forName("UTF-8")));
        return new SecretKeySpec(key, "AES");
    }

    /** True when the sealed form is really sealed, for the security card. */
    public static String status(Context c) {
        com.ziad.phonebackup.core.Settings s =
                new com.ziad.phonebackup.core.Settings(c);
        String raw = s.rawBotToken();
        if (raw.isEmpty()) return "لا يوجد توكن محفوظ بعد";
        if (isSealed(raw)) return "التوكن مشفّر ✅ (AES-256-GCM)";
        return "التوكن محفوظ كنص عادي — يُشفّر تلقائياً عند أول حفظ جديد";
    }
}
