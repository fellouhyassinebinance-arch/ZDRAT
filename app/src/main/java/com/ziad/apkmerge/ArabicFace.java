package com.ziad.apkmerge;

import android.graphics.Typeface;
import android.widget.TextView;

import java.util.regex.Pattern;

/**
 * Which face a line of text gets.
 *
 * Latin and digits stay on monospace, which is the terminal look. Arabic goes to
 * the bundled Arabic face (res/font/zdrat_arabic.ttf), because a monospace Latin
 * font has no Arabic and the fallback breaks the joins. Nothing here changes the
 * words, only the typeface and the letter spacing.
 */
final class ArabicFace {

    private static final Pattern ARABIC = Pattern.compile("[\u0600-\u06FF\uFB50-\uFDFF\uFE70-\uFEFF]");
    private static Typeface arabic;
    private static Typeface arabicBold;

    private ArabicFace() {
    }

    private static final String RLI = "\u2067";   // right-to-left isolate
    private static final String PDI = "\u2069";   // pop directional isolate

    static boolean has(CharSequence text) {
        return text != null && ARABIC.matcher(text).find();
    }

    /**
     * Wraps a mixed line in a right-to-left isolate.
     *
     * Without it, a line like "اختيار ملف APK من التخزين" is laid out in whatever
     * direction the surrounding layout has, so the Latin token drags the Arabic
     * runs apart and the words come out in the wrong order. The isolate makes the
     * whole line one right-to-left paragraph, so the Latin token sits inside the
     * sentence where it belongs.
     */
    static CharSequence isolate(CharSequence text) {
        if (text == null) return null;
        String t = text.toString();
        if (t.startsWith(RLI)) return t;
        if (!has(t)) return t;
        return RLI + t + PDI;
    }

    private static Typeface face(TextView v, boolean bold) {
        try {
            if (bold) {
                if (arabicBold == null) {
                    arabicBold = Typeface.create(v.getResources().getFont(R.font.zdrat_arabic),
                            Typeface.BOLD);
                }
                return arabicBold;
            }
            if (arabic == null) {
                arabic = Typeface.create(v.getResources().getFont(R.font.zdrat_arabic),
                        Typeface.NORMAL);
            }
            return arabic;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Arabic gets the Arabic face, no letter spacing and a right-to-left isolate */
    static void apply(TextView v, CharSequence text) {
        if (v == null) return;
        if (!has(text)) return;
        Typeface f = face(v, v.getTypeface() != null && v.getTypeface().isBold());
        if (f != null) v.setTypeface(f);
        v.setLetterSpacing(0f);
        v.setTextDirection(TextView.TEXT_DIRECTION_RTL);
        CharSequence fixed = isolate(v.getText());
        if (fixed != null && !fixed.toString().equals(String.valueOf(v.getText()))) {
            v.setText(fixed);
        }
    }
}
