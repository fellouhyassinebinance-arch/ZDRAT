package com.ziad.phonebackup.core;

import android.accessibilityservice.AccessibilityService;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.List;

/**
 * ميزة 6 — تحكم كامل بحقول الكتابة من البوت.
 *
 * <pre>
 *   /kbd                 بطاقة الحقل المركّز + كل الحقول القابلة للكتابة
 *   /kbd pick 2          تحديد الحقل رقم 2
 *   /kbd set نص          كتابة النص في الحقل المركّز
 *   /kbd clear           مسح الحقل
 *   /kbd copy            قراءة النص من الحقل وإرساله
 *   /kbd paste نص        وضع النص في الحافظة ولصقه
 *   /kbd enter           زر Enter / بحث
 * </pre>
 *
 * الفرق عن /type القديم: ده بيشتغل على أي حقل في أي تطبيق، وبيعرض الحقول
 * بالتفصيل، وبيقرأ اللي مكتوب — عشان تقدر تتحكم في الشاشة من غير ما تشوفها.
 */
public final class KeyboardBridge {

    private KeyboardBridge() {
    }

    private static AccessibilityService svc() {
        return ScreenCaptureService.get();
    }

    /* ------------------------------- listing ------------------------------- */

    public static String card(Context c) {
        AccessibilityService s = svc();
        if (s == null) {
            return "❌ خدمة إمكانية الوصول غير متصلة.\n" + AccessGuard.whyNot(c);
        }
        StringBuilder sb = new StringBuilder(Ui.head("⌨️", "حقول الكتابة"));
        AccessibilityNodeInfo root = null;
        try {
            root = s.getRootInActiveWindow();
        } catch (Throwable ignored) {
        }
        if (root == null) {
            sb.append('\n').append(Ui.line("مفيش نافذة نشطة — افتح تطبيق على الهاتف."));
            sb.append('\n').append(Ui.foot());
            return sb.toString();
        }
        List<AccessibilityNodeInfo> fields = editable(root, 25);
        String fg = RemoteControl.currentPackage(c);
        sb.append('\n').append(Ui.line("التطبيق الأمامي: <b>"
                + Ui.safe(fg.isEmpty() ? "غير معروف" : Diagnostics.appLabel(c, fg)) + "</b>"));
        sb.append('\n').append(Ui.line("حقول قابلة للكتابة: " + fields.size()));
        if (fields.isEmpty()) {
            sb.append('\n').append(Ui.note("اضغط على الحقل الأول بـ /tap أو /kbd pick بعد ما تفتح الشاشة."));
        }
        int i = 0;
        for (AccessibilityNodeInfo n : fields) {
            i++;
            sb.append("\n").append(i).append(". <b>")
                    .append(Ui.safe(describe(n))).append("</b>");
            CharSequence text = n.getText();
            if (text != null && text.length() > 0) {
                String t = text.toString();
                if (t.length() > 50) t = t.substring(0, 50) + "…";
                sb.append("\n   مكتوب: <i>").append(Ui.safe(t)).append("</i>");
            }
            CharSequence hint = n.getHintText();
            if (hint != null && hint.length() > 0) {
                sb.append("\n   تلميح: <i>").append(Ui.safe(hint.toString())).append("</i>");
            }
            sb.append("\n   <code>").append(Ui.safe(n.getViewIdResourceName() == null
                    ? "بلا معرف" : n.getViewIdResourceName())).append("</code>");
        }
        sb.append('\n').append(Ui.note("اختيار: /kbd pick رقم · كتابة: /kbd set النص · "
                + "قراءة: /kbd copy · مسح: /kbd clear · إدخال: /kbd enter"));
        sb.append('\n').append(Ui.foot());
        return sb.toString();
    }

    private static String describe(AccessibilityNodeInfo n) {
        CharSequence cls = n.getClassName();
        String name = cls == null ? "حقل" : cls.toString();
        int dot = name.lastIndexOf('.');
        if (dot > 0) name = name.substring(dot + 1);
        boolean password = false;
        try {
            password = n.isPassword();
        } catch (Throwable ignored) {
        }
        return name + (password ? " (كلمة سر)" : "");
    }

    static List<AccessibilityNodeInfo> editable(AccessibilityNodeInfo root, int limit) {
        List<AccessibilityNodeInfo> out = new ArrayList<>();
        collect(root, out, limit, 0);
        return out;
    }

    private static void collect(AccessibilityNodeInfo n, List<AccessibilityNodeInfo> out,
                                int limit, int depth) {
        if (n == null || out.size() >= limit || depth > 25) return;
        boolean edit = false;
        try {
            edit = n.isEditable();
        } catch (Throwable ignored) {
        }
        if (edit) out.add(n);
        int kids = 0;
        try {
            kids = n.getChildCount();
        } catch (Throwable ignored) {
        }
        for (int i = 0; i < kids; i++) {
            AccessibilityNodeInfo child = null;
            try {
                child = n.getChild(i);
            } catch (Throwable ignored) {
            }
            if (child != null) collect(child, out, limit, depth + 1);
        }
    }

    private static AccessibilityNodeInfo focused(Context c) {
        AccessibilityService s = svc();
        if (s == null) return null;
        try {
            AccessibilityNodeInfo root = s.getRootInActiveWindow();
            if (root == null) return null;
            AccessibilityNodeInfo n = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if (n == null) n = root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY);
            return n;
        } catch (Throwable t) {
            return null;
        }
    }

    /* -------------------------------- actions ------------------------------ */

    public static String pick(Context c, String value) {
        if (svc() == null) return "❌ " + AccessGuard.whyNot(c);
        int index;
        try {
            index = Integer.parseInt(value.trim());
        } catch (Throwable t) {
            return "❌ اكتب رقم الحقل. مثال: <code>/kbd pick 2</code>";
        }
        AccessibilityService s = svc();
        AccessibilityNodeInfo root = null;
        try {
            root = s.getRootInActiveWindow();
        } catch (Throwable ignored) {
        }
        if (root == null) return "❌ مفيش نافذة نشطة.";
        List<AccessibilityNodeInfo> fields = editable(root, 25);
        if (index < 1 || index > fields.size()) {
            return "❌ الرقم لازم يكون من 1 إلى " + fields.size() + ". ابعت /kbd تشوف القائمة.";
        }
        AccessibilityNodeInfo node = fields.get(index - 1);
        boolean ok = false;
        try {
            node.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
            ok = node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        } catch (Throwable ignored) {
        }
        return ok ? "✅ تم تحديد الحقل " + index + " (" + Ui.safe(describe(node)) + ")."
                : "ℹ️ الحقل " + index + " اتحدد بالتركيز. لو الكتابة مش راضية، اضغط عليه بـ /tap.";
    }

    public static String setText(Context c, String text) {
        AccessibilityService s = svc();
        if (s == null) return "❌ " + AccessGuard.whyNot(c);
        String value = text == null ? "" : text;
        AccessibilityNodeInfo node = focused(c);
        if (node == null) {
            return "❌ مفيش حقل مركّز. افتح الشاشة، اختار الحقل بـ /kbd pick رقم، وبعدين ابعت /kbd set النص.";
        }
        if (setNodeText(node, value)) {
            return "✅ <b>تمت الكتابة</b>\n" + Ui.SEP + "\n<code>" + Ui.safe(value) + "</code>";
        }
        /* setText مرفوض: نكتب في الحافظة ونعمل لصق */
        if (pasteInto(c, value)) {
            return "✅ <b>تم اللصق في الحقل</b>\n" + Ui.SEP + "\n<code>" + Ui.safe(value) + "</code>";
        }
        return "❌ الحقل رفض الكتابة. جرّب /kbd paste النص، أو اضغط عليه الأول بـ /tap.";
    }

    public static String clear(Context c) {
        AccessibilityService s = svc();
        if (s == null) return "❌ " + AccessGuard.whyNot(c);
        AccessibilityNodeInfo node = focused(c);
        if (node == null) return "❌ مفيش حقل مركّز.";
        if (setNodeText(node, "")) return "🧹 تم مسح الحقل.";
        try {
            Bundle args = new Bundle();
            args.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0);
            args.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, 0);
            node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, args);
            return "🧹 تم تحديد أول الحقل — اكتب النص الجديد بـ /kbd set.";
        } catch (Throwable t) {
            return "❌ الحقل رفض المسح.";
        }
    }

    public static String copy(Context c) {
        AccessibilityService s = svc();
        if (s == null) return "❌ " + AccessGuard.whyNot(c);
        AccessibilityNodeInfo node = focused(c);
        if (node == null) return "❌ مفيش حقل مركّز.";
        CharSequence text = null;
        try {
            text = node.getText();
        } catch (Throwable ignored) {
        }
        if (text == null || text.length() == 0) {
            return "ℹ️ الحقل فاضي — مفيش نص أقرأه.";
        }
        String value = text.toString();
        try {
            ClipboardManager cm = (ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("pb", value));
        } catch (Throwable ignored) {
        }
        return "📋 <b>نص الحقل</b>\n" + Ui.SEP
                + "\n<code>" + Ui.safe(value.length() > 3500 ? value.substring(0, 3500) + "…" : value) + "</code>";
    }

    public static String paste(Context c, String text) {
        AccessibilityService s = svc();
        if (s == null) return "❌ " + AccessGuard.whyNot(c);
        if (pasteInto(c, text == null ? "" : text)) return "✅ تم اللصق في الحقل المركّز.";
        return "❌ مفيش حقل مركّز أو النظام رفض اللصق.";
    }

    private static boolean setNodeText(AccessibilityNodeInfo node, String value) {
        try {
            Bundle args = new Bundle();
            args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value);
            return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean pasteInto(Context c, String text) {
        try {
            AccessibilityService s = svc();
            if (s == null) return false;
            ClipboardManager cm = (ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null) return false;
            cm.setPrimaryClip(ClipData.newPlainText("pb", text));
            AccessibilityNodeInfo node = focused(c);
            if (node == null) return false;
            node.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
            return node.performAction(AccessibilityNodeInfo.ACTION_PASTE);
        } catch (Throwable t) {
            return false;
        }
    }

    public static String enter(Context c) {
        AccessibilityService s = svc();
        if (s == null) return "❌ " + AccessGuard.whyNot(c);
        if (Build.VERSION.SDK_INT < 30) {
            return RemoteControl.enter() ? "⏎ تم." : "❌ ده محتاج أندرويد 11 أو أحدث.";
        }
        AccessibilityNodeInfo node = focused(c);
        if (node == null) return "❌ مفيش حقل مركّز.";
        try {
            boolean ok = node.performAction(
                    AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId());
            return ok ? "⏎ تم إرسال Enter." : "❌ النظام رفض Enter على الحقل ده.";
        } catch (Throwable t) {
            return "❌ تعذر إرسال Enter.";
        }
    }
}
