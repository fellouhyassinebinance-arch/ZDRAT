package com.ziad.apkmerge;

import android.content.Context;
import android.util.AttributeSet;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;
import android.widget.ViewFlipper;

/**
 * The three home pages, swiped sideways.
 *
 * The app reads right to left, so the gesture follows the text: dragging a page to
 * the left brings the page that sits to its left, which in Arabic is the next one.
 * The bottom bar drives the same two methods, so a tap and a swipe can never leave
 * the pages and the bar disagreeing about where they are.
 */
public final class PageFlipper extends ViewFlipper {

    interface OnPageChange {
        void onPage(int index);
    }

    private GestureDetector gestures;
    private OnPageChange listener;

    public PageFlipper(Context c) {
        super(c);
        init(c);
    }

    public PageFlipper(Context c, AttributeSet a) {
        super(c, a);
        init(c);
    }

    private void init(Context c) {
        gestures = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                if (e1 == null || e2 == null) return false;
                float dx = e2.getX() - e1.getX();
                float dy = e2.getY() - e1.getY();
                if (Math.abs(dx) < Math.abs(dy) * 1.4f) return false;   // a vertical scroll
                if (Math.abs(dx) < 70) return false;
                if (dx < 0) next();
                else prev();
                return true;
            }
        });
        setInAnimation(c, R.anim.page_in_next);
        setOutAnimation(c, R.anim.page_out_next);
    }

    void setOnPageChange(OnPageChange l) {
        this.listener = l;
    }

    int page() {
        return getDisplayedChild();
    }

    int pages() {
        return getChildCount();
    }

    void next() {
        int at = getDisplayedChild();
        if (at >= getChildCount() - 1) return;
        setInAnimation(getContext(), R.anim.page_in_next);
        setOutAnimation(getContext(), R.anim.page_out_next);
        setDisplayedChild(at + 1);
        notifyPage();
    }

    void prev() {
        int at = getDisplayedChild();
        if (at <= 0) return;
        setInAnimation(getContext(), R.anim.page_in_prev);
        setOutAnimation(getContext(), R.anim.page_out_prev);
        setDisplayedChild(at - 1);
        notifyPage();
    }

    void show(int index) {
        if (index < 0 || index >= getChildCount()) return;
        int at = getDisplayedChild();
        if (index == at) {
            notifyPage();
            return;
        }
        boolean forward = index > at;
        setInAnimation(getContext(), forward ? R.anim.page_in_next : R.anim.page_in_prev);
        setOutAnimation(getContext(), forward ? R.anim.page_out_next : R.anim.page_out_prev);
        setDisplayedChild(index);
        notifyPage();
    }

    private void notifyPage() {
        if (listener != null) listener.onPage(getDisplayedChild());
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        gestures.onTouchEvent(ev);
        return super.onInterceptTouchEvent(ev);
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        gestures.onTouchEvent(ev);
        return super.onTouchEvent(ev);
    }

    @Override
    public void setDisplayedChild(int whichChild) {
        super.setDisplayedChild(whichChild);
        /* every page starts at its own top when it is shown */
        View v = getChildAt(whichChild);
        if (v instanceof android.widget.ScrollView) {
            ((android.widget.ScrollView) v).scrollTo(0, 0);
        }
    }
}
