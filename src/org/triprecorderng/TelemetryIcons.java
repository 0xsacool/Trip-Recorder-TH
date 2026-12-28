package org.triprecorderng;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/**
 * Shared, zero-dependency vector icons, layout schematics, automotive map preview stage, and
 * car-touchscreen-friendly OEM slider used by both TelemetryOverlay and TweaksPage.
 * All Paint/Path/RectF objects are pre-allocated so onDraw performs zero heap allocations.
 */
final class TelemetryIcons {
    private TelemetryIcons() {}

    static float dpF(Context c, float dp) {
        return dp * c.getResources().getDisplayMetrics().density;
    }

    static int dp(Context c, float dp) {
        return Math.round(dpF(c, dp));
    }

    /** Crisp 24x24 normalized vector glyph for each live EV telemetry metric. */
    static final class MetricIconView extends View {
        private final TelemetryOverlayModel.Metric metric;
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF rect = new RectF();

        MetricIconView(Context ctx, TelemetryOverlayModel.Metric metric, int color) {
            super(ctx);
            this.metric = metric;
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeCap(Paint.Cap.ROUND);
            stroke.setStrokeJoin(Paint.Join.ROUND);
            stroke.setColor(color);
            fill.setStyle(Paint.Style.FILL);
            fill.setColor(color);
        }

        void setColor(int color) {
            if (stroke.getColor() != color) {
                stroke.setColor(color);
                fill.setColor(color);
                invalidate();
            }
        }

        @Override protected void onDraw(Canvas c) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;
            float s = Math.min(w, h) / 24f;
            float ox = (w - 24f * s) * 0.5f;
            float oy = (h - 24f * s) * 0.5f;
            c.save();
            c.translate(ox, oy);
            c.scale(s, s);
            stroke.setStrokeWidth(1.85f);

            switch (metric) {
                case BATT_TEMP:
                    // Thermometer tube + bulb + temperature ticks
                    rect.set(8.5f, 2.5f, 13.5f, 14.2f);
                    c.drawRoundRect(rect, 2.5f, 2.5f, stroke);
                    c.drawCircle(11f, 17.5f, 3.6f, stroke);
                    c.drawCircle(11f, 17.5f, 1.8f, fill);
                    c.drawLine(11f, 9f, 11f, 16f, stroke);
                    c.drawLine(16.5f, 6f, 19.5f, 6f, stroke);
                    c.drawLine(16.5f, 10f, 18.8f, 10f, stroke);
                    break;

                case POWER:
                    // Sharp EV lightning bolt
                    path.rewind();
                    path.moveTo(13.5f, 2.5f);
                    path.lineTo(5.5f, 13.2f);
                    path.lineTo(11.6f, 13.2f);
                    path.lineTo(10.5f, 21.5f);
                    path.lineTo(18.5f, 10.8f);
                    path.lineTo(12.4f, 10.8f);
                    path.close();
                    c.drawPath(path, stroke);
                    break;

                case AVG_CONSUMPTION:
                    // Efficiency dial arc + needle + baseline
                    rect.set(3.2f, 5f, 20.8f, 22.6f);
                    c.drawArc(rect, 180f, 180f, false, stroke);
                    c.drawLine(4.5f, 17.5f, 19.5f, 17.5f, stroke);
                    c.drawLine(12f, 14f, 16.5f, 9.2f, stroke);
                    c.drawCircle(12f, 14.2f, 1.6f, fill);
                    break;

                case INST_CONSUMPTION:
                    // Live consumption waveform pulse
                    path.rewind();
                    path.moveTo(2.5f, 13f);
                    path.lineTo(6.2f, 13f);
                    path.lineTo(9.2f, 5.5f);
                    path.lineTo(13.4f, 18.5f);
                    path.lineTo(16.6f, 9.8f);
                    path.lineTo(18.5f, 13f);
                    path.lineTo(21.5f, 13f);
                    c.drawPath(path, stroke);
                    break;

                case SOC:
                    // Horizontal battery pack with charge level bars
                    rect.set(2.5f, 6.5f, 19.2f, 17.5f);
                    c.drawRoundRect(rect, 2.2f, 2.2f, stroke);
                    rect.set(19.5f, 9.6f, 21.6f, 14.4f);
                    c.drawRoundRect(rect, 0.9f, 0.9f, fill);
                    rect.set(5f, 9f, 8.2f, 15f);
                    c.drawRoundRect(rect, 0.8f, 0.8f, fill);
                    rect.set(9.4f, 9f, 12.6f, 15f);
                    c.drawRoundRect(rect, 0.8f, 0.8f, fill);
                    rect.set(13.8f, 9f, 16.8f, 15f);
                    c.drawRoundRect(rect, 0.8f, 0.8f, fill);
                    break;

                case RANGE:
                    // Highway perspective road + destination horizon dot
                    c.drawLine(4f, 20.5f, 9.2f, 9.5f, stroke);
                    c.drawLine(20f, 20.5f, 14.8f, 9.5f, stroke);
                    c.drawLine(12f, 11.2f, 12f, 14.2f, stroke);
                    c.drawLine(12f, 17f, 12f, 20.2f, stroke);
                    c.drawCircle(12f, 5.2f, 2.4f, stroke);
                    break;

                case SPEED:
                    // 240-degree speedometer dial + fast needle
                    rect.set(3.2f, 3.8f, 20.8f, 21.4f);
                    c.drawArc(rect, 150f, 240f, false, stroke);
                    c.drawLine(12f, 13.2f, 17.2f, 8.6f, stroke);
                    c.drawCircle(12f, 13.2f, 1.8f, fill);
                    c.drawLine(6.2f, 12.6f, 7.6f, 12.6f, stroke);
                    c.drawLine(12f, 6.2f, 12f, 7.6f, stroke);
                    break;

                case CELL_VOLTAGE:
                    // 3 battery cell pillars + top delta indicator
                    rect.set(3.5f, 9f, 7.8f, 20f);
                    c.drawRoundRect(rect, 1.1f, 1.1f, stroke);
                    rect.set(9.8f, 6.5f, 14.1f, 20f);
                    c.drawRoundRect(rect, 1.1f, 1.1f, stroke);
                    rect.set(16.2f, 8.2f, 20.5f, 20f);
                    c.drawRoundRect(rect, 1.1f, 1.1f, stroke);
                    c.drawLine(4.5f, 4.2f, 19.5f, 4.2f, stroke);
                    break;

                case CHARGE_VOLTAGE:
                    // EV charge plug with dual prongs
                    c.drawLine(9f, 3.2f, 9f, 7.5f, stroke);
                    c.drawLine(15f, 3.2f, 15f, 7.5f, stroke);
                    rect.set(6.2f, 7.5f, 17.8f, 14.2f);
                    c.drawRoundRect(rect, 2.6f, 2.6f, stroke);
                    c.drawLine(12f, 14.2f, 12f, 19.8f, stroke);
                    c.drawLine(9f, 19.8f, 15f, 19.8f, stroke);
                    break;

                case MOTOR_RPM:
                    // Electric motor stator ring + rotor spokes
                    c.drawCircle(12f, 12f, 8.5f, stroke);
                    c.drawCircle(12f, 12f, 2.3f, fill);
                    c.drawLine(12f, 5.5f, 12f, 9.2f, stroke);
                    c.drawLine(12f, 14.8f, 12f, 18.5f, stroke);
                    c.drawLine(5.5f, 12f, 9.2f, 12f, stroke);
                    c.drawLine(14.8f, 12f, 18.5f, 12f, stroke);
                    break;

                case TRIP_ENERGY:
                    // Start-to-finish route path + waypoints
                    c.drawCircle(6f, 18f, 2.1f, fill);
                    c.drawCircle(18f, 6f, 2.4f, stroke);
                    path.rewind();
                    path.moveTo(7.8f, 17.5f);
                    path.cubicTo(15.5f, 17.5f, 8.5f, 6.5f, 15.6f, 6.2f);
                    c.drawPath(path, stroke);
                    break;
            }
            c.restore();
        }
    }

    /** Crisp schematic mini-display showing horizontal bar over map vs vertical side-dock. */
    static final class LayoutSchematicView extends View {
        private final boolean vertical;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private int screenFill = 0xFF141B24;
        private int screenStroke = 0x33FFFFFF;
        private int gridColor = 0x1EFFFFFF;
        private int barFill = 0xFF6FA3D6;
        private int barTextColor = 0x99FFFFFF;

        LayoutSchematicView(Context ctx, boolean vertical) {
            super(ctx);
            this.vertical = vertical;
            fill.setStyle(Paint.Style.FILL);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeCap(Paint.Cap.ROUND);
        }

        void setColors(int screenFill, int screenStroke, int gridColor, int barFill, int barTextColor) {
            this.screenFill = screenFill;
            this.screenStroke = screenStroke;
            this.gridColor = gridColor;
            this.barFill = barFill;
            this.barTextColor = barTextColor;
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth();
            float h = getHeight();
            if (w <= 0 || h <= 0) return;
            float pad = dpF(getContext(), 2f);
            float r = dpF(getContext(), 6f);

            // Mini head-unit screen frame
            rect.set(pad, pad, w - pad, h - pad);
            fill.setColor(screenFill);
            c.drawRoundRect(rect, r, r, fill);
            stroke.setColor(screenStroke);
            stroke.setStrokeWidth(dpF(getContext(), 1.1f));
            c.drawRoundRect(rect, r, r, stroke);

            // Subtle map roads inside schematic
            stroke.setColor(gridColor);
            stroke.setStrokeWidth(dpF(getContext(), 1f));
            c.drawLine(pad + w * 0.14f, h * 0.72f, w - pad - w * 0.10f, h * 0.34f, stroke);
            c.drawLine(w * 0.38f, pad + h * 0.22f, w * 0.56f, h - pad - h * 0.12f, stroke);

            // Highlighted floating telemetry overlay placement
            fill.setColor(barFill);
            if (!vertical) {
                float bw = w * 0.58f;
                float bh = Math.max(dpF(getContext(), 10f), h * 0.25f);
                float bx = (w - bw) * 0.5f;
                float by = pad + dpF(getContext(), 5f);
                rect.set(bx, by, bx + bw, by + bh);
                c.drawRoundRect(rect, bh * 0.45f, bh * 0.45f, fill);

                // Tiny inner data bars
                fill.setColor(barTextColor);
                float segY = by + bh * 0.38f;
                float segH = bh * 0.24f;
                float segW = bw * 0.20f;
                for (int i = 0; i < 3; i++) {
                    float sx = bx + bw * (0.14f + i * 0.27f);
                    rect.set(sx, segY, sx + segW, segY + segH);
                    c.drawRoundRect(rect, segH * 0.5f, segH * 0.5f, fill);
                }
            } else {
                float bw = Math.max(dpF(getContext(), 14f), w * 0.22f);
                float bh = h * 0.66f;
                float bx = w - pad - dpF(getContext(), 5f) - bw;
                float by = (h - bh) * 0.5f;
                rect.set(bx, by, bx + bw, by + bh);
                c.drawRoundRect(rect, dpF(getContext(), 5f), dpF(getContext(), 5f), fill);

                fill.setColor(barTextColor);
                float segX = bx + bw * 0.22f;
                float segW = bw * 0.56f;
                float segH = Math.max(dpF(getContext(), 2.2f), bh * 0.10f);
                for (int i = 0; i < 3; i++) {
                    float sy = by + bh * (0.20f + i * 0.26f);
                    rect.set(segX, sy, segX + segW, sy + segH);
                    c.drawRoundRect(rect, segH * 0.5f, segH * 0.5f, fill);
                }
            }
        }
    }

    /** Subtle automotive map-road stage background behind live overlay previews (zero clutter). */
    static final class MapPreviewStageView extends View {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint road = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint route = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path routePath = new Path();
        private final RectF rect = new RectF();
        private boolean lightMode;
        private int accentColor = 0xFF6FA3D6;

        MapPreviewStageView(Context ctx) {
            super(ctx);
            fill.setStyle(Paint.Style.FILL);
            road.setStyle(Paint.Style.STROKE);
            road.setStrokeCap(Paint.Cap.ROUND);
            route.setStyle(Paint.Style.STROKE);
            route.setStrokeCap(Paint.Cap.ROUND);
            route.setStrokeJoin(Paint.Join.ROUND);
        }

        void setTheme(boolean light, int accent) {
            this.lightMode = light;
            this.accentColor = accent;
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth();
            float h = getHeight();
            if (w <= 0 || h <= 0) return;
            float r = dpF(getContext(), 14f);
            rect.set(0, 0, w, h);
            fill.setColor(lightMode ? 0xFFE3E9F0 : 0xFF101824);
            c.drawRoundRect(rect, r, r, fill);

            // Subtle city blocks / road grid
            road.setColor(lightMode ? 0xFFD0D9E3 : 0xFF1C293B);
            road.setStrokeWidth(dpF(getContext(), 6f));
            c.drawLine(0, h * 0.72f, w, h * 0.36f, road);
            c.drawLine(w * 0.24f, 0, w * 0.42f, h, road);
            road.setStrokeWidth(dpF(getContext(), 3.2f));
            c.drawLine(0, h * 0.28f, w * 0.75f, h * 0.88f, road);
            c.drawLine(w * 0.68f, 0, w * 0.86f, h, road);

            // Restrained active navigation route line
            route.setColor((0x55 << 24) | (accentColor & 0x00FFFFFF));
            route.setStrokeWidth(dpF(getContext(), 4.5f));
            routePath.rewind();
            routePath.moveTo(w * 0.10f, h * 0.84f);
            routePath.lineTo(w * 0.36f, h * 0.56f);
            routePath.lineTo(w * 0.64f, h * 0.48f);
            routePath.lineTo(w * 0.88f, h * 0.20f);
            c.drawPath(routePath, route);

            // Hairline border
            road.setColor(lightMode ? 0x20182638 : 0x1EFFFFFF);
            road.setStrokeWidth(dpF(getContext(), 1f));
            rect.set(0.5f, 0.5f, w - 0.5f, h - 0.5f);
            c.drawRoundRect(rect, r, r, road);
        }
    }

    /**
     * Smooth, car-touchscreen-friendly horizontal slider with preset tick markers and separate
     * live-change vs finger-release callbacks (prevents mid-drag WindowManager detaches).
     */
    static final class OemSliderView extends View {
        interface Listener {
            void onChanged(int value, boolean fromUser);
            void onReleased(int value);
        }

        private final int min;
        private final int max;
        private final int step;
        private int[] ticks;
        private int value;
        private boolean pressed;
        private Listener listener;

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private int trackColor = 0x26FFFFFF;
        private int fillColor = 0xFF6FA3D6;
        private int thumbFill = 0xFFF2F6FA;
        private int thumbRing = 0xFF6FA3D6;
        private int tickColor = 0x55FFFFFF;

        OemSliderView(Context ctx, int min, int max, int step) {
            super(ctx);
            this.min = min;
            this.max = Math.max(min + 1, max);
            this.step = Math.max(1, step);
            this.value = min;
            setClickable(true);
        }

        void setTicks(int[] ticks) {
            this.ticks = ticks;
            invalidate();
        }

        void setColors(int trackColor, int fillColor, int thumbFill, int thumbRing, int tickColor) {
            this.trackColor = trackColor;
            this.fillColor = fillColor;
            this.thumbFill = thumbFill;
            this.thumbRing = thumbRing;
            this.tickColor = tickColor;
            invalidate();
        }

        void setListener(Listener listener) {
            this.listener = listener;
        }

        int getValue() {
            return value;
        }

        void setValue(int v) {
            int clamped = clampStep(v);
            if (clamped != value) {
                value = clamped;
                invalidate();
            }
        }

        private int clampStep(int raw) {
            int c = Math.max(min, Math.min(max, raw));
            if (step > 1) {
                int snapped = min + Math.round((c - min) / (float) step) * step;
                c = Math.max(min, Math.min(max, snapped));
            }
            return c;
        }

        private float trackPad() {
            return dpF(getContext(), 12f);
        }

        private float fracOf(int v) {
            return (v - min) / (float) (max - min);
        }

        private int valueFromX(float x) {
            float pad = trackPad();
            float span = Math.max(1f, getWidth() - pad * 2f);
            float f = Math.max(0f, Math.min(1f, (x - pad) / span));
            return clampStep(Math.round(min + f * (max - min)));
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                    pressed = true;
                    applyTouchX(e.getX());
                    invalidate();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    applyTouchX(e.getX());
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                    pressed = false;
                    invalidate();
                    if (listener != null) listener.onReleased(value);
                    return true;
                default:
                    return super.onTouchEvent(e);
            }
        }

        private void applyTouchX(float x) {
            int next = valueFromX(x);
            if (next != value) {
                value = next;
                invalidate();
                if (listener != null) listener.onChanged(value, true);
            }
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth();
            float h = getHeight();
            if (w <= 0 || h <= 0) return;

            float pad = trackPad();
            float span = Math.max(1f, w - pad * 2f);
            float cy = h * 0.5f;
            float trackH = dpF(getContext(), 4.5f);
            float r = trackH * 0.5f;

            // Background track
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(trackColor);
            rect.set(pad, cy - r, w - pad, cy + r);
            c.drawRoundRect(rect, r, r, paint);

            // Preset tick notches
            if (ticks != null) {
                paint.setColor(tickColor);
                float tickR = dpF(getContext(), 2.2f);
                for (int i = 0; i < ticks.length; i++) {
                    int t = ticks[i];
                    if (t < min || t > max) continue;
                    float tx = pad + fracOf(t) * span;
                    c.drawCircle(tx, cy, tickR, paint);
                }
            }

            // Filled progress track
            float thumbX = pad + fracOf(value) * span;
            paint.setColor(fillColor);
            rect.set(pad, cy - r, thumbX, cy + r);
            c.drawRoundRect(rect, r, r, paint);

            // Crisp thumb with subtle pressed expansion
            float thumbR = dpF(getContext(), pressed ? 10.5f : 8.8f);
            if (pressed) {
                paint.setColor((0x30 << 24) | (fillColor & 0x00FFFFFF));
                c.drawCircle(thumbX, cy, thumbR + dpF(getContext(), 4.5f), paint);
            }
            paint.setColor(thumbFill);
            c.drawCircle(thumbX, cy, thumbR, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dpF(getContext(), 2f));
            paint.setColor(thumbRing);
            c.drawCircle(thumbX, cy, thumbR - dpF(getContext(), 1f), paint);
        }
    }

    /** Sample realistic value string shown on metric picker cards and live previews. */
    static String sampleValue(TelemetryOverlayModel.Metric m) {
        if (m == null) return "--";
        switch (m) {
            case BATT_TEMP: return "32°C";
            case POWER: return "+16.4 kW";
            case AVG_CONSUMPTION: return "14.5";
            case INST_CONSUMPTION: return "16.2";
            case SOC: return "78%";
            case RANGE: return "≈320 km";
            case SPEED: return "72 km/h";
            case CELL_VOLTAGE: return "3.31-3.32V";
            case CHARGE_VOLTAGE: return "419 V";
            case MOTOR_RPM: return "3.4k";
            case TRIP_ENERGY: return "12.4 km";
            default: return "--";
        }
    }

    /**
     * Flexible 1..6 metric reorder bar shared by both the floating overlay and Tweaks dialog:
     * supports direct horizontal drag-and-drop insertion AND quick two-tap swapping.
     */
    static final class OrderStrip {
        interface Listener {
            void onMove(int fromIdx, int toIdx);
            void onTapSlot(int idx);
        }

        static final class Style {
            final int slotBg;
            final int slotStroke;
            final int pickedBg;
            final int accent;
            final int textPrimary;
            final int textSecondary;
            final float scale;
            final boolean showSample;

            Style(int slotBg, int slotStroke, int pickedBg, int accent,
                  int textPrimary, int textSecondary, float scale, boolean showSample) {
                this.slotBg = slotBg;
                this.slotStroke = slotStroke;
                this.pickedBg = pickedBg;
                this.accent = accent;
                this.textPrimary = textPrimary;
                this.textSecondary = textSecondary;
                this.scale = scale;
                this.showSample = showSample;
            }
        }

        static void populate(final Context ctx, final LinearLayout strip,
                             final List<TelemetryOverlayModel.Metric> selected,
                             final int pickedIndex, final Style st, final Listener listener) {
            strip.removeAllViews();
            strip.setClipChildren(false);
            strip.setClipToPadding(false);
            if (selected == null || selected.isEmpty()) return;

            final int count = selected.size();
            final View[] slots = new View[count];
            final float slopPx = dpF(ctx, 9f);
            final float nudgePx = dpF(ctx, 5f);

            for (int i = 0; i < count; i++) {
                final int idx = i;
                final TelemetryOverlayModel.Metric m = selected.get(i);
                final boolean picked = idx == pickedIndex;

                LinearLayout chip = new LinearLayout(ctx);
                chip.setOrientation(LinearLayout.VERTICAL);
                chip.setGravity(Gravity.CENTER_HORIZONTAL);
                int padH = dp(ctx, (st.showSample ? 6f : 3.5f) * st.scale);
                int padV = dp(ctx, (st.showSample ? 7f : 5.5f) * st.scale);
                chip.setPadding(padH, padV, padH, padV);

                GradientDrawable bg = new GradientDrawable();
                bg.setColor(picked ? st.pickedBg : st.slotBg);
                bg.setCornerRadius(dpF(ctx, 10f * st.scale));
                bg.setStroke(Math.max(1, dp(ctx, picked ? 1.6f : 0.9f)),
                        picked ? st.accent : st.slotStroke);
                chip.setBackground(bg);

                // Top row: rank number + vector icon
                LinearLayout top = new LinearLayout(ctx);
                top.setOrientation(LinearLayout.HORIZONTAL);
                top.setGravity(Gravity.CENTER);

                TextView rank = new TextView(ctx);
                rank.setText(String.valueOf(idx + 1));
                rank.setTextSize(9.5f * st.scale);
                rank.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                rank.setTextColor(picked ? st.accent : st.textSecondary);
                rank.setPadding(0, 0, dp(ctx, 3f * st.scale), 0);
                top.addView(rank);

                int iconSz = dp(ctx, (st.showSample ? 17f : 14.5f) * st.scale);
                MetricIconView ic = new MetricIconView(ctx, m, picked ? st.accent : st.textPrimary);
                top.addView(ic, new LinearLayout.LayoutParams(iconSz, iconSz));
                chip.addView(top);

                // Short label
                TextView lbl = new TextView(ctx);
                lbl.setText(TelemetryOverlay.shortLabel(m));
                lbl.setTextSize((st.showSample ? 10.5f : 9f) * st.scale);
                lbl.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
                lbl.setTextColor(picked ? st.accent : st.textSecondary);
                lbl.setSingleLine(true);
                lbl.setEllipsize(TextUtils.TruncateAt.END);
                lbl.setGravity(Gravity.CENTER);
                lbl.setPadding(0, dp(ctx, 2.5f * st.scale), 0, 0);
                chip.addView(lbl, new LinearLayout.LayoutParams(-1, -2));

                if (st.showSample) {
                    TextView val = new TextView(ctx);
                    val.setText(sampleValue(m));
                    val.setTextSize(11.5f * st.scale);
                    val.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                    val.setFontFeatureSettings("tnum");
                    val.setTextColor(st.textPrimary);
                    val.setSingleLine(true);
                    val.setEllipsize(TextUtils.TruncateAt.END);
                    val.setGravity(Gravity.CENTER);
                    val.setPadding(0, dp(ctx, 1.5f * st.scale), 0, 0);
                    chip.addView(val, new LinearLayout.LayoutParams(-1, -2));
                }

                chip.setClickable(true);
                chip.setOnTouchListener(new View.OnTouchListener() {
                    private float downRawX;
                    private boolean dragging;
                    private int targetIdx = idx;

                    @Override public boolean onTouch(View v, MotionEvent e) {
                        switch (e.getActionMasked()) {
                            case MotionEvent.ACTION_DOWN:
                                if (v.getParent() != null) {
                                    v.getParent().requestDisallowInterceptTouchEvent(true);
                                }
                                downRawX = e.getRawX();
                                dragging = false;
                                targetIdx = idx;
                                return true;

                            case MotionEvent.ACTION_MOVE: {
                                float dx = e.getRawX() - downRawX;
                                if (!dragging && count > 1 && Math.abs(dx) >= slopPx) {
                                    dragging = true;
                                    v.setTranslationZ(dpF(ctx, 8f));
                                    v.setScaleX(1.06f);
                                    v.setScaleY(1.06f);
                                    v.setAlpha(0.92f);
                                }
                                if (!dragging) return true;
                                v.setTranslationX(dx);

                                float draggedCenter = v.getLeft() + v.getWidth() * 0.5f + dx;
                                int best = idx;
                                float bestDist = Float.MAX_VALUE;
                                for (int j = 0; j < count; j++) {
                                    if (slots[j] == null) continue;
                                    float sc = slots[j].getLeft() + slots[j].getWidth() * 0.5f;
                                    float d = Math.abs(draggedCenter - sc);
                                    if (d < bestDist) {
                                        bestDist = d;
                                        best = j;
                                    }
                                }
                                if (best != targetIdx) {
                                    targetIdx = best;
                                    for (int j = 0; j < count; j++) {
                                        if (j == idx || slots[j] == null) continue;
                                        float shift = 0f;
                                        if (targetIdx > idx && j > idx && j <= targetIdx) {
                                            shift = -nudgePx;
                                        } else if (targetIdx < idx && j < idx && j >= targetIdx) {
                                            shift = nudgePx;
                                        }
                                        slots[j].setTranslationX(shift);
                                        slots[j].setAlpha(j == targetIdx ? 0.65f : 1f);
                                    }
                                }
                                return true;
                            }

                            case MotionEvent.ACTION_UP:
                            case MotionEvent.ACTION_CANCEL:
                                if (v.getParent() != null) {
                                    v.getParent().requestDisallowInterceptTouchEvent(false);
                                }
                                v.setTranslationX(0f);
                                v.setTranslationZ(0f);
                                v.setScaleX(1f);
                                v.setScaleY(1f);
                                v.setAlpha(1f);
                                for (int j = 0; j < count; j++) {
                                    if (j != idx && slots[j] != null) {
                                        slots[j].setTranslationX(0f);
                                        slots[j].setAlpha(1f);
                                    }
                                }
                                if (e.getActionMasked() == MotionEvent.ACTION_UP && listener != null) {
                                    if (dragging) {
                                        if (targetIdx != idx) {
                                            listener.onMove(idx, targetIdx);
                                        }
                                    } else {
                                        listener.onTapSlot(idx);
                                    }
                                }
                                dragging = false;
                                return true;

                            default:
                                return true;
                        }
                    }
                });

                slots[i] = chip;
                LinearLayout.LayoutParams lpChip = new LinearLayout.LayoutParams(0, -2, 1f);
                if (i > 0) lpChip.setMarginStart(dp(ctx, (st.showSample ? 6f : 4f) * st.scale));
                strip.addView(chip, lpChip);
            }
        }
    }
}
