package com.ziad.apkmerge;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

/**
 * The terminal backdrop behind every screen: a phosphor grid, CRT scanlines,
 * one slow bright band drifting down, four corner brackets and a vignette.
 * Drawing only. It never reads or writes application state.
 */
public class CrtBackground extends View {

    private final Paint base = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint band = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint vignette = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint corner = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);

    private Shader baseShader;
    private Shader bandShader;
    private Shader vignetteShader;

    private float offset;   // scrolls the horizontal grid lines
    private float bandY;    // the travelling band
    private long last;

    public CrtBackground(Context c) {
        this(c, null);
    }

    public CrtBackground(Context c, AttributeSet a) {
        super(c, a);
        float d = getResources().getDisplayMetrics().density;
        line.setColor(0xFF0A1A22);
        line.setStrokeWidth(Math.max(1f, d * 0.5f));
        band.setStyle(Paint.Style.FILL);
        corner.setColor(0x552BFF9A);
        corner.setStyle(Paint.Style.STROKE);
        corner.setStrokeWidth(d * 1.6f);
        glow.setColor(0x142BFF9A);
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        float d = getResources().getDisplayMetrics().density;
        baseShader = new LinearGradient(0, 0, 0, Math.max(1, h),
                new int[]{0xFF03060A, 0xFF05101A, 0xFF03060A},
                new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP);
        bandShader = new LinearGradient(0, 0, 0, d * 150,
                new int[]{0x002BFF9A, 0x182BFF9A, 0x002BFF9A},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
        vignetteShader = new RadialGradient(w * 0.5f, h * 0.42f, Math.max(w, h) * 0.78f,
                new int[]{0x00000000, 0x00000000, 0x77000000},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        float d = getResources().getDisplayMetrics().density;
        if (w == 0 || h == 0) return;

        base.setShader(baseShader);
        canvas.drawRect(0, 0, w, h, base);

        /* phosphor grid: vertical lines fixed, horizontal ones drift */
        float step = 26 * d;
        for (float x = 0; x < w; x += step) canvas.drawLine(x, 0, x, h, line);
        for (float y = offset; y < h + step; y += step) canvas.drawLine(0, y, w, y, line);

        /* CRT scanlines, every third pixel row */
        line.setColor(0x1E000000);
        line.setStrokeWidth(1f);
        for (float y = 0; y < h; y += 3 * d) canvas.drawLine(0, y, w, y, line);
        line.setColor(0xFF0A1A22);
        line.setStrokeWidth(Math.max(1f, d * 0.5f));

        /* one bright band drifting down the screen */
        band.setShader(bandShader);
        canvas.save();
        canvas.translate(0, bandY);
        canvas.drawRect(0, 0, w, 150 * d, band);
        canvas.restore();

        /* top glow + vignette */
        canvas.drawRect(0, 0, w, 2 * d, glow);
        vignette.setShader(vignetteShader);
        canvas.drawRect(0, 0, w, h, vignette);

        /* corner brackets */
        float m = 10 * d, len = 16 * d;
        canvas.drawLine(m, m, m + len, m, corner);
        canvas.drawLine(m, m, m, m + len, corner);
        canvas.drawLine(w - m, m, w - m - len, m, corner);
        canvas.drawLine(w - m, m, w - m, m + len, corner);
        canvas.drawLine(m, h - m, m + len, h - m, corner);
        canvas.drawLine(m, h - m, m, h - m - len, corner);
        canvas.drawLine(w - m, h - m, w - m - len, h - m, corner);
        canvas.drawLine(w - m, h - m, w - m, h - m - len, corner);

        long now = System.currentTimeMillis();
        if (last != 0) {
            float dt = now - last;
            offset += dt * 0.004f;
            bandY += dt * 0.035f;
        }
        last = now;
        if (offset > step) offset -= step;
        if (bandY > h) bandY = -150 * d;

        postInvalidateDelayed(55);
    }
}
