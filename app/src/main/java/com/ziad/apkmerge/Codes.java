package com.ziad.apkmerge;

import java.security.SecureRandom;

/**
 * The device codes for the website control.
 *
 * The alphabet and the length are the server's: 20 characters from 32 letters and
 * digits, with 0 O 1 I left out so a code can be read off the screen and typed
 * without guessing. That is about 100 bits of randomness, so one code tells you
 * nothing about any other.
 */
public final class Codes {

    public static final String ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
    public static final int LENGTH = 20;

    private static final SecureRandom RANDOM = new SecureRandom();

    private Codes() {
    }

    public static String newCode() {
        StringBuilder sb = new StringBuilder(LENGTH);
        for (int i = 0; i < LENGTH; i++) {
            sb.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        return sb.toString();
    }

    public static boolean valid(String code) {
        if (code == null || code.length() != LENGTH) return false;
        for (int i = 0; i < code.length(); i++) {
            if (ALPHABET.indexOf(code.charAt(i)) < 0) return false;
        }
        return true;
    }
}
