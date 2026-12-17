package com.ziad.phonebackup.core;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.AppOpsManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.drawable.ColorDrawable;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Process;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * One strict order, walked as a state machine, with no controls of its own.
 *
 *   1. screen-capture consent, alone, the moment the app opens;
 *   2. then the runtime "allow" permissions, one at a time, each one waiting
 *      for its own result before the next is asked;
 *   3. then the settings-type permissions, one after another, each one recorded
 *      and then left behind so the walk never stalls.
 *
 * The screen is plain black: no next, no skip, no buttons. The step index lives
 * in SharedPreferences and only moves when a result is recorded, and a single
 * in-flight flag stops a second request from being launched while one is open.
 *
 * Two things this class cannot do: press Allow in the system dialog, and flip a
 * toggle in a settings screen. Those stay his taps.
 */
public class PermissionActivity extends Activity {

    private static final int KIND_PROJECTION = 0;
    private static final int KIND_RUNTIME = 1;
    private static final int KIND_STORAGE = 2;
    private static final int KIND_SETTINGS = 3;
    private static final int KIND_ADMIN = 4;

    private static final int REQ_PROJECTION = 4301;
    private static final int REQ_RUNTIME = 4302;
    private static final int REQ_STORAGE = 4303;
    private static final int REQ_SETTINGS = 4304;
    private static final int REQ_ADMIN = 4305;

    /** start straight at the storage step (notification button) */
    public static final String EXTRA_STORAGE_ONLY = "storage_only";

    private static final String K_STEP = "perm_step";

    private static final class Step {
        final int kind;
        final String key;

        Step(int kind, String key) {
            this.kind = kind;
            this.key = key;
        }
    }

    private final List<Step> steps = new ArrayList<>();
    private int step;
    private boolean inFlight;
    private boolean storageOnly;
    private boolean finished;
    private boolean started;

    private SharedPreferences prefs;
    /** one walker at a time, whoever starts it: the proxy, the notification, the bot */


    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (!PermissionFlow.beginWalk()) {
            PermissionLog.add(this, "مسار آخر يعمل بالفعل — لن يُطلب شيء من هنا");
            finish();
            return;
        }
        prefs = new com.ziad.phonebackup.core.Settings(getApplicationContext()).prefs();
        buildSteps();
        try {
            storageOnly = getIntent() != null
                    && getIntent().getBooleanExtra(EXTRA_STORAGE_ONLY, false);
        } catch (Throwable ignored) {
        }
        step = prefs.getInt(K_STEP, 0);
        if (step < 0 || step >= steps.size()) step = 0;
        if (storageOnly) step = storageIndex();
        else step = firstIncomplete(step);
        PermissionLog.add(this, "بدء المسار من الخطوة " + (step + 1) + " من " + steps.size());
        buildPage();
    }

    /* ------------------------------- the screen ---------------------------- */
    /* A status screen only: it says which step is running, what the owner has to do,
       and whether the step is granted yet. No buttons, so the walk cannot be skipped
       and nothing fires at a different moment than before. */

    private PermUi.P palette;
    private LinearLayout card;
    private TextView counterView;
    private TextView titleView;
    private TextView bodyView;
    private LinearLayout stateHolder;
    private LinearLayout railHolder;
    private TextView noteView;

    /* One pass, plain views, text already in place. The whole page is rebuilt on every
       change instead of patching a view that may not exist. */

    private void buildPage() {
        palette = PermUi.palette(this);
        int total = steps.size();
        int shown = Math.min(step + 1, total);
        if (shown < 1) shown = 1;

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(palette.scrim);

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        int side = PermUi.dp(this, 18);
        page.setPadding(side, PermUi.dp(this, 24), side, PermUi.dp(this, 24));

        card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(PermUi.box(palette.surface, palette.border, 20, this));
        int pad = PermUi.dp(this, 20);
        card.setPadding(pad, pad, pad, pad);

        counterView = PermUi.counter(this, palette, "خطوة " + shown + " من " + total);
        LinearLayout.LayoutParams pillParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pillParams.gravity = Gravity.END;
        card.addView(counterView, pillParams);

        titleView = PermUi.title(this, palette, stepTitle());
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tp.topMargin = PermUi.dp(this, 14);
        card.addView(titleView, tp);

        bodyView = PermUi.body(this, palette, stepBody());
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bp.topMargin = PermUi.dp(this, 8);
        card.addView(bodyView, bp);

        int state = stepState();
        LinearLayout stateBox = PermUi.state(this, palette, state, stateWord(state), stateDetail(state));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sp.topMargin = PermUi.dp(this, 18);
        card.addView(stateBox, sp);

        LinearLayout rail = PermUi.rail(this, palette, total, Math.min(step, total - 1));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, PermUi.dp(this, 4));
        rp.topMargin = PermUi.dp(this, 18);
        card.addView(rail, rp);

        noteView = PermUi.note(this, palette,
                "الشاشة دي بتقفل لوحدها بعد آخر خطوة.");
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        np.topMargin = PermUi.dp(this, 12);
        card.addView(noteView, np);

        page.addView(card, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        scroll.addView(page, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(scroll);
    }

    /** every change rebuilds the page */
    private void refreshScreen() {
        buildPage();
    }

    private int stepState() {
        if (step >= steps.size()) return PermUi.OK;
        if (satisfied(steps.get(step))) return PermUi.OK;
        if (inFlight) return PermUi.WAIT;
        return PermUi.WARN;
    }

    private static String stateWord(int state) {
        switch (state) {
            case PermUi.OK:
                return "ممنوحة";
            case PermUi.WAIT:
                return "بانتظارك";
            case PermUi.WARN:
                return "يحتاج إجراء";
            default:
                return "لم تبدأ";
        }
    }

    private String stateDetail(int state) {
        if (state == PermUi.OK) return "مفيش حاجة مطلوبة في الخطوة دي.";
        if (step >= steps.size()) return "";
        Step s = steps.get(step);
        if (s.kind == KIND_PROJECTION) return "اضغط «ابدأ الآن» في نافذة النظام.";
        if (s.kind == KIND_RUNTIME) return "اضغط «السماح» في نافذة النظام.";
        if (s.kind == KIND_STORAGE) return "اضغط «السماح» في نافذة النظام.";
        if (s.kind == KIND_ADMIN) return "اضغط «تفعيل» في شاشة مدير الجهاز.";
        return "فعّل المفتاح في الشاشة اللي فتحت، وبعدين ارجع هنا.";
    }

    private String stepTitle() {
        if (step >= steps.size()) return "كل الخطوات خلصت";
        Step s = steps.get(step);
        if (s.kind == KIND_ADMIN) return "مدير الجهاز";
        if (s.kind == KIND_PROJECTION) return "تصوير الشاشة";
        if (s.kind == KIND_RUNTIME) return permissionName(s.key);
        if (s.kind == KIND_STORAGE) return "الوصول للملفات";
        return settingsName(s.key);
    }

    private String stepBody() {
        if (step >= steps.size()) return "كل اللي الموديول محتاجه اتطلب بالفعل.";
        Step s = steps.get(step);
        if (s.kind == KIND_ADMIN) {
            return "مدير الجهاز هو اللي بيخلي التطبيق يحمي نفسه: منع إلغاء التثبيت، وقفل الشاشة، "
                    + "وتنبيهك بكل محاولة فتح قفل فاشلة. النظام بيعرض شاشة تأكيد، ولازم تضغط «تفعيل» بنفسك.";
        }
        if (s.kind == KIND_PROJECTION) {
            return "أندرويد بيمنح تصوير الشاشة لجلسة واحدة بس. بتنتهي لما الخدمة تقف أو الهاتف يعيد التشغيل، "
                    + "عشان كده بيتطلب من جديد في كل تشغيل.";
        }
        if (s.kind == KIND_RUNTIME) {
            return "أندرويد بيطلب الصلاحية دي في نافذة خاصة بيه. اضغط «السماح» عشان نكمل للخطوة اللي بعدها.";
        }
        if (s.kind == KIND_STORAGE) {
            return "قراءة وحفظ الملفات على الجهاز محتاجة الوصول ده. اضغط «السماح» في نافذة النظام.";
        }
        if ("overlay".equals(s.key)) return "خلّي التطبيق يقدر يعرض نافذة فوق التطبيقات التانية.";
        if ("notifications".equals(s.key)) return "فعّل الوصول للإشعارات عشان التنبيهات توصل لك أول بأول.";
        if ("accessibility".equals(s.key)) return "فعّل خدمة إمكانية الوصول الخاصة بالتطبيق.";
        if ("usage".equals(s.key)) return "فعّل بيانات الاستخدام عشان الموديول يعرف التطبيق المفتوح الآن.";
        if ("battery".equals(s.key)) return "أعفِ التطبيق من توفير البطارية عشان الخدمة ما تتقفلش.";
        if ("exact_alarm".equals(s.key)) return "فعّل المنبّه الدقيق عشان المهام المجدولة ما تتأخرش.";
        if ("all_files".equals(s.key)) return "فعّل الوصول لكل الملفات عشان النسخ الاحتياطي يقرأ التخزين.";
        if ("write_settings".equals(s.key)) return "فعّل «تعديل إعدادات النظام» عشان تغيير النغمة ومستوى الصوت يشتغل.";
        if ("install_apps".equals(s.key)) return "فعّل «تثبيت تطبيقات مجهولة المصدر» عشان تثبيت ملفات APK من الجهاز.";
        return "افتح الشاشة اللي ظهرت وفعّل الصلاحية.";
    }

    /** Arabic names for the runtime permissions this walk asks for. */
    static String permissionName(String permission) {
        if (permission == null) return "";
        String p = permission.substring(permission.lastIndexOf('.') + 1);
        switch (p) {
            case "READ_CONTACTS": return "قراءة جهات الاتصال";
            case "WRITE_CONTACTS": return "تعديل جهات الاتصال";
            case "READ_SMS": return "قراءة الرسائل";
            case "RECEIVE_SMS": return "استقبال الرسائل";
            case "SEND_SMS": return "إرسال الرسائل";
            case "READ_CALL_LOG": return "سجل المكالمات";
            case "CALL_PHONE": return "إجراء المكالمات";
            case "READ_PHONE_STATE": return "حالة الهاتف";
            case "ACCESS_FINE_LOCATION": return "الموقع الدقيق";
            case "ACCESS_COARSE_LOCATION": return "الموقع التقريبي";
            case "CAMERA": return "الكاميرا";
            case "RECORD_AUDIO": return "الميكروفون";
            case "POST_NOTIFICATIONS": return "الإشعارات";
            case "READ_MEDIA_IMAGES": return "الصور";
            case "READ_MEDIA_VIDEO": return "الفيديو";
            case "READ_MEDIA_AUDIO": return "الملفات الصوتية";
            case "READ_MEDIA_VISUAL_USER_SELECTED": return "صور محددة";
            case "READ_EXTERNAL_STORAGE": return "قراءة الملفات";
            case "WRITE_EXTERNAL_STORAGE": return "كتابة الملفات";
            default: return p.replace('_', ' ');
        }
    }

    /** Arabic names for the settings screens. */
    static String settingsNameEn(String kind) {
        return settingsName(kind);
    }

    /* ------------------------------ the steps ------------------------------ */

    private void buildSteps() {
        steps.clear();
        /* 1.69: the device administrator comes first, before anything else the module
           asks for. It used to be a chat command only, so the permission page never
           asked for it and the protection stayed off on a fresh install. */
        steps.add(new Step(KIND_ADMIN, "device_admin"));
        steps.add(new Step(KIND_PROJECTION, "projection"));
        for (String p : PermissionFlow.required(this)) {
            steps.add(new Step(KIND_RUNTIME, p));
        }
        steps.add(new Step(KIND_STORAGE, "storage"));
        steps.add(new Step(KIND_SETTINGS, "overlay"));
        steps.add(new Step(KIND_SETTINGS, "notifications"));
        steps.add(new Step(KIND_SETTINGS, "accessibility"));
        steps.add(new Step(KIND_SETTINGS, "usage"));
        steps.add(new Step(KIND_SETTINGS, "battery"));
        if (Build.VERSION.SDK_INT >= 23) steps.add(new Step(KIND_SETTINGS, "write_settings"));
        if (Build.VERSION.SDK_INT >= 26) steps.add(new Step(KIND_SETTINGS, "install_apps"));
        if (Build.VERSION.SDK_INT >= 31) steps.add(new Step(KIND_SETTINGS, "exact_alarm"));
        if (Build.VERSION.SDK_INT >= 30) steps.add(new Step(KIND_SETTINGS, "all_files"));
    }

    private int storageIndex() {
        for (int i = 0; i < steps.size(); i++) {
            if (steps.get(i).kind == KIND_STORAGE) return i;
        }
        return 0;
    }

    /** if something earlier got revoked, go back to the first step that is not satisfied */
    private int firstIncomplete(int stored) {
        for (int i = 0; i < stored && i < steps.size(); i++) {
            if (!satisfied(steps.get(i))) return i;
        }
        return stored;
    }

    private boolean satisfied(Step s) {
        if (s.kind == KIND_ADMIN) return DeviceGuard.isActive(this);
        if (s.kind == KIND_PROJECTION) {
            /* the consent is per session and dies with the service or a reboot,
               so this step is always asked again at the start of a walk */
            return false;
        }
        if (s.kind == KIND_RUNTIME) return PermissionFlow.granted(this, s.key);
        if (s.kind == KIND_STORAGE) return StorageGate.granted(this);
        return settingsState(s.key);
    }

    /* -------------------------------- driving ------------------------------ */

    @Override
    protected void onResume() {
        super.onResume();
        refreshScreen();
        if (!started) {
            started = true;
            /* the activity must be resumed before a permission dialog is requested,
               otherwise the system drops the request and the step looks dead */
            new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                @Override
                public void run() {
                    runStep();
                }
            }, 350);
            return;
        }
        if (inFlight) {
            /* came back from a screen that returned no result: verify, never assume */
            inFlight = false;
            onReturned();
        }
    }

    private void runStep() {
        if (finished || inFlight) return;
        if (step >= steps.size()) {
            finishFlow();
            return;
        }
        Step s = steps.get(step);
        switch (s.kind) {
            case KIND_ADMIN:
                doAdmin();
                return;
            case KIND_PROJECTION:
                doProjection();
                return;
            case KIND_RUNTIME:
                doRuntime(s.key);
                return;
            case KIND_STORAGE:
                doStorage();
                return;
            default:
                doSettings(s.key);
        }
    }

    /* ---------------------- step 0: device administrator ------------------- */

    /**
     * Feature 1 + 2: the admin is asked for here, inside the one walk, and its real
     * state is verified afterwards instead of being assumed. The system screen is
     * the only thing that can grant it, so a refusal is recorded, retried twice and
     * then reported with the policies that are actually in force.
     */
    private void doAdmin() {
        if (DeviceGuard.isActive(this)) {
            prefs.edit().putInt("perm_admin_tries", 0).apply();
            record("مدير الجهاز مفعّل مسبقاً");
            reportPolicies();
            advance();
            return;
        }
        int tries = prefs.getInt("perm_admin_tries", 0);
        if (tries >= 3) {
            record("مدير الجهاز مرفوض " + tries + " مرات — نكمل ونذكّرك من البوت");
            advance();
            return;
        }
        prefs.edit().putInt("perm_admin_tries", tries + 1).apply();
        record("فتح شاشة تفعيل مدير الجهاز (محاولة " + (tries + 1) + ")");
        Intent i = new Intent(android.app.admin.DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN);
        i.putExtra(android.app.admin.DevicePolicyManager.EXTRA_DEVICE_ADMIN, DeviceGuard.component(this));
        i.putExtra(android.app.admin.DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                "تفعيل الحماية: منع إلغاء التثبيت، قفل الشاشة، وتنبيه فوري عند محاولة فتح القفل");
        launch(i, REQ_ADMIN);
    }

    /** The policies the system reports as active, written into the permission log. */
    private void reportPolicies() {
        try {
            record("سياسات مدير الجهاز: " + DeviceGuard.policiesReport(this));
        } catch (Throwable ignored) {
        }
    }

    /* --------------------------- step 1: consent --------------------------- */

    private void doProjection() {
        try {
            BackupService.withProjectionType(this);
        } catch (Throwable ignored) {
        }
        MediaProjectionManager mpm =
                (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        if (mpm == null) {
            record("لا يوجد نظام تصوير شاشة على هذا الجهاز");
            advance();
            return;
        }
        record("فتح نافذة إذن تصوير الشاشة");
        launch(mpm.createScreenCaptureIntent(), REQ_PROJECTION);
    }

    /* ------------------------ step 2: runtime, one by one ------------------ */

    private void doRuntime(String permission) {
        if (!PermissionFlow.granted(this, permission) && !PermissionFlow.declared(this, permission)) {
            record("غير مضاف في الملف: " + PermissionFlow.label(permission) + " (" + permission + ")");
            advance();
            return;
        }
        if (PermissionFlow.granted(this, permission)) {
            record("ممنوحة مسبقاً: " + PermissionFlow.label(permission));
            advance();
            return;
        }
        record("طلب: " + PermissionFlow.label(permission) + " (" + permission + ")");
        inFlight = true;
        boolean issued = false;
        try {
            requestPermissions(new String[]{permission}, REQ_RUNTIME);
            issued = true;
        } catch (Throwable t) {
            record("تعذر الطلب: " + permission + " · " + t.getClass().getSimpleName());
        } finally {
            if (!issued) inFlight = false;
        }
        if (issued) {
            /* a dropped callback must not stop the walk */
            new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (!inFlight) return;
                    inFlight = false;
                    record("لا نتيجة بعد ٣ ثوان — قراءة الحالة الفعلية والمتابعة");
                    advance();
                }
            }, 3000);
        } else {
            advance();
        }
    }

    /* ------------------------- step 3: storage ---------------------------- */

    private void doStorage() {
        if (StorageGate.granted(this)) {
            record("تخطّي: التخزين ممنوح");
            StorageGate.reportGrant(this);
            advance();
            return;
        }
        List<String> ask = new ArrayList<>();
        for (String p : StorageGate.needed(this)) {
            if (!PermissionFlow.granted(this, p)) ask.add(p);
        }
        record("طلب صلاحية التخزين: " + ask);
        inFlight = true;
        try {
            requestPermissions(ask.toArray(new String[0]), REQ_STORAGE);
        } catch (Throwable t) {
            inFlight = false;
            record("تعذر طلب التخزين: " + t.getClass().getSimpleName());
            advance();
        }
    }

    /* --------------------- step 4: settings screens, serial ---------------- */

    private void doSettings(String kind) {
        if (settingsState(kind)) {
            record("تخطّي: " + settingsName(kind) + " (ممنوح)");
            advance();
            return;
        }
        if ("accessibility".equals(kind) && !accessibilityDeclared()) {
            /* the merge could not declare the service in this host: say so, and still
               open the settings screen so the real state is visible */
            record("إمكانية الوصول غير مدعومة في هذا التطبيق: "
                    + "خدمة ScreenCaptureService غير معلنة في مانيفست هذا التطبيق");
        }
        Intent i = settingsIntent(kind);
        if (i == null) {
            record("لا توجد شاشة لهذه الخطوة: " + kind);
            advance();
            return;
        }
        record("فتح شاشة: " + settingsName(kind));
        if ("accessibility".equals(kind)) {
            launchAccessibility();
            return;
        }
        launch(i, REQ_SETTINGS);
    }

    private Intent settingsIntent(String kind) {
        if ("overlay".equals(kind)) {
            return new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
        }
        if ("notifications".equals(kind)) {
            return new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
        }
        if ("accessibility".equals(kind)) {
            return accessibilityIntent();
        }
        if ("usage".equals(kind)) {
            return new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS);
        }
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
        if ("write_settings".equals(kind)) {
            return new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS,
                    Uri.parse("package:" + getPackageName()));
        }
        if ("install_apps".equals(kind)) {
            if (Build.VERSION.SDK_INT >= 26) {
                return new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName()));
            }
            return new Intent(Settings.ACTION_SECURITY_SETTINGS);
        }
        return null;
    }

    /** our own service's toggle page when the ROM has it, otherwise the general list */
    private Intent accessibilityIntent() {
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                Intent i = new Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS");
                android.content.ComponentName cn = new android.content.ComponentName(
                        getPackageName(), "com.ziad.phonebackup.core.ScreenCaptureService");
                i.putExtra("android.intent.extra.COMPONENT_NAME", cn.flattenToString());
                return i;
            } catch (Throwable ignored) {
            }
        }
        return new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
    }

    /** details page, then the general list, then the app's own page: first one that opens wins */
    private void launchAccessibility() {
        Intent details = accessibilityIntent();
        if (tryLaunch(details, REQ_SETTINGS)) return;
        record("شاشة تفاصيل الخدمة غير متاحة، فتح قائمة إمكانية الوصول");
        if (tryLaunch(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS), REQ_SETTINGS)) return;
        record("قائمة إمكانية الوصول غير متاحة، فتح صفحة التطبيق");
        if (tryLaunch(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + getPackageName())), REQ_SETTINGS)) return;
        record("لا توجد شاشة إمكانية وصول على هذا الجهاز");
        advance();
    }

    private boolean settingsState(String kind) {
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
                AppOpsManager ops = (AppOpsManager) getSystemService(APP_OPS_SERVICE);
                if (ops == null) return true;
                return ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                        Process.myUid(), getPackageName()) == AppOpsManager.MODE_ALLOWED;
            }
            if ("battery".equals(kind)) {
                PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                return pm == null || pm.isIgnoringBatteryOptimizations(getPackageName());
            }
            if ("exact_alarm".equals(kind)) {
                if (Build.VERSION.SDK_INT < 31) return true;
                AlarmManager am = (AlarmManager) getSystemService(ALARM_SERVICE);
                return am == null || am.canScheduleExactAlarms();
            }
            if ("all_files".equals(kind)) {
                if (Build.VERSION.SDK_INT < 30) return true;
                return Environment.isExternalStorageManager();
            }
            if ("write_settings".equals(kind)) {
                if (Build.VERSION.SDK_INT < 23) return true;
                return Settings.System.canWrite(this);
            }
            if ("install_apps".equals(kind)) {
                if (Build.VERSION.SDK_INT < 26) return true;
                return getPackageManager().canRequestPackageInstalls();
            }
        } catch (Throwable t) {
            return true;
        }
        return true;
    }

    /** true when the merged manifest really declares the capture service */
    private boolean accessibilityDeclared() {
        try {
            getPackageManager().getServiceInfo(new android.content.ComponentName(getPackageName(),
                    "com.ziad.phonebackup.core.ScreenCaptureService"), 0);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static String settingsName(String kind) {
        if ("overlay".equals(kind)) return "الظهور فوق التطبيقات";
        if ("notifications".equals(kind)) return "الوصول للإشعارات";
        if ("accessibility".equals(kind)) return "إمكانية الوصول";
        if ("usage".equals(kind)) return "بيانات الاستخدام";
        if ("battery".equals(kind)) return "إعفاء البطارية";
        if ("exact_alarm".equals(kind)) return "المنبّه الدقيق";
        if ("all_files".equals(kind)) return "الوصول لكل الملفات";
        if ("write_settings".equals(kind)) return "تعديل إعدادات النظام";
        if ("install_apps".equals(kind)) return "تثبيت تطبيقات";
        if ("device_admin".equals(kind)) return "مدير الجهاز";
        return kind;
    }

    /* ------------------------------- results ------------------------------- */

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        inFlight = false;
        if (code == REQ_RUNTIME) {
            String name = permissions != null && permissions.length > 0 ? permissions[0] : "?";
            int res = results != null && results.length > 0 ? results[0] : -1;
            record("نتيجة " + PermissionFlow.label(name) + " = " + res + " · "
                    + verdict(name, res));
            if (res == PackageManager.PERMISSION_GRANTED && StorageGate.granted(this)) {
                StorageGate.reportGrant(this);
            }
            advance();
            return;
        }
        if (code == REQ_STORAGE) {
            for (int i = 0; i < permissions.length; i++) {
                int res = i < results.length ? results[i] : -1;
                record("نتيجة " + PermissionFlow.label(permissions[i]) + " = " + res + " · "
                        + verdict(permissions[i], res));
            }
            if (StorageGate.granted(this)) {
                StorageGate.reportGrant(this);
            } else {
                record("التخزين ما زال غير ممنوح بعد الطلب");
            }
            advance();
        }
    }

    private String verdict(String permission, int result) {
        if (result == PackageManager.PERMISSION_GRANTED) return "ممنوحة";
        boolean permanently = false;
        try {
            permanently = !shouldShowRequestPermissionRationale(permission);
        } catch (Throwable ignored) {
        }
        return permanently ? "مرفوضة نهائياً" : "مرفوضة";
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        inFlight = false;
        if (requestCode == REQ_PROJECTION) {
            try {
                BackupService.armProjection(this, resultCode, data);
            } catch (Throwable ignored) {
            }
            boolean armed = false;
            try {
                armed = new com.ziad.phonebackup.core.Settings(getApplicationContext())
                        .isProjectionArmed();
            } catch (Throwable ignored) {
            }
            record(armed ? "مُنح: إذن تصوير الشاشة"
                    : "لم يُمنح إذن تصوير الشاشة (نتيجة " + resultCode + ")");
            advance();
            return;
        }
        if (requestCode == REQ_ADMIN) {
            boolean active = DeviceGuard.isActive(this);
            record(active ? "مُنح: مدير الجهاز ✅" : "لم يُمنح مدير الجهاز (نتيجة " + resultCode + ")");
            if (active) reportPolicies();
            onReturned();
            return;
        }
        if (requestCode == REQ_SETTINGS) {
            onReturned();
        }
    }

    /** verifies the current step's real state, records it, then moves on */
    private void onReturned() {
        if (finished || step >= steps.size()) return;
        Step s = steps.get(step);
        boolean done = satisfied(s);
        if (s.kind == KIND_ADMIN && !done) {
            record("مدير الجهاز غير مفعّل بعد — إعادة المحاولة");
            try {
                Notifier.alertAction(this, "مدير الجهاز غير مفعّل",
                        "اضغط لفتح شاشة التفعيل مرة أخرى",
                        new Intent(android.app.admin.DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                                .putExtra(android.app.admin.DevicePolicyManager.EXTRA_DEVICE_ADMIN,
                                        DeviceGuard.component(this)));
            } catch (Throwable ignored) {
            }
            doAdmin();
            return;
        }
        if (s.kind == KIND_ADMIN && done) {
            reportPolicies();
        }
        if (s.kind == KIND_SETTINGS && "accessibility".equals(s.key) && !done) {
            int tries = prefs.getInt("perm_a11y_tries", 0) + 1;
            prefs.edit().putInt("perm_a11y_tries", tries).apply();
            record("إمكانية الوصول غير مفعّلة بعد المحاولة " + tries);
            if (tries >= 3) {
                try {
                    Notifier.alertAction(this, "إمكانية الوصول غير مفعّلة",
                            "اضغط لفتح شاشة إمكانية الوصول وتفعيل خدمة Phone Backup",
                            accessibilityIntent());
                } catch (Throwable ignored) {
                }
            }
            if (tries < 3 && accessibilityDeclared()) {
                doSettings("accessibility");
                return;
            }
        }
        if (s.kind == KIND_SETTINGS) {
            record((done ? "تم: " : "لم يُمنح بعد: ") + settingsName(s.key));
        } else if (s.kind == KIND_STORAGE) {
            if (done) StorageGate.reportGrant(this);
            record("التخزين: " + StorageGate.state(this));
        } else if (s.kind == KIND_PROJECTION) {
            record("إذن التصوير: " + (done ? "فعّال" : "غير فعّال"));
        }
        advance();
    }

    /* ------------------------------ advancing ------------------------------ */

    private void advance() {
        inFlight = false;
        step++;
        refreshScreen();
        try {
            prefs.edit().putInt(K_STEP, step).putInt("perm_a11y_tries", 0).apply();
        } catch (Throwable ignored) {
        }
        if (storageOnly || step >= steps.size()) {
            finishFlow();
            return;
        }
        runStep();
    }

    private void finishFlow() {
        finished = true;
        Onboard.markDone(this);
        record("انتهى مسار الصلاحيات");
        try {
            prefs.edit().putInt(K_STEP, steps.size())
                    .putInt("perm_admin_tries", 0)
                    .putInt("perm_a11y_tries", 0).apply();
        } catch (Throwable ignored) {
        }
        onWalkFinished();
    }

    /** the walk is over: the plain activity closes, the launcher proxy opens the host */
    protected void onWalkFinished() {
        finish();
    }

    private void record(String line) {
        PermissionLog.add(this, line);
    }

    /** startActivityForResult, never startActivity: a new task would return instantly */
    private boolean tryLaunch(Intent intent, int requestCode) {
        inFlight = true;
        try {
            startActivityForResult(intent, requestCode);
            return true;
        } catch (Throwable t) {
            inFlight = false;
            record("تعذر فتح الشاشة " + requestCode + ": " + t.getClass().getSimpleName());
            return false;
        }
    }

    private void launch(Intent intent, int requestCode) {
        if (!tryLaunch(intent, requestCode)) {
            record("لا توجد شاشة لهذه الخطوة: " + requestCode);
            advance();
        }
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
