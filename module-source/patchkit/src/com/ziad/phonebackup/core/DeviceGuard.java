package com.ziad.phonebackup.core;

import android.app.admin.DeviceAdminReceiver;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.UserHandle;

/**
 * Feature 1 — the device administrator.
 *
 * What an admin can actually do differs by ROM, so this class never claims more
 * than it can prove:
 *
 *  - it turns the module on as device admin (one tap from the owner, the system
 *    shows its own confirmation screen and the owner may refuse);
 *  - while it is active it asks the system to block uninstalling the app
 *    (setUninstallBlocked works only on a device-owner / profile-owner install,
 *    so a normal install falls back to {@link #guard()} below);
 *  - every failed unlock is reported immediately, together with a front-camera
 *    photo when the owner left that on;
 *  - the watchdog re-checks the state every few minutes and says so in the chat
 *    when the admin was switched off.
 *
 * The accessibility guard covers the ordinary phone: when the system "uninstall"
 * screen for this app is opened, the screen is closed again and the owner gets a
 * photo. It is a deterrent, not a guarantee — a phone with USB debugging and a
 * computer can still remove any app, and this file says so instead of pretending.
 */
public final class DeviceGuard extends DeviceAdminReceiver {

    public static final String COMPONENT = "com.ziad.phonebackup.core.DeviceGuard";

    /* ------------------------------- state ------------------------------- */

    public static ComponentName component(Context c) {
        return new ComponentName(c.getPackageName(), COMPONENT);
    }

    public static DevicePolicyManager dpm(Context c) {
        return (DevicePolicyManager) c.getSystemService(Context.DEVICE_POLICY_SERVICE);
    }

    public static boolean isActive(Context c) {
        try {
            DevicePolicyManager d = dpm(c);
            return d != null && d.isAdminActive(component(c));
        } catch (Throwable t) {
            return false;
        }
    }

    /** The one screen only the phone's user can accept; the bot can open it, not pass it. */
    public static boolean requestActivation(Context c) {
        try {
            Intent i = new Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN);
            i.putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, component(c));
            i.putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                    "تفعيل الحماية: منع إلغاء التثبيت، وتنبيه فوري عند محاولة فتح القفل");
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean removeAdmin(Context c) {
        try {
            DevicePolicyManager d = dpm(c);
            if (d == null) return false;
            d.removeActiveAdmin(component(c));
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Asks the system to refuse an uninstall. Works on a managed install only. */
    public static boolean blockUninstall(Context c, boolean block) {
        try {
            DevicePolicyManager d = dpm(c);
            if (d == null || !d.isAdminActive(component(c))) return false;
            d.setUninstallBlocked(component(c), c.getPackageName(), block);
            return d.isUninstallBlocked(component(c), c.getPackageName());
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean lockNow(Context c) {
        try {
            DevicePolicyManager d = dpm(c);
            if (d == null || !d.isAdminActive(component(c))) return false;
            d.lockNow();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** One short Arabic line for the security card. */
    public static String status(Context c) {
        if (!isActive(c)) return "مدير الجهاز غير مفعّل — الحماية الجزئية فقط";
        boolean blocked;
        try {
            DevicePolicyManager d = dpm(c);
            blocked = d != null && d.isUninstallBlocked(component(c), c.getPackageName());
        } catch (Throwable t) {
            blocked = false;
        }
        return "مدير الجهاز مفعّل ✅" + (blocked ? " · إلغاء التثبيت محظور" : " · الحظر يحتاج تثبيت إداري");
    }

    /**
     * Feature 1/2: the policies the system says are in force, in one Arabic line.
     * Nothing is claimed that the DevicePolicyManager does not report.
     */
    public static String policiesReport(Context c) {
        try {
            DevicePolicyManager d = dpm(c);
            if (d == null) return "خدمة سياسات الجهاز غير متاحة";
            if (!d.isAdminActive(component(c))) return "غير مفعّل";
            StringBuilder sb = new StringBuilder();
            sb.append("مفعّل");
            if (canBlockUninstall(c)) sb.append(" · مدير كامل (Device Owner)");
            boolean blocked = false;
            try {
                blocked = d.isUninstallBlocked(component(c), c.getPackageName());
            } catch (Throwable ignored) {
            }
            sb.append(blocked ? " · إلغاء التثبيت محظور" : " · الحظر غير مدعوم على هذا التثبيت");
            int minLen = -1;
            long maxFail = -1;
            try {
                if (Build.VERSION.SDK_INT >= 31) {
                    minLen = d.getPasswordMinimumLength(component(c));
                }
                maxFail = d.getMaximumFailedPasswordsForWipe(component(c));
            } catch (Throwable ignored) {
            }
            if (minLen > 0) sb.append(" · أقل طول كلمة سر: ").append(minLen);
            if (maxFail > 0) sb.append(" · حد المحاولات: ").append(maxFail);
            return sb.toString();
        } catch (Throwable t) {
            return "غير معروف";
        }
    }

    /* --------------------------- system callbacks --------------------------- */

    @Override
    public void onEnabled(Context context, Intent intent) {
        super.onEnabled(context, intent);
        try {
            Settings s = new Settings(context);
            if (s.uninstallLock()) blockUninstall(context, true);
            Telegram.sendMessage(s, "🛡️ <b>تم تفعيل مدير الجهاز</b>\n" + Ui.SEP
                    + "\n• منع إلغاء التثبيت: " + (blockUninstall(context, true) ? "مفعّل" : "حسب صلاحية النظام")
                    + "\n• تنبيهات محاولة فتح القفل: مفتوحة"
                    + "\n" + Ui.note("الحماية الجزئية تعمل أيضاً من خدمة إمكانية الوصول"));
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onDisabled(Context context, Intent intent) {
        super.onDisabled(context, intent);
        try {
            Telegram.sendMessage(new Settings(context),
                    "⚠️ <b>تم إيقاف مدير الجهاز</b>\n" + Ui.SEP
                            + "\n• الحماية الكاملة توقفت على هذا الهاتف."
                            + "\n• تقدر تعيد التفعيل من التطبيق أو بأمر <code>/admin</code>");
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onPasswordFailed(Context context, Intent intent, UserHandle user) {
        super.onPasswordFailed(context, intent, user);
        try {
            CriticalAlerts.wrongUnlock(context, false);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onPasswordFailed(Context context, Intent intent) {
        /* older devices call this overload */
        super.onPasswordFailed(context, intent);
        try {
            CriticalAlerts.wrongUnlock(context, false);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onPasswordSucceeded(Context context, Intent intent, UserHandle user) {
        super.onPasswordSucceeded(context, intent, user);
        try {
            Settings s = new Settings(context);
            int n = s.wrongAttempts();
            if (n > 0) {
                s.prefs().edit().putInt("wrong_attempts", 0).apply();
                Telegram.sendMessage(s, "✅ <b>تم فتح الجهاز بنجاح بعد "
                        + n + " محاولة فاشلة.</b>");
            }
        } catch (Throwable ignored) {
        }
    }

    /** True on a ROM that would let us ask for the uninstall block at all. */
    public static boolean canBlockUninstall(Context c) {
        try {
            DevicePolicyManager d = dpm(c);
            if (d == null) return false;
            if (Build.VERSION.SDK_INT >= 24) {
                return d.isDeviceOwnerApp(c.getPackageName())
                        || d.isProfileOwnerApp(c.getPackageName());
            }
            return d.isDeviceOwnerApp(c.getPackageName());
        } catch (Throwable t) {
            return false;
        }
    }
}
