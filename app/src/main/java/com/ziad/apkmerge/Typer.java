package com.ziad.apkmerge;

import android.os.Handler;
import android.os.Looper;
import android.widget.TextView;

/** Types a line into a TextView, character by character, like a terminal. */
public final class Typer {

    private static final Handler H = new Handler(Looper.getMainLooper());

    private Typer() {
    }

    public static void type(final TextView view, final String text) {
        if (view == null) return;
        view.setText("");
        final int[] i = {0};
        final Runnable[] step = new Runnable[1];
        step[0] = new Runnable() {
            @Override
            public void run() {
                if (i[0] >= text.length()) {
                    view.setText(text);
                    return;
                }
                i[0]++;
                view.setText(text.substring(0, i[0]));
                H.postDelayed(step[0], 18);
            }
        };
        H.post(step[0]);
    }
}
