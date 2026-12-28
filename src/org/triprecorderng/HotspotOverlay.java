package org.triprecorderng;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.transition.AutoTransition;
import android.transition.TransitionManager;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.OvershootInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Motion-minimal floating capsule shown over other apps while Wi-Fi Hotspot is active.
 * Collapsed: compact capsule with a live breathing indicator, throughput speed, total shared data, and IP.
 * Expanded: editorial borderless card with an animated live throughput sparkline, metrics strip,
 * sliding QR drawer, and one-tap Turn Off. All methods run on the main thread.
 */
final class HotspotOverlay {
    static final class Palette {
        final int surface;
        final int hairline;
        final int divider;
        final int textPrimary;
        final int textSecondary;
        final int textTertiary;
        final int accent;
        final int accentFillTop;
        final int surfaceBtn;
        final int dangerSurface;
        final int dangerText;

        private Palette(int surface, int hairline, int divider,
                        int textPrimary, int textSecondary, int textTertiary,
                        int accent, int accentFillTop, int surfaceBtn,
                        int dangerSurface, int dangerText) {
            this.surface = surface;
            this.hairline = hairline;
            this.divider = divider;
            this.textPrimary = textPrimary;
            this.textSecondary = textSecondary;
            this.textTertiary = textTertiary;
            this.accent = accent;
            this.accentFillTop = accentFillTop;
            this.surfaceBtn = surfaceBtn;
            this.dangerSurface = dangerSurface;
            this.dangerText = dangerText;
        }

        static final Palette DARK = new Palette(
                0xF511151A, 0x22FFFFFF, 0x16FFFFFF,
                0xFFF3F6F9, 0xFF939FA9, 0xFF67727E,
                0xFF2ED9B8, 0x3A2ED9B8, 0x18FFFFFF,
                0x24FF5A5F, 0xFFFF7C80);

        static final Palette LIGHT = new Palette(
                0xFAFFFFFF, 0x1812212D, 0x1212212D,
                0xFF0F1C26, 0xFF5A6B78, 0xFF8494A1,
                0xFF0A8575, 0x260A8575, 0xFFEDF2F6,
                0x16D9383E, 0xFFC6282E);

        static Palette of(boolean light) {
            return light ? LIGHT : DARK;
        }
    }

    private static final PathInterpolator EASE_OUT_EXPO = new PathInterpolator(0.18f, 0.96f, 0.28f, 1f);
    private static final PathInterpolator EASE_IN_OUT = new PathInterpolator(0.22f, 1f, 0.36f, 1f);
    private static final PathInterpolator EASE_EXIT = new PathInterpolator(0.4f, 0f, 1f, 1f);

    private static final Handler mainHandler = new Handler(Looper.getMainLooper());

    private static WindowManager windows;
    private static WindowManager.LayoutParams lp;
    private static FrameLayout root;
    private static FrameLayout outgoingView;
    private static WindowManager outgoingWm;
    private static ValueAnimator snapAnimator;
    private static LinearLayout pillView;
    private static View panelContainer;
    private static LinearLayout panelView;
    private static boolean shownLight;
    private static SharedMotionController.Mode shownMotion = SharedMotionController.Mode.REDUCED;
    private static int generation;

    // Pill views (always display live speed, total data used, and IP)
    private static LiveDotView pillDot;
    private static TextView pillRate;
    private static TextView pillData;
    private static TextView pillIp;

    // Panel views
    private static LiveDotView panelDot;
    private static TextView panelTitle;
    private static TextView panelClients;
    private static TextView panelRateHero;
    private static TextView panelBreakdown;
    private static SparklineView panelSparkline;
    private static TextView panelDataLabel;
    private static TextView panelData;
    private static TextView panelIp;
    private static TextView panelIface;
    private static LinearLayout qrSection;
    private static QrView qrView;
    private static TextView qrSsid;
    private static TextView qrPass;
    private static TextView qrMissing;
    private static TextView qrToggleText;
    private static TextView openAppBtn;

    private static boolean expanded;
    private static boolean qrShown;
    private static Hotspot.Snapshot lastSnap = Hotspot.EMPTY;

    // Rolling throughput history kept across pill/panel switches and theme rebuilds
    private static final int HISTORY_LEN = 20;
    private static final float[] rateHistory = new float[HISTORY_LEN];
    private static int historyCount;
    private static long lastSampleMs;

    private HotspotOverlay() {}

    static boolean isShowing() {
        return root != null;
    }

    /** Immediately detaches the overlay on safety/OEM preemption (screen off, BlindSpot, reverse gear). Safe from any thread. */
    static void preemptForSafety() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            hide();
        } else {
            mainHandler.post(new Runnable() {
                @Override public void run() {
                    hide();
                }
            });
        }
    }

    /** Shows, updates, or hides the floating overlay to match hotspot state, permissions, and safety preemption. */
    static void sync(Context ctx, Hotspot.Snapshot snap) {
        lastSnap = snap != null ? snap : Hotspot.EMPTY;
        Context app = ctx.getApplicationContext();
        SharedMotionController.Mode motion = Prefs.motionMode(app);
        shownMotion = motion;
        boolean permitted = Settings.canDrawOverlays(app);
        boolean suppressed = !isScreenInteractive(app)
                || BlindSpot.isSuppressingOverlays()
                || Hotspot.isReverseGear()
                || Hotspot.isOemTurnCameraActive();
        boolean want = lastSnap.enabled && Prefs.hotspotFloating(app) && permitted && !suppressed;
        if (!want) {
            if (!permitted || suppressed || motion == SharedMotionController.Mode.OFF) {
                hide();
            } else {
                hideAnimated(motion);
            }
            return;
        }
        recordRateSample(lastSnap.rateBytesPerSec);
        boolean light = Prefs.lightAppearance(app);
        if (root != null && shownLight != light) {
            boolean keepExpanded = expanded;
            boolean keepQr = qrShown;
            detachImmediate();
            expanded = keepExpanded;
            qrShown = keepQr;
        }
        if (root == null) {
            show(app, light, motion);
        }
        updateViews(app, lastSnap);
    }

    /** Fail-safe screen check: if PowerManager cannot be read, suppress overlay rather than assuming safe. */
    private static boolean isScreenInteractive(Context ctx) {
        try {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            return pm != null && pm.isInteractive();
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Immediately detaches any active or outgoing overlay without animation (used on shutdown/permission loss/safety). */
    static void hide() {
        generation++;
        resetHistory();
        cancelSnapAnimator();
        clearOutgoingImmediate();
        detachImmediate();
    }

    /** Marks the overlay non-touchable immediately, then scales and fades it out before detaching. */
    private static void hideAnimated(SharedMotionController.Mode motion) {
        final FrameLayout out = root;
        final WindowManager wm = windows;
        final WindowManager.LayoutParams outLp = lp;
        if (out == null || wm == null) {
            resetHistory();
            return;
        }
        final int myGen = ++generation;
        cancelSnapAnimator();
        clearOutgoingImmediate();
        resetHistory();
        clearRefs();

        // Make outgoing window immediately touch-through so it cannot intercept taps while exiting
        if (outLp != null) {
            outLp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            try {
                wm.updateViewLayout(out, outLp);
            } catch (Throwable ignored) {
                // detached
            }
        }
        outgoingView = out;
        outgoingWm = wm;

        long dur = motion == SharedMotionController.Mode.FULL ? 170 : 110;
        float endScale = motion == SharedMotionController.Mode.FULL ? 0.86f : 0.96f;
        out.animate().cancel();
        out.animate()
                .alpha(0f)
                .scaleX(endScale)
                .scaleY(endScale)
                .setDuration(dur)
                .setInterpolator(EASE_EXIT)
                .setListener(new AnimatorListenerAdapter() {
                    @Override public void onAnimationEnd(Animator animation) {
                        finishOutgoing(wm, out, myGen);
                    }

                    @Override public void onAnimationCancel(Animator animation) {
                        finishOutgoing(wm, out, myGen);
                    }
                })
                .start();
    }

    private static void finishOutgoing(WindowManager wm, FrameLayout out, int myGen) {
        if (outgoingView == out) {
            outgoingView = null;
            outgoingWm = null;
        }
        if (myGen == generation || root != out) {
            safeRemove(wm, out);
        }
    }

    private static void clearOutgoingImmediate() {
        if (outgoingView != null && outgoingWm != null) {
            outgoingView.animate().cancel();
            safeRemove(outgoingWm, outgoingView);
        }
        outgoingView = null;
        outgoingWm = null;
    }

    private static void cancelSnapAnimator() {
        if (snapAnimator != null) {
            snapAnimator.cancel();
            snapAnimator = null;
        }
    }

    private static void detachImmediate() {
        if (root != null && windows != null) {
            root.animate().cancel();
            safeRemove(windows, root);
        }
        clearRefs();
    }

    private static void safeRemove(WindowManager wm, View v) {
        try {
            wm.removeView(v);
        } catch (Throwable ignored) {
            // already detached
        }
    }

    private static void clearRefs() {
        root = null;
        windows = null;
        lp = null;
        pillView = null;
        panelContainer = null;
        panelView = null;
        pillDot = null;
        pillRate = null;
        pillData = null;
        pillIp = null;
        panelDot = null;
        panelTitle = null;
        panelClients = null;
        panelRateHero = null;
        panelBreakdown = null;
        panelSparkline = null;
        panelDataLabel = null;
        panelData = null;
        panelIp = null;
        panelIface = null;
        qrSection = null;
        qrView = null;
        qrSsid = null;
        qrPass = null;
        qrMissing = null;
        qrToggleText = null;
        openAppBtn = null;
        expanded = false;
        qrShown = false;
    }

    private static void resetHistory() {
        historyCount = 0;
        lastSampleMs = 0;
        for (int i = 0; i < HISTORY_LEN; i++) rateHistory[i] = 0f;
    }

    private static void recordRateSample(long rateBytesPerSec) {
        long now = android.os.SystemClock.elapsedRealtime();
        float r = Math.max(0f, (float) rateBytesPerSec);
        if (historyCount == 0) {
            // Start from real observed sample rather than fabricated curve
            rateHistory[0] = r;
            rateHistory[1] = r;
            historyCount = 2;
            lastSampleMs = now;
            return;
        }
        if (now - lastSampleMs < 750) {
            rateHistory[historyCount - 1] = r;
            return;
        }
        lastSampleMs = now;
        if (historyCount < HISTORY_LEN) {
            rateHistory[historyCount++] = r;
        } else {
            System.arraycopy(rateHistory, 1, rateHistory, 0, HISTORY_LEN - 1);
            rateHistory[HISTORY_LEN - 1] = r;
        }
    }

    private static void show(final Context ctx, boolean light, SharedMotionController.Mode motion) {
        try {
            cancelSnapAnimator();
            clearOutgoingImmediate();
            windows = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            if (windows == null) return;

            generation++;
            shownLight = light;
            shownMotion = motion;
            Palette p = Palette.of(light);
            root = new FrameLayout(ctx);
            root.setClipChildren(false);
            root.setClipToPadding(false);
            int pad = dp(ctx, 8);
            root.setPadding(pad, pad, pad, pad);

            DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
            int topSafe = safeTopInset(ctx);

            pillView = buildPill(ctx, p);
            panelView = buildPanel(ctx, p);
            int maxPanelH = Math.max(dp(ctx, 220), dm.heightPixels - topSafe - dp(ctx, 24));
            MaxHeightScrollView panelScroll = new MaxHeightScrollView(ctx, maxPanelH);
            panelScroll.setVerticalScrollBarEnabled(false);
            panelScroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
            panelScroll.addView(panelView, new FrameLayout.LayoutParams(-2, -2));
            panelContainer = panelScroll;

            pillView.setVisibility(expanded ? View.GONE : View.VISIBLE);
            panelContainer.setVisibility(expanded ? View.VISIBLE : View.GONE);
            root.addView(pillView, new FrameLayout.LayoutParams(-2, -2));
            root.addView(panelContainer, new FrameLayout.LayoutParams(-2, -2));

            lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    2038, // TYPE_APPLICATION_OVERLAY
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;

            int[] saved = Prefs.hotspotFloatPlace(ctx);
            if (saved != null) {
                lp.x = Math.max(dp(ctx, 8), Math.min(dm.widthPixels - dp(ctx, 160), saved[0]));
                lp.y = Math.max(topSafe, Math.min(dm.heightPixels - dp(ctx, 72), saved[1]));
            } else {
                lp.x = Math.max(dp(ctx, 16), dm.widthPixels - dp(ctx, 248));
                lp.y = Math.max(topSafe, dp(ctx, 88));
            }

            // Re-clamp automatically whenever layout dimensions change (e.g. pill <-> panel or QR open)
            final FrameLayout owner = root;
            root.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                @Override public void onLayoutChange(View v, int l, int t, int r, int b,
                                                     int ol, int ot, int or, int ob) {
                    if (v == root && (r - l != or - ol || b - t != ob - ot)) {
                        clampOnScreen(ctx, owner);
                    }
                }
            });

            if (motion == SharedMotionController.Mode.OFF) {
                windows.addView(root, lp);
                clampOnScreen(ctx, owner);
            } else {
                // Motion-minimal entrance: gentle rise + scale-in + fade (reduced when mode == REDUCED)
                boolean full = motion == SharedMotionController.Mode.FULL;
                root.setAlpha(0f);
                root.setScaleX(full ? 0.86f : 0.96f);
                root.setScaleY(full ? 0.86f : 0.96f);
                root.setTranslationY(full ? dp(ctx, 8) : 0f);
                windows.addView(root, lp);
                clampOnScreen(ctx, owner);
                root.animate()
                        .alpha(1f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .translationY(0f)
                        .setDuration(full ? 260 : 120)
                        .setInterpolator(EASE_OUT_EXPO)
                        .start();
            }
        } catch (Throwable t) {
            Diag.log("hotspot overlay failed", t);
            clearRefs();
        }
    }

    private static int safeTopInset(Context ctx) {
        int resId = ctx.getResources().getIdentifier("status_bar_height", "dimen", "android");
        int bar = resId > 0 ? ctx.getResources().getDimensionPixelSize(resId) : dp(ctx, 24);
        return bar + dp(ctx, 8);
    }

    private static LinearLayout buildPill(final Context ctx, Palette p) {
        LinearLayout pill = new LinearLayout(ctx);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(ctx, 13), dp(ctx, 9), dp(ctx, 16), dp(ctx, 9));
        pill.setBackground(surfaceBg(ctx, p.surface, p.hairline, 28, 0.75f));
        pill.setElevation(dp(ctx, 10));

        pillDot = new LiveDotView(ctx, p.accent);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(ctx, 16), dp(ctx, 16));
        dlp.setMarginEnd(dp(ctx, 9));
        pill.addView(pillDot, dlp);

        LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);

        LinearLayout top = new LinearLayout(ctx);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        pillRate = tabularText(ctx, "0 KB/s", 14, p.textPrimary, true);
        TextView sep = text(ctx, " · ", 13, p.textTertiary, true);
        pillData = tabularText(ctx, "0 B", 13.5f, p.textSecondary, false);
        top.addView(pillRate);
        top.addView(sep);
        top.addView(pillData);

        pillIp = text(ctx, "--", 11, p.textSecondary, false);
        pillIp.setTypeface(Typeface.MONOSPACE);
        pillIp.setTextDirection(View.TEXT_DIRECTION_LTR);
        pillIp.setLetterSpacing(0.02f);
        pillIp.setPadding(0, dp(ctx, 2), 0, 0);

        col.addView(top);
        col.addView(pillIp);
        pill.addView(col);

        pill.setClickable(true);
        pill.setContentDescription(L.t("Hotspot"));
        pill.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                setExpanded(ctx, true);
            }
        });
        pill.setOnTouchListener(new DragListener(ctx, pill, true, true));
        return pill;
    }

    private static LinearLayout buildPanel(final Context ctx, Palette p) {
        LinearLayout panel = new LinearLayout(ctx);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(ctx, 20), dp(ctx, 16), dp(ctx, 20), dp(ctx, 18));
        panel.setBackground(surfaceBg(ctx, p.surface, p.hairline, 24, 0.75f));
        panel.setElevation(dp(ctx, 14));
        panel.setMinimumWidth(dp(ctx, 326));

        // Draggable minimal header (no redundant "On" badge; the live dot communicates active state)
        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        panelDot = new LiveDotView(ctx, p.accent);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(ctx, 16), dp(ctx, 16));
        dlp.setMarginEnd(dp(ctx, 8));
        header.addView(panelDot, dlp);

        panelTitle = text(ctx, L.t("Hotspot"), 14.5f, p.textPrimary, true);
        panelTitle.setSingleLine(true);
        panelTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        header.addView(panelTitle, new LinearLayout.LayoutParams(0, -2, 1f));

        panelClients = text(ctx, "", 11.5f, p.textSecondary, false);
        panelClients.setPadding(dp(ctx, 8), 0, dp(ctx, 10), 0);
        header.addView(panelClients);

        FrameLayout closeBtn = new FrameLayout(ctx);
        closeBtn.setBackground(surfaceBg(ctx, p.surfaceBtn, 0, 15, 0));
        closeBtn.addView(new Kit.IconView(ctx, Kit.IconView.CLOSE, p.textSecondary),
                new FrameLayout.LayoutParams(dp(ctx, 13), dp(ctx, 13), Gravity.CENTER));
        attachPressMotion(closeBtn);
        closeBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                setExpanded(ctx, false);
            }
        });
        closeBtn.setContentDescription(L.t("Hide"));
        header.addView(closeBtn, new LinearLayout.LayoutParams(dp(ctx, 30), dp(ctx, 30)));
        header.setOnTouchListener(new DragListener(ctx, null, false, false));
        panel.addView(header);

        // Hero live speed + smooth Bezier sparkline (no boxed card clutter)
        LinearLayout hero = new LinearLayout(ctx);
        hero.setOrientation(LinearLayout.HORIZONTAL);
        hero.setGravity(Gravity.CENTER_VERTICAL);
        hero.setPadding(0, dp(ctx, 14), 0, 0);

        LinearLayout heroLeft = new LinearLayout(ctx);
        heroLeft.setOrientation(LinearLayout.VERTICAL);
        panelRateHero = tabularText(ctx, "0 KB/s", 27, p.textPrimary, true);
        panelRateHero.setLetterSpacing(-0.02f);
        heroLeft.addView(panelRateHero);

        panelBreakdown = tabularText(ctx, "↓ 0 B  ·  ↑ 0 B", 11.5f, p.textSecondary, false);
        panelBreakdown.setPadding(0, dp(ctx, 4), 0, 0);
        heroLeft.addView(panelBreakdown);
        hero.addView(heroLeft, new LinearLayout.LayoutParams(0, -2, 1f));

        panelSparkline = new SparklineView(ctx, p.accent, p.accentFillTop);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(ctx, 114), dp(ctx, 42));
        slp.setMarginStart(dp(ctx, 12));
        hero.addView(panelSparkline, slp);
        panel.addView(hero, new LinearLayout.LayoutParams(-1, -2));

        // Whisper-thin hairline divider
        View div1 = new View(ctx);
        div1.setBackgroundColor(p.divider);
        LinearLayout.LayoutParams d1lp = new LinearLayout.LayoutParams(-1, Math.max(1, dp(ctx, 0.5f)));
        d1lp.topMargin = dp(ctx, 14);
        d1lp.bottomMargin = dp(ctx, 12);
        panel.addView(div1, d1lp);

        // Clean 2-column metrics strip: Shared data + IP address
        LinearLayout strip = new LinearLayout(ctx);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        strip.setGravity(Gravity.TOP);

        LinearLayout usedCol = new LinearLayout(ctx);
        usedCol.setOrientation(LinearLayout.VERTICAL);
        panelDataLabel = text(ctx, L.t("Shared data"), 11, p.textTertiary, false);
        usedCol.addView(panelDataLabel);

        LinearLayout usedValRow = new LinearLayout(ctx);
        usedValRow.setOrientation(LinearLayout.HORIZONTAL);
        usedValRow.setGravity(Gravity.CENTER_VERTICAL);
        usedValRow.setPadding(0, dp(ctx, 3), 0, 0);
        panelData = tabularText(ctx, "0 B", 16, p.textPrimary, true);
        usedValRow.addView(panelData);

        TextView resetBtn = text(ctx, L.t("Reset"), 11, p.textSecondary, true);
        resetBtn.setPadding(dp(ctx, 8), dp(ctx, 3), dp(ctx, 8), dp(ctx, 3));
        resetBtn.setBackground(surfaceBg(ctx, p.surfaceBtn, 0, 9, 0));
        attachPressMotion(resetBtn);
        resetBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Hotspot.resetUsage();
            }
        });
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-2, -2);
        rlp.setMarginStart(dp(ctx, 8));
        usedValRow.addView(resetBtn, rlp);
        usedCol.addView(usedValRow);
        strip.addView(usedCol, new LinearLayout.LayoutParams(0, -2, 1f));

        LinearLayout ipCol = new LinearLayout(ctx);
        ipCol.setOrientation(LinearLayout.VERTICAL);
        ipCol.setGravity(Gravity.END);
        ipCol.addView(text(ctx, L.t("IP address"), 11, p.textTertiary, false));
        panelIp = text(ctx, "--", 15, p.textPrimary, true);
        panelIp.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        panelIp.setTextDirection(View.TEXT_DIRECTION_LTR);
        panelIp.setPadding(0, dp(ctx, 3), 0, 0);
        ipCol.addView(panelIp);
        panelIface = text(ctx, "", 10.5f, p.textTertiary, false);
        panelIface.setTypeface(Typeface.MONOSPACE);
        panelIface.setPadding(0, dp(ctx, 1), 0, 0);
        ipCol.addView(panelIface);
        strip.addView(ipCol, new LinearLayout.LayoutParams(-2, -2));

        panel.addView(strip, new LinearLayout.LayoutParams(-1, -2));

        // Sliding QR code drawer (hairline separated, no boxed clutter)
        qrSection = new LinearLayout(ctx);
        qrSection.setOrientation(LinearLayout.VERTICAL);
        qrSection.setGravity(Gravity.CENTER_HORIZONTAL);
        qrSection.setVisibility(View.GONE);

        View divQr = new View(ctx);
        divQr.setBackgroundColor(p.divider);
        LinearLayout.LayoutParams dqLp = new LinearLayout.LayoutParams(-1, Math.max(1, dp(ctx, 0.5f)));
        dqLp.topMargin = dp(ctx, 14);
        dqLp.bottomMargin = dp(ctx, 14);
        qrSection.addView(divQr, dqLp);

        FrameLayout qrFrame = new FrameLayout(ctx);
        qrFrame.setPadding(dp(ctx, 8), dp(ctx, 8), dp(ctx, 8), dp(ctx, 8));
        qrFrame.setBackground(surfaceBg(ctx, 0xFFFFFFFF, p == Palette.LIGHT ? p.hairline : 0, 14, 0.75f));
        qrView = new QrView(ctx);
        int qrPx = dp(ctx, 176);
        qrFrame.addView(qrView, new FrameLayout.LayoutParams(qrPx, qrPx));
        qrSection.addView(qrFrame, new LinearLayout.LayoutParams(-2, -2));

        qrSsid = text(ctx, "", 13.5f, p.textPrimary, true);
        qrSsid.setPadding(0, dp(ctx, 8), 0, 0);
        qrSsid.setGravity(Gravity.CENTER);
        qrSection.addView(qrSsid);

        qrPass = text(ctx, "", 12.5f, p.textSecondary, false);
        qrPass.setTypeface(Typeface.MONOSPACE);
        qrPass.setPadding(0, dp(ctx, 2), 0, 0);
        qrPass.setGravity(Gravity.CENTER);
        qrSection.addView(qrPass);

        qrMissing = text(ctx, L.t("Set hotspot name and password in Tweaks to generate QR code."),
                12, p.textSecondary, false);
        qrMissing.setGravity(Gravity.CENTER);
        qrMissing.setPadding(dp(ctx, 4), dp(ctx, 4), dp(ctx, 4), dp(ctx, 4));
        qrMissing.setVisibility(View.GONE);
        qrSection.addView(qrMissing);

        openAppBtn = text(ctx, L.t("Set Wi-Fi info"), 12, p.accent, true);
        openAppBtn.setPadding(dp(ctx, 14), dp(ctx, 7), dp(ctx, 14), dp(ctx, 7));
        openAppBtn.setBackground(surfaceBg(ctx, p.surfaceBtn, 0, 12, 0));
        attachPressMotion(openAppBtn);
        openAppBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                openTweaks(ctx);
            }
        });
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(-2, -2);
        olp.topMargin = dp(ctx, 6);
        qrSection.addView(openAppBtn, olp);

        panel.addView(qrSection, new LinearLayout.LayoutParams(-1, -2));

        // Minimal flat action bar (zero heavy borders)
        LinearLayout actions = new LinearLayout(ctx);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout qrBtn = new LinearLayout(ctx);
        qrBtn.setOrientation(LinearLayout.HORIZONTAL);
        qrBtn.setGravity(Gravity.CENTER);
        qrBtn.setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10));
        qrBtn.setBackground(surfaceBg(ctx, p.surfaceBtn, 0, 13, 0));
        Kit.IconView qrIcon = new Kit.IconView(ctx, Kit.IconView.QR, p.textPrimary);
        LinearLayout.LayoutParams qilp = new LinearLayout.LayoutParams(dp(ctx, 15), dp(ctx, 15));
        qilp.setMarginEnd(dp(ctx, 7));
        qrBtn.addView(qrIcon, qilp);
        qrToggleText = text(ctx, L.t("QR Code"), 13, p.textPrimary, true);
        qrBtn.addView(qrToggleText);
        attachPressMotion(qrBtn);
        qrBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (shownMotion != SharedMotionController.Mode.OFF && panelView != null) {
                    AutoTransition tr = new AutoTransition();
                    tr.setDuration(shownMotion == SharedMotionController.Mode.FULL ? 220 : 120);
                    tr.setInterpolator(EASE_IN_OUT);
                    TransitionManager.beginDelayedTransition(panelView, tr);
                }
                qrShown = !qrShown;
                updateViews(ctx, lastSnap);
                clampOnScreen(ctx, root);
            }
        });
        LinearLayout.LayoutParams btn1Lp = new LinearLayout.LayoutParams(0, -2, 1f);
        btn1Lp.setMarginEnd(dp(ctx, 10));
        actions.addView(qrBtn, btn1Lp);

        TextView offBtn = text(ctx, L.t("Turn off"), 13, p.dangerText, true);
        offBtn.setGravity(Gravity.CENTER);
        offBtn.setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10));
        offBtn.setBackground(surfaceBg(ctx, p.dangerSurface, 0, 13, 0));
        attachPressMotion(offBtn);
        offBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Hotspot.setEnabled(ctx, false);
                setExpanded(ctx, false);
            }
        });
        actions.addView(offBtn, new LinearLayout.LayoutParams(0, -2, 1f));

        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(-1, -2);
        alp.topMargin = dp(ctx, 16);
        panel.addView(actions, alp);

        return panel;
    }

    private static void setExpanded(Context ctx, boolean open) {
        if (expanded == open && root != null) return;
        expanded = open;
        if (!open) qrShown = false;
        View showTarget = open ? panelContainer : pillView;
        View hideTarget = open ? pillView : panelContainer;
        if (hideTarget != null) {
            hideTarget.animate().cancel();
            hideTarget.setVisibility(View.GONE);
        }
        if (showTarget != null) {
            showTarget.animate().cancel();
            showTarget.setVisibility(View.VISIBLE);
            if (shownMotion == SharedMotionController.Mode.OFF) {
                showTarget.setAlpha(1f);
                showTarget.setScaleX(1f);
                showTarget.setScaleY(1f);
                showTarget.setTranslationY(0f);
            } else {
                boolean full = shownMotion == SharedMotionController.Mode.FULL;
                showTarget.setAlpha(0f);
                showTarget.setScaleX(full ? (open ? 0.90f : 1.08f) : 0.97f);
                showTarget.setScaleY(full ? (open ? 0.90f : 1.08f) : 0.97f);
                showTarget.setTranslationY(full ? (open ? dp(ctx, -6) : dp(ctx, 4)) : 0f);
                showTarget.animate()
                        .alpha(1f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .translationY(0f)
                        .setDuration(full ? 240 : 120)
                        .setInterpolator(EASE_OUT_EXPO)
                        .start();
            }
        }
        updateViews(ctx, lastSnap);
        clampOnScreen(ctx, root);
    }

    private static void clampOnScreen(final Context ctx, final FrameLayout owner) {
        if (owner == null || owner != root || windows == null || lp == null) return;
        owner.post(new Runnable() {
            @Override public void run() {
                if (owner != root || windows == null || lp == null) return;
                DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
                int margin = dp(ctx, 8);
                int topSafe = safeTopInset(ctx);
                int w = Math.max(owner.getWidth(), dp(ctx, 120));
                int h = Math.max(owner.getHeight(), dp(ctx, 56));
                int nx = Math.max(margin, Math.min(Math.max(margin, dm.widthPixels - w - margin), lp.x));
                int ny = Math.max(topSafe, Math.min(Math.max(topSafe, dm.heightPixels - h - margin), lp.y));
                if (nx != lp.x || ny != lp.y) {
                    lp.x = nx;
                    lp.y = ny;
                    try {
                        windows.updateViewLayout(owner, lp);
                    } catch (Throwable ignored) {
                        // detached
                    }
                }
            }
        });
    }

    private static void updateViews(Context ctx, Hotspot.Snapshot s) {
        if (root == null) return;
        String totalStr = HotspotStats.formatBytes(s.totalBytes);
        String rateStr = HotspotStats.formatRate(s.rateBytesPerSec);
        String ipStr = s.ip.isEmpty() ? "--" : s.ip;
        boolean flowing = s.rateBytesPerSec > 1024;

        if (pillDot != null) pillDot.setActiveFlow(flowing);
        if (panelDot != null) panelDot.setActiveFlow(flowing);

        if (pillRate != null) pillRate.setText(rateStr);
        if (pillData != null) pillData.setText(s.mobileFallback ? "~" + totalStr : totalStr);
        if (pillIp != null) pillIp.setText(ipStr);

        if (panelTitle != null) {
            panelTitle.setText(!s.ssid.isEmpty() ? s.ssid : L.t("Hotspot"));
        }
        if (panelClients != null) {
            if (s.clients > 0) {
                panelClients.setText(L.f("~%d connected", s.clients));
                panelClients.setVisibility(View.VISIBLE);
            } else {
                panelClients.setVisibility(View.GONE);
            }
        }
        if (panelRateHero != null) panelRateHero.setText(rateStr);
        if (panelBreakdown != null) {
            // On the SoftAP interface, TX is data sent to clients (their download) and RX is data from clients (their upload)
            panelBreakdown.setText("↓ " + HotspotStats.formatBytes(s.txBytes)
                    + "  ·  ↑ " + HotspotStats.formatBytes(s.rxBytes));
        }
        if (panelSparkline != null) {
            panelSparkline.setSamples(rateHistory, historyCount);
        }
        if (panelDataLabel != null) {
            panelDataLabel.setText(s.mobileFallback
                    ? L.t("Shared data") + " · " + L.t("Est. mobile")
                    : L.t("Shared data"));
        }
        if (panelData != null) panelData.setText(totalStr);
        if (panelIp != null) panelIp.setText(ipStr);
        if (panelIface != null) {
            panelIface.setText(s.iface);
            panelIface.setVisibility(s.iface.isEmpty() ? View.GONE : View.VISIBLE);
        }

        if (qrToggleText != null) {
            qrToggleText.setText(qrShown ? L.t("Hide QR") : L.t("QR Code"));
        }
        if (qrSection != null) {
            qrSection.setVisibility(expanded && qrShown ? View.VISIBLE : View.GONE);
            if (expanded && qrShown) {
                String payload = QrCode.wifiPayload(s.ssid, s.password, s.open);
                boolean verifiedQr = HotspotStats.qrEligible(s.credentialsConfirmed, s.ssid, s.password, s.open);
                View qrFrame = (View) qrView.getParent();
                if (verifiedQr) {
                    qrFrame.setVisibility(View.VISIBLE);
                    qrView.setPayload(payload);
                    qrSsid.setText(s.ssid);
                    qrSsid.setVisibility(View.VISIBLE);
                    qrPass.setText(s.open ? L.t("Open network") : s.password);
                    qrPass.setVisibility(View.VISIBLE);
                    qrMissing.setVisibility(View.GONE);
                    openAppBtn.setVisibility(View.GONE);
                } else {
                    qrFrame.setVisibility(View.GONE);
                    qrSsid.setVisibility(s.ssid.isEmpty() ? View.GONE : View.VISIBLE);
                    qrSsid.setText(s.ssid);
                    qrPass.setVisibility(View.GONE);
                    qrMissing.setText(!payload.isEmpty() && !s.credentialsConfirmed
                            ? L.t("Wi-Fi info not confirmed by the car yet. Open Tweaks to verify.")
                            : L.t("Set hotspot name and password in Tweaks to generate QR code."));
                    qrMissing.setVisibility(View.VISIBLE);
                    openAppBtn.setVisibility(View.VISIBLE);
                }
            }
        }
    }

    private static void openTweaks(Context ctx) {
        try {
            Intent i = new Intent(ctx, MainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            i.putExtra("open_tab", "tweaks");
            ctx.startActivity(i);
            setExpanded(ctx, false);
        } catch (Throwable t) {
            Diag.log("hotspot openTweaks failed", t);
        }
    }

    /** Subtle tactile press spring (skipped when app motion mode is Off). */
    private static void attachPressMotion(final View v) {
        v.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View view, MotionEvent e) {
                if (shownMotion == SharedMotionController.Mode.OFF) return false;
                int a = e.getActionMasked();
                if (a == MotionEvent.ACTION_DOWN) {
                    view.animate().scaleX(0.96f).scaleY(0.96f).setDuration(80).setInterpolator(EASE_EXIT).start();
                } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                    view.animate().scaleX(1f).scaleY(1f)
                            .setDuration(shownMotion == SharedMotionController.Mode.FULL ? 180 : 100)
                            .setInterpolator(shownMotion == SharedMotionController.Mode.FULL
                                    ? new OvershootInterpolator(1.5f) : EASE_OUT_EXPO)
                            .start();
                }
                return false;
            }
        });
    }

    private static final class DragListener implements View.OnTouchListener {
        private static final int SLOP_PX = 12;
        private final Context ctx;
        private final View pressTarget;
        private final boolean snapEdge;
        private final boolean clickOnTap;
        private float downX, downY;
        private int startX, startY;
        private boolean moved;

        DragListener(Context ctx, View pressTarget, boolean snapEdge, boolean clickOnTap) {
            this.ctx = ctx;
            this.pressTarget = pressTarget;
            this.snapEdge = snapEdge;
            this.clickOnTap = clickOnTap;
        }

        @Override public boolean onTouch(View v, MotionEvent e) {
            if (lp == null || windows == null || root == null) return false;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    cancelSnapAnimator();
                    downX = e.getRawX();
                    downY = e.getRawY();
                    startX = lp.x;
                    startY = lp.y;
                    moved = false;
                    if (pressTarget != null && shownMotion != SharedMotionController.Mode.OFF) {
                        pressTarget.animate().scaleX(0.965f).scaleY(0.965f).setDuration(90).start();
                    }
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = e.getRawX() - downX;
                    float dy = e.getRawY() - downY;
                    if (!moved && Math.abs(dx) < SLOP_PX && Math.abs(dy) < SLOP_PX) return true;
                    moved = true;
                    DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
                    int topSafe = safeTopInset(ctx);
                    int w = Math.max(root.getWidth(), dp(ctx, 80));
                    int h = Math.max(root.getHeight(), dp(ctx, 48));
                    lp.x = Math.max(0, Math.min(Math.max(0, dm.widthPixels - w), startX + Math.round(dx)));
                    lp.y = Math.max(topSafe, Math.min(Math.max(topSafe, dm.heightPixels - h), startY + Math.round(dy)));
                    try {
                        windows.updateViewLayout(root, lp);
                    } catch (Throwable ignored) {
                        // detached
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (pressTarget != null && shownMotion != SharedMotionController.Mode.OFF) {
                        pressTarget.animate().scaleX(1f).scaleY(1f)
                                .setDuration(shownMotion == SharedMotionController.Mode.FULL ? 200 : 100)
                                .setInterpolator(shownMotion == SharedMotionController.Mode.FULL
                                        ? new OvershootInterpolator(1.5f) : EASE_OUT_EXPO)
                                .start();
                    }
                    if (moved) {
                        if (snapEdge) {
                            animateEdgeSnap(ctx);
                        }
                    } else if (e.getActionMasked() == MotionEvent.ACTION_UP && clickOnTap) {
                        v.performClick();
                    }
                    return true;
                default:
                    return true;
            }
        }
    }

    /** Gently glides the floating capsule to a clean margin when released near the left or right edge. */
    private static void animateEdgeSnap(final Context ctx) {
        if (root == null || windows == null || lp == null) return;
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        int margin = dp(ctx, 10);
        int w = Math.max(root.getWidth(), dp(ctx, 120));
        int snapZone = dp(ctx, 88);
        int fromX = lp.x;
        int targetX = fromX;
        int rightEdge = Math.max(margin, dm.widthPixels - w - margin);
        if (fromX < snapZone) {
            targetX = margin;
        } else if (rightEdge - fromX < snapZone) {
            targetX = rightEdge;
        }
        Prefs.setHotspotFloatPlace(ctx, targetX, lp.y);
        if (targetX == fromX) return;
        final FrameLayout owner = root;
        final int endX = targetX;
        cancelSnapAnimator();
        if (shownMotion == SharedMotionController.Mode.OFF) {
            lp.x = endX;
            try {
                windows.updateViewLayout(owner, lp);
            } catch (Throwable ignored) {
                // detached
            }
            return;
        }
        snapAnimator = ValueAnimator.ofInt(fromX, endX);
        snapAnimator.setDuration(shownMotion == SharedMotionController.Mode.FULL ? 220 : 110);
        snapAnimator.setInterpolator(EASE_IN_OUT);
        snapAnimator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                if (owner != root || windows == null || lp == null) {
                    a.cancel();
                    return;
                }
                lp.x = (Integer) a.getAnimatedValue();
                try {
                    windows.updateViewLayout(owner, lp);
                } catch (Throwable ignored) {
                    // detached
                }
            }
        });
        snapAnimator.start();
    }

    /** ScrollView capped to display height so the expanded card and Turn Off stay reachable on short displays. */
    private static final class MaxHeightScrollView extends ScrollView {
        private final int maxHeightPx;

        MaxHeightScrollView(Context c, int maxHeightPx) {
            super(c);
            this.maxHeightPx = maxHeightPx;
        }

        @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int maxSpec = MeasureSpec.makeMeasureSpec(maxHeightPx, MeasureSpec.AT_MOST);
            super.onMeasure(widthMeasureSpec, maxSpec);
        }
    }

    /** Minimalist live indicator dot with a gentle breathing halo that responds to active data flow. */
    private static final class LiveDotView extends View {
        private final Paint corePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int accent;
        private ValueAnimator pulse;
        private float phase;
        private boolean activeFlow;

        LiveDotView(Context c, int accent) {
            super(c);
            this.accent = accent;
            corePaint.setStyle(Paint.Style.FILL);
            corePaint.setColor(accent);
            haloPaint.setStyle(Paint.Style.FILL);
            haloPaint.setColor(accent);
        }

        void setActiveFlow(boolean flowing) {
            if (activeFlow == flowing) return;
            activeFlow = flowing;
            if (pulse != null) {
                pulse.setDuration(flowing ? 1500 : 2600);
            }
        }

        private void syncPulse() {
            boolean visible = isAttachedToWindow() && isShown()
                    && ValueAnimator.areAnimatorsEnabled()
                    && shownMotion == SharedMotionController.Mode.FULL;
            if (visible && pulse == null) {
                pulse = ValueAnimator.ofFloat(0f, 1f);
                pulse.setDuration(activeFlow ? 1500 : 2600);
                pulse.setRepeatCount(ValueAnimator.INFINITE);
                pulse.setInterpolator(EASE_IN_OUT);
                pulse.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                    @Override public void onAnimationUpdate(ValueAnimator a) {
                        phase = (Float) a.getAnimatedValue();
                        invalidate();
                    }
                });
                pulse.start();
            } else if (!visible && pulse != null) {
                pulse.cancel();
                pulse = null;
                phase = 0f;
            }
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            syncPulse();
        }

        @Override protected void onVisibilityChanged(View changedView, int visibility) {
            super.onVisibilityChanged(changedView, visibility);
            syncPulse();
        }

        @Override protected void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged(visibility);
            syncPulse();
        }

        @Override protected void onDetachedFromWindow() {
            if (pulse != null) {
                pulse.cancel();
                pulse = null;
            }
            super.onDetachedFromWindow();
        }

        @Override protected void onDraw(Canvas cv) {
            float cx = getWidth() * 0.5f;
            float cy = getHeight() * 0.5f;
            float maxR = Math.min(cx, cy);
            float coreR = maxR * 0.42f;
            float haloR = coreR + (maxR - coreR) * phase;
            int alpha = Math.round((1f - phase) * (activeFlow ? 110 : 55));
            haloPaint.setAlpha(Math.max(0, Math.min(255, alpha)));
            cv.drawCircle(cx, cy, haloR, haloPaint);
            cv.drawCircle(cx, cy, coreR, corePaint);
        }
    }

    /** Smooth Bezier live-throughput sparkline with vertical gradient fade and glowing leading tip. */
    private static final class SparklineView extends View {
        private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dotHaloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path linePath = new Path();
        private final Path fillPath = new Path();
        private final int accent;
        private final int fillTop;
        private final float[] shown = new float[HISTORY_LEN];
        private final float[] start = new float[HISTORY_LEN];
        private final float[] target = new float[HISTORY_LEN];
        private int count;
        private ValueAnimator morph;
        private int lastGradH = -1;

        SparklineView(Context c, int accent, int fillTop) {
            super(c);
            this.accent = accent;
            this.fillTop = fillTop;
            linePaint.setStyle(Paint.Style.STROKE);
            linePaint.setStrokeWidth(dp(c, 1.8f));
            linePaint.setStrokeCap(Paint.Cap.ROUND);
            linePaint.setStrokeJoin(Paint.Join.ROUND);
            linePaint.setColor(accent);
            fillPaint.setStyle(Paint.Style.FILL);
            dotPaint.setStyle(Paint.Style.FILL);
            dotPaint.setColor(accent);
            dotHaloPaint.setStyle(Paint.Style.FILL);
            dotHaloPaint.setColor(accent);
            dotHaloPaint.setAlpha(64);
        }

        void setSamples(float[] samples, int n) {
            int clamped = Math.min(HISTORY_LEN, Math.max(0, n));
            if (clamped == 0) {
                count = 0;
                invalidate();
                return;
            }
            if (count == 0 || !isShown() || !ValueAnimator.areAnimatorsEnabled()
                    || shownMotion == SharedMotionController.Mode.OFF) {
                if (morph != null) {
                    morph.cancel();
                    morph = null;
                }
                for (int i = 0; i < clamped; i++) {
                    shown[i] = samples[i];
                    start[i] = samples[i];
                    target[i] = samples[i];
                }
                count = clamped;
                invalidate();
                return;
            }
            for (int i = 0; i < clamped; i++) {
                start[i] = i < count ? shown[i] : samples[i];
                target[i] = samples[i];
            }
            count = clamped;
            if (morph != null) morph.cancel();
            morph = ValueAnimator.ofFloat(0f, 1f);
            morph.setDuration(shownMotion == SharedMotionController.Mode.FULL ? 380 : 180);
            morph.setInterpolator(EASE_IN_OUT);
            morph.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(ValueAnimator a) {
                    float t = (Float) a.getAnimatedValue();
                    for (int i = 0; i < count; i++) {
                        shown[i] = start[i] + (target[i] - start[i]) * t;
                    }
                    invalidate();
                }
            });
            morph.start();
        }

        private void cancelMorphIfHidden() {
            if (!isShown() && morph != null) {
                morph.cancel();
                morph = null;
            }
        }

        @Override protected void onVisibilityChanged(View changedView, int visibility) {
            super.onVisibilityChanged(changedView, visibility);
            cancelMorphIfHidden();
        }

        @Override protected void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged(visibility);
            cancelMorphIfHidden();
        }

        @Override protected void onDetachedFromWindow() {
            if (morph != null) {
                morph.cancel();
                morph = null;
            }
            super.onDetachedFromWindow();
        }

        @Override protected void onDraw(Canvas cv) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 4 || h <= 4 || count < 2) return;

            if (lastGradH != h) {
                lastGradH = h;
                fillPaint.setShader(new LinearGradient(0, 0, 0, h,
                        fillTop, accent & 0x00FFFFFF, Shader.TileMode.CLAMP));
            }

            float maxVal = 64 * 1024f; // floor at 64 KB/s so idle stays calm at the bottom
            for (int i = 0; i < count; i++) {
                if (shown[i] > maxVal) maxVal = shown[i];
            }
            maxVal *= 1.15f;

            float padTop = h * 0.14f;
            float padBot = h * 0.12f;
            float padRight = dp(getContext(), 4);
            float usableW = w - padRight;
            float usableH = h - padTop - padBot;

            linePath.reset();
            fillPath.reset();
            float prevX = 0f, prevY = 0f;
            for (int i = 0; i < count; i++) {
                float x = (usableW * i) / (count - 1);
                float frac = Math.max(0f, Math.min(1f, shown[i] / maxVal));
                float y = padTop + usableH * (1f - frac);
                if (i == 0) {
                    linePath.moveTo(x, y);
                    fillPath.moveTo(x, h);
                    fillPath.lineTo(x, y);
                } else {
                    float midX = (prevX + x) * 0.5f;
                    linePath.cubicTo(midX, prevY, midX, y, x, y);
                    fillPath.cubicTo(midX, prevY, midX, y, x, y);
                }
                prevX = x;
                prevY = y;
            }
            fillPath.lineTo(prevX, h);
            fillPath.close();

            cv.drawPath(fillPath, fillPaint);
            cv.drawPath(linePath, linePaint);

            // Glowing tip dot at latest sample
            float r = dp(getContext(), 2.6f);
            cv.drawCircle(prevX, prevY, r * 2.1f, dotHaloPaint);
            cv.drawCircle(prevX, prevY, r, dotPaint);
        }
    }

    /** Crisp integer-grid QR Code View with a 4-module white quiet zone. Reusable in overlays and dialogs. */
    static final class QrView extends View {
        private QrCode qr;
        private String lastPayload = "";
        private final Paint paint = new Paint();

        QrView(Context c) {
            super(c);
            paint.setAntiAlias(false);
            paint.setStyle(Paint.Style.FILL);
        }

        void setPayload(String payload) {
            String p = payload == null ? "" : payload;
            if (p.equals(lastPayload)) return;
            lastPayload = p;
            qr = p.isEmpty() ? null : QrCode.encode(p);
            invalidate();
        }

        @Override protected void onDraw(Canvas cv) {
            int w = getWidth();
            int h = getHeight();
            paint.setColor(0xFFFFFFFF);
            cv.drawRect(0, 0, w, h, paint);
            if (qr == null || w <= 0 || h <= 0) return;
            int side = Math.min(w, h);
            int quiet = 4;
            int total = qr.size + quiet * 2;
            int cell = side / total;
            paint.setColor(0xFF000000);
            if (cell >= 1) {
                int ox = (w - cell * total) / 2;
                int oy = (h - cell * total) / 2;
                for (int y = 0; y < qr.size; y++) {
                    int top = oy + (y + quiet) * cell;
                    for (int x = 0; x < qr.size; x++) {
                        if (qr.get(x, y)) {
                            int left = ox + (x + quiet) * cell;
                            cv.drawRect(left, top, left + cell, top + cell, paint);
                        }
                    }
                }
            } else {
                float fCell = (float) side / total;
                float ox = (w - fCell * total) / 2f;
                float oy = (h - fCell * total) / 2f;
                for (int y = 0; y < qr.size; y++) {
                    float top = oy + (y + quiet) * fCell;
                    for (int x = 0; x < qr.size; x++) {
                        if (qr.get(x, y)) {
                            float left = ox + (x + quiet) * fCell;
                            cv.drawRect(left, top, left + fCell + 0.5f, top + fCell + 0.5f, paint);
                        }
                    }
                }
            }
        }
    }

    private static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    private static TextView text(Context c, String s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private static TextView tabularText(Context c, String s, float sp, int color, boolean bold) {
        TextView t = text(c, s, sp, color, bold);
        t.setFontFeatureSettings("tnum");
        return t;
    }

    private static GradientDrawable surfaceBg(Context c, int fill, int stroke, float radiusDp, float strokeDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(c, radiusDp));
        if (stroke != 0 && strokeDp > 0f) {
            d.setStroke(Math.max(1, dp(c, strokeDp)), stroke);
        }
        return d;
    }
}
