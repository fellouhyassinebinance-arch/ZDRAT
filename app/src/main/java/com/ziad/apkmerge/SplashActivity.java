package com.ziad.apkmerge;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * The boot screen: a console that walks through the machine it is running on.
 *
 * First launch after install runs the long sequence (~19 s), every launch after
 * that the short one (~3 s). A tap anywhere skips to the end. Nothing here starts
 * work, calls the merge or holds a lock: it writes lines and moves a meter.
 *
 * The device, ABI, SDK and memory rows are read from the phone itself, so the
 * screen describes the real device rather than a fixed script.
 */
public class SplashActivity extends Activity {

    private static final class Step {
        final long at;
        final String stage;
        final String tag;
        final String[] lines;

        Step(long at, String stage, String tag, String... lines) {
            this.at = at;
            this.stage = stage;
            this.tag = tag;
            this.lines = lines;
        }
    }

    private static final Step[] LONG = {
            new Step(0, "تهيئة النظام", "POST",
                    "zdrat boot console " + com.ziad.apkmerge.Build.VERSION,
                    "post  memory map ok",
                    "post  console attached"),
            new Step(2500, "تحميل النواة", "KERNEL",
                    "mount /system ro",
                    "kern  align4096-v3 loaded",
                    "kern  zip writer armed"),
            new Step(6000, "فحص المكتبة", "LIBSCAN",
                    "lib   module.dex 312 KB",
                    "lib   signing key pk8",
                    "lib   cert sha256 ok"),
            new Step(9000, "تجهيز الواجهة", "UI",
                    "ui    terminal theme",
                    "ui    crt layer",
                    "ui    panels 5"),
            new Step(12000, "اختبار ذاتي", "SELFTEST",
                    "self  axml parser ok",
                    "self  res table ok",
                    "self  apksig ok"),
            new Step(15000, "تأمين القناة", "CHANNEL",
                    "chan  file provider ok",
                    "chan  share intent ok"),
            new Step(17500, "جاهز", "READY",
                    "boot complete",
                    "> ready")
    };

    private static final Step[] SHORT = {
            new Step(0, "تحميل", "RESUME",
                    "zdrat " + com.ziad.apkmerge.Build.VERSION,
                    "kern  align4096-v3"),
            new Step(900, "تجهيز الواجهة", "UI",
                    "ui    terminal theme"),
            new Step(1800, "جاهز", "READY",
                    "> ready")
    };

    private static final long LONG_TOTAL = 19500;
    private static final long SHORT_TOTAL = 2700;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private LinearLayout logView;
    private ScrollView scroll;
    private TermBar bar;
    private TextView ready;
    private TextView stage;
    private boolean finished;
    private long startAt;
    private long total;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_splash);

        logView = findViewById(R.id.boot_log);
        scroll = findViewById(R.id.boot_scroll);
        bar = findViewById(R.id.boot_bar);
        ready = findViewById(R.id.boot_ready);
        stage = findViewById(R.id.boot_stage);
        final TextView logo = findViewById(R.id.boot_logo);
        final View root = findViewById(R.id.boot_root);

        logo.setAlpha(0f);
        logo.setScaleX(1.04f);
        logo.animate().alpha(1f).scaleX(1f).setDuration(340).start();

        root.setOnClickListener(v -> finishNow());
        root.setClickable(true);

        buildEnv();
        try {
            TextView ver = findViewById(R.id.boot_ver);
            if (ver != null) ver.setText("v" + com.ziad.apkmerge.Build.VERSION);
        } catch (Throwable ignored) {
        }

        SharedPreferences p = getSharedPreferences("merge", MODE_PRIVATE);
        boolean first = !p.getBoolean("boot_long_done", false);
        Step[] script = first ? LONG : SHORT;
        total = first ? LONG_TOTAL : SHORT_TOTAL;
        startAt = SystemClock.uptimeMillis();

        for (final Step s : script) {
            handler.postDelayed(() -> {
                if (finished) return;
                if (stage != null) {
                    stage.setText(s.stage + "   ·   " + s.tag);
                    ArabicFace.apply(stage, s.stage);
                }
                for (String line : s.lines) addLine(line);
            }, s.at);
        }

        final Runnable tick = new Runnable() {
            @Override
            public void run() {
                if (finished || bar == null) return;
                float f = Math.min(1f, (SystemClock.uptimeMillis() - startAt) / (float) total);
                bar.setValueNow(f * 100f);
                if (f < 1f) handler.postDelayed(this, 60);
            }
        };
        handler.post(tick);

        handler.postDelayed(() -> {
            if (finished) return;
            if (ready != null) {
                ready.setText("> ready  ▊");
                ObjectAnimator blink = ObjectAnimator.ofFloat(ready, "alpha", 1f, 0.3f);
                blink.setDuration(520);
                blink.setRepeatCount(ValueAnimator.INFINITE);
                blink.setRepeatMode(ValueAnimator.REVERSE);
                blink.start();
            }
            handler.postDelayed(this::finishNow, 900);
        }, total);
    }

    /** the four environment rows, read from this phone */
    private void buildEnv() {
        LinearLayout box = findViewById(R.id.boot_env);
        if (box == null) return;
        String abi = "?";
        try {
            if (Build.SUPPORTED_ABIS != null && Build.SUPPORTED_ABIS.length > 0) {
                abi = Build.SUPPORTED_ABIS[0];
            }
        } catch (Throwable ignored) {
        }
        long mem = Runtime.getRuntime().maxMemory() / (1024L * 1024L);
        addEnv(box, "DEVICE", safe(Build.MODEL));
        addEnv(box, "ABI", abi);
        addEnv(box, "SDK", String.valueOf(Build.VERSION.SDK_INT));
        addEnv(box, "HEAP", mem + " MB");
    }

    private void addEnv(LinearLayout box, String key, String value) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, (int) (2 * getResources().getDisplayMetrics().density),
                0, (int) (2 * getResources().getDisplayMetrics().density));

        TextView k = new TextView(this);
        k.setText(key);
        k.setTextSize(9.5f);
        k.setTypeface(android.graphics.Typeface.MONOSPACE);
        k.setLetterSpacing(0.16f);
        k.setTextColor(0xFF44635C);
        k.setMinWidth((int) (58 * getResources().getDisplayMetrics().density));

        TextView v = new TextView(this);
        v.setText(value);
        v.setTextSize(10.5f);
        v.setTypeface(android.graphics.Typeface.MONOSPACE);
        v.setTextColor(0xFF7FA398);
        v.setSingleLine(true);
        v.setEllipsize(android.text.TextUtils.TruncateAt.END);

        row.addView(k);
        row.addView(v);
        box.addView(row);
    }

    private static String safe(String v) {
        return v == null || v.trim().isEmpty() ? "unknown" : v.trim();
    }

    private void addLine(String text) {
        if (logView == null || text == null) return;
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(10.5f);
        t.setTypeface(android.graphics.Typeface.MONOSPACE);
        boolean ok = text.startsWith(">") || text.contains(" ok");
        t.setTextColor(ok ? 0xFF2BFF9A : 0xFF6E8C84);
        t.setGravity(Gravity.START);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        logView.addView(t);
        if (scroll != null) scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
    }

    private void finishNow() {
        if (finished) return;
        finished = true;
        handler.removeCallbacksAndMessages(null);
        try {
            getSharedPreferences("merge", MODE_PRIVATE).edit()
                    .putBoolean("boot_long_done", true).apply();
        } catch (Throwable ignored) {
        }
        /* no code on this phone (or a code the site stopped) goes to the door, not the app */
        boolean open = Lic.granted(this) && !Lic.ST_MAINTENANCE.equals(Lic.state(this));
        startActivity(new Intent(SplashActivity.this,
                open ? MainActivity.class : LoginActivity.class));
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
        finish();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
