package com.mcode.floatsolve;

import android.content.Context;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;

/** Left edge opens the panel. A tap outside or a swipe left closes it. */
final class SideDrawer extends FrameLayout {
    private final View content, shade, panel;
    private final int slop;
    private boolean open, tracking;
    boolean allowSwipe;
    private float startX, startY;

    SideDrawer(Context context, View content, View panel) {
        super(context);
        this.content = content;
        this.panel = panel;
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
        addView(content);
        shade = new View(context);
        shade.setBackgroundColor(0x550F192E);
        shade.setOnClickListener(v -> setOpen(false));
        shade.setContentDescription("收起侧边栏");
        addView(shade);
        panel.setClickable(true);
        panel.setElevation(Ui.dp(context, 8));
        addView(panel, new LayoutParams(Ui.dp(context, 320), -1, Gravity.LEFT));
        shade.setVisibility(GONE);
        panel.setVisibility(GONE);
    }

    @Override protected void onMeasure(int w, int h) {
        panel.getLayoutParams().width = Math.min(Ui.dp(getContext(), 320),
                Math.round(MeasureSpec.getSize(w) * .84f));
        super.onMeasure(w, h);
    }

    boolean isOpen() { return open; }

    void setOpen(boolean show) {
        if (open == show) return;
        open = show;
        content.setImportantForAccessibility(show ? IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                : IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        panel.animate().cancel();
        shade.animate().cancel();
        int width = panel.getLayoutParams().width;
        if (show && panel.getVisibility() != VISIBLE) {
            panel.setTranslationX(-width);
            panel.setVisibility(VISIBLE);
            shade.setAlpha(0);
            shade.setVisibility(VISIBLE);
        }
        shade.animate().alpha(show ? 1 : 0).setDuration(190).start();
        panel.animate().translationX(show ? 0 : -width).setDuration(210).withEndAction(() -> {
            if (!open) {
                shade.setVisibility(GONE);
                panel.setVisibility(GONE);
            }
        }).start();
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent event) {
        float x = event.getX(), y = event.getY();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                startX = x;
                startY = y;
                tracking = open || (content.getVisibility() == VISIBLE && allowSwipe && x < Ui.dp(getContext(), 50));
                break;
            case MotionEvent.ACTION_MOVE:
                float distance = (x - startX) * (open ? -1 : 1);
                if (tracking && distance > slop * 2 && distance > Math.abs(y - startY) * 1.5f) {
                    tracking = false;
                    setOpen(!open);
                    return true;
                }
                if (Math.abs(y - startY) > slop) tracking = false;
                break;
        }
        return false;
    }

    @Override public boolean onTouchEvent(MotionEvent event) { return true; }
}
