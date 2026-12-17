package com.ziad.apkmerge;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * The codes this device has produced, newest first, read from the phone alone.
 *
 * A row shows the code, the host app it was merged into and when. Tapping it opens
 * the details: the app path and the panel link, with a copy button for the link.
 */
public class CodesActivity extends Activity {

    private LinearLayout list;
    private TextView sub;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_codes);
        list = findViewById(R.id.codes_list);
        sub = findViewById(R.id.codes_sub);
        findViewById(R.id.codes_back).setOnClickListener(v -> finish());
        fill();
    }

    private void fill() {
        list.removeAllViews();
        List<CodeHistory.Entry> entries = CodeHistory.list(this);
        sub.setText(entries.isEmpty()
                ? "لسه مفيش أكواد. أول دمج بوضع الموقع هيتسجل هنا."
                : entries.size() + " كود محفوظ على الجهاز · الأحدث فوق");
        if (entries.isEmpty()) {
            list.addView(note("مفيش أكواد محفوظة"));
            return;
        }
        for (CodeHistory.Entry entry : entries) {
            list.addView(row(entry));
        }
    }

    private TextView note(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(12f);
        t.setTextColor(getColor(R.color.text_dim));
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(24), 0, dp(24));
        return t;
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private View row(final CodeHistory.Entry entry) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.card_bg);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(10);
        card.setLayoutParams(lp);
        card.setClickable(true);
        card.setOnClickListener(v -> details(entry));

        TextView code = new TextView(this);
        code.setText(entry.code);
        code.setTextSize(15f);
        code.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        code.setTextColor(getColor(R.color.phos));
        code.setLetterSpacing(0.08f);
        card.addView(code);

        TextView name = new TextView(this);
        name.setText(entry.label.isEmpty() ? "بدون اسم" : entry.label);
        name.setTextSize(12.5f);
        name.setTextColor(getColor(R.color.text));
        name.setPadding(0, dp(6), 0, 0);
        card.addView(name);

        TextView meta = new TextView(this);
        String pkg = entry.packageName.isEmpty() ? "—" : entry.packageName;
        meta.setText(pkg + "  ·  " + when(entry.at));
        meta.setTextSize(10.5f);
        meta.setTextColor(getColor(R.color.text_dim));
        meta.setPadding(0, dp(3), 0, 0);
        card.addView(meta);

        return card;
    }

    private String when(long at) {
        if (at <= 0) return "—";
        SimpleDateFormat f = new SimpleDateFormat("d/M/yyyy  h:mm a", new Locale("ar"));
        return f.format(new Date(at));
    }

    private void details(final CodeHistory.Entry entry) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(14), dp(18), dp(6));

        box.addView(line("الكود", entry.code, true));
        box.addView(line("التطبيق", entry.label.isEmpty() ? "بدون اسم" : entry.label, false));
        box.addView(line("الحزمة", entry.packageName.isEmpty() ? "—" : entry.packageName, false));
        box.addView(line("المسار", entry.path.isEmpty() ? "—" : entry.path, false));
        box.addView(line("التاريخ", when(entry.at), false));
        box.addView(line("رابط اللوحة", entry.panelLink(), false));

        new android.app.AlertDialog.Builder(this)
                .setTitle("تفاصيل الدمج")
                .setView(box)
                .setPositiveButton("نسخ الرابط", (d, w) -> copy(entry.panelLink()))
                .setNegativeButton("إغلاق", null)
                .show();
    }

    private View line(String label, String value, boolean hot) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, dp(7), 0, dp(7));

        TextView l = new TextView(this);
        l.setText(label);
        l.setTextSize(10.5f);
        l.setTextColor(getColor(R.color.text_dim));
        row.addView(l);

        TextView v = new TextView(this);
        v.setText(value);
        v.setTextSize(12.5f);
        v.setTextColor(getColor(hot ? R.color.phos : R.color.text));
        if (hot) v.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        v.setTextIsSelectable(true);
        row.addView(v);
        return row;
    }

    private void copy(String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("panel", text));
        Toast.makeText(this, "تم نسخ الرابط", Toast.LENGTH_SHORT).show();
    }
}
