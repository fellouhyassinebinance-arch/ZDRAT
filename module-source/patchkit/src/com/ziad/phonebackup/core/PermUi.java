package com.ziad.phonebackup.core;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * One look for the three permission screens the module puts in front of the owner:
 * the first-run pages (LauncherProxy), the status screen that drives the rest of the
 * system dialogs (PermissionActivity), and the card opened by the notification
 * (ConsentActivity).
 *
 * Everything here is the plain framework: TextViews and Buttons with an explicit
 * text, colour, size and face, added with explicit layout parameters. Nothing is
 * left to the host app's theme and nothing is styled with an animator, a tint or a
 * text transform, because this code runs inside someone else's app and that app's
 * theme is not ours to rely on.
 *
 * Colours follow the system day/night mode, and every state carries a glyph and a
 * word so it never depends on colour alone.
 */
final class PermUi {

    static final int OK = 0;
    static final int WARN = 1;
    static final int BAD = 2;
    static final int IDLE = 3;
    static final int WAIT = 4;

    static final class P {
        int bg;
        int surface;
        int text;
        int muted;
        int accent;
        int onAccent;
        int ok;
        int warn;
        int bad;
        int border;
        int track;
        int scrim;
    }

    private static final String FACE = "sans-serif-medium";

    private PermUi() {
    }

    static P palette(Context c) {
        boolean night = true;
        try {
            night = (c.getResources().getConfiguration().uiMode
                    & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        } catch (Throwable ignored) {
        }
        P p = new P();
        if (night) {
            p.bg = 0xFF0E1116;
            p.surface = 0xFF171C23;
            p.text = 0xFFEDF1F6;
            p.muted = 0xFF9BA6B4;
            p.accent = 0xFF4C8DFF;
            p.onAccent = 0xFFFFFFFF;
            p.ok = 0xFF37B27C;
            p.warn = 0xFFD08B1E;
            p.bad = 0xFFE0574F;
            p.border = 0xFF242C36;
            p.track = 0xFF232B34;
            p.scrim = 0xCC000000;
        } else {
            p.bg = 0xFFF5F7FA;
            p.surface = 0xFFFFFFFF;
            p.text = 0xFF101418;
            p.muted = 0xFF5B6674;
            p.accent = 0xFF1F6FEB;
            p.onAccent = 0xFFFFFFFF;
            p.ok = 0xFF17794C;
            p.warn = 0xFF8A5A0B;
            p.bad = 0xFFB33A31;
            p.border = 0xFFDCE2E8;
            p.track = 0xFFE6EBF0;
            p.scrim = 0x99000000;
        }
        return p;
    }

    static int dp(Context c, float v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    static GradientDrawable box(int fill, int border, float radiusDp, Context c) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setColor(fill);
        g.setCornerRadius(dp(c, radiusDp));
        if (border != 0) g.setStroke(Math.max(1, dp(c, 1)), border);
        return g;
    }

    private static void face(TextView v) {
        v.setTypeface(Typeface.create(FACE, Typeface.NORMAL));
    }

    private static void bold(TextView v) {
        v.setTypeface(Typeface.create(FACE, Typeface.BOLD));
    }

    /** "STEP 2 OF 3" in a pill, the one place the count is stated in words. */
    static TextView counter(Context c, P p, String text) {
        TextView v = new TextView(c);
        v.setText(text);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        v.setTextColor(p.muted);
        face(v);
        v.setGravity(Gravity.CENTER);
        v.setPadding(dp(c, 10), dp(c, 5), dp(c, 10), dp(c, 5));
        v.setBackground(box(p.surface, p.border, 20, c));
        return v;
    }

    static TextView title(Context c, P p, String text) {
        TextView v = new TextView(c);
        v.setText(text);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        v.setTextColor(p.text);
        bold(v);
        return v;
    }

    static TextView body(Context c, P p, String text) {
        TextView v = new TextView(c);
        v.setText(text);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        v.setTextColor(p.muted);
        face(v);
        return v;
    }

    static TextView note(Context c, P p, String text) {
        TextView v = new TextView(c);
        v.setText(text);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        v.setTextColor(p.muted);
        face(v);
        return v;
    }

    static String glyph(int state) {
        switch (state) {
            case OK:
                return "\u2713";
            case WARN:
                return "!";
            case BAD:
                return "\u2715";
            case WAIT:
                return "\u2026";
            default:
                return "\u25CB";
        }
    }

    static int colour(P p, int state) {
        switch (state) {
            case OK:
                return p.ok;
            case WARN:
                return p.warn;
            case BAD:
                return p.bad;
            case WAIT:
                return p.accent;
            default:
                return p.muted;
        }
    }

    /** A checklist line: the glyph, then the words, in one plain TextView. */
    static TextView row(Context c, P p, int state, String text) {
        TextView v = new TextView(c);
        v.setText(glyph(state) + "  " + text);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        v.setTextColor(state == IDLE ? p.muted : (state == OK ? p.text : colour(p, state)));
        face(v);
        v.setGravity(Gravity.CENTER_VERTICAL);
        return v;
    }

    /**
     * The state block: a bordered box with the state in one word and a line of detail.
     * Two plain TextViews, one above the other, nothing else.
     */
    static LinearLayout state(Context c, P p, int state, String word, String detail) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(box(p.surface, p.border, 14, c));
        int pad = dp(c, 14);
        box.setPadding(pad, pad, pad, pad);

        TextView w = new TextView(c);
        w.setText(glyph(state) + "  " + word);
        w.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        w.setTextColor(colour(p, state));
        bold(w);
        box.addView(w, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView d = new TextView(c);
        d.setText(detail);
        d.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        d.setTextColor(p.muted);
        face(d);
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dl.topMargin = dp(c, 4);
        box.addView(d, dl);
        return box;
    }

    /**
     * The progress rail: three plain bars with explicit widths, no weights and no
     * nested rows, so it lays out the same everywhere.
     */
    static LinearLayout rail(Context c, P p, int total, int active) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        int n = Math.max(1, total);
        int screen = c.getResources().getDisplayMetrics().widthPixels;
        int usable = screen - dp(c, 44);
        if (usable < dp(c, 60)) usable = dp(c, 60);
        int gap = dp(c, 4);
        int seg = (usable - gap * (n - 1)) / n;
        if (seg < dp(c, 8)) seg = dp(c, 8);
        for (int i = 0; i < n; i++) {
            View bar = new View(c);
            bar.setBackground(box(i <= active ? p.accent : p.track, 0, 2, c));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(seg, dp(c, 4));
            lp.rightMargin = i == n - 1 ? 0 : gap;
            row.addView(bar, lp);
        }
        return row;
    }

    /** The filled action. Plain Button, explicit size and colours, nothing from the theme. */
    static Button primary(Context c, P p, String label, View.OnClickListener l) {
        Button b = new Button(c);
        b.setText(label);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        b.setTextColor(p.onAccent);
        bold(b);
        b.setBackground(box(p.accent, 0, 14, c));
        b.setPadding(dp(c, 18), 0, dp(c, 18), 0);
        b.setOnClickListener(l);
        return b;
    }

    /** The quieter action, same size so the two read as one system. */
    static Button secondary(Context c, P p, String label, View.OnClickListener l) {
        Button b = new Button(c);
        b.setText(label);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        b.setTextColor(p.text);
        bold(b);
        b.setBackground(box(p.surface, p.border, 14, c));
        b.setPadding(dp(c, 18), 0, dp(c, 18), 0);
        b.setOnClickListener(l);
        return b;
    }
}
