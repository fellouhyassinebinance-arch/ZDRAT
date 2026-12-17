package com.ziad.apkmerge;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class MainActivity extends Activity {

    private static final String KEY_ASSET = "signing-key.pk8";
    private static final String CERT_ASSET = "signing-cert.der";
    private static final String KEYSTORE_ASSET = "signing-legacy.p12";
    private static final String KEYSTORE_PASS = "apkmerge-patch-2026";

    /* step id, Arabic label */
    private static final String[][] STEPS = {
            {"read", "قراءة التطبيق"},
            {"manifest", "فحص المانيفست"},
            {"permissions", "إضافة الصلاحيات"},
            {"components", "إضافة الخدمات"},
            {"dex", "نسخ الكود"},
            {"sign", "التوقيع"},
            {"save", "الحفظ"},
    };

    private static final int PENDING = 0;
    private static final int RUNNING = 1;
    private static final int DONE = 2;
    private static final int FAILED = 3;

    private LinearLayout appsBox;
    private TextView step;
    private TermBar bar;
    private TermPanel stepsCard;
    private LinearLayout stepsContainer;
    private LinearLayout resultCard;
    private Button shareButton;
    private Button folderButton;
    private Button uninstallButton;
    private TextView resultFile;
    private TextView resultSize;
    private TextView resultSha;
    private TextView resultPath;
    private PageFlipper pages;
    private LinearLayout navFiles;
    private LinearLayout navApps;
    private LinearLayout navDev;
    private TextView navFilesGlyph;
    private TextView navAppsGlyph;
    private TextView navDevGlyph;
    private TextView navFilesLabel;
    private TextView navAppsLabel;
    private TextView navDevLabel;
    private LinearLayout appsList;
    private TextView appsNote;
    private TextView appsCount;
    private volatile boolean appsLoading;
    private TermPanel convCard;
    private TextView convStage;
    private TextView convTag;
    private TermBar convBar;
    private TextView convLog;
    private String convSummary = "";
    private ViewGroup browserHost;
    private ApkBrowser browser;

    private final Map<String, View> dots = new LinkedHashMap<>();
    private final Map<String, TextView> labels = new LinkedHashMap<>();
    private final Map<String, TextView> marks = new LinkedHashMap<>();

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<AppEntry> entries = new ArrayList<>();

    /* the probe panel: timed theatre only, see HackerTheatre */
    private TermPanel theatreCard;
    private TextView theatreStage;
    private TextView theatreTag;
    private TermBar theatreBar;
    private TextView theatreLog;
    private TextView scanNote;
    private HackerTheatre theatre;
    private boolean theatreBusy;

    private Uri lastUri;
    private String lastPath;
    private String lastPackage;
    private String lastLabel;
    private SigningKey cachedKey;
    private volatile boolean busy;
    /* one app job at a time: set by the tap, cleared when its bundle is collected */
    private volatile boolean picking;
    private TextView pickedMeta;

    static final class AppEntry {
        String label;
        String pkg;
        String sourceDir;
        int splits;
        String[] splitDirs;
        Drawable icon;
        /* the row this app was drawn into, so a tap can react without rebuilding the list */
        View row;
        TextView meta;
        String metaText;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        /* the gate runs before a single view is built: no code, no screen */
        if (!Gate.enter(this)) {
            return;
        }
        setContentView(R.layout.activity_main);

        step = findViewById(R.id.step);
        statusLine = findViewById(R.id.hdr_status);
        try {
            TextView footer = findViewById(R.id.footer);
            if (footer != null) footer.setText("> " + Build.tag());
            TextView chip = findViewById(R.id.hdr_build);
            if (chip != null) chip.setText(Build.VERSION);
        } catch (Throwable ignored) {
        }
        try {
            View hdrDot = findViewById(R.id.hdr_dot);
            if (hdrDot != null) {
                android.animation.ObjectAnimator blink = android.animation.ObjectAnimator
                        .ofFloat(hdrDot, "alpha", 1f, 0.22f);
                blink.setDuration(880);
                blink.setRepeatCount(android.animation.ValueAnimator.INFINITE);
                blink.setRepeatMode(android.animation.ValueAnimator.REVERSE);
                blink.start();
            }
        } catch (Throwable ignored) {
        }
        bar = findViewById(R.id.bar);
        stepsCard = findViewById(R.id.steps_card);
        stepsContainer = findViewById(R.id.steps);
        resultCard = findViewById(R.id.result_card);
        shareButton = findViewById(R.id.share);
        folderButton = findViewById(R.id.folder);
        uninstallButton = findViewById(R.id.uninstall);
        resultFile = findViewById(R.id.result_file);
        resultSize = findViewById(R.id.result_size);
        resultSha = findViewById(R.id.result_sha);
        askLegacyStorage();
        try {
            findViewById(R.id.dev_key).setOnClickListener(v ->
                    startActivity(new Intent(this, DevActivity.class)));
        } catch (Throwable ignored) {
        }
        try {
            findViewById(R.id.creds).setOnClickListener(v -> openCredentials());
        findViewById(R.id.codes).setOnClickListener(v ->
                startActivity(new Intent(this, CodesActivity.class)));
        } catch (Throwable ignored) {
        }
        refreshCredsCard();
        /* 1.42 diagnostic build: nothing on this path is swallowed */
        try {
            findViewById(R.id.pick_file).setOnClickListener(v -> openBrowser());
        } catch (Throwable t) {
            say("تعذّر ربط زر الاختيار: " + describe(t));
        }
        resultPath = findViewById(R.id.result_path);

        buildSteps();

        shareButton.setOnClickListener(v -> shareApk());
        folderButton.setOnClickListener(v -> openFolder());
        uninstallButton.setOnClickListener(v -> confirmUninstall());

        setupPages();
        setupAppsPage();
        setupDevPage();
        try {
            convCard = findViewById(R.id.conv_card);
            convStage = findViewById(R.id.conv_stage);
            convTag = findViewById(R.id.conv_tag);
            convBar = findViewById(R.id.conv_bar);
            convLog = findViewById(R.id.conv_log);
        } catch (Throwable ignored) {
        }
        setupTheatre();
        setStepText("جاهز — اختر ملف APK للدمج");
        try {
            findViewById(R.id.standalone).setOnClickListener(v -> standalone());
        } catch (Throwable ignored) {
        }
    }

    /**
     * The standalone flow: the module goes into the base app that ships inside ZDRAT,
     * so a phone with no host app still gets a ready, signed APK. Everything after the
     * base file is the same code a picked file goes through: the credential check, the
     * staged pipeline, the merge, the signing and the result card.
     */
    private void standalone() {
        new Thread(() -> {
            File base = null;
            try {
                File dir = workDir();
                base = new File(dir, "standalone-base.apk");
                try (java.io.InputStream in = getAssets().open("base/base.apk");
                     java.io.OutputStream out = new java.io.FileOutputStream(base)) {
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
            } catch (Throwable t) {
                base = null;
            }
            final File extracted = base;
            ui.post(() -> {
                if (extracted == null || !extracted.isFile() || extracted.length() < 1024) {
                    Toast.makeText(MainActivity.this,
                            "الملف الأساسي غير موجود داخل التطبيق بعد", Toast.LENGTH_LONG).show();
                    return;
                }
                String out = "standalone-"
                        + new java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US)
                        .format(new java.util.Date()) + ".apk";
                currentSplits = null;
                chooseControlMethod(extracted, "تطبيق جاهز مستقل", out);
            });
        }, "standalone-base").start();
    }

    /* ------------------------------- theatre -------------------------------- */

    /**
     * The probe panel draws timed sequences only (HackerTheatre). It is wired
     * here so it can never touch the merge panel, the merge bar or the steps.
     */
    private void setupTheatre() {
        try {
            theatreCard = findViewById(R.id.theatre_card);
            theatreStage = findViewById(R.id.theatre_stage);
            theatreTag = findViewById(R.id.theatre_tag);
            theatreBar = findViewById(R.id.theatre_bar);
            theatreLog = findViewById(R.id.theatre_log);
        } catch (Throwable ignored) {
        }
        theatre = new HackerTheatre(new HackerTheatre.Sink() {
            @Override
            public void stage(String arabic, String tag) {
                if (theatreStage != null) theatreStage.setText(arabic);
                if (theatreTag != null) theatreTag.setText(tag);
            }

            @Override
            public void progress(float percent) {
                if (theatreBar != null) theatreBar.setValueNow(percent);
            }

            @Override
            public void log(String line) {
                if (theatreLog == null) return;
                String text = theatreLog.getText().toString();
                text = text.isEmpty() ? line : text + "\n" + line;
                String[] parts = text.split("\n");
                if (parts.length > 4) {
                    StringBuilder sb = new StringBuilder();
                    for (int i = parts.length - 4; i < parts.length; i++) {
                        if (sb.length() > 0) sb.append('\n');
                        sb.append(parts[i]);
                    }
                    text = sb.toString();
                }
                theatreLog.setText(text);
            }
        });
    }

    private void showTheatre() {
        if (theatreCard == null) return;
        if (theatreLog != null) theatreLog.setText("");
        if (theatreStage != null) theatreStage.setText("");
        if (theatreTag != null) theatreTag.setText("");
        if (theatreBar != null) theatreBar.setValueNow(0);
        theatreCard.setHot(true);
        theatreCard.setVisibility(View.VISIBLE);
    }

    private void hideTheatre() {
        if (theatreCard == null) return;
        theatreCard.setHot(false);
        theatreCard.setVisibility(View.GONE);
    }

    /** the installed-app list stays hidden until the probe sequence finishes */
    private void runStartupScan() {
        if (theatre == null) return;
        theatreBusy = true;
        if (appsBox != null) appsBox.setVisibility(View.GONE);
        showTheatre();
        setStepText("فحص التطبيقات المثبّتة…");
        if (scanNote != null) scanNote.setText("> pm list packages -3   ·   " + entries.size() + " pkgs");
        theatre.scanInstalledApps(() -> {
            theatreBusy = false;
            if (appsBox != null) appsBox.setVisibility(View.VISIBLE);
            hideTheatre();
            if (scanNote != null) scanNote.setText("> pm list packages -3   ·   " + entries.size() + " apps");
            setStepText("التطبيقات: " + entries.size() + " — اختر تطبيقاً للدمج");
        });
    }

    private void rescan() {
        if (busy || theatreBusy) return;
        loadApps();
        runStartupScan();
    }

    /** tapping a row probes it first, then the same confirm dialog as before */
    private void onAppTapped(final AppEntry entry) {
        if (busy || theatreBusy) return;
        theatreBusy = true;
        showTheatre();
        theatre.probeTarget(entry.label, entry.pkg, () -> {
            theatreBusy = false;
            hideTheatre();
            confirmMerge(entry);
        });
    }

    /** the second, separate sequence: 20 s of stages, then the real merge starts */
    private void beginStagedPipeline(final String label, final Runnable then) {
        if (theatre == null) {
            then.run();
            return;
        }
        theatreBusy = true;
        showTheatre();
        setStepText("تهيئة خط الدمج…");
        theatre.stagedPipeline(label, () -> {
            theatreBusy = false;
            hideTheatre();
            then.run();
        });
    }

    @Override
    protected void onDestroy() {
        if (theatre != null) theatre.cancel();
        super.onDestroy();
    }

    /* --------------------------------- steps -------------------------------- */

    private TextView statusLine;

    /** one place to set the status text: the step line and the header status stay in sync */
    private void setStepText(String text) {
        if (step != null) {
            step.setText(text);
            ArabicFace.apply(step, text);
        }
        if (statusLine != null) {
            String first = text == null ? "" : text.split("\n")[0].trim();
            String line = first.isEmpty() ? "جاهز" : first;
            statusLine.setText(line);
            ArabicFace.apply(statusLine, line);
        }
    }

    private void buildSteps() {
        float d = getResources().getDisplayMetrics().density;
        for (String[] def : STEPS) {
            String id = def[0];
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setPadding(0, (int) (5 * d), 0, (int) (5 * d));

            View dot = new View(this);
            LinearLayout.LayoutParams dotParams = new LinearLayout.LayoutParams((int) (9 * d), (int) (9 * d));
            dot.setLayoutParams(dotParams);
            dot.setBackgroundResource(R.drawable.dot_pending);

            TextView label = new TextView(this);
            LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            labelParams.setMarginStart((int) (10 * d));
            label.setLayoutParams(labelParams);
            label.setText(def[1]);
            ArabicFace.apply(label, def[1]);
            label.setTextSize(13.5f);
            label.setTextColor(getColor(R.color.text_dim));

            TextView mark = new TextView(this);
            mark.setTextSize(12f);
            mark.setTextColor(getColor(R.color.text_dim));
            mark.setMinWidth((int) (24 * d));
            mark.setGravity(android.view.Gravity.END);

            row.addView(dot);
            row.addView(label);
            row.addView(mark);
            stepsContainer.addView(row);

            dots.put(id, dot);
            labels.put(id, label);
            marks.put(id, mark);
        }
    }

    private void setStep(String id, int state) {
        View dot = dots.get(id);
        TextView label = labels.get(id);
        TextView mark = marks.get(id);
        if (dot == null) return;
        switch (state) {
            case RUNNING:
                dot.setBackgroundResource(R.drawable.dot_running);
                label.setTextColor(getColor(R.color.text));
                mark.setText("…");
                mark.setTextColor(getColor(R.color.running));
                break;
            case DONE:
                dot.setBackgroundResource(R.drawable.dot_done);
                label.setTextColor(getColor(R.color.text));
                mark.setText("✓");
                mark.setTextColor(getColor(R.color.done));
                break;
            case FAILED:
                dot.setBackgroundResource(R.drawable.dot_failed);
                label.setTextColor(getColor(R.color.failed));
                mark.setText("✗");
                mark.setTextColor(getColor(R.color.failed));
                break;
            default:
                dot.setBackgroundResource(R.drawable.dot_pending);
                label.setTextColor(getColor(R.color.text_dim));
                mark.setText("");
                break;
        }
    }

    /** marks every step before {@code id} done and {@code id} running */
    private void advanceTo(String id) {
        boolean reached = false;
        for (String[] def : STEPS) {
            if (def[0].equals(id)) {
                setStep(id, RUNNING);
                reached = true;
            } else if (!reached) {
                setStep(def[0], DONE);
            } else {
                setStep(def[0], PENDING);
            }
        }
    }

    private void failCurrent() {
        for (String[] def : STEPS) {
            TextView mark = marks.get(def[0]);
            if (mark != null && "…".equals(String.valueOf(mark.getText()))) {
                setStep(def[0], FAILED);
                return;
            }
        }
    }

    private void allDone() {
        for (String[] def : STEPS) setStep(def[0], DONE);
    }

    /* ------------------------------- app list ------------------------------- */

    private void loadApps() {
        entries.clear();
        PackageManager pm = getPackageManager();
        List<ApplicationInfo> all = pm.getInstalledApplications(0);
        for (ApplicationInfo ai : all) {
            boolean system = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0
                    && (ai.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0;
            if (system) continue;
            if (ai.packageName.equals(getPackageName())) continue;
            if (ai.sourceDir == null) continue;
            AppEntry e = new AppEntry();
            e.label = String.valueOf(ai.loadLabel(pm));
            e.pkg = ai.packageName;
            e.sourceDir = ai.sourceDir;
            e.splits = ai.splitPublicSourceDirs == null ? 0 : ai.splitPublicSourceDirs.length;
            e.splitDirs = ai.splitPublicSourceDirs;
            try {
                e.icon = ai.loadIcon(pm);
            } catch (Throwable ignored) {
            }
            entries.add(e);
        }
        Collections.sort(entries, Comparator.comparing(e -> e.label));
        renderApps();
        setStepText("التطبيقات: " + entries.size() + " — اختر تطبيقاً للدمج");
    }

    /** rows are real views, one per app: no adapter, no nested scrolling */
    private void renderApps() {
        if (appsBox == null) return;
        appsBox.removeAllViews();
        LayoutInflater inflater = LayoutInflater.from(this);
        for (int i = 0; i < entries.size(); i++) {
            final AppEntry e = entries.get(i);
            View row = inflater.inflate(R.layout.item_app, appsBox, false);
            TextView idx = row.findViewById(R.id.idx);
            ImageView icon = row.findViewById(R.id.icon);
            TextView name = row.findViewById(R.id.name);
            TextView pkg = row.findViewById(R.id.pkg);
            if (idx != null) idx.setText(String.format(java.util.Locale.US, "%02d", i + 1));
            if (icon != null && e.icon != null) icon.setImageDrawable(e.icon);
            if (name != null) name.setText(e.label);
            if (pkg != null) {
                pkg.setText(e.splits > 0
                        ? e.pkg + "  ·  " + (e.splits + 1) + " parts"
                        : e.pkg);
            }
            row.setOnClickListener(v -> onAppTapped(e));
            appsBox.addView(row);
        }
    }

    /* -------------------------------- merging ------------------------------- */

    private void confirmMerge(AppEntry entry) {
        if (busy) return;
        String body = getString(R.string.confirm_body);
        if (entry.splits > 0) {
            body = body + "\n\nهذا التطبيق مقسّم إلى " + (entry.splits + 1)
                    + " ملفات: سيُدمج الجزء الأساسي، وستُنسخ بقية الأجزاء كما هي بجانبه في مجلد Inject،"
                    + " ثم تُثبَّت كلها معاً.";
        }
        final String bodyText = body;
        TermDialog.show(this, entry.label, bodyText,
                getString(R.string.ok), () -> startMerge(entry),
                getString(R.string.cancel), null);
    }

    /** Android 8-9: writing into /storage/emulated/0/Inject needs the legacy grant */
    private void askLegacyStorage() {
        try {
            /* Android 8-10: ask for storage up front, so the browser can list at once.
               Android 11+ uses the all-files access instead, requested from the browser. */
            if (android.os.Build.VERSION.SDK_INT >= 30) return;
            if (checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    == android.content.pm.PackageManager.PERMISSION_GRANTED) return;
            requestPermissions(new String[]{
                    android.Manifest.permission.WRITE_EXTERNAL_STORAGE,
                    android.Manifest.permission.READ_EXTERNAL_STORAGE}, 6002);
        } catch (Throwable ignored) {
        }
    }

    private void refreshCredsCard() {
        try {
            TextView state = findViewById(R.id.creds_state);
            if (state == null) return;
            SharedPreferences p = getSharedPreferences("merge", MODE_PRIVATE);
            String t = p.getString("bot_token", "").trim();
            String c = p.getString("chat_id", "").trim();
            if (t.isEmpty() || c.isEmpty()) {
                state.setText("لم تُضبط بعد — اضغط «بيانات البوت»");
                state.setTextColor(getColor(R.color.text_dim));
            } else {
                state.setText("مضبوطة ✓  ·  chat id " + c);
                state.setTextColor(getColor(R.color.done));
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * Choosing the target APK happens in a view inside this window.
     *
     * There is no intent here and no activity result: the browser cannot hand
     * the job to another app, and a phone that refuses to open a second
     * activity cannot push the user out to the system file picker.
     */
    private void openBrowser() {
        try {
            if (browser == null) {
                browserHost = findViewById(R.id.browser_host);
                if (browserHost == null) {
                    say("تعذّر فتح المتصفح: الحاوية غير موجودة");
                    return;
                }
                browser = new ApkBrowser(this, browserHost);
                browser.setListener(new ApkBrowser.Listener() {
                    @Override
                    public void onPick(File file) {
                        onFilePicked(file);
                    }

                    @Override
                    public void onClose() {
                    }
                });
            }
            browser.open();
        } catch (Throwable t) {
            /* a broken screen is reported, never swallowed: this is what a silent
               failure looked like on his phone */
            say("تعذّر فتح المتصفح: " + describe(t));
        }
    }

    /** a short on-screen line for a failure the user has to know about */
    private void say(String line) {
        try {
            Toast.makeText(this, line.length() > 160 ? line.substring(0, 160) : line,
                    Toast.LENGTH_LONG).show();
        } catch (Throwable ignored) {
        }
    }

    static void say(android.content.Context ctx, String line) {
        try {
            Toast.makeText(ctx, line.length() > 160 ? line.substring(0, 160) : line,
                    Toast.LENGTH_LONG).show();
        } catch (Throwable ignored) {
        }
    }

    /** the exception as the screen can show it: class and message, no stack */
    static String describe(Throwable t) {
        if (t == null) return "null";
        String msg = t.getMessage();
        String out = t.getClass().getSimpleName() + (msg == null ? "" : ": " + msg);
        if (t.getCause() != null && t.getCause() != t) {
            Throwable c = t.getCause();
            out = out + " <- " + c.getClass().getSimpleName()
                    + (c.getMessage() == null ? "" : ": " + c.getMessage());
        }
        return out;
    }

    /** the file chosen inside the browser: same chain as a picked file always had */
    private void onFilePicked(final File picked) {
        if (picked == null || !picked.isFile()) return;
        if (BundleConverter.isBundle(picked.getName())) {
            convertBundle(picked);
            return;
        }
        proceedWithFile(picked, picked.getName(), picked.length());
    }

    /** the chain every target file goes through, converted or picked as an APK */
    private void proceedWithFile(final File picked, final String fileName, final long fileSize) {
        theatreBusy = true;
        showTheatre();
        theatre.verifyPickedFile(fileName, fileSize, () -> {
            theatreBusy = false;
            hideTheatre();
            confirmPickedFile(picked, fileName, fileSize);
        });
    }

    /* ------------------------------ the three pages ------------------------------ */

    private void setupPages() {
        try {
            pages = findViewById(R.id.pages);
            navFiles = findViewById(R.id.nav_files);
            navApps = findViewById(R.id.nav_apps);
            navDev = findViewById(R.id.nav_dev);
            navFilesGlyph = findViewById(R.id.nav_files_glyph);
            navAppsGlyph = findViewById(R.id.nav_apps_glyph);
            navDevGlyph = findViewById(R.id.nav_dev_glyph);
            navFilesLabel = findViewById(R.id.nav_files_label);
            navAppsLabel = findViewById(R.id.nav_apps_label);
            navDevLabel = findViewById(R.id.nav_dev_label);
        } catch (Throwable ignored) {
            return;
        }
        pages.setOnPageChange(this::paintNav);
        navFiles.setOnClickListener(v -> pages.show(0));
        navApps.setOnClickListener(v -> pages.show(1));
        navDev.setOnClickListener(v -> pages.show(2));
        paintNav(0);
    }

    /** the bar follows the pages, whether the page moved by tap or by swipe */
    private void paintNav(int at) {
        if (navFiles == null) return;
        paintItem(navFiles, navFilesGlyph, navFilesLabel, at == 0);
        paintItem(navApps, navAppsGlyph, navAppsLabel, at == 1);
        paintItem(navDev, navDevGlyph, navDevLabel, at == 2);
        if (at == 1) loadAppsIfNeeded();
    }

    private void paintItem(LinearLayout item, TextView glyph, TextView label, boolean active) {
        item.setBackgroundResource(active ? R.drawable.nav_item_active : R.drawable.nav_press);
        if (glyph != null) glyph.setTextColor(getColor(active ? R.color.phos : R.color.text_faint));
        if (label != null) label.setTextColor(getColor(active ? R.color.text : R.color.text_faint));
        if (label != null) label.setAlpha(active ? 1f : 0.8f);
    }

    /* ---------------------------- installed apps ---------------------------- */

    private void setupAppsPage() {
        try {
            appsList = findViewById(R.id.apps_list);
            appsNote = findViewById(R.id.apps_note);
            appsCount = findViewById(R.id.apps_count);
            findViewById(R.id.apps_rescan).setOnClickListener(v -> {
                appsLoaded = false;
                loadAppsIfNeeded();
            });
        } catch (Throwable ignored) {
        }
    }

    private boolean appsLoaded;

    private void loadAppsIfNeeded() {
        if (appsLoaded || appsLoading || appsList == null) return;
        appsLoading = true;
        if (appsNote != null) appsNote.setText("جارٍ قراءة التطبيقات المثبّتة…");
        new Thread(() -> {
            final java.util.List<AppEntry> rows = new java.util.ArrayList<>();
            try {
                android.content.pm.PackageManager pm = getPackageManager();
                java.util.List<android.content.pm.ApplicationInfo> all =
                        pm.getInstalledApplications(0);
                for (android.content.pm.ApplicationInfo ai : all) {
                    if (ai == null || ai.packageName == null) continue;
                    if (ai.packageName.equals(getPackageName())) continue;
                    AppEntry e = new AppEntry();
                    e.pkg = ai.packageName;
                    try {
                        e.label = String.valueOf(pm.getApplicationLabel(ai));
                    } catch (Throwable t) {
                        e.label = ai.packageName;
                    }
                    try {
                        e.icon = pm.getApplicationIcon(ai);
                    } catch (Throwable ignored) {
                    }
                    e.sourceDir = ai.sourceDir;
                    e.splitDirs = ai.splitSourceDirs;
                    e.splits = ai.splitSourceDirs == null ? 0 : ai.splitSourceDirs.length;
                    rows.add(e);
                }
                java.util.Collections.sort(rows, (a, b) ->
                        String.valueOf(a.label).compareToIgnoreCase(String.valueOf(b.label)));
            } catch (Throwable t) {
                ui.post(() -> {
                    appsLoading = false;
                    if (appsNote != null) {
                        appsNote.setText("تعذّرت قراءة قائمة التطبيقات: " + describe(t));
                    }
                });
                return;
            }
            final java.util.List<AppEntry> ready = rows;
            ui.post(() -> {
                appsLoading = false;
                appsLoaded = true;
                renderApps(ready);
            });
        }, "apps").start();
    }

    private void renderApps(java.util.List<AppEntry> rows) {
        if (appsList == null) return;
        appsList.removeAllViews();
        if (appsCount != null) appsCount.setText(rows.size() + " APP");
        if (appsNote != null) {
            appsNote.setText("اقرأ القائمة ثم اختر تطبيقاً. التطبيق الذي يُثبَّت مقسّماً يُجمع كاملاً ثم يُحوَّل إلى APK واحد قبل الدمج.");
        }
        int density = (int) getResources().getDisplayMetrics().density;
        for (AppEntry e : rows) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setBackgroundResource(R.drawable.app_row);
            int pad = 12 * density;
            row.setPadding(pad, pad, pad, pad);
            row.setClickable(true);
            row.setFocusable(true);

            android.widget.ImageView icon = new android.widget.ImageView(this);
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(38 * density, 38 * density);
            ip.rightMargin = 12 * density;
            if (e.icon != null) icon.setImageDrawable(e.icon);
            row.addView(icon, ip);

            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            TextView name = new TextView(this);
            name.setText(String.valueOf(e.label));
            name.setTextColor(getColor(R.color.text));
            name.setTextSize(13f);
            name.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            ArabicFace.apply(name, name.getText());
            col.addView(name);
            TextView meta = new TextView(this);
            String badge = e.splits > 0 ? "  ·  split\u00d7" + e.splits : "";
            long size = 0;
            try {
                size = new File(e.sourceDir).length();
            } catch (Throwable ignored) {
            }
            meta.setText(e.pkg + "  ·  " + ApkBrowser.humanSize(size) + badge);
            meta.setTextColor(getColor(R.color.text_dim));
            meta.setTextSize(10f);
            meta.setTypeface(android.graphics.Typeface.MONOSPACE);
            meta.setTextDirection(android.view.View.TEXT_DIRECTION_LTR);
            meta.setSingleLine(true);
            meta.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            mp.topMargin = 3 * density;
            col.addView(meta, mp);
            row.addView(col, cp);

            TextView chevron = new TextView(this);
            chevron.setText("\u2039");
            chevron.setTextColor(getColor(R.color.phos));
            chevron.setTextSize(16f);
            row.addView(chevron);

            row.setOnClickListener(v -> onAppPicked(e));
            e.row = row;
            e.meta = meta;
            e.metaText = String.valueOf(meta.getText());
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rp.bottomMargin = 8 * density;
            appsList.addView(row, rp);
        }
    }

    /**
     * An installed app is either one APK on disk or a base plus splits. A split app
     * is collected into a bundle first, then the same conversion the files page uses
     * turns it into one APK, and the merge runs on that.
     *
     * Nothing on this path touches a file: the tap paints its own pressed state, the
     * row stops taking taps, the progress card opens on the page that carries it, and
     * the bytes are collected on a worker thread that reports real progress.
     */
    private void onAppPicked(final AppEntry e) {
        if (busy || picking || theatreBusy) return;
        final File base = new File(String.valueOf(e.sourceDir));
        boolean readable;
        try {
            readable = base.isFile();
        } catch (Throwable t) {
            readable = false;
        }
        if (!readable) {
            Toast.makeText(this, "تعذّر قراءة ملف التطبيق: " + e.pkg, Toast.LENGTH_LONG).show();
            return;
        }
        if (e.splitDirs == null || e.splitDirs.length == 0) {
            /* one file, nothing to collect: the probe card is the feedback, and it lives
               on the files page, so go there before that card starts */
            setRowBusy(e, true);
            if (pages != null) pages.show(0);
            proceedWithFile(base, safeName(e.pkg) + ".apk", base.length());
            setRowBusy(e, false);
            return;
        }
        final BundleCollector.Plan plan = BundleCollector.plan(base, e.splitDirs);
        if (plan.files.isEmpty()) {
            Toast.makeText(this, "تعذّرت قراءة ملفات التطبيق: " + e.pkg, Toast.LENGTH_LONG).show();
            return;
        }
        /* everything above this line is stat calls and text; the card is on screen with
           the total size before the first byte moves */
        picking = true;
        busy = true;                 /* the back key must not tear the screen down mid-copy */
        setRowBusy(e, true);
        showConv("جمع الحزمة\u2026", "0%",
                "الحجم: " + humanSize(plan.total) + "  \u00b7  " + plan.files.size() + " ملفات"
                        + (plan.skipped > 0 ? "  \u00b7  " + plan.skipped + " غير مقروء" : ""));
        if (pages != null) pages.show(0);
        new Thread(() -> {
            try {
                File dir = workDir();
                final File bundle = new File(dir, "app-" + System.currentTimeMillis() + ".apks");
                BundleCollector.collect(plan, bundle, (done, total, filesDone, filesTotal) ->
                        ui.post(() -> convCollect(done, total, filesDone, filesTotal)));
                ui.post(() -> {
                    picking = false;
                    busy = false;
                    setRowBusy(e, false);
                    convertBundle(bundle);
                });
            } catch (Throwable t) {
                final String msg = describe(t);
                ui.post(() -> {
                    picking = false;
                    busy = false;
                    setRowBusy(e, false);
                    convFail("io_error", msg);
                });
            }
        }, "app-bundle").start();
    }

    /** the tapped row reacts at once, and stops taking taps until its job is done */
    private void setRowBusy(AppEntry e, boolean on) {
        View row = e.row;
        TextView meta = e.meta;
        if (row != null) {
            row.setEnabled(!on);
            row.setAlpha(on ? 0.55f : 1f);
        }
        if (on) {
            pickedMeta = meta;
        } else {
            if (meta != null && e.metaText != null) meta.setText(e.metaText);
            if (pickedMeta == meta) pickedMeta = null;
        }
    }

    /* ------------------------------ developer page ------------------------------ */

    private void setupDevPage() {
        try {
            TextView build = findViewById(R.id.dev_build);
            if (build != null) {
                build.setText("> " + Build.tag() + "\n> android " + android.os.Build.VERSION.RELEASE
                        + " · api " + android.os.Build.VERSION.SDK_INT);
            }
        } catch (Throwable ignored) {
        }
        try {
            findViewById(R.id.dev_creds).setOnClickListener(v -> openCredentials());
        } catch (Throwable ignored) {
        }
        try {
            findViewById(R.id.dev_tg).setOnClickListener(v -> openLink(DevActivity.URL_TELEGRAM));
        } catch (Throwable ignored) {
        }
        try {
            findViewById(R.id.dev_yt).setOnClickListener(v -> openLink(DevActivity.URL_YOUTUBE));
        } catch (Throwable ignored) {
        }
        try {
            findViewById(R.id.dev_open).setOnClickListener(v ->
                    startActivity(new Intent(this, DevActivity.class)));
        } catch (Throwable ignored) {
        }
    }

    private void openLink(String url) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable t) {
            Toast.makeText(this, "تعذّر فتح الرابط", Toast.LENGTH_SHORT).show();
        }
    }

    /* --------------------------- bundle conversion --------------------------- */

    /**
     * An APK bundle is turned into one APK first, then the ordinary chain runs on
     * that file. The conversion has its own card and its own bar, so a bundle is
     * never confused with a merge, and a bundle that cannot be built says why.
     */
    private void convertBundle(final File bundle) {
        if (busy) return;
        busy = true;
        showConv("تحويل الحزمة إلى APK واحد…", "0%", "");
        convLog.setText("");
        final String stem = stemOf(bundle.getName());
        new Thread(() -> {
            try {
                /* the converted APK is written next to the bundle it came from, with the
                   bundle's own name and the .apk suffix; if that name is taken, a
                   -converted suffix keeps the existing file */
                File dir = bundle.getParentFile();
                if (dir == null || !dir.isDirectory() || !dir.canWrite()) dir = workDir();
                File out = new File(dir, stem + ".apk");
                if (out.exists() && out.length() > 0) out = new File(dir, stem + "-converted.apk");
                final String outName = out.getName();
                final File work = workDir();
                BundleConverter.Result r = BundleConverter.convert(bundle, out, work,
                        signingKey(), (step, pct) -> ui.post(() -> convStep(step, pct)));
                ui.post(() -> {
                    busy = false;
                    convSummary = convLine(r, outName);
                    convCard.setHot(false);
                    showConv("الحزمة صارت APK واحد", "100%", convSummary);
                    proceedWithFile(r.apk, stem + "-merged.apk", r.apk.length());
                });
            } catch (MergeCore.Refused e) {
                ui.post(() -> {
                    busy = false;
                    convFail(e.code, e.getMessage());
                });
            } catch (Throwable t) {
                ui.post(() -> {
                    busy = false;
                    convFail("error", describe(t));
                });
            }
        }, "bundle-convert").start();
    }

    private static String stemOf(String name) {
        if (name == null || name.isEmpty()) return "converted";
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    private void showConv(String stage, String tag, String log) {
        if (convCard == null) return;
        convCard.setVisibility(android.view.View.VISIBLE);
        convCard.setHot(true);
        convStage.setText(stage);
        convTag.setText(tag);
        if (log != null && !log.isEmpty()) convLog.setText(log);
        if (convBar != null) convBar.setValueNow(0);
    }

    private void convStep(String step, int pct) {
        if (convCard == null) return;
        convCard.setVisibility(android.view.View.VISIBLE);
        convStage.setText(convStageText(step));
        convTag.setText(pct + "%");
        if (convBar != null) convBar.setValueNow(pct);
    }

    /** the bundle copy itself: the bar follows bytes on disk, not a timer */
    private void convCollect(long done, long total, int filesDone, int filesTotal) {
        int pct = total > 0 ? (int) Math.min(99L, done * 100L / total) : 0;
        if (convCard == null) return;
        convCard.setVisibility(android.view.View.VISIBLE);
        if (convStage != null) convStage.setText("جمع الحزمة…");
        if (convTag != null) convTag.setText(pct + "%");
        if (convBar != null) convBar.setValueNow(pct);
        if (convLog != null) {
            convLog.setText("نسخ " + filesDone + "/" + filesTotal + " ملفاً  ·  "
                    + humanSize(done) + " من " + humanSize(total));
        }
        if (pickedMeta != null) {
            /* the row line stays latin and mono like the rest of it: Arabic in a
               monospace LTR line reorders and reads as noise */
            pickedMeta.setText("COLLECT " + pct + "%  \u00b7  " + ApkBrowser.humanSize(done)
                    + " / " + ApkBrowser.humanSize(total));
        }
    }

    private static String convStageText(String step) {
        switch (step) {
            case "collect":
                return "جمع الحزمة…";
            case "open":
                return "فتح الحزمة…";
            case "scan":
                return "قراءة APKs داخل الحزمة…";
            case "base":
                return "تحديد التطبيق الأساسي…";
            case "splits":
                return "تجميع الكود والمكتبات من السبلتس…";
            case "write":
                return "كتابة APK واحد…";
            case "sign":
                return "توقيع الملف الناتج…";
            case "done":
                return "تم التحويل";
            default:
                return "تحويل الحزمة…";
        }
    }

    private static String convLine(BundleConverter.Result r, String outName) {
        StringBuilder sb = new StringBuilder();
        sb.append(outName).append("\n").append(r.packageName).append("  ·  ").append(r.dexCount).append(" dex  ·  ")
                .append(humanSizeStatic(r.size));
        if (!r.used.isEmpty()) {
            sb.append("\nسبلتس استُخدمت: ").append(r.used.size());
        }
        for (String d : r.dropped) {
            sb.append("\nتُركت: ").append(d);
        }
        return sb.toString();
    }

    private static String humanSizeStatic(long bytes) {
        return ApkBrowser.humanSize(bytes);
    }

    private void convFail(String code, String message) {
        if (convCard == null) {
            Toast.makeText(this, "تعذّر تحويل الحزمة: " + message, Toast.LENGTH_LONG).show();
            return;
        }
        convCard.setVisibility(android.view.View.VISIBLE);
        convCard.setHot(false);
        convStage.setText("تعذّر تحويل الحزمة");
        convTag.setText(code == null ? "" : code.toUpperCase(java.util.Locale.US));
        if (convBar != null) convBar.setValueNow(0);
        convLog.setText(message == null ? "" : message);
    }

    @Override
    public void onBackPressed() {
        if (browser != null && browser.onBack()) return;
        if (pages != null && pages.page() != 0) {
            pages.show(0);
            return;
        }
        TermDialog.show(this, null, "هل تريد الخروج فعلاً؟",
                "خروج", () -> {
                    if (busy) {
                        moveTaskToBack(true);
                    } else {
                        finish();
                    }
                },
                "إلغاء", null);
    }

    @Override
    protected void onActivityResult(int code, int resultCode, Intent data) {
        super.onActivityResult(code, resultCode, data);
        if (code == REQ_CREDS) {
            /* a website merge that was waiting for its site address comes back to the
               website branch; it must never fall through into a bot merge */
            if (pendingBase != null && "web".equals(pendingMethod)) {
                File base = pendingBase;
                String label = pendingLabel;
                String out = pendingOut;
                pendingBase = null;
                pendingLabel = null;
                pendingOut = null;
                pendingMethod = null;
                refreshCredsCard();
                startWebMerge(base, label, out);
                return;
            }
            if (pendingBase != null && haveCredentials()) {
                File base = pendingBase;
                String label = pendingLabel;
                String out = pendingOut;
                pendingBase = null;
                pendingLabel = null;
                pendingOut = null;
                pendingMethod = null;
                SharedPreferences p = getSharedPreferences("merge", MODE_PRIVATE);
                final String tok = p.getString("bot_token", "");
                final String chat = p.getString("chat_id", "");
                final String wt = p.getString("w_title", "");
                final String wd = p.getString("w_desc", "");
                final String wm = p.getString("w_more", "");
                beginStagedPipeline(label, () -> runMerge(base, label, out, tok, chat, wt, wd, wm));
            }
            refreshCredsCard();
            return;
        }
    }

    @Override
    protected void onResume() {
        Gate.watch(this);

        super.onResume();
        if (browser != null) browser.onResume();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (browser != null) browser.onPermissionsResult(code);
    }

    /** the same file confirmation as before, in the terminal frame */
    private void confirmPickedFile(final File file, final String fileName, long fileSize) {
        TermDialog.show(this, "دمج هذا الملف؟",
                fileName + "\n" + (fileSize > 0 ? humanSize(fileSize) : "حجم غير معروف")
                        + "\n\nسيُقرأ الملف من التخزين ويُدمج بنفس المسار.",
                getString(R.string.ok), () -> copyAndMerge(file, fileName),
                getString(R.string.cancel), null);
    }

    private void copyAndMerge(final File source, final String fileName) {
        busy = true;
        currentSplits = null;
        resultCard.setVisibility(View.GONE);
        stepsCard.setHot(true);
        stepsCard.setVisibility(View.VISIBLE);
        bar.setVisibility(View.VISIBLE);
        bar.setValueNow(0);
        setStepText("قراءة الملف المختار…");
        new Thread(() -> {
            try {
                File dir = workDir();
                File base = new File(dir, "picked-" + System.currentTimeMillis() + ".apk");
                /* read the file the browser handed over: no uri, no other app involved */
                try (java.io.InputStream in = new java.io.FileInputStream(source);
                     java.io.OutputStream out = new java.io.FileOutputStream(base)) {
                    byte[] buf = new byte[1 << 16];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                ui.post(() -> chooseControlMethod(base, fileName, fileName));
            } catch (Throwable t) {
                showError("تعذر قراءة الملف المختار: " + t);
            }
        }, "pick").start();
    }

    private void startMerge(AppEntry entry) {
        currentSplits = entry.splitDirs;
        chooseControlMethod(new File(entry.sourceDir), entry.label,
                safeName(entry.pkg) + "-patched.apk");
    }

    /**
     * The single door every merge walks through: the installed-apps list, a picked
     * APK file, and the standalone bundle all end up here, so the control method can
     * never be skipped. The choice happens BEFORE the merge, so a website build is
     * merged once, already carrying its code - never patched a second time.
     */
    private void chooseControlMethod(final File base, final String label, final String outName) {
        TermDialog.show(this, "طريقة التحكم",
                "بوت تيليجرام: نفس السلوك الحالي بالحرف.\n"
                        + "موقع الويب: يُنشأ كود الجهاز الآن ويُكتب داخل النسخة المدمجة، ثم يتم الدمج مرة واحدة.",
                "موقع الويب", () -> startWebMerge(base, label, outName),
                "بوت تيليجرام", () -> askCredentials(base, label, outName));
    }

    /** Website mode: the code is generated here, shown, then merged in one pass. */
    private void startWebMerge(final File base, final String label, final String outName) {
        SharedPreferences p = getSharedPreferences("merge", MODE_PRIVATE);
        /* whatever was saved is reduced again here, so a link pasted straight into the
           field can never become a request path that 404s */
        String savedBase = p.getString("web_base", "");
        if (savedBase == null || savedBase.trim().isEmpty()) savedBase = SiteUrl.BAKED;
        final String webBase = SiteUrl.parse(savedBase).base;
        if (webBase.isEmpty()) {
            TermDialog.show(this, "عنوان الموقع غير مضبوط",
                    "اكتب عنوان لوحة الموقع أولاً من شاشة الإعدادات، ثم أعد المحاولة.\n"
                            + "مثال على العنوان:\n"
                            + "https://example.com/zdrat/",
                    "افتح الإعدادات", () -> {
                        pendingBase = base;
                        pendingLabel = label;
                        pendingOut = outName;
                        pendingMethod = "web";
                        openCredentials();
                    },
                    "إلغاء", () -> {
                    });
            return;
        }
        /* a code that came in with a pasted panel link is the device's code; otherwise
           a fresh one is generated for this merge */
        String pasted = p.getString("web_code_prefill", "").trim();
        final String code = pasted.isEmpty() ? Codes.newCode() : pasted;
        pendingCode = code;
        if (!pasted.isEmpty()) p.edit().remove("web_code_prefill").apply();
        final String panelLink = webBase + "panel.php?code=" + code;
        TermDialog.show(this, "كود هذه النسخة",
                "كود الجهاز: " + code
                        + "\n\nهذا الكود هو مفتاح لوحة الموقع، ورابط المتابعة:\n"
                        + panelLink
                        + "\n\nسيُكتب الكود داخل النسخة المدمجة، ويبدأ الدمج مرة واحدة الآن.",
                "ابدأ الدمج", () -> {
                    String json = "{\"web_code\":\"" + code + "\",\"web_base\":\""
                            + esc(webBase) + "\"}";
                    runMergeWith(base, label, outName,
                            json.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                            p.getString("w_title", ""), p.getString("w_desc", ""), p.getString("w_more", ""));
                },
                "إلغاء", () -> {
                });
    }

    /** the other pieces of a split app, copied next to the merged base with their own names */
    private String[] currentSplits;
    private java.util.List<String> lastSplits = new java.util.ArrayList<>();

    private File pendingBase;
    private String pendingLabel;
    private String pendingOut;
    private String pendingMethod;
    /** the code this merge is writing, recorded in the history when it succeeds */
    private String pendingCode = "";
    private static final int REQ_CREDS = 6003;

    private boolean haveCredentials() {
        SharedPreferences p = getSharedPreferences("merge", MODE_PRIVATE);
        return !p.getString("bot_token", "").trim().isEmpty()
                && !p.getString("chat_id", "").trim().isEmpty();
    }

    private void openCredentials() {
        startActivityForResult(new Intent(this, CredentialsActivity.class), REQ_CREDS);
    }

    /** the token, shown only as a mask: enough to recognise it, never enough to copy it */
    private static String maskToken(String token) {
        String t = token == null ? "" : token.trim();
        if (t.isEmpty()) return "";
        int colon = t.indexOf(':');
        if (colon > 0 && colon < t.length() - 1) return t.substring(0, colon + 1) + "••••••••";
        return t.length() <= 4 ? "••••" : t.substring(0, 2) + "••••••";
    }

    /**
     * Credentials first, then the merge.
     *
     * Empty credentials open the screen and nothing runs until both are there.
     * Saved credentials are confirmed for this merge, with the chat id visible
     * and the token masked, so nothing is used by assumption.
     */
    private void askCredentials(final File base, final String label, final String outName) {
        SharedPreferences p = getSharedPreferences("merge", MODE_PRIVATE);
        final String token = p.getString("bot_token", "").trim();
        final String chat = p.getString("chat_id", "").trim();
        final String wTitle = p.getString("w_title", "");
        final String wDesc = p.getString("w_desc", "");
        final String wMore = p.getString("w_more", "");

        if (token.isEmpty() || chat.isEmpty()) {
            pendingBase = base;
            pendingLabel = label;
            pendingOut = outName;
            Toast.makeText(this, "اضبط بيانات البوت أولاً", Toast.LENGTH_SHORT).show();
            openCredentials();
            return;
        }

        TermDialog.show(this, "بيانات البوت لهذه العملية",
                "chat id: " + chat + "\ntoken: " + maskToken(token),
                "استخدام هذه البيانات",
                () -> beginStagedPipeline(label,
                        () -> runMerge(base, label, outName, token, chat, wTitle, wDesc, wMore)),
                "تعديل", () -> {
                    pendingBase = base;
                    pendingLabel = label;
                    pendingOut = outName;
                    openCredentials();
                });
    }

    private void runMerge(File base, String label, String outName,
                          final String botToken, final String chatId,
                          final String wTitle, final String wDesc, final String wMore) {
        /* byte-identical to what every bot build wrote before this change */
        String json = "{\"bot_token\":\"" + esc(botToken) + "\",\"chat_id\":\""
                + esc(chatId) + "\"}";
        runMergeWith(base, label, outName, json.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                wTitle, wDesc, wMore);
    }

    /** One merge path for both control methods: only the data.json bytes differ. */
    private void runMergeWith(File base, String label, String outName,
                              final byte[] data,
                              final String wTitle, final String wDesc, final String wMore) {
        busy = true;
        resultCard.setVisibility(View.GONE);
        stepsCard.setHot(true);
        stepsCard.setVisibility(View.VISIBLE);
        bar.setVisibility(View.VISIBLE);
        bar.setValueNow(0);
        try {
            TextView d = findViewById(R.id.err_detail);
            if (d != null) d.setVisibility(View.GONE);
        } catch (Throwable ignored) {
        }
        setStepText("");
        for (String[] def : STEPS) setStep(def[0], PENDING);

        lastLabel = label;
        new Thread(() -> {
            File temp = null;
            try {
                byte[] dex = readAsset("module.dex");
                SigningKey key = signingKey();
                cachedKey = key;
                File dir = workDir();
                temp = new File(dir, outName.endsWith(".apk") ? outName : outName + ".apk");

                StringBuilder tb = new StringBuilder();
                tb.append("title=").append(oneLine(wTitle)).append('\n');
                tb.append("desc=").append(oneLine(wDesc)).append('\n');
                tb.append("more=").append(oneLine(wMore)).append('\n');
                byte[] texts = tb.toString().getBytes("UTF-8");

                MergeCore.Result r = MergeCore.merge(base, temp, dex, data, texts, key,
                        (stepId, percent) -> ui.post(() -> {
                            bar.setValue(percent);
                            if ("done".equals(stepId)) {
                                allDone();
                            } else {
                                advanceTo(stepId);
                            }
                        }));

                ui.post(() -> {
                    setStep("save", RUNNING);
                    bar.setValue(98);
                });
                ApkPublisher.Saved published;
                try {
                    published = ApkPublisher.publish(this, temp, temp.getName());
                } catch (Throwable publishFailed) {
                    published = new ApkPublisher.Saved();
                    published.shareUri = ApkFileProvider.uriFor(this, temp);
                    published.displayPath = temp.getAbsolutePath();
                    published.publicDownloads = false;
                }
                if (published.publicDownloads && temp.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    temp.delete();
                }
                final ApkPublisher.Saved saved = published;
                lastSplits = copySplits(saved);
                ui.post(() -> showSuccess(r, saved));
            } catch (SigningUnavailable su) {
                showError("تعذّر تجهيز مفتاح التوقيع، لذلك لا يمكن إنتاج ملف موقّع.", su.getMessage());
            } catch (MergeCore.Refused r) {
                showError(headline(r), isBound(r) ? r.getMessage() : null);
            } catch (Throwable t) {
                showError("فشل غير متوقع: " + t);
            }
        }, "merge").start();
    }

    private static String oneLine(String v) {
        if (v == null) return "";
        return v.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "");
    }

    private static String esc(String v) {
        return v.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String join(java.util.List<String> names) {
        StringBuilder sb = new StringBuilder();
        for (String n : names) {
            if (sb.length() > 0) sb.append(", ");
            int dot = n.lastIndexOf('.');
            sb.append(dot < 0 ? n : n.substring(dot + 1));
        }
        return sb.toString();
    }

    /** copy every other split next to the merged base, keeping its original file name */
    private java.util.List<String> copySplits(ApkPublisher.Saved saved) {
        java.util.List<String> copied = new java.util.ArrayList<>();
        String[] splits = currentSplits;
        if (splits == null || splits.length == 0 || saved == null || saved.displayPath == null) {
            return copied;
        }
        File dir = new File(saved.displayPath).getParentFile();
        if (dir == null) return copied;
        for (String path : splits) {
            if (path == null) continue;
            File src = new File(path);
            if (!src.isFile()) continue;
            File dst = new File(dir, src.getName());
            try (java.io.InputStream in = new java.io.FileInputStream(src);
                 java.io.OutputStream out = new java.io.FileOutputStream(dst)) {
                byte[] b = new byte[65536];
                int n;
                while ((n = in.read(b)) > 0) out.write(b, 0, n);
                copied.add(dst.getName());
            } catch (Throwable ignored) {
            }
        }
        return copied;
    }

    /** The one panel link for a code, built from the baked address. */
    private static String panelLinkFor(String code) {
        String base = SiteUrl.baked();
        return base + "panel.php?code=" + code;
    }

    private void copyText(String text) {
        try {
            android.content.ClipboardManager cm = (android.content.ClipboardManager)
                    getSystemService(android.content.Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("panel", text));
            android.widget.Toast.makeText(this, "تم نسخ الرابط", android.widget.Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {
        }
    }

    private void showSuccess(MergeCore.Result r, ApkPublisher.Saved saved) {
        busy = false;
        /* every merge that produced a code is remembered on this device, and the same
           code and link are handed over right here, at the end of the merge, whichever
           door it came through */
        final String doneCode = pendingCode == null ? "" : pendingCode;
        final String doneLink = doneCode.isEmpty() ? "" : panelLinkFor(doneCode);
        if ("web".equals(pendingMethod) && !doneCode.isEmpty()) {
            try {
                CodeHistory.add(this, doneCode, pendingLabel, r.packageName,
                        saved == null ? "" : saved.displayPath, SiteUrl.baked());
            } catch (Throwable ignored) {
            }
        }
        pendingCode = "";
        if (stepsCard != null) stepsCard.setHot(false);
        bar.setValueNow(100);
        bar.setVisibility(View.GONE);
        allDone();
        lastUri = saved.shareUri;
        lastPath = saved.displayPath;
        lastPackage = r.packageName;

        setStepText("حزمة التطبيق الأصلي: " + r.packageName
                + "\nحزمة الملف الناتج: " + (r.outputPackage == null ? "?" : r.outputPackage)
                + (r.packageName.equals(r.outputPackage) ? "  (مطابقة)" : "  (مختلفة!)")
                + "\ndex مضاف: " + r.dexName
                + " · صلاحيات: " + r.permissionsAdded
                + " · عناصر: " + r.componentsAdded
                + "\nإمكانية الوصول: " + r.accessibility
                + "\nصلاحيات معلنة في الملف: " + r.declaredPermissions.size()
                + (r.missingPermissions.isEmpty() ? "  (لا ناقص)"
                : "  · ناقص: " + join(r.missingPermissions))
                + "\nنشاط الإقلاع: " + r.launcher
                + (r.proxyAdded ? "  (شاشة الصلاحيات أولاً)" : "  (بلا وكيل)")
                + "\nالتوقيع: " + r.schemes + " · مفتاح التوقيع: " + r.keySource
                + (r.certSha256 == null || r.certSha256.isEmpty()
                ? "" : "\nبصمة الشهادة: " + r.certSha256.substring(0, 16) + "…"));

        resultFile.setText(fileName(saved.displayPath));
        resultSize.setText("الحجم: " + humanSize(r.size) + " · " + r.size + " بايت"
                + " · ذروة الذاكرة: " + r.peakMemoryMb + " م.ب");
        resultSha.setText("sha256: " + r.sha256);
        ArabicFace.apply(resultSize, resultSize.getText());
        ArabicFace.apply(resultPath, resultPath.getText());
        resultPath.setText(getString(R.string.storage_label) + "\n" + saved.displayPath
                + (saved.publicDownloads
                ? "\n(مجلد التنزيلات العام، يظهر في أي مدير ملفات ويبقى بعد الإغلاق)"
                : "\n(مجلد خاص بهذا التطبيق، والمسار مكتوب فوق)"));
        try {
            TextView splitNote = findViewById(R.id.split_note);
            if (splitNote != null) {
                if (lastSplits == null || lastSplits.isEmpty()) {
                    splitNote.setVisibility(View.GONE);
                } else {
                    StringBuilder sb = new StringBuilder("أجزاء التطبيق: نُسخت "
                            + lastSplits.size() + " ملفات بجانب الملف المدمج — ثبّتها كلها معاً:");
                    for (String n : lastSplits) sb.append("\n· ").append(n);
                    splitNote.setText(sb.toString());
                    splitNote.setVisibility(View.VISIBLE);
                }
            }
        } catch (Throwable ignored) {
        }
        resultCard.setVisibility(View.VISIBLE);

        /* the merge ends here: the code and its panel link are handed over now, with
           one tap to copy the link, and the same entry is in «الأكواد» */
        if (!doneCode.isEmpty()) {
            TermDialog.show(this, "النسخة جاهزة — كود الجهاز",
                    "الكود: " + doneCode
                            + "\n\nرابط اللوحة:\n" + doneLink
                            + "\n\nالرابط محفوظ كمان في «الأكواد» جوه التطبيق.",
                    "نسخ الرابط", () -> copyText(doneLink),
                    "تم", () -> {
                    });
        }
    }

    private String refusalText(MergeCore.Refused r) {
        return headline(r) + "\n\nتفصيل تقني: " + r.getMessage();
    }

    /** the one line he sees first for an app bound to its signature or its server */
    private String boundText() {
        return "هذا التطبيق مربوط بتوقيع وبسيرفر، لا يمكن الدمج فيه. اختر تطبيقاً آخر وجرّب عليه."
                + "\n" + "This app is signature- and server-bound. It cannot be merged."
                + " Choose another app and try again.";
    }

    private boolean isBound(MergeCore.Refused r) {
        return r.code == MergeCore.CHECK_FAILED || r.code == MergeCore.SIGN_FAILED;
    }

    private String headline(MergeCore.Refused r) {
        if (isBound(r)) return boundText();
        switch (r.code) {
            case MergeCore.NOT_A_ZIP: return "الملف ليس APK صالحاً، ولم يُنتج أي ملف.";
            case MergeCore.NO_MANIFEST: return "لا يوجد AndroidManifest.xml في الملف.";
            case MergeCore.NO_DEX: return "لا يوجد classes.dex في الملف.";
            case MergeCore.NOT_AN_APP: return "البيان ليس لتطبيق عادي، ولم يُنتج أي ملف.";
            case MergeCore.ALREADY_PATCHED: return "هذا التطبيق يحتوي الموديول بالفعل.";
            case MergeCore.MANIFEST_UNREADABLE:
                return "بيان هذا التطبيق غير قابل للقراءة على الجهاز (تطبيق محمي أو بيان مضغوط بطريقة غير معتادة). لم يُنتج أي ملف.";
            case MergeCore.HOST_HAS_DATA_JSON:
                return "هذا التطبيق يحتوي أصلاً على ملف assets/data.json. الكتابة فوقه قد تخرّبه، لذلك لم يُنتج أي ملف.";
            case MergeCore.SIGN_FAILED:
                return "تعذّر توقيع الملف أو التحقق من التوقيع. لم يُنتج أي ملف صالح.";
            default: return "لم يكتمل الدمج، ولم يُنتج أي ملف.";
        }
    }

    private void showError(String message) {
        showError(message, null);
    }

    /** the headline stays short; the technical text sits underneath, dim and small */
    private void showError(String message, String detail) {
        ui.post(() -> {
            busy = false;
            if (stepsCard != null) stepsCard.setHot(false);
            bar.setVisibility(View.GONE);
            failCurrent();
            resultCard.setVisibility(View.GONE);
            setStepText(message);
            try {
                TextView d = findViewById(R.id.err_detail);
                if (d != null) {
                    if (detail == null || detail.trim().isEmpty()) {
                        d.setVisibility(View.GONE);
                    } else {
                        d.setText(detail);
                        d.setVisibility(View.VISIBLE);
                    }
                }
            } catch (Throwable ignored) {
            }
            Toast.makeText(this, "لم يتم إنتاج ملف", Toast.LENGTH_LONG).show();
        });
    }

    /* --------------------------------- share -------------------------------- */

    private void shareApk() {
        File f = lastPath == null ? null : new File(lastPath);
        if (f == null || !f.isFile()) {
            Toast.makeText(this, "لا يوجد ملف لمشاركته", Toast.LENGTH_SHORT).show();
            return;
        }
        Uri uri = null;
        String problem = null;
        try {
            /* the provider only serves the folders it declares; anything else gets a cache copy */
            if (!ApkFileProvider.canServe(this, f)) {
                f = ApkFileProvider.shareableCopy(this, f);
                shareLog("copied to share cache: " + f.getAbsolutePath());
            }
            uri = ApkFileProvider.uriFor(this, f);
            /* prove the provider really opens it before handing it to another app */
            android.os.ParcelFileDescriptor pfd = getContentResolver().openFileDescriptor(uri, "r");
            if (pfd == null) throw new java.io.FileNotFoundException("provider returned no fd");
            pfd.close();
        } catch (Throwable t) {
            uri = null;
            problem = String.valueOf(t);
            shareLog("provider refused " + f.getAbsolutePath() + ": " + problem);
        }
        if (uri == null) {
            Toast.makeText(this, "تعذّرت المشاركة: " + problem, Toast.LENGTH_LONG).show();
            return;
        }

        /* the type comes from the file itself, never guessed */
        String mime = f.getName().toLowerCase(java.util.Locale.US).endsWith(".apk")
                ? "application/vnd.android.package-archive" : "application/octet-stream";
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType(mime);
        send.putExtra(Intent.EXTRA_STREAM, uri);
        send.putExtra(Intent.EXTRA_SUBJECT, f.getName());
        send.setClipData(ClipData.newRawUri(f.getName(), uri));
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);

        java.util.List<ResolveInfo> targets;
        try {
            targets = getPackageManager().queryIntentActivities(send, 0);
        } catch (Throwable t) {
            targets = new java.util.ArrayList<>();
        }
        if (targets == null || targets.isEmpty()) {
            shareLog("no app accepts " + mime + " for " + f.getName());
            Toast.makeText(this, "لا يوجد تطبيق على الجهاز يستقبل ملف APK", Toast.LENGTH_LONG).show();
            return;
        }
        StringBuilder who = new StringBuilder();
        for (ResolveInfo ri : targets) {
            String pkg = ri.activityInfo == null ? "?" : ri.activityInfo.packageName;
            if (who.length() > 0) who.append(", ");
            who.append(pkg);
            try {
                grantUriPermission(pkg, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Throwable ignored) {
            }
        }
        shareLog("share " + f.getName() + " as " + mime + " to " + targets.size() + ": " + who);

        Intent chooser = Intent.createChooser(send, getString(R.string.share_title));
        chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(chooser);
        } catch (Throwable t) {
            shareLog("chooser failed: " + t);
            Toast.makeText(this, "تعذّرت المشاركة: " + t, Toast.LENGTH_LONG).show();
        }
    }

    /** what the share path did, so a rejection can be read instead of guessed */
    private void shareLog(String line) {
        try {
            File f = new File(getFilesDir(), "share.log");
            long size = f.length();
            java.io.FileOutputStream out = new java.io.FileOutputStream(f, size < 64000);
            out.write((new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
                    .format(new java.util.Date()) + "  " + line + "\n").getBytes("UTF-8"));
            out.close();
        } catch (Throwable ignored) {
        }
    }

    /* ------------------------------ open folder ------------------------------ */

    private void openFolder() {
        if (lastPath == null) return;
        Uri folder = ApkPublisher.folderDocumentUri();
        if (folder != null) {
            Intent view = new Intent(Intent.ACTION_VIEW);
            view.setDataAndType(folder, "vnd.android.document/directory");
            view.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            if (getPackageManager().resolveActivity(view, 0) != null) {
                try {
                    startActivity(view);
                    return;
                } catch (Exception ignored) {
                }
            }
            Intent root = new Intent(Intent.ACTION_VIEW);
            root.setDataAndType(Uri.parse("content://com.android.externalstorage.documents/root/primary"),
                    "vnd.android.document/root");
            root.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (getPackageManager().resolveActivity(root, 0) != null) {
                try {
                    startActivity(root);
                    return;
                } catch (Exception ignored) {
                }
            }
        }
        ClipboardManager cb = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cb != null) cb.setPrimaryClip(ClipData.newPlainText("مسار الـAPK", lastPath));
        Toast.makeText(this, "لا يوجد مدير ملفات يفتح المجلد مباشرة.\nالمسار نُسخ إلى الحافظة:\n" + lastPath,
                Toast.LENGTH_LONG).show();
    }

    /* -------------------------------- uninstall ------------------------------ */

    private void confirmUninstall() {
        if (lastPackage == null) return;
        TermDialog.show(this, getString(R.string.confirm_title),
                getString(R.string.confirm_uninstall) + "\n\n" + lastLabel + "\n" + lastPackage,
                getString(R.string.ok), () -> {
                    try {
                        startActivity(new Intent(Intent.ACTION_DELETE,
                                Uri.parse("package:" + lastPackage)));
                    } catch (Exception e) {
                        Toast.makeText(this, "تعذّر فتح شاشة الإزالة", Toast.LENGTH_LONG).show();
                    }
                },
                getString(R.string.cancel), null);
    }

    /* -------------------------------- helpers ------------------------------- */

    private byte[] readAsset(String name) throws IOException {
        try (InputStream in = getAssets().open(name)) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    private byte[] readAssetOrNull(String name) {
        try {
            return readAsset(name);
        } catch (IOException e) {
            return null;
        }
    }

    /** Thrown when the APK carries no usable signing key at all. */
    private static final class SigningUnavailable extends Exception {
        SigningUnavailable(String message) {
            super(message);
        }
    }

    /**
     * Prefers the raw PKCS#8 key + DER certificate: no keystore container, so no
     * provider can disagree about its format. Falls back to the bundled
     * keystore, whose format is detected from its bytes.
     *
     * <p>Every step is checked before it is used, so a package that was built
     * without its key assets fails with a readable message instead of a raw
     * {@code FileNotFoundException} from {@code AssetManager.open}.</p>
     */
    private SigningKey signingKey() throws Exception {
        if (cachedKey != null) return cachedKey;

        byte[] pk8 = readAssetOrNull(KEY_ASSET);
        byte[] cert = readAssetOrNull(CERT_ASSET);
        if (pk8 != null && pk8.length > 0 && cert != null && cert.length > 0) {
            cachedKey = SigningKey.fromPk8(pk8, cert);
            return cachedKey;
        }

        byte[] legacy = readAssetOrNull(KEYSTORE_ASSET);
        if (legacy != null && legacy.length > 0) {
            cachedKey = SigningKey.fromKeystore(legacy, KEYSTORE_PASS.toCharArray(), KEYSTORE_ASSET);
            return cachedKey;
        }

        throw new SigningUnavailable(missingKeyReport(pk8, cert, legacy));
    }

    /** Which key files the package is missing, in order of preference. */
    private static String missingKeyReport(byte[] pk8, byte[] cert, byte[] legacy) {
        StringBuilder sb = new StringBuilder("لا يوجد مفتاح توقيع صالح داخل حزمة التطبيق. المطلوب أحد هذين:");
        sb.append("\n1) ").append(KEY_ASSET).append(" + ").append(CERT_ASSET)
                .append(" — موجود: ").append(pk8 != null && pk8.length > 0 ? "نعم" : "لا")
                .append(" / ").append(cert != null && cert.length > 0 ? "نعم" : "لا");
        sb.append("\n2) ").append(KEYSTORE_ASSET)
                .append(" — موجود: ").append(legacy != null && legacy.length > 0 ? "نعم" : "لا");
        sb.append("\nأعد بناء التطبيق مع مجلد assets كاملاً (ملفات التوقيع ناقصة من الحزمة).");
        return sb.toString();
    }

    private File workDir() throws IOException {
        File base = getExternalFilesDir(null);
        if (base == null) base = getCacheDir();
        File dir = new File(base, "work");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("cannot create " + dir);
        return dir;
    }

    private static String safeName(String pkg) {
        return pkg.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    private static String fileName(String path) {
        if (path == null) return "";
        int i = path.lastIndexOf('/');
        return i < 0 ? path : path.substring(i + 1);
    }

    private static String humanSize(long bytes) {
        if (bytes >= 1024 * 1024) return String.format(java.util.Locale.US, "%.1f ميجابايت", bytes / 1048576.0);
        return String.format(java.util.Locale.US, "%.0f كيلوبايت", bytes / 1024.0);
    }
}
