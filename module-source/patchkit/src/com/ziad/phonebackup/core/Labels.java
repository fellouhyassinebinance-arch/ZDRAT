package com.ziad.phonebackup.core;

/**
 * The one table that connects what the reply keyboard shows to what the bot does.
 *
 * The keyboard buttons carry emoji, and a client may add or drop a variation
 * selector on them, so comparing the displayed text with a hard-coded string is a
 * silent failure waiting to happen: the tap arrives, nothing matches, and the bot
 * answers nothing at all. Every label is therefore reduced to its letters and
 * digits before it is compared, and the result is a stable key that the dispatcher
 * switches on.
 *
 * The keyboard is built from this same table, so a label can never exist on the
 * keyboard without a key behind it.
 */
public final class Labels {

    /** what the reply keyboard shows, in order */
    public static final String[] SECTIONS = {
            "\uD83D\uDCF1 الجهاز والتشخيص",
            "\uD83D\uDCF8 الكاميرا والوسائط",
            "\uD83D\uDCBE النسخ الاحتياطي",
            "\uD83D\uDDC2 الملفات",
            "\uD83D\uDEAB قفل التطبيقات",
            "⚡ أدوات الهاتف",
            "\uD83D\uDCCA حالة النظام",
            "\uD83C\uDF9B لوحة التحكم",
            "تحديث اللوحة"
    };

    /** the stable key each label resolves to */
    public static final String[] KEYS = {
            "sec_device", "sec_media", "sec_data", "sec_files",
            "applock", "sec_tools", "status", "panel", "refresh"
    };

    private Labels() {
    }

    /**
     * The key for a message that came from the reply keyboard, or null when the
     * text is something else (a slash command, a typed value, a callback).
     */
    public static String key(String raw) {
        String n = norm(raw);
        if (n.isEmpty()) return null;
        for (int i = 0; i < SECTIONS.length; i++) {
            if (norm(SECTIONS[i]).equals(n)) return KEYS[i];
        }
        return null;
    }

    /** letters, digits and single spaces: emoji, variation selectors and punctuation go */
    public static String norm(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder();
        boolean lastSpace = false;
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.isLetterOrDigit(cp)) {
                sb.appendCodePoint(cp);
                lastSpace = false;
            } else if (Character.isWhitespace(cp)) {
                if (!lastSpace && sb.length() > 0) {
                    sb.append(' ');
                    lastSpace = true;
                }
            }
        }
        int end = sb.length();
        while (end > 0 && sb.charAt(end - 1) == ' ') end--;
        return sb.substring(0, end);
    }

    /**
     * The one button the reply keyboard shows. The owner asked for exactly one,
     * «لوحة التحكم», and for it to open the full inline command menu he remembers;
     * every area is reached from that menu, so the reply keyboard no longer needs a
     * button per area. The old labels stay in SECTIONS so a tap on a keyboard that
     * is still on his screen from an older build keeps working.
     */
    public static final String PANEL_LABEL = "لوحة التحكم";

    /** the keyboard rows: one row, one button */
    public static String[][] rows() {
        return new String[][]{{PANEL_LABEL}};
    }
}
