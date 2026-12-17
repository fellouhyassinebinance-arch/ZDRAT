package com.ziad.apkmerge;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.widget.Button;

/**
 * A terminal key: a hard rectangle with two pixel of bracket at each end.
 * The primary one is filled phosphor with dark text, the ghost one is an
 * outline. Drawing only, no behaviour.
 */
public class TermButton extends Button {

    private Key key;

    public TermButton(Context c) {
        super(c);
        init();
    }

    public TermButton(Context c, AttributeSet a) {
        super(c, a);
        init();
    }

    public TermButton(Context c, AttributeSet a, int s) {
        super(c, a, s);
        init();
    }

    /** Arabic labels take the Arabic face; Latin labels stay monospace */
    private void applyFace() {
        CharSequence text = getText();
        if (ArabicFace.has(text)) {
            Typeface ar = Typeface.create(getResources().getFont(R.font.zdrat_arabic), Typeface.BOLD);
            setTypeface(ar);
            setLetterSpacing(0f);
            setTextDirection(TEXT_DIRECTION_RTL);
            CharSequence fixed = ArabicFace.isolate(text);
            if (fixed != text && fixed != null && !fixed.toString().equals(String.valueOf(text))) {
                super.setText(fixed, BufferType.NORMAL);
            }
            return;
        }
        setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
    }

    @Override
    public void setText(CharSequence text, BufferType type) {
        super.setText(text, type);
        try {
            applyFace();
        } catch (Throwable ignored) {
        }
    }

    private void init() {
        setAllCaps(false);
        setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        setTextSize(12.5f);
        setLetterSpacing(0.06f);
        key = new Key();
        setBackground(key);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        setPadding(pad, 0, pad, 0);
        setMinHeight(0);
        setMinimumHeight(0);
        setMinWidth(0);
        setMinimumWidth(0);
        setStateListAnimator(null);
    }

    @Override
    protected void onFinishInflate() {
        super.onFinishInflate();
        Object tag = getTag();
        boolean primary = tag == null || "primary".equals(String.valueOf(tag));
        key.primary = primary;
        setTextColor(primary ? 0xFF00110A : 0xFF2BFF9A);
        applyFace();
        key.invalidateSelf();
    }

    @Override
    public void setPressed(boolean pressed) {
        super.setPressed(pressed);
        if (key != null) key.invalidateSelf();
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    private final class Key extends Drawable {

        boolean primary = true;
        final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint bracket = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);

        @Override
        public void draw(Canvas c) {
            Rect b = getBounds();
            RectF rf = new RectF(b.left + dp(2), b.top + dp(2), b.right - dp(2), b.bottom - dp(2));
            if (rf.width() <= 0 || rf.height() <= 0) return;
            float r = dp(2);
            boolean down = isPressed();

            if (primary) {
                glow.setStyle(Paint.Style.STROKE);
                glow.setStrokeWidth(dp(6));
                glow.setColor(down ? 0x442BFF9A : 0x222BFF9A);
                c.drawRoundRect(new RectF(rf.left - dp(3), rf.top - dp(3),
                        rf.right + dp(3), rf.bottom + dp(3)), r + dp(3), r + dp(3), glow);
                fill.setColor(down ? 0xFF16A96A : 0xFF2BFF9A);
                c.drawRoundRect(rf, r, r, fill);
                bracket.setColor(0x6600110A);
            } else {
                fill.setColor(down ? 0x332BFF9A : 0x0A2BFF9A);
                c.drawRoundRect(rf, r, r, fill);
                edge.setStyle(Paint.Style.STROKE);
                edge.setStrokeWidth(Math.max(1f, dp(1)));
                edge.setColor(down ? 0xFF2BFF9A : 0xFF1E4E57);
                c.drawRoundRect(rf, r, r, edge);
                bracket.setColor(down ? 0xCC2BFF9A : 0x662BFF9A);
            }

            /* [ ] at both ends */
            bracket.setStyle(Paint.Style.STROKE);
            bracket.setStrokeWidth(dp(1.4f));
            float inset = dp(7), len = dp(7);
            c.drawLine(rf.left + inset, rf.top + rf.height() * 0.30f,
                    rf.left + inset, rf.bottom - rf.height() * 0.30f, bracket);
            c.drawLine(rf.left + inset, rf.top + rf.height() * 0.30f,
                    rf.left + inset + len, rf.top + rf.height() * 0.30f, bracket);
            c.drawLine(rf.left + inset, rf.bottom - rf.height() * 0.30f,
                    rf.left + inset + len, rf.bottom - rf.height() * 0.30f, bracket);

            c.drawLine(rf.right - inset, rf.top + rf.height() * 0.30f,
                    rf.right - inset, rf.bottom - rf.height() * 0.30f, bracket);
            c.drawLine(rf.right - inset, rf.top + rf.height() * 0.30f,
                    rf.right - inset - len, rf.top + rf.height() * 0.30f, bracket);
            c.drawLine(rf.right - inset, rf.bottom - rf.height() * 0.30f,
                    rf.right - inset - len, rf.bottom - rf.height() * 0.30f, bracket);
        }

        @Override
        public void setAlpha(int alpha) {
        }

        @Override
        public void setColorFilter(ColorFilter cf) {
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
