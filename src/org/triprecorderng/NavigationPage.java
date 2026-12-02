package org.triprecorderng;

import android.content.Context;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;

/** A tab keeps its real widgets across visits. Only participating pages attach to the shell. */
final class NavigationPage extends FrameLayout {
    Runnable refresh;
    boolean dirty = true;
    float fromAlpha, fromOffset;
    private boolean current;

    NavigationPage(Context context) { super(context); }

    void current(boolean value) {
        current = value;
        setImportantForAccessibility(value ? View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                : View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        setDescendantFocusability(value ? FOCUS_AFTER_DESCENDANTS : FOCUS_BLOCK_DESCENDANTS);
        if (!value && hasFocus()) clearFocus();
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (!current) return false;
        super.dispatchTouchEvent(event);
        return true;
    }

    @Override public boolean dispatchHoverEvent(MotionEvent event) {
        return current && super.dispatchHoverEvent(event);
    }
}
