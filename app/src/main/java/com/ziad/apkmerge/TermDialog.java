package com.ziad.apkmerge;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.drawable.ColorDrawable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.TextView;

/**
 * The app's dialog chrome: a terminal panel instead of the system dialog.
 *
 * It is a plain two-button confirm box. The words, the buttons and the order of
 * every dialog in this app are unchanged from the system AlertDialog it replaces;
 * only the frame and the typeface are new.
 */
public final class TermDialog {

    private TermDialog() {
    }

    /**
     * @param negative may be null for a single-button box
     */
    public static void show(final Activity activity, String title, String message,
                            String positive, final Runnable onPositive,
                            String negative, final Runnable onNegative) {
        if (activity == null || activity.isFinishing()) return;

        final Dialog d = new Dialog(activity, R.style.DialogTheme);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        View v = LayoutInflater.from(activity).inflate(R.layout.dialog_term, null, false);

        TextView tag = v.findViewById(R.id.dlg_tag);
        TextView titleView = v.findViewById(R.id.dlg_title);
        TextView msgView = v.findViewById(R.id.dlg_msg);
        TermButton pos = v.findViewById(R.id.dlg_pos);
        TermButton neg = v.findViewById(R.id.dlg_neg);

        if (title == null || title.trim().isEmpty()) {
            titleView.setVisibility(View.GONE);
            if (tag != null) tag.setText("// CONFIRM");
        } else {
            titleView.setText(title);
        }
        msgView.setText(message == null ? "" : message);
        ArabicFace.apply(titleView, title);
        ArabicFace.apply(msgView, message);

        pos.setText(positive);
        ArabicFace.apply(pos, positive);
        pos.setOnClickListener(x -> {
            d.dismiss();
            if (onPositive != null) onPositive.run();
        });

        if (negative == null) {
            neg.setVisibility(View.GONE);
        } else {
            neg.setText(negative);
            ArabicFace.apply(neg, negative);
            neg.setOnClickListener(x -> {
                d.dismiss();
                if (onNegative != null) onNegative.run();
            });
        }

        d.setContentView(v);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(0x00000000));
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        d.show();
        if (w != null) {
            int width = (int) (activity.getResources().getDisplayMetrics().widthPixels * 0.92f);
            w.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }
}
