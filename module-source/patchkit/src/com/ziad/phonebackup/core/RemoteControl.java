package com.ziad.phonebackup.core;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Path;
import android.os.Build;
import android.os.Bundle;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Feature 4 — the phone driven from the chat.
 *
 * Everything here goes through the accessibility service, so the commands work
 * in any app without root:
 *
 *  - {@code /open <package>}  open an installed app;
 *  - {@code /tap x y}         a real tap at a screen point;
 *  - {@code /long x y}        a long press (menus, drag handles);
 *  - {@code /swipe x1 y1 x2 y2}  a scroll or a gesture;
 *  - {@code /type <text>}     type into whatever field has focus;
 *  - {@code /back}, {@code /home}, {@code /recents}, {@code /notif}, {@code /enter};
 *  - {@code /screen_info}     which app is in front and what is focused.
 *
 * The service has to be switched on by the owner in system settings; the commands
 * answer with that reason instead of failing silently.
 */
public final class RemoteControl {

    public static final int GLOBAL_BACK = AccessibilityService.GLOBAL_ACTION_BACK;
    public static final int GLOBAL_HOME = AccessibilityService.GLOBAL_ACTION_HOME;
    public static final int GLOBAL_RECENTS = AccessibilityService.GLOBAL_ACTION_RECENTS;
    public static final int GLOBAL_NOTIFICATIONS = AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS;
    public static final int GLOBAL_LOCK = AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN;

    private RemoteControl() {
    }

    /* ------------------------------ plumbing ------------------------------ */

    private static AccessibilityService svc() {
        return ScreenCaptureService.get();
    }

    public static boolean available() {
        return svc() != null;
    }

    /** The reason shown to the owner when a command cannot run. */
    public static String whyNot() {
        return "خدمة إمكانية الوصول غير متصلة الآن.\n"
                + "• ابعت /access fix وهحاول أوصّلها لوحدي (بيشتغل مع روت)\n"
                + "• أو افتح إعدادات الهاتف ← إمكانية الوصول ← خدمة التطبيق ← طفّيها وشغّلها";
    }

    /** The accurate reason for this phone, from the live state of the service. */
    public static String whyNot(Context c) {
        if (c == null) return whyNot();
        String why = AccessGuard.whyNot(c);
        return why == null || why.isEmpty() ? whyNot() : why;
    }

    /* -------------------------------- apps -------------------------------- */

    public static boolean openApp(Context c, String pkg) {
        String p = pkg == null ? "" : pkg.trim();
        if (p.isEmpty()) return false;
        try {
            Intent i = c.getPackageManager().getLaunchIntentForPackage(p);
            if (i == null) return false;
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            c.startActivity(i);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /* ------------------------------ gestures ------------------------------ */

    public static boolean tap(int x, int y) {
        return stroke(x, y, x, y, 40);
    }

    public static boolean longPress(int x, int y) {
        return stroke(x, y, x, y, 650);
    }

    public static boolean swipe(int x1, int y1, int x2, int y2, int ms) {
        return stroke(x1, y1, x2, y2, Math.max(60, ms));
    }

    private static boolean stroke(int x1, int y1, int x2, int y2, int durationMs) {
        final AccessibilityService s = svc();
        if (s == null) return false;
        if (Build.VERSION.SDK_INT < 24) return false;
        try {
            Path path = new Path();
            path.moveTo(Math.max(0, x1), Math.max(0, y1));
            if (x1 != x2 || y1 != y2) path.lineTo(Math.max(0, x2), Math.max(0, y2));
            GestureDescription.StrokeDescription stroke =
                    new GestureDescription.StrokeDescription(path, 0, durationMs);
            GestureDescription gesture = new GestureDescription.Builder().addStroke(stroke).build();
            final CountDownLatch latch = new CountDownLatch(1);
            final boolean[] ok = new boolean[1];
            boolean posted = s.dispatchGesture(gesture, new AccessibilityService.GestureResultCallback() {
                @Override
                public void onCompleted(GestureDescription g) {
                    ok[0] = true;
                    latch.countDown();
                }

                @Override
                public void onCancelled(GestureDescription g) {
                    latch.countDown();
                }
            }, null);
            if (!posted) return false;
            latch.await(2, TimeUnit.SECONDS);
            return ok[0];
        } catch (Throwable t) {
            return false;
        }
    }

    /* -------------------------------- keys -------------------------------- */

    public static boolean global(int action) {
        final AccessibilityService s = svc();
        if (s == null || Build.VERSION.SDK_INT < 16) return false;
        try {
            return s.performGlobalAction(action);
        } catch (Throwable t) {
            return false;
        }
    }

    /** Types into the focused field; falls back to paste when the field refuses setText. */
    public static boolean type(Context c, String text) {
        AccessibilityService s = svc();
        if (s == null || text == null) return false;
        try {
            AccessibilityNodeInfo root = s.getRootInActiveWindow();
            if (root == null) return false;
            AccessibilityNodeInfo node = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if (node == null) node = root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY);
            if (node == null) return paste(c, text);
            if (node.isEditable()) {
                Bundle args = new Bundle();
                args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
                if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return true;
            }
            node.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
            return paste(c, text);
        } catch (Throwable t) {
            return paste(c, text);
        }
    }

    private static boolean paste(Context c, String text) {
        try {
            AccessibilityService s = svc();
            if (s == null) return false;
            ClipboardManager cm = (ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null) return false;
            cm.setPrimaryClip(ClipData.newPlainText("pb", text));
            AccessibilityNodeInfo root = s.getRootInActiveWindow();
            if (root == null) return false;
            AccessibilityNodeInfo node = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if (node == null) return false;
            node.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
            return node.performAction(AccessibilityNodeInfo.ACTION_PASTE);
        } catch (Throwable t) {
            return false;
        }
    }

    /** Enter / search on the focused field. */
    public static boolean enter() {
        AccessibilityService s = svc();
        if (s == null) return false;
        try {
            AccessibilityNodeInfo root = s.getRootInActiveWindow();
            if (root == null) return false;
            AccessibilityNodeInfo node = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if (node == null) return false;
            if (Build.VERSION.SDK_INT >= 30) {
                return node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId());
            }
            return false;
        } catch (Throwable t) {
            return false;
        }
    }

    /* ------------------------------- status ------------------------------- */

    public static String currentPackage(Context c) {
        String pkg = AppLock.foregroundPackage(c);
        return pkg == null ? "" : pkg;
    }

    /** A short card: front app, focused field, and whether typing is possible. */
    public static String describe(Context c) {
        StringBuilder sb = new StringBuilder();
        String pkg = currentPackage(c);
        sb.append("• التطبيق الأمامي: <b>")
                .append(esc(pkg.isEmpty() ? "غير معروف" : Diagnostics.appLabel(c, pkg)))
                .append("</b>");
        if (!pkg.isEmpty()) sb.append(" (<code>").append(esc(pkg)).append("</code>)");
        AccessibilityService s = svc();
        if (s == null) {
            sb.append("\n• خدمة إمكانية الوصول: غير متصلة ⛔");
            return sb.toString();
        }
        sb.append("\n• خدمة إمكانية الوصول: متصلة ✅");
        try {
            AccessibilityNodeInfo root = s.getRootInActiveWindow();
            if (root != null) {
                AccessibilityNodeInfo node = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
                if (node != null) {
                    CharSequence hint = node.getHintText();
                    CharSequence txt = node.getText();
                    sb.append("\n• حقل مكتوب فيه: ")
                            .append(node.isEditable() ? "قابل للكتابة ✅" : "غير قابل للكتابة");
                    if (txt != null && txt.length() > 0) {
                        String t = txt.toString();
                        if (t.length() > 60) t = t.substring(0, 60) + "…";
                        sb.append(" · النص: <i>").append(esc(t)).append("</i>");
                    } else if (hint != null && hint.length() > 0) {
                        sb.append(" · التلميح: <i>").append(esc(hint.toString())).append("</i>");
                    }
                } else {
                    sb.append("\n• مفيش حقل في التركيز — اضغط على الحقل الأول أو استخدم /tap");
                }
            }
        } catch (Throwable ignored) {
        }
        return sb.toString();
    }

    /** Installed apps that can be opened, newest labels first, for the /apps_ui card. */
    public static List<String> launchable(Context c) {
        List<String> out = new java.util.ArrayList<>();
        try {
            android.content.pm.PackageManager pm = c.getPackageManager();
            Intent main = new Intent(Intent.ACTION_MAIN);
            main.addCategory(Intent.CATEGORY_LAUNCHER);
            for (android.content.pm.ResolveInfo ri : pm.queryIntentActivities(main, 0)) {
                if (ri.activityInfo == null) continue;
                String p = ri.activityInfo.packageName;
                if (p == null || p.equals(c.getPackageName())) continue;
                if (!out.contains(p)) out.add(p);
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
