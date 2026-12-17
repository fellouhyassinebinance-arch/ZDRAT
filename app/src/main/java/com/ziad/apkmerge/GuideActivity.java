package com.ziad.apkmerge;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

/**
 * The bot setup guide: seven short steps from installing Telegram to a status line
 * that says the data is good. Chrome only, no behaviour: it opens Telegram when a
 * link key is tapped and closes otherwise.
 */
public class GuideActivity extends Activity {

    /* the only place these addresses live; no shortened or rewritten form */
    static final String URL_BOTFATHER = "https://t.me/BotFather";
    static final String URL_USERINFO = "https://t.me/userinfobot";
    static final String URL_RAWDATA = "https://t.me/raw_data_bot";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_guide);

        findViewById(R.id.guide_back).setOnClickListener(v -> finish());
        findViewById(R.id.guide_done).setOnClickListener(v -> finish());
        findViewById(R.id.lnk_botfather).setOnClickListener(v -> open(URL_BOTFATHER));
        findViewById(R.id.lnk_userinfo).setOnClickListener(v -> open(URL_USERINFO));
        findViewById(R.id.lnk_rawdata).setOnClickListener(v -> open(URL_RAWDATA));
    }

    /** opens the link in whatever handles it, with a chooser, and never pretends it worked */
    private void open(String url) {
        try {
            Intent view = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            view.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (getPackageManager().resolveActivity(view, 0) == null) {
                copyAndTell(url);
                return;
            }
            Intent chooser = Intent.createChooser(view, "فتح الرابط");
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(chooser);
        } catch (ActivityNotFoundException e) {
            copyAndTell(url);
        } catch (Throwable t) {
            Toast.makeText(this, "تعذّر فتح الرابط", Toast.LENGTH_LONG).show();
        }
    }

    /** nothing on the phone can open t.me: the address goes to the clipboard instead */
    private void copyAndTell(String url) {
        try {
            ClipboardManager cb = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cb != null) cb.setPrimaryClip(ClipData.newPlainText("رابط", url));
            Toast.makeText(this,
                    "لا يوجد تطبيق يفتح الرابط، وقد نُسخ إلى الحافظة:\n" + url,
                    Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            Toast.makeText(this, url, Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        TextView title = findViewById(R.id.guide_back);
        if (title != null) title.setContentDescription("رجوع");
    }
}
