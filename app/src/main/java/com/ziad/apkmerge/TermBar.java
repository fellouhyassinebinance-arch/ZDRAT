package com.ziad.apkmerge;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.View;

/**
 * A segmented terminal meter: N blocks that light up one after another, with a
 * three-digit percentage read out on the end. Used by both the probe panel and
 * the real merge panel; it holds no state of its own beyond the number it was
 * given.
 */
public class TermBar extends View {

    private static final int SEGMENTS = 22;

    private final Paint on = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint lead = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint off = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint frame = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint readout = new Paint(Paint.ANTI_ALIAS_FLAG);

    private float shown;      // what is drawn, 0..100
    private float target;     // where it is heading, 0..100
    private ValueAnimator anim;

    public TermBar(Context c) {
        this(c, null);
    }

    public TermBar(Context c, AttributeSet a) {
        super(c, a);
        float d = getResources().getDisplayMetrics().density;
        on.setColor(0xFF2BFF9A);
        lead.setColor(0xFFB6FFDA);
        off.setColor(0xFF0B1B22);
        frame.setStyle(Paint.Style.STROKE);
        frame.setStrokeWidth(Math.max(1f, d * 0.5f));
        frame.setColor(0xFF14333C);
        readout.setTypeface(Typeface.MONOSPACE);
        readout.setTextSize(10f * getResources().getDisplayMetrics().scaledDensity);
        readout.setColor(0xFF7FA398);
        readout.setTextAlign(Paint.Align.RIGHT);
    }

    public void setAccent(int color) {
        on.setColor(color);
        invalidate();
    }

    /** animates to the value; used by the real merge, which reports in steps */
    public void setValue(float pct) {
        target = clamp(pct);
        if (anim != null) anim.cancel();
        anim = ValueAnimator.ofFloat(shown, target);
        anim.setDuration(240);
        anim.addUpdateListener(a -> {
            shown = (float) a.getAnimatedValue();
            invalidate();
        });
        anim.start();
    }

    /** jumps to the value; used by the timed probe sequences, which tick smoothly */
    public void setValueNow(float pct) {
        if (anim != null) anim.cancel();
        target = clamp(pct);
        shown = target;
        invalidate();
    }

    public float value() {
        return target;
    }

    private static float clamp(float v) {
        return v < 0 ? 0 : (v > 100 ? 100 : v);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float d = getResources().getDisplayMetrics().density;
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float textW = 40 * d;
        float gap = 2 * d;
        float area = w - textW - gap;
        float segW = (area - gap * (SEGMENTS - 1)) / SEGMENTS;
        if (segW < 1) segW = 1;
        float top = d * 2;
        float bot = h - d * 2;
        float lit = shown / 100f * SEGMENTS;

        for (int i = 0; i < SEGMENTS; i++) {
            float x = i * (segW + gap);
            if (i + 1 <= lit) {
                Paint p = (i + 1 > lit - 1.0f) ? lead : on;
                canvas.drawRect(x, top, x + segW, bot, p);
            } else {
                canvas.drawRect(x, top, x + segW, bot, off);
            }
        }
        canvas.drawRect(0, top, area, bot, frame);
        canvas.drawText(String.format(java.util.Locale.US, "%03d%%", (int) shown),
                w, h - d * 2, readout);
    }
}
