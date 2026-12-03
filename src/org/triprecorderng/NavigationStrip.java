package org.triprecorderng;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.view.View;
import android.widget.LinearLayout;

/** Paint the existing tab artwork underneath its stationary labels and touch targets. */
final class NavigationStrip extends LinearLayout {
    private Drawable selected, idle;
    private int selectedIndex;
    private float selectionProgress = 1f;

    NavigationStrip(Context context) { super(context); }

    void artwork(Drawable selected, Drawable idle) {
        this.selected = selected;
        this.idle = idle;
        invalidate();
    }

    int selectedIndex() { return selectedIndex; }
    float selectionProgress() { return selectionProgress; }

    void select(int index) {
        if (selectedIndex == index) return;
        selectedIndex = index;
        invalidate();
    }

    void selectionProgress(float value) {
        if (selectionProgress == value) return;
        selectionProgress = value;
        invalidate();
    }

    private void drawAt(Canvas canvas, Drawable art, View tab, float progress) {
        int width = tab.getWidth(), height = tab.getHeight();
        int save = canvas.save();
        canvas.translate(tab.getLeft(), tab.getTop());
        art.setBounds(0, 0, width, height);
        if (progress < 1f && art instanceof LayerDrawable) {
            // GR keeps the selected fill at its final size while its underline expands inside the tab.
            LayerDrawable layers = (LayerDrawable)art;
            layers.getDrawable(0).draw(canvas);
            Drawable underline = layers.getDrawable(1);
            Rect bounds = underline.getBounds();
            float inset = bounds.width() * .17f * (1f - progress);
            canvas.clipRect(bounds.left + inset, bounds.top, bounds.right - inset, bounds.bottom);
            underline.draw(canvas);
        } else {
            if (progress < 1f) {
                float scale = .88f + .12f * progress;
                boolean horizontal = getOrientation() == HORIZONTAL;
                canvas.scale(horizontal ? scale : 1f, horizontal ? 1f : scale, width / 2f, height / 2f);
            }
            art.draw(canvas);
        }
        canvas.restoreToCount(save);
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        if (selected != null && getChildCount() > 0) {
            if (idle != null) {
                for (int n = 0; n < getChildCount(); n++) {
                    if (selectedIndex != n) drawAt(canvas, idle, getChildAt(n), 1f);
                }
            }
            drawAt(canvas, selected, getChildAt(selectedIndex), selectionProgress);
        }
        super.dispatchDraw(canvas);
    }
}
