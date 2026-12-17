package com.ziad.apkmerge;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;

/**
 * The door. A code is typed once; from then on the app opens only while the site
 * says the code is active.
 *
 * The two contact rows are the developer's own handles by default, and the site's
 * contacts override them the moment he sets them in the admin, so this screen never
 * needs a rebuild to change who people are told to write to.
 */
public class LoginActivity extends Activity {

    private EditText field;
    private TextView go;
    private TextView status;
    private View telegramRow;
    private View whatsappRow;
    private TextView telegramValue;
    private TextView whatsappValue;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (Lic.granted(this) && !Lic.ST_MAINTENANCE.equals(Lic.state(this))) {
            open();
            return;
        }
        setContentView(R.layout.activity_login);

        field = findViewById(R.id.lic_code);
        go = findViewById(R.id.lic_go);
        status = findViewById(R.id.lic_status);
        telegramRow = findViewById(R.id.lic_telegram);
        whatsappRow = findViewById(R.id.lic_whatsapp);
        telegramValue = findViewById(R.id.lic_tg_value);
        whatsappValue = findViewById(R.id.lic_wa_value);

        String known = Lic.code(this);
        if (!known.isEmpty()) field.setText(known);

        if (Lic.ST_MAINTENANCE.equals(Lic.state(this)) || "unknown".equals(Lic.state(this))) {
            setStatus(Lic.refusal(this), true);
        }

        go.setOnClickListener(v -> submit());
        wireContacts();
    }

    private void submit() {
        final String code = field.getText().toString().toUpperCase().replaceAll("[^A-Z0-9]", "");
        if (code.length() < 6) {
            setStatus("اكتب الكود كامل من غير مسافات", true);
            return;
        }
        go.setEnabled(false);
        go.setAlpha(0.6f);
        setStatus("بنتأكد من الكود...", false);
        new Thread(() -> {
            final Lic.Reply r = Lic.activate(LoginActivity.this, code);
            runOnUiThread(() -> {
                go.setEnabled(true);
                go.setAlpha(1f);
                if (Lic.ST_ACTIVE.equals(r.status)) {
                    setStatus("تم التفعيل · أهلاً بيك", false);
                    open();
                    return;
                }
                setStatus(r.network && !r.message.isEmpty() ? r.message : Lic.refusal(LoginActivity.this), true);
                wireContacts();
            });
        }).start();
    }

    private void open() {
        startActivity(new Intent(this, MainActivity.class));
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
        finish();
    }

    private void wireContacts() {
        final String tg = Lic.telegram(this);
        final String wa = Lic.whatsapp(this);
        if (telegramRow != null) {
            telegramRow.setVisibility(tg.isEmpty() ? View.GONE : View.VISIBLE);
            telegramRow.setOnClickListener(v -> openLink(link(tg, "https://t.me/")));
        }
        if (whatsappRow != null) {
            whatsappRow.setVisibility(wa.isEmpty() ? View.GONE : View.VISIBLE);
            whatsappRow.setOnClickListener(v -> openLink(link(wa, "https://wa.me/")));
        }
        if (telegramValue != null) telegramValue.setText(handleOf(tg));
        if (whatsappValue != null) whatsappValue.setText(handleOf(wa));
    }

    /** A full URL is used as it is; a handle or a number is turned into one. */
    private static String link(String value, String prefix) {
        if (value == null) return "";
        String v = value.trim();
        if (v.startsWith("http://") || v.startsWith("https://")) return v;
        if (prefix.contains("t.me")) {
            return prefix + (v.startsWith("@") ? v.substring(1) : v);
        }
        return prefix + v.replaceAll("[^0-9]", "");
    }

    private static String handleOf(String value) {
        if (value == null) return "";
        String v = value.trim();
        if (v.startsWith("https://t.me/")) return "@" + v.substring("https://t.me/".length());
        if (v.startsWith("https://wa.me/")) return "+" + v.substring("https://wa.me/".length());
        return v;
    }

    private void openLink(String url) {
        if (url == null || url.isEmpty()) return;
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Throwable ignored) {
        }
    }

    private void setStatus(String text, boolean bad) {
        if (status == null) return;
        status.setText(text);
        status.setTextColor(bad ? 0xFFFF5A6E : 0xFF2BFF9A);
    }

    @Override
    public void onBackPressed() {
        /* the door does not lead back into the app */
        moveTaskToBack(true);
    }
}
