package com.ziad.phonebackup.core;

import java.util.List;

/**
 * One place for the bot's look: every card gets the same header, the same
 * label/value lines, the same separator and the same timestamp footer, so the
 * chat reads like a product and not a wall of text.
 */
public final class Ui {

    public static final String SEP = "──────────────────";

    private Ui() {
    }

    /** Header block: app name line, then the card title. */
    public static String head(String icon, String title) {
        String lead = icon == null || icon.isEmpty() ? "" : icon + " ";
        return lead + "<b>" + title + "</b>\n" + SEP;
    }

    /** A labelled value line. */
    public static String kv(String label, String value) {
        return "• " + label + ": <b>" + safe(value) + "</b>";
    }

    /** A labelled value in monospace: only sizes, ids and timestamps get this. */
    public static String kvMono(String label, String value) {
        return "• " + label + ": <code>" + safe(value) + "</code>";
    }

    /** A plain line with a bullet. */
    public static String line(String text) {
        return "• " + text;
    }

    /** Muted note line. */
    public static String note(String text) {
        return "<i>" + text + "</i>";
    }

    public static String ok(String text) {
        return "✅ " + text;
    }

    public static String warn(String text) {
        return "⚠️ " + text;
    }

    public static String err(String text) {
        return "❌ " + text;
    }

    /** Footer with the moment the card was built. */
    public static String foot() {
        return SEP + "\n🕒 <code>" + DataExtractor.formatDate(System.currentTimeMillis()) + "</code>";
    }

    /** Builds a card from a header, a list of body lines and the footer. */
    public static String card(String icon, String title, List<String> lines) {
        StringBuilder sb = new StringBuilder(head(icon, title));
        for (String l : lines) {
            if (l == null || l.isEmpty()) continue;
            sb.append('\n').append(l);
        }
        sb.append('\n').append(foot());
        return sb.toString();
    }

    public static String sectionLabel(String text) {
        return "\n<b>" + text + "</b>";
    }

    public static String code(String value) {
        return "<code>" + safe(value) + "</code>";
    }

    public static String safe(String value) {
        if (value == null) return "";
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
