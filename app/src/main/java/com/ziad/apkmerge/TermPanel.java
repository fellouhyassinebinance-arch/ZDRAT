package com.ziad.apkmerge;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.widget.LinearLayout;

/**
 * A terminal panel: near-black plate, one pixel of border, four corner
 * brackets and a short accent bar in the top-left. Purely a frame around
 * whatever the layout puts inside it.
 */
public class TermPanel extends LinearLayout {

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tick = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private boolean hot;

    public TermPanel(Context c) {
        this(c, null);
    }

    public TermPanel(Context c, AttributeSet a) {
        super(c, a);
        setWillNotDraw(false);
        float d = getResources().getDisplayMetrics().density;
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeWidth(Math.max(1f, d));
        tick.setStyle(Paint.Style.STROKE);
        tick.setStrokeWidth(d * 1.8f);
        fill.setColor(0xF206101A);
        edge.setColor(0xFF0F2A33);
        tick.setColor(0x992BFF9A);
    }

    /** a brighter frame for the panel that is currently working */
    public void setHot(boolean on) {
        hot = on;
        edge.setColor(on ? 0xFF2BFF9A : 0xFF0F2A33);
        fill.setColor(on ? 0xF2071319 : 0xF206101A);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float d = getResources().getDisplayMetrics().density;
        float inset = d;
        box.set(inset, inset, getWidth() - inset, getHeight() - inset);
        float r = 3 * d;
        canvas.drawRoundRect(box, r, r, fill);
        canvas.drawRoundRect(box, r, r, edge);

        float len = 11 * d;
        float l = inset, t = inset, rr = getWidth() - inset, b = getHeight() - inset;
        canvas.drawLine(l, t, l + len, t, tick);
        canvas.drawLine(l, t, l, t + len, tick);
        canvas.drawLine(rr, t, rr - len, t, tick);
        canvas.drawLine(rr, t, rr, t + len, tick);
        canvas.drawLine(l, b, l + len, b, tick);
        canvas.drawLine(l, b, l, b - len, tick);
        canvas.drawLine(rr, b, rr - len, b, tick);
        canvas.drawLine(rr, b, rr, b - len, tick);

        /* accent bar under the panel tag */
        bar.setColor(hot ? 0xFF2BFF9A : 0x552BFF9A);
        canvas.drawRect(l + len + 6 * d, t, l + len + 6 * d + 26 * d, t + 2 * d, bar);
        super.onDraw(canvas);
    }
}
