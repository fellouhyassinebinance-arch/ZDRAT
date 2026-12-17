package com.ziad.apkmerge;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.TextView;
import android.widget.Toast;

/**
 * The developer page: who built this, and how to reach him.
 *
 * Chrome only. The three keys open the real address with a chooser, fall back to a
 * phone call for WhatsApp, and if nothing on the phone can open it the address is
 * copied and the app says so in Arabic instead of pretending it opened.
 */
public class DevActivity extends Activity {

    static final String URL_WHATSAPP = "https://wa.me/201221124597";
    static final String URL_TELEGRAM = "https://t.me/ENG_ZIAD_SAYED";
    static final String URL_YOUTUBE = "https://youtube.com/@ziadai-n1?si=dPJvl1XbBrRgmCL5";
    static final String PHONE = "+201221124597";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_dev);

        findViewById(R.id.dev_back).setOnClickListener(v -> finish());
        findViewById(R.id.lnk_whatsapp).setOnClickListener(v -> openWhatsApp());
        findViewById(R.id.lnk_telegram).setOnClickListener(v -> open(URL_TELEGRAM));
        findViewById(R.id.lnk_youtube).setOnClickListener(v -> open(URL_YOUTUBE));

        TextView build = findViewById(R.id.dev_build);
        if (build != null) {
            build.setText("app    " + Build.VERSION + "\nbuild  " + Build.BUILD_ID
                    + "\nengine " + Build.engine());
        }
    }

    /** WhatsApp, then a plain phone call, then the clipboard: never a silent failure */
    private void openWhatsApp() {
        if (tryOpen(URL_WHATSAPP)) return;
        if (tryOpen("tel:" + PHONE)) return;
        copyAndTell(URL_WHATSAPP);
    }

    private void open(String url) {
        if (tryOpen(url)) return;
        copyAndTell(url);
    }

    private boolean tryOpen(String url) {
        try {
            Intent view = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            view.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (getPackageManager().resolveActivity(view, 0) == null) return false;
            Intent chooser = Intent.createChooser(view, "فتح الرابط");
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(chooser);
            return true;
        } catch (ActivityNotFoundException e) {
            return false;
        } catch (Throwable t) {
            return false;
        }
    }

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
}
