package com.ziad.apkmerge;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;

/** Bot credentials and the welcome wording, saved once and reused for every merge. */
public class CredentialsActivity extends Activity {

    private SharedPreferences prefs;
    private EditText token;
    private EditText chat;
    private EditText title;
    private EditText desc;
    private EditText more;
    private TextView error;
    private TextView saved;
    private TextView testResult;
    private volatile boolean testing;
    private boolean tokenVisible;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_credentials);
        prefs = getSharedPreferences("merge", MODE_PRIVATE);

        token = findViewById(R.id.f_token);
        chat = findViewById(R.id.f_chat);
        title = findViewById(R.id.f_title);
        desc = findViewById(R.id.f_desc);
        more = findViewById(R.id.f_more);
        error = findViewById(R.id.f_error);
        saved = findViewById(R.id.f_saved);

        token.setText(prefs.getString("bot_token", ""));
        chat.setText(prefs.getString("chat_id", ""));
        title.setText(prefs.getString("w_title", ""));
        desc.setText(prefs.getString("w_desc", ""));
        more.setText(prefs.getString("w_more", ""));

        findViewById(R.id.back).setOnClickListener(v -> finish());
        findViewById(R.id.f_token_toggle).setOnClickListener(v -> toggleToken());
        findViewById(R.id.f_save).setOnClickListener(v -> save());
        findViewById(R.id.f_guide).setOnClickListener(v ->
                startActivity(new Intent(this, GuideActivity.class)));
    }

    /** true when this build already carries a website code, so no bot is needed */
    private boolean webModeSaved() {
        String code = prefs.getString("web_code", "");
        return code != null && code.trim().length() == 20;
    }

    private void toggleToken() {
        tokenVisible = !tokenVisible;
        token.setInputType(tokenVisible
                ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        token.setSelection(token.getText().length());
        ((TextView) findViewById(R.id.f_token_toggle)).setText(tokenVisible ? "إخفاء" : "إظهار");
    }

    private void save() {
        String t = token.getText().toString().trim();
        String c = chat.getText().toString().trim();
        /* the site address is baked into the build, so this screen asks for nothing
           about the server: only the bot's own two values can be typed here */
        if (t.isEmpty() && !webModeSaved()) {
            show("bot token مطلوب", token);
            return;
        }
        if (!t.isEmpty() && c.isEmpty()) {
            show("chat id مطلوب", chat);
            return;
        }
        error.setVisibility(View.GONE);
        prefs.edit()
                .putString("bot_token", t)
                .putString("chat_id", c)
                .putString("w_title", title.getText().toString().trim())
                .putString("w_desc", desc.getText().toString().trim())
                .putString("w_more", more.getText().toString().trim())
                .putString("web_base", SiteUrl.baked())
                .apply();
        saved.setText("تم الحفظ ✓  ·  " + t.length() + " حرفاً للرمز");
        saved.setVisibility(View.VISIBLE);
        saved.postDelayed(() -> finish(), 700);
    }


    private void show(String message, EditText field) {
        error.setText(message);
        error.setVisibility(View.VISIBLE);
        field.requestFocus();
    }
}
