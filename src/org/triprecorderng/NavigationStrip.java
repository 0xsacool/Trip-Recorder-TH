package org.triprecorderng;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.widget.LinearLayout;

/** Paint the existing tab artwork underneath its stationary labels and touch targets. */
final class NavigationStrip extends LinearLayout {
    private Drawable selected, idle;
    private float position;

    NavigationStrip(Context context) { super(context); }

    void artwork(Drawable selected, Drawable idle) {
        this.selected = selected;
        this.idle = idle;
        invalidate();
    }

    float position() { return position; }

    void position(float value) {
        if (position == value) return;
        position = value;
        invalidate();
    }

    private void drawAt(Canvas c, Drawable art, View a, View b, float t) {
        int left = a.getLeft() + Math.round((b.getLeft() - a.getLeft()) * t);
        int top = a.getTop() + Math.round((b.getTop() - a.getTop()) * t);
        int width = a.getWidth() + Math.round((b.getWidth() - a.getWidth()) * t);
        int height = a.getHeight() + Math.round((b.getHeight() - a.getHeight()) * t);
        int save = c.save();
        c.translate(left, top);
        art.setBounds(0, 0, width, height);
        art.draw(c);
        c.restoreToCount(save);
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        if (selected != null && getChildCount() > 0) {
            int i = (int)position;
            if (idle != null) {
                for (int n = 0; n < getChildCount(); n++) {
                    if (position != n) drawAt(canvas, idle, getChildAt(n), getChildAt(n), 0);
                }
            }
            drawAt(canvas, selected, getChildAt(i), getChildAt(Math.min(i+1, getChildCount()-1)), position-i);
        }
        super.dispatchDraw(canvas);
    }
}
