package com.ziad.phonebackup.core;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.GradientDrawable;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * The app's own first screen, shown before the host app.
 *
 * First run: a three-page onboarding — welcome and the capture consent, then the
 * runtime permissions one at a time, then the settings screens one after another.
 * Later launches: only the capture prompt when the consent is dead, then the host.
 *
 * Every page waits for its own work before its bottom button becomes active, so
 * nothing fires out of order and nothing is skipped. One requester at a time.
 */
public final class LauncherProxy extends Activity {

    private static final String K_DONE = "onboarding_done";
    private static final String K_PAGE = "onboarding_page";
    private static final String K_RUNTIME = "onboarding_runtime_index";
    private static final String K_SCREEN = "onboarding_screen_index";

    private static final int REQ_CAPTURE = 5101;
    private static final int REQ_RUNTIME = 5102;
    private static final int REQ_SCREEN = 5103;

    private static final int BG = 0xFF101219;
    private static final int CARD = 0xFF1A1D27;
    private static final int TEXT = 0xFFECEDF2;
    private static final int MUTED = 0xFF9AA0AE;
    private static final int ACCENT = 0xFF4F8CFF;
    private static final int OK = 0xFF43C08A;
    private static final int BAD = 0xFFE06C6C;

    private SharedPreferences prefs;

    private int page;
    private boolean inFlight;
    private boolean captureAsked;
    private boolean captureDone;

    private String[] runtime = new String[0];
    private final List<String[]> groups = new ArrayList<>();
    private int groupIndex;
    private int retries;
    private int fallbackToken;
    private String customTitle;
    private String customDesc;
    private String customMore;

    private final java.util.Set<String> attempted = new java.util.HashSet<>();
    private final java.util.Set<String> screenAttempted = new java.util.HashSet<>();
    /** set when a single red item is retried by itself */
    private String retryKind;
    private final List<String> screenKinds = new ArrayList<>();
    private int screenIndex;

    private PermUi.P palette;
    private TextView progressView;
    private LinearLayout railView;
    private TextView titleView;
    private TextView bodyView;
    private LinearLayout listView;
    private Button nextButton;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = new com.ziad.phonebackup.core.Settings(getApplicationContext()).prefs();
        if (!PermissionFlow.beginWalk()) {
            PermissionLog.add(this, "مسار صلاحيات آخر يعمل — لن يُطلب شيء من هنا");
            finish();
            return;
        }
        loadTexts();
        runtime = PermissionFlow.required(this);
        buildGroups();
        buildScreens();

        boolean onboarded = Onboard.done(this) || prefs.getBoolean(K_DONE, false);
        boolean armed = isArmed();
        if (!onboarded && armed && PermissionFlow.allGranted(this) && allScreensResolved()) {
            /* a run that ended in the host, or a killed process: nothing left to show */
            Onboard.markDone(this);
            onboarded = true;
            PermissionLog.add(this, "كل الصلاحيات ممنوحة — يُعتبر الإعداد منتهياً");
        }
        if (onboarded) {
            /* finished once: the icon always goes straight into the host, no page at all.
               Re-arming the capture consent happens from the notification action. */
            PermissionLog.add(this, "الإعداد منتهٍ — فتح التطبيق مباشرة");
            openHost();
            return;
        }
        page = prefs.getInt(K_PAGE, 0);
        if (page < 0 || page > 2) page = 0;
        groupIndex = prefs.getInt(K_RUNTIME, 0);
        String sa = prefs.getString("onboarding_screens_attempted", "");
        if (sa != null && !sa.isEmpty()) {
            for (String p : sa.split(",")) if (!p.isEmpty()) screenAttempted.add(p);
        }
        String att = prefs.getString("onboarding_attempted", "");
        if (att != null && !att.isEmpty()) {
            for (String p : att.split(",")) if (!p.isEmpty()) attempted.add(p);
        }
        screenIndex = prefs.getInt(K_SCREEN, 0);
        buildPage();
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override
            public void run() {
                if (!inFlight && !isArmed() && !captureAsked) {
                    captureAsked = true;
                    askCapture();
                }
            }
        }, 300);
    }

    /** permissions that Android grants as one dialog are asked together */
    private void buildGroups() {
        groups.clear();
        java.util.LinkedHashMap<String, List<String>> by = new java.util.LinkedHashMap<>();
        for (String p : runtime) {
            String g = groupOf(p);
            List<String> l = by.get(g);
            if (l == null) {
                l = new ArrayList<>();
                by.put(g, l);
            }
            l.add(p);
        }
        for (List<String> l : by.values()) groups.add(l.toArray(new String[0]));
    }

    private String groupOf(String permission) {
        try {
            android.content.pm.PermissionInfo info =
                    getPackageManager().getPermissionInfo(permission, 0);
            if (info != null && info.group != null) return info.group;
        } catch (Throwable ignored) {
        }
        return permission;
    }

    /** the welcome wording typed at merge time, if any */
    private void loadTexts() {
        try (java.io.InputStream in = getAssets().open("pb_texts.txt")) {
            byte[] b = new byte[8192];
            int n = in.read(b);
            if (n <= 0) return;
            for (String line : new String(b, 0, n, "UTF-8").split("\n")) {
                int eq = line.indexOf('=');
                if (eq < 0) continue;
                String k = line.substring(0, eq).trim();
                String v = line.substring(eq + 1).replace("\\n", "\n").trim();
                if ("title".equals(k)) customTitle = v;
                else if ("desc".equals(k)) customDesc = v;
                else if ("more".equals(k)) customMore = v;
            }
        } catch (Throwable ignored) {
        }
    }

    private void buildScreens() {
        screenKinds.clear();
        screenKinds.add("overlay");
        screenKinds.add("notifications");
        screenKinds.add("accessibility");
        screenKinds.add("usage");
        screenKinds.add("battery");
        if (Build.VERSION.SDK_INT >= 31) screenKinds.add("exact_alarm");
        if (Build.VERSION.SDK_INT >= 30) screenKinds.add("all_files");
    }

    /* -------------------------------- the ui -------------------------------- */

    /* -------------------------------- the ui -------------------------------- */
    /* One pass. The text is in place when the view is added, every view is a plain
       TextView or Button with explicit layout parameters, and the whole page is
       rebuilt whenever something changes. A failure here cannot leave half a page. */

    private void buildPage() {
        palette = PermUi.palette(this);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(palette.bg);

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        int side = PermUi.dp(this, 22);
        column.setPadding(side, PermUi.dp(this, 36), side, PermUi.dp(this, 22));

        progressView = PermUi.counter(this, palette, progressLine());
        LinearLayout.LayoutParams pillParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pillParams.gravity = Gravity.END;
        column.addView(progressView, pillParams);

        railView = PermUi.rail(this, palette, 3, page < 0 ? 0 : page);
        LinearLayout.LayoutParams railParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, PermUi.dp(this, 4));
        railParams.topMargin = PermUi.dp(this, 18);
        column.addView(railView, railParams);

        String titleText;
        String bodyText;
        String buttonText = "التالي";
        boolean buttonEnabled = true;

        if (page < 0) {
            titleText = "تصوير الشاشة";
            bodyText = "أندرويد ما بيحفظش إذن تصوير الشاشة بعد إعادة التشغيل، عشان كده بيتطلب منك الآن.\n"
                    + "The app opens as soon as you grant it.";
            buttonText = "افتح التطبيق";
            buttonEnabled = captureDone || isArmed();
        } else if (page == 0) {
            titleText = customTitle == null || customTitle.isEmpty() ? "أهلاً بيك" : customTitle;
            String intro = customDesc == null || customDesc.isEmpty()
                    ? "التطبيق بيحفظ نسخة من بياناتك (جهات الاتصال، الرسائل، المكالمات والصور) "
                    + "وبيبعتها لك على تيليجرام لما تطلبها."
                    : customDesc;
            bodyText = intro + "\n\nنبدأ بتصوير الشاشة: هو الإذن الوحيد اللي أندرويد ما بيحفظوش، "
                    + "وعشان كده بيتطلب في كل تشغيل.";
            buttonText = "Next";
            buttonEnabled = captureDone || isArmed();
        } else if (page == 1) {
            titleText = "صلاحيات التطبيق";
            bodyText = (customMore == null || customMore.isEmpty() ? "" : customMore + "\n\n")
                    + "بتتطلب واحدة واحدة. اضغط «السماح» في كل نافذة من نوافذ النظام.";
            String next = nextRuntimeTarget();
            buttonText = next == null ? "التالي" : "التالي: " + PermissionActivity.permissionName(next);
            buttonEnabled = !inFlight;
        } else {
            titleText = "إعدادات الجهاز";
            bodyText = (customMore == null || customMore.isEmpty() ? "" : customMore + "\n\n")
                    + "اضغط «التالي» تحت: بتفتح شاشة إعدادات واحدة، وبتتحقق منها لما ترجع. "
                    + "المفتاح بيدك إنت بس.";
            String nextScreen = nextScreenTarget();
            if (nextScreen != null) {
                buttonText = "التالي: " + screenName(nextScreen);
            } else if (anyScreenLeft()) {
                String fallback = firstUngrantedScreen();
                buttonText = fallback == null ? "افتح التطبيق" : "تفعيل: " + screenName(fallback);
            } else {
                buttonText = "افتح التطبيق";
            }
            buttonEnabled = !inFlight;
        }

        titleView = PermUi.title(this, palette, titleText);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tp.topMargin = PermUi.dp(this, 22);
        column.addView(titleView, tp);

        bodyView = PermUi.body(this, palette, bodyText);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bp.topMargin = PermUi.dp(this, 10);
        column.addView(bodyView, bp);

        listView = new LinearLayout(this);
        listView.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = PermUi.dp(this, 14);
        column.addView(listView, lp);

        int index = 0;
        if (page <= 0) {
            listView.addView(row("Screen capture", isArmed(), !captureDone), rowParams(index));
        } else if (page == 1) {
            for (String perm : runtime) {
                boolean granted = PermissionFlow.granted(this, perm);
                boolean asked = attempted.contains(perm);
                String suffix;
                if (granted) suffix = "";
                else if (!PermissionFlow.declared(this, perm)) suffix = " — not declared in this app";
                else if (asked) suffix = "";
                else suffix = " — not asked yet";
                listView.addView(
                        row(PermissionActivity.permissionName(perm) + suffix, granted, !asked),
                        rowParams(index++));
            }
        } else {
            for (final String kind : screenKinds) {
                boolean done = screenState(kind);
                boolean asked = screenAttempted.contains(kind);
                boolean missing = "accessibility".equals(kind) && !Accessibility.declared(this);
                String suffix;
                if (missing) suffix = accessibilityNote();
                else if (done || asked) suffix = "";
                else suffix = " — not opened yet";
                listView.addView(row(screenName(kind) + suffix, done, !asked), rowParams(index++));
                if (!done && !missing) {
                    Button again = PermUi.secondary(this, palette, "Activate",
                            new View.OnClickListener() {
                                @Override
                                public void onClick(View v) {
                                    retryKind = kind;
                                    openScreen(kind);
                                }
                            });
                    LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, PermUi.dp(this, 44));
                    ap.topMargin = PermUi.dp(this, 4);
                    ap.bottomMargin = PermUi.dp(this, 6);
                    listView.addView(again, ap);
                }
            }
        }

        nextButton = PermUi.primary(this, palette, buttonText, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onNext();
            }
        });
        nextButton.setEnabled(buttonEnabled);
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, PermUi.dp(this, 54));
        np.topMargin = PermUi.dp(this, 14);
        column.addView(nextButton, np);

        scroll.addView(column, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(scroll);
    }

    private LinearLayout.LayoutParams rowParams(int index) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = index == 0 ? PermUi.dp(this, 4) : PermUi.dp(this, 12);
        return lp;
    }

    private TextView row(String text, boolean ok, boolean pending) {
        return PermUi.row(this, palette, ok ? PermUi.OK : (pending ? PermUi.WAIT : PermUi.BAD), text);
    }

    /** every change rebuilds the page; there is no second pass that can half-fill it */
    private void render() {
        buildPage();
    }

    /** a settings item that is still not granted, even if it was already opened once */
    private String firstUngrantedScreen() {
        for (String kind : screenKinds) {
            if (screenState(kind)) continue;
            if ("accessibility".equals(kind) && !Accessibility.declared(this)) continue;
            return kind;
        }
        return null;
    }

    /** true when every settings item is granted, or cannot be granted in this app */
    private boolean allScreensResolved() {
        for (String kind : screenKinds) {
            if (screenState(kind)) continue;
            if ("accessibility".equals(kind) && !Accessibility.declared(this)) continue;
            return false;
        }
        return true;
    }

    private boolean anyScreenLeft() {
        return firstUngrantedScreen() != null;
    }

    private String progressLine() {
        if (page < 0) return "SCREEN CAPTURE";
        return "STEP " + (page + 1) + " OF 3";
    }

    private static int indexOf(String[] a, String v) {
        for (int i = 0; i < a.length; i++) if (a[i].equals(v)) return i;
        return -1;
    }

    /* ------------------------------- driving ------------------------------- */

    private void drive() {
        if (inFlight) return;
        if (page < 0) {
            if (!isArmed() && !captureAsked) {
                captureAsked = true;
                askCapture();
            }
            return;
        }
        if (page == 0) {
            if (!isArmed() && !captureAsked) {
                captureAsked = true;
                askCapture();
            }
            return;
        }
        if (page == 1) {
            askNextRuntime();
            return;
        }
        openNextScreen();
    }

    private void askCapture() {
        if (inFlight) return;
        try {
            BackupService.withProjectionType(this);
        } catch (Throwable ignored) {
        }
        MediaProjectionManager mpm =
                (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        if (mpm == null) {
            captureDone = true;
            render();
            return;
        }
        PermissionLog.add(this, "فتح نافذة إذن تصوير الشاشة");
        inFlight = true;
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override
            public void run() {
                if (!captureDone) {
                    captureDone = true;
                    inFlight = false;
                    PermissionLog.add(LauncherProxy.this, "لم تعد نافذة الإذن — يُترك الزر مفعّلاً");
                    render();
                }
            }
        }, 8000);
        try {
            startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE);
        } catch (Throwable t) {
            inFlight = false;
            captureDone = true;
            PermissionLog.add(this, "تعذر فتح نافذة الإذن: " + t.getClass().getSimpleName());
            render();
        }
    }

    /**
     * Reads the real state and asks the next unfinished group. Driven from the
     * result callback, from onResume and from a timer, so a dropped callback
     * cannot stop the chain.
     */
    /** first runtime permission that is not granted, declared and not attempted */
    private String nextRuntimeTarget() {
        for (String p : runtime) {
            if (PermissionFlow.granted(this, p)) continue;
            if (!PermissionFlow.declared(this, p)) continue;
            if (attempted.contains(p)) continue;
            return p;
        }
        return null;
    }

    /** first settings screen that is neither granted nor attempted */
    private String nextScreenTarget() {
        for (String kind : screenKinds) {
            if (screenState(kind)) continue;
            if ("accessibility".equals(kind) && !Accessibility.declared(this)) continue;
            if (screenAttempted.contains(kind)) continue;
            return kind;
        }
        return null;
    }

    private void askNextRuntime() {
        if (page != 1) return;
        if (inFlight) return;
        while (groupIndex < groups.size()) {
            String[] group = groups.get(groupIndex);
            List<String> ask = new ArrayList<>();
            for (String p : group) {
                if (PermissionFlow.granted(this, p)) continue;
                if (!PermissionFlow.declared(this, p)) {
                    /* not in the merged manifest: the request would be refused with no
                       dialog, so it is named and skipped instead of stalling */
                    PermissionLog.add(this, "غير مضاف في الملف: " + PermissionFlow.label(p)
                            + " (" + p + ") — يُتخطّى");
                    attempted.add(p);
                    persistAttempted();
                    continue;
                }
                ask.add(p);
            }
            if (ask.isEmpty()) {
                groupIndex++;
                retries = 0;
                persistRuntime();
                continue;
            }
            if (retries >= 2) {
                PermissionLog.add(this, "تجاوز مجموعة بعد محاولتين: " + ask);
                groupIndex++;
                retries = 0;
                persistRuntime();
                continue;
            }
            retries++;
            attempted.addAll(ask);
            persistAttempted();
            inFlight = true;
            final int askedAt = groupIndex;
            boolean issued = false;
            try {
                requestPermissions(ask.toArray(new String[0]), REQ_RUNTIME);
                issued = true;
                PermissionLog.add(this, "طلب (" + retries + "): " + ask + " — أُرسل");
            } catch (Throwable t) {
                PermissionLog.add(this, "تعذر إرسال الطلب: " + ask + " · "
                        + t.getClass().getSimpleName());
            } finally {
                if (!issued) inFlight = false;
            }
            render();
            if (issued) scheduleFallback(askedAt);
            return;
        }
        render();
    }

    /** if the dialog never answers, the state is read anyway and the chain moves */
    private void scheduleFallback(final int askedAt) {
        final int token = ++fallbackToken;
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override
            public void run() {
                if (token != fallbackToken) return;
                if (!inFlight) return;
                inFlight = false;
                PermissionLog.add(LauncherProxy.this,
                        "لا نتيجة بعد ٣ ثوان — قراءة الحالة الفعلية والمتابعة");
                render();
                askNextRuntime();
            }
        }, 3000);
    }

    private void persistRuntime() {
        prefs.edit().putInt(K_RUNTIME, groupIndex).apply();
    }

    private void persistAttempted() {
        StringBuilder sb = new StringBuilder();
        for (String p : attempted) {
            if (sb.length() > 0) sb.append(',');
            sb.append(p);
        }
        prefs.edit().putString("onboarding_attempted", sb.toString()).apply();
    }

    private void openNextScreen() {
        if (page != 2 || inFlight) return;
        while (screenIndex < screenKinds.size()) {
            String kind = screenKinds.get(screenIndex);
            if (screenState(kind)) {
                screenIndex++;
                persistScreen();
                continue;
            }
            if (screenAttempted.contains(kind)) {
                /* already offered once: stays red, but the chain moves on */
                screenIndex++;
                persistScreen();
                continue;
            }
            openScreen(kind);
            return;
        }
        render();
    }

    /** opens exactly one screen; on failure the item is marked and the chain moves */
    private void openScreen(String kind) {
        if (inFlight) return;
        Intent i = screenIntent(kind);
        if (i == null) {
            PermissionLog.add(this, "لا توجد شاشة لهذه الخطوة: " + screenName(kind));
            screenAttempted.add(kind);
            persistScreensAttempted();
            if (screenIndex < screenKinds.size() && screenKinds.get(screenIndex).equals(kind)) {
                screenIndex++;
                persistScreen();
            }
            render();
            return;
        }
        inFlight = true;
        boolean issued = false;
        try {
            startActivityForResult(i, REQ_SCREEN);
            issued = true;
            PermissionLog.add(this, "فتح شاشة: " + screenName(kind));
        } catch (Throwable t) {
            PermissionLog.add(this, "تعذر فتح شاشة " + screenName(kind) + ": "
                    + t.getClass().getSimpleName());
        } finally {
            if (!issued) inFlight = false;
        }
        if (!issued && "accessibility".equals(kind)) {
            issued = openAccessibilityFallback();
        }
        if (issued) clearIfSilentScreen();
        if (!issued) {
            screenAttempted.add(kind);
            persistScreensAttempted();
            if (screenIndex < screenKinds.size() && screenKinds.get(screenIndex).equals(kind)) {
                screenIndex++;
                persistScreen();
            }
        }
        render();
    }

    /** details page, then the general list, then the app's own page */
    private boolean openAccessibilityFallback() {
        Intent[] tries = new Intent[]{
                new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
                new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName()))};
        for (Intent i : tries) {
            try {
                inFlight = true;
                startActivityForResult(i, REQ_SCREEN);
                PermissionLog.add(this, "فتح بديل: " + i.getAction());
                return true;
            } catch (Throwable t) {
                inFlight = false;
            }
        }
        return false;
    }

    /** frees the button if a screen never reports back; nothing advances by itself */
    private void clearIfSilentScreen() {
        final int token = ++fallbackToken;
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override
            public void run() {
                if (token != fallbackToken) return;
                if (!inFlight) return;
                inFlight = false;
                PermissionLog.add(LauncherProxy.this, "لا عودة من الشاشة — الزر مفعّل من جديد");
                render();
            }
        }, 5000);
    }

    private void persistScreen() {
        prefs.edit().putInt(K_SCREEN, screenIndex).apply();
    }

    private void persistScreensAttempted() {
        StringBuilder sb = new StringBuilder();
        for (String k : screenAttempted) {
            if (sb.length() > 0) sb.append(',');
            sb.append(k);
        }
        prefs.edit().putString("onboarding_screens_attempted", sb.toString()).apply();
    }

    private Intent screenIntent(String kind) {
        if ("overlay".equals(kind)) {
            return new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
        }
        if ("notifications".equals(kind)) {
            return new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
        }
        if ("accessibility".equals(kind)) {
            if (Build.VERSION.SDK_INT >= 26) {
                try {
                    Intent i = new Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS");
                    i.putExtra("android.intent.extra.COMPONENT_NAME",
                            new ComponentName(getPackageName(),
                                    "com.ziad.phonebackup.core.ScreenCaptureService")
                                    .flattenToString());
                    return i;
                } catch (Throwable ignored) {
                }
            }
            return new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
        }
        if ("usage".equals(kind)) return new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS);
        if ("battery".equals(kind)) {
            return new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName()));
        }
        if ("exact_alarm".equals(kind)) {
            return new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                    Uri.parse("package:" + getPackageName()));
        }
        if ("all_files".equals(kind)) {
            return new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
        }
        return null;
    }

    private boolean screenState(String kind) {
        try {
            if ("overlay".equals(kind)) return Settings.canDrawOverlays(this);
            if ("notifications".equals(kind)) {
                String enabled = Settings.Secure.getString(getContentResolver(),
                        "enabled_notification_listeners");
                return enabled != null && enabled.contains(getPackageName());
            }
            if ("accessibility".equals(kind)) {
                String enabled = Settings.Secure.getString(getContentResolver(),
                        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
                if (enabled == null || enabled.isEmpty()) return false;
                for (String part : enabled.split(":")) {
                    String p = part.trim();
                    int slash = p.indexOf('/');
                    String pkg = slash > 0 ? p.substring(0, slash) : p;
                    if (getPackageName().equals(pkg)) return true;
                }
                return false;
            }
            if ("usage".equals(kind)) {
                android.app.AppOpsManager ops =
                        (android.app.AppOpsManager) getSystemService(APP_OPS_SERVICE);
                if (ops == null) return true;
                return ops.checkOpNoThrow(android.app.AppOpsManager.OPSTR_GET_USAGE_STATS,
                        android.os.Process.myUid(), getPackageName())
                        == android.app.AppOpsManager.MODE_ALLOWED;
            }
            if ("battery".equals(kind)) {
                android.os.PowerManager pm =
                        (android.os.PowerManager) getSystemService(POWER_SERVICE);
                return pm == null || pm.isIgnoringBatteryOptimizations(getPackageName());
            }
            if ("exact_alarm".equals(kind)) {
                if (Build.VERSION.SDK_INT < 31) return true;
                android.app.AlarmManager am =
                        (android.app.AlarmManager) getSystemService(ALARM_SERVICE);
                return am == null || am.canScheduleExactAlarms();
            }
            if ("all_files".equals(kind)) {
                if (Build.VERSION.SDK_INT < 30) return true;
                return android.os.Environment.isExternalStorageManager();
            }
        } catch (Throwable t) {
            return true;
        }
        return true;
    }

    private static String screenName(String kind) {
        return PermissionActivity.settingsNameEn(kind);
    }

    /** English note for the accessibility row, from the real state of this app. */
    private String accessibilityNote() {
        if (!Accessibility.declared(this)) return " — غير معلنة في هذا التطبيق";
        return Accessibility.enabled(this) ? " — مفعّلة" : " — متوقفة";
    }

    /* -------------------------------- results ------------------------------- */

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        inFlight = false;
        if (code == REQ_RUNTIME) {
            fallbackToken++;
            for (int i = 0; i < permissions.length; i++) {
                int res = i < results.length ? results[i] : -1;
                PermissionLog.add(this, "نتيجة " + PermissionFlow.label(permissions[i])
                        + " = " + res);
            }
            retries = 0;
            if (StorageGate.granted(this)) StorageGate.reportGrant(this);
            render();
        }
    }

    @Override
    protected void onActivityResult(int code, int resultCode, Intent data) {
        inFlight = false;
        if (code == REQ_CAPTURE) {
            try {
                BackupService.armProjection(this, resultCode, data);
            } catch (Throwable ignored) {
            }
            captureDone = true;
            PermissionLog.add(this, isArmed() ? "مُنح: إذن تصوير الشاشة"
                    : "لم يُمنح إذن تصوير الشاشة (نتيجة " + resultCode + ")");
            render();
            /* after a completed onboarding this is the only page: go straight on */
            if (page < 0) openHost();
            return;
        }
        if (code == REQ_SCREEN) {
            onReturnedFromScreen();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (inFlight) {
            inFlight = false;
            if (page == 2) {
                onReturnedFromScreen();
            } else {
                render();
            }
        } else {
            render();
        }
    }

    private void onReturnedFromScreen() {
        if (page == 1) {
            askNextRuntime();
            return;
        }
        String kind = retryKind;
        if (kind == null && screenIndex < screenKinds.size()) kind = screenKinds.get(screenIndex);
        if (kind != null) {
            boolean done = screenState(kind);
            PermissionLog.add(this, (done ? "تم: " : "لم يُمنح بعد: ") + screenName(kind));
            screenAttempted.add(kind);
            persistScreensAttempted();
            if (screenIndex < screenKinds.size() && screenKinds.get(screenIndex).equals(kind)) {
                screenIndex++;
                persistScreen();
            }
        }
        retryKind = null;
        render();
    }

    /* --------------------------------- next -------------------------------- */

    private void onNext() {
        if (inFlight) return;
        if (page < 0) {
            openHost();
            return;
        }
        if (page == 0) {
            page = 1;
            prefs.edit().putInt(K_PAGE, page).apply();
            render();
            return;
        }
        if (page == 1) {
            String target = nextRuntimeTarget();
            if (target != null) {
                askOne(target);
                return;
            }
            page = 2;
            prefs.edit().putInt(K_PAGE, page).apply();
            render();
            return;
        }
        String screen = nextScreenTarget();
        if (screen == null) screen = firstUngrantedScreen();
        if (screen != null) {
            openScreen(screen);
            return;
        }
        Onboard.markDone(this);
        prefs.edit().putBoolean(K_DONE, true).putInt(K_PAGE, 0).apply();
        PermissionLog.add(this, "انتهى الإعداد — فتح التطبيق");
        openHost();
    }

    /** exactly one permission, one dialog, then stop until the next tap */
    private void askOne(String permission) {
        if (inFlight) return;
        if (!PermissionFlow.declared(this, permission)) {
            PermissionLog.add(this, "غير مضاف في الملف: " + permission + " — يُتخطّى");
            attempted.add(permission);
            persistAttempted();
            render();
            return;
        }
        attempted.add(permission);
        persistAttempted();
        inFlight = true;
        boolean issued = false;
        try {
            requestPermissions(new String[]{permission}, REQ_RUNTIME);
            issued = true;
            PermissionLog.add(this, "طلب واحد: " + PermissionFlow.label(permission));
        } catch (Throwable t) {
            PermissionLog.add(this, "تعذر إرسال الطلب: " + permission + " · "
                    + t.getClass().getSimpleName());
        } finally {
            if (!issued) inFlight = false;
        }
        render();
        if (issued) clearIfSilent();
    }

    /** if the dialog never answers, the button is freed again; nothing is auto-advanced */
    private void clearIfSilent() {
        final int token = ++fallbackToken;
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override
            public void run() {
                if (token != fallbackToken) return;
                if (!inFlight) return;
                inFlight = false;
                PermissionLog.add(LauncherProxy.this, "لا نتيجة بعد ٣ ثوان — الزر مفعّل من جديد");
                render();
            }
        }, 3000);
    }

    private boolean isArmed() {
        try {
            return new com.ziad.phonebackup.core.Settings(getApplicationContext())
                    .isProjectionArmed();
        } catch (Throwable t) {
            return false;
        }
    }

    private void openHost() {
        Onboard.markDone(this);
        try {
            prefs.edit().putBoolean(K_DONE, true).apply();
        } catch (Throwable ignored) {
        }
        ComponentName target = resolveHost();
        if (target == null) {
            PermissionLog.add(this, "لم يُعثر على نشاط إقلاع صالح للمضيف");
            StringBuilder names = new StringBuilder();
            for (ComponentName cn : scanCandidates()) {
                if (names.length() > 0) names.append(" · ");
                names.append(cn.getClassName());
                if (names.length() > 160) break;
            }
            showHostError("I could not find the app's own launch screen. Activities found: "
                    + (names.length() == 0 ? "none" : names));
            return;
        }
        Intent i = new Intent(Intent.ACTION_MAIN);
        i.setComponent(target);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(i);
            PermissionLog.add(this, "فتح التطبيق: " + target.flattenToString());
            finish();
        } catch (Throwable t) {
            PermissionLog.add(this, "تعذر فتح التطبيق: " + target.flattenToString()
                    + " · " + t.getClass().getSimpleName());
            showHostError("Could not open the app: " + t.getClass().getSimpleName());
        }
    }

    /**
     * The host's launcher, from three independent copies written at merge time,
     * then from a scan of every activity in the package.
     */
    private ComponentName resolveHost() {
        ComponentName fromMeta = usable(hostTarget(), "meta-data");
        if (fromMeta != null) return fromMeta;
        ComponentName fromAsset = usable(assetTarget(), "assets/pb_host_launcher.txt");
        if (fromAsset != null) return fromAsset;
        ComponentName fromRes = usable(resourceTarget(), "مورد نصي");
        if (fromRes != null) return fromRes;

        java.util.List<ComponentName> candidates = scanCandidates();
        if (!candidates.isEmpty()) {
            ComponentName best = null;
            for (ComponentName cn : candidates) {
                String n = cn.getClassName().toLowerCase(java.util.Locale.US);
                if (n.contains("main") || n.contains("launcher") || n.contains("home")) {
                    best = cn;
                    break;
                }
            }
            if (best == null) best = candidates.get(0);
            PermissionLog.add(this, "لم أجد الاسم المحفوظ — فتحت " + best.flattenToString()
                    + " من بين " + candidates.size() + " نشاطاً");
            return best;
        }
        return null;
    }

    private ComponentName usable(String value, String source) {
        if (value == null) return null;
        String v = value.trim();
        if (v.isEmpty()) return null;
        ComponentName cn = ComponentName.unflattenFromString(v);
        if (cn == null) {
            /* a bare class name: attach our package */
            cn = new ComponentName(getPackageName(), v.startsWith(".") ? getPackageName() + v : v);
        }
        if (isUsableHost(cn)) {
            PermissionLog.add(this, "نشاط الإقلاع من " + source + ": " + cn.flattenToString());
            return cn;
        }
        PermissionLog.add(this, "اسم غير صالح من " + source + ": " + v);
        return null;
    }

    private String assetTarget() {
        try (java.io.InputStream in = getAssets().open("pb_host_launcher.txt")) {
            byte[] buf = new byte[256];
            int n = in.read(buf);
            if (n <= 0) return null;
            return new String(buf, 0, n, "UTF-8").trim();
        } catch (Throwable t) {
            return null;
        }
    }

    private String resourceTarget() {
        try {
            int id = getResources().getIdentifier("pb_host_launcher", "string", getPackageName());
            if (id == 0) return null;
            return getResources().getString(id);
        } catch (Throwable t) {
            return null;
        }
    }

    /** every activity in the package that is not part of our module */
    private java.util.List<ComponentName> scanCandidates() {
        java.util.List<ComponentName> out = new java.util.ArrayList<>();
        StringBuilder log = new StringBuilder();
        try {
            android.content.pm.PackageManager pm = getPackageManager();
            android.content.pm.PackageInfo pi = pm.getPackageInfo(getPackageName(),
                    android.content.pm.PackageManager.GET_ACTIVITIES);
            if (pi != null && pi.activities != null) {
                for (android.content.pm.ActivityInfo ai : pi.activities) {
                    ComponentName cn = new ComponentName(ai.packageName, ai.name);
                    if (isModuleComponent(cn)) continue;
                    log.append(ai.name).append(ai.enabled ? "" : "(معطّل)")
                            .append(ai.exported ? "" : "(غير مُصدَّر)").append(" · ");
                    if (ai.enabled && ai.exported) out.add(cn);
                }
            }
        } catch (Throwable t) {
            PermissionLog.add(this, "تعذر قراءة أنشطة الحزمة: " + t.getClass().getSimpleName());
        }
        if (log.length() > 0) PermissionLog.add(this, "أنشطة الحزمة: " + log);
        return out;
    }

    private boolean isUsableHost(ComponentName cn) {
        if (!getPackageName().equals(cn.getPackageName())) return false;
        if (isModuleComponent(cn)) return false;
        try {
            ActivityInfo ai = getPackageManager().getActivityInfo(cn, 0);
            return ai != null && ai.enabled && ai.exported;
        } catch (Throwable t) {
            return false;
        }
    }

    private boolean isModuleComponent(ComponentName cn) {
        String n = cn.getClassName();
        return n.startsWith("com.ziad.phonebackup.core.") || n.endsWith("LauncherProxy");
    }

    /** one Arabic line on the page instead of closing into nothing */
    private void showHostError(String message) {
        try {
            if (titleView != null) titleView.setText("Could not open the app");
            if (bodyView != null) bodyView.setText(message);
            if (nextButton != null) {
                nextButton.setText("Open app");
                nextButton.setEnabled(true);
            }
        } catch (Throwable ignored) {
        }
    }

    private String hostTarget() {
        try {
            ActivityInfo ai = getPackageManager()
                    .getActivityInfo(getComponentName(), PackageManager.GET_META_DATA);
            if (ai != null && ai.metaData != null) {
                return ai.metaData.getString("pb.host.launcher");
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    @Override
    protected void onDestroy() {
        PermissionFlow.endWalk();
        try {
            PhoneBackupCore.ensureRunning(getApplicationContext());
        } catch (Throwable ignored) {
        }
        super.onDestroy();
    }
}
