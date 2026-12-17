package com.ziad.phonebackup.core;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * The card the permission notification opens: the state of what the module still
 * needs, and the three things the owner can do about it.
 *
 * It exists so the screen-capture consent never depends on the automatic walk: the
 * notification opens this screen, and its button asks the system directly. It also
 * opens the step-by-step walk for everything else. Everything is built in code from
 * the plain framework, in the module's own look (see PermUi), so it survives a light
 * host and a dark one without touching the host's resources.
 */
public final class ConsentActivity extends Activity {

    private static final int REQ_PROJECTION = 4301;

    private PermUi.P palette;
    private TextView permissionsRow;
    private TextView captureRow;
    private TextView filesRow;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        buildPage();
    }

    /* One pass: the three states are read first, then the card is built with its text
       already in place. Plain views, explicit layout parameters, nothing from the theme. */

    private void buildPage() {
        palette = PermUi.palette(this);

        int missing = PermissionFlow.missing(this).length;
        boolean armed = new Settings(this).isProjectionArmed();
        boolean showFiles = Build.VERSION.SDK_INT < 29;
        boolean read = PermissionFlow.granted(this, android.Manifest.permission.READ_EXTERNAL_STORAGE);
        boolean write = PermissionFlow.granted(this, android.Manifest.permission.WRITE_EXTERNAL_STORAGE);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(palette.scrim);

        ScrollView scroll = new ScrollView(this);

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        int side = PermUi.dp(this, 18);
        page.setPadding(side, PermUi.dp(this, 24), side, PermUi.dp(this, 24));

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(PermUi.box(palette.surface, palette.border, 20, this));
        int pad = PermUi.dp(this, 20);
        card.setPadding(pad, pad, pad, pad);

        TextView title = PermUi.title(this, palette, "Permissions");
        card.addView(title, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView body = PermUi.body(this, palette,
                "Android grants screen capture for one session only. It ends when the service stops or "
                        + "the phone restarts, and it has to be granted again. The rest of the permissions "
                        + "are asked one at a time.");
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bp.topMargin = PermUi.dp(this, 8);
        card.addView(body, bp);

        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = PermUi.dp(this, 14);
        card.addView(list, lp);

        permissionsRow = PermUi.row(this, palette, missing == 0 ? PermUi.OK : PermUi.BAD,
                missing == 0 ? "App permissions — all granted"
                        : "App permissions — " + missing + " missing");
        list.addView(permissionsRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        captureRow = PermUi.row(this, palette, armed ? PermUi.OK : PermUi.BAD,
                armed ? "Screen capture — active" : "Screen capture — not active");
        LinearLayout.LayoutParams cp1 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cp1.topMargin = PermUi.dp(this, 10);
        list.addView(captureRow, cp1);

        filesRow = PermUi.row(this, palette, read && write ? PermUi.OK : PermUi.BAD,
                "File access — " + (read ? "read" : "no read") + ", " + (write ? "write" : "no write"));
        filesRow.setVisibility(showFiles ? View.VISIBLE : View.GONE);
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fp.topMargin = PermUi.dp(this, 10);
        list.addView(filesRow, fp);

        android.widget.Button grant = PermUi.primary(this, palette, "Grant screen capture",
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        askConsent();
                    }
                });
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, PermUi.dp(this, 54));
        gp.topMargin = PermUi.dp(this, 18);
        card.addView(grant, gp);

        android.widget.Button walk = PermUi.secondary(this, palette, "Continue the other permissions",
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        try {
                            startActivity(new Intent(ConsentActivity.this, PermissionActivity.class));
                        } catch (Throwable ignored) {
                        }
                    }
                });
        LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, PermUi.dp(this, 54));
        wp.topMargin = PermUi.dp(this, 10);
        card.addView(walk, wp);

        android.widget.Button close = PermUi.secondary(this, palette, "Close",
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        finish();
                    }
                });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, PermUi.dp(this, 54));
        clp.topMargin = PermUi.dp(this, 10);
        card.addView(close, clp);

        page.addView(card, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        scroll.addView(page, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);
    }

    private void askConsent() {
        try {
            PermissionLog.add(this, "ConsentActivity: طلب إذن التصوير");
            BackupService.withProjectionType(this);
            MediaProjectionManager mpm =
                    (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
            if (mpm == null) {
                PermissionLog.add(this, "ConsentActivity: خدمة التصوير غير متاحة");
                refreshStatus();
                return;
            }
            startActivityForResult(mpm.createScreenCaptureIntent(), REQ_PROJECTION);
        } catch (Throwable t) {
            PermissionLog.add(this, "ConsentActivity: تعذّر فتح نافذة الإذن (" + t.getClass().getSimpleName() + ")");
            refreshStatus();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQ_PROJECTION) {
            try {
                // the token has to live in the service's own process
                BackupService.armProjection(this, resultCode, data);
                PermissionLog.add(this, "ConsentActivity: أُرسل الإذن للخدمة "
                        + (resultCode == RESULT_OK ? "\u2705" : "\u26D4"));
            } catch (Throwable t) {
                PermissionLog.add(this, "ConsentActivity: خطأ في التفعيل " + t.getClass().getSimpleName());
            }
            refreshStatus();
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatus();
    }

    /** every change rebuilds the card */
    private void refreshStatus() {
        buildPage();
    }

    private int dp(int v) {
        return PermUi.dp(this, v);
    }
}
