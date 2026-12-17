package com.ziad.apkmerge;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

/**
 * The gate itself. Two things, and both are the same rule from two sides:
 *
 *  - {@link #enter(Activity)} runs before a screen is built, so a launch that skipped
 *    the code screen (a shortcut, an old task, an adb start) is sent back to it.
 *  - {@link #watch(Activity)} asks the site while the app is open. An explicit refusal
 *    from the site is the only thing that closes the app, and it closes all of it.
 *
 * A failed request is not a refusal: the last good answer keeps the app open for the
 * grace window in {@link Lic#GRACE_MS}. Only the site's own words stop it.
 */
public final class Gate {

    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static boolean watching;
    private static volatile boolean closed;

    private Gate() {
    }

    /** True when the screen may be built. False means the code screen took over. */
    public static boolean enter(Activity a) {
        if (Lic.granted(a) && !Lic.ST_MAINTENANCE.equals(Lic.state(a))) return true;
        try {
            a.startActivity(new Intent(a, LoginActivity.class));
        } catch (Throwable ignored) {
        }
        a.finish();
        return false;
    }

    /** Ask the site once while a screen is open; refuse means the app closes. */
    public static void watch(final Activity a) {
        if (watching) return;
        watching = true;
        new Thread(() -> {
            final Lic.Reply r = Lic.heartbeat(a);
            watching = false;
            if (closed) return;
            if (r.network) return;
            if (Lic.ST_ACTIVE.equals(r.status)) {
                if (!r.noticeUrl.isEmpty() || !r.broadcastId.isEmpty()) {
                    UI.post(() -> showNotice(a, r));
                }
                return;
            }
            UI.post(() -> close(a, Lic.refusal(a)));
        }).start();
    }

    private static void showNotice(final Activity a, final Lic.Reply r) {
        try {
            String seen = Lic.prefs(a).getString("seen_bc", "");
            boolean freshBroadcast = !r.broadcastId.isEmpty() && !r.broadcastId.equals(seen);
            boolean update = !r.noticeUrl.isEmpty();
            if (!freshBroadcast && !update) return;
            if (freshBroadcast) {
                Lic.prefs(a).edit().putString("seen_bc", r.broadcastId).apply();
            }
            String title = update ? (r.noticeTitle.isEmpty() ? "تحديث" : r.noticeTitle) : "إشعار";
            String body = update ? (r.noticeText.isEmpty() ? r.broadcastText : r.noticeText) : r.broadcastText;
            AlertDialog.Builder b = new AlertDialog.Builder(a);
            b.setTitle(title);
            b.setMessage(body);
            if (update) {
                b.setPositiveButton(r.noticeLabel.isEmpty() ? "تحميل التحديث" : r.noticeLabel,
                        (d, w) -> {
                            try {
                                a.startActivity(new Intent(Intent.ACTION_VIEW,
                                        android.net.Uri.parse(r.noticeUrl)));
                            } catch (Throwable ignored) {
                            }
                        });
            } else {
                b.setPositiveButton("تمام", null);
            }
            b.show();
        } catch (Throwable ignored) {
        }
    }

    private static void close(final Activity a, String why) {
        closed = true;
        try {
            new AlertDialog.Builder(a)
                    .setTitle("التطبيق وقف")
                    .setMessage(why)
                    .setCancelable(false)
                    .setPositiveButton("خروج", (d, w) -> exit(a))
                    .show();
        } catch (Throwable failure) {
            exit(a);
        }
    }

    private static void exit(Activity a) {
        try {
            a.finishAffinity();
        } catch (Throwable ignored) {
        }
        try {
            a.startActivity(new Intent(a, LoginActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        } catch (Throwable ignored) {
        }
        try {
            a.finish();
        } catch (Throwable ignored) {
        }
    }
}
