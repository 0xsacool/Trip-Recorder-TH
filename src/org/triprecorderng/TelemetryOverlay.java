package org.triprecorderng;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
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
import android.os.Process;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Smooth, ultra-minimal floating telemetry HUD styled for OEM automotive displays.
 *
 * Features & resource discipline:
 *  - OEM day (grey-white) and night (deep midnight navy) automatic palette plus 5 user-selectable
 *    surface themes and 6 restrained accent swatches.
 *  - Supports both Horizontal bar (over Google Maps) and Vertical side-dock (hugging left/right bezel).
 *  - Zero continuous 60 FPS idle animators: calm static status dot with one-shot state ripple only.
 *  - Collapsed mode updates at 1 Hz and skips hidden expanded-card string/sparkline work.
 *  - Custom views cache shaders and allocate zero objects inside onDraw.
 *  - Opacity changes mutate Drawable color in place without detaching the WindowManager view.
 *  - Strictly read-only: never writes anything to the vehicle. All WindowManager calls run on main thread.
 */
final class TelemetryOverlay {
    static final Tweaks.Action PERM_ACTION = new Tweaks.Action();
    static final Tweaks.Action USAGE_PERM_ACTION = new Tweaks.Action();

    /** Immutable resolved OEM automotive color theme. */
    static final class Palette {
        final boolean light;
        final int surfaceRgb;
        final int hairline;
        final int divider;
        final int textPrimary;
        final int textSecondary;
        final int textTertiary;
        final int accent;
        final int accentSoft;
        final int regen;
        final int regenFillTop;
        final int driveLine;
        final int driveFillTop;
        final int cool;
        final int warn;
        final int hot;
        final int surfaceBtn;
        final int dangerSurface;
        final int dangerText;

        private Palette(boolean light, int surfaceRgb, int hairline, int divider,
                        int textPrimary, int textSecondary, int textTertiary,
                        int accent, int regen, int driveLine,
                        int cool, int warn, int hot,
                        int surfaceBtn, int dangerSurface, int dangerText) {
            this.light = light;
            this.surfaceRgb = surfaceRgb;
            this.hairline = hairline;
            this.divider = divider;
            this.textPrimary = textPrimary;
            this.textSecondary = textSecondary;
            this.textTertiary = textTertiary;
            this.accent = accent;
            this.accentSoft = ((light ? 0x1E : 0x26) << 24) | (accent & 0x00FFFFFF);
            this.regen = regen;
            this.regenFillTop = (0x30 << 24) | (regen & 0x00FFFFFF);
            this.driveLine = driveLine;
            this.driveFillTop = (0x2E << 24) | (driveLine & 0x00FFFFFF);
            this.cool = cool;
            this.warn = warn;
            this.hot = hot;
            this.surfaceBtn = surfaceBtn;
            this.dangerSurface = dangerSurface;
            this.dangerText = dangerText;
        }

        // 1. Night OEM: Deep Midnight Navy-Black (ดำ-น้ำเงินเข้ม)
        private static final Palette NAVY_DARK = new Palette(
                false, 0x000E1624, 0x2EA4C0E0, 0x1CA4C0E0,
                0xFFE8EEF5, 0xFF94A6BC, 0xFF6B7E96,
                0xFF6FA3D6, 0xFF5FA896, 0xFF7C9EC2,
                0xFF6FA3D6, 0xFFCFA052, 0xFFD16868,
                0x1CA4C0E0, 0x24D16868, 0xFFDA7E7E);

        // 2. Day OEM: Frosted Pearl Grey-White (เทา-ขาว)
        private static final Palette GREY_LIGHT = new Palette(
                true, 0x00F4F6F9, 0x26182638, 0x1A182638,
                0xFF1A232E, 0xFF566371, 0xFF7C8896,
                0xFF2C618F, 0xFF2E7A67, 0xFF3E5B78,
                0xFF2C618F, 0xFFA46A1A, 0xFFB33B3B,
                0xFFE6EBF0, 0x1AB33B3B, 0xFFA33333);

        // 3. Neutral Matte Graphite (เทากราไฟต์)
        private static final Palette GRAPHITE = new Palette(
                false, 0x001B1E23, 0x26FFFFFF, 0x18FFFFFF,
                0xFFEFEFEF, 0xFFA3ABB4, 0xFF747D87,
                0xFF9FB0C2, 0xFF64A694, 0xFF9AA5B1,
                0xFF78A4CC, 0xFFD0A254, 0xFFD16A6A,
                0x1AFFFFFF, 0x24D16A6A, 0xFFDC8080);

        // 4. Pure Obsidian Black (ดำสนิท)
        private static final Palette OLED_BLACK = new Palette(
                false, 0x0007090C, 0x28D4E2F2, 0x18D4E2F2,
                0xFFE6EBF0, 0xFF8F9BA8, 0xFF63707E,
                0xFF7BA4CC, 0xFF5EA694, 0xFF85A0BA,
                0xFF7BA4CC, 0xFFCE9E52, 0xFFD16868,
                0x19FFFFFF, 0x24D16868, 0xFFDA7E7E);

        // 5. Classic Warm Amber Cockpit (อำพันค็อกพิต — zero-glare night driving)
        private static final Palette AMBER_COCKPIT = new Palette(
                false, 0x00141210, 0x2AF0C27B, 0x1AF0C27B,
                0xFFF0C98A, 0xFFB59668, 0xFF846D4C,
                0xFFD99B4E, 0xFF77A88C, 0xFFC99450,
                0xFF7AA2C4, 0xFFE0A44B, 0xFFD66A5A,
                0x1AF0C27B, 0x24D66A5A, 0xFFE08072);

        private static Palette baseOf(TelemetryOverlayModel.ColorPreset resolved) {
            switch (resolved) {
                case GREY_LIGHT: return GREY_LIGHT;
                case GRAPHITE: return GRAPHITE;
                case OLED_BLACK: return OLED_BLACK;
                case AMBER_COCKPIT: return AMBER_COCKPIT;
                case NAVY_DARK:
                default: return NAVY_DARK;
            }
        }

        /** Restrained accent color adjusted for dark vs light legibility. */
        static int swatchColor(TelemetryOverlayModel.AccentPreset accent, boolean light) {
            if (accent == null || accent == TelemetryOverlayModel.AccentPreset.AUTO) {
                return light ? GREY_LIGHT.accent : NAVY_DARK.accent;
            }
            switch (accent) {
                case STEEL_BLUE: return light ? 0xFF2C618F : 0xFF6FA3D6;
                case SAGE:       return light ? 0xFF2E7A67 : 0xFF5FA896;
                case SILVER:     return light ? 0xFF4F5D6B : 0xFFAEB8C4;
                case AMBER:      return light ? 0xFFA46A1A : 0xFFD4A054;
                case CRIMSON:    return light ? 0xFFAB3B3B : 0xFFD47070;
                default:         return light ? GREY_LIGHT.accent : NAVY_DARK.accent;
            }
        }

        static Palette resolve(TelemetryOverlayModel.ColorPreset preset,
                               TelemetryOverlayModel.AccentPreset accent,
                               boolean dayLight) {
            TelemetryOverlayModel.ColorPreset resolved = TelemetryOverlayModel.resolvePreset(preset, dayLight);
            Palette base = baseOf(resolved);
            if (accent == null || accent == TelemetryOverlayModel.AccentPreset.AUTO) {
                return base;
            }
            int acc = swatchColor(accent, base.light);
            return new Palette(
                    base.light, base.surfaceRgb, base.hairline, base.divider,
                    base.textPrimary, base.textSecondary, base.textTertiary,
                    acc, base.regen, acc,
                    base.cool, base.warn, base.hot,
                    base.surfaceBtn, base.dangerSurface, base.dangerText);
        }

        int surface(int opacityPct) {
            return TelemetryOverlayModel.applyOpacity(surfaceRgb, opacityPct);
        }

        int toneColor(int tone) {
            switch (tone) {
                case TelemetryOverlayModel.TONE_ACCENT: return regen;
                case TelemetryOverlayModel.TONE_COOL: return cool;
                case TelemetryOverlayModel.TONE_WARN: return warn;
                case TelemetryOverlayModel.TONE_HOT: return hot;
                default: return textPrimary;
            }
        }
    }

    private static final PathInterpolator EASE_OUT = new PathInterpolator(0.20f, 0.94f, 0.26f, 1f);
    private static final PathInterpolator EASE_IN_OUT = new PathInterpolator(0.25f, 0.1f, 0.25f, 1f);
    private static final PathInterpolator EASE_EXIT = new PathInterpolator(0.4f, 0f, 1f, 1f);

    private static final Handler mainHandler = new Handler(Looper.getMainLooper());
    private static final Object PERM_LOCK = new Object();

    private static volatile boolean appForeground;
    private static volatile long lastServicePostMs;
    private static volatile double cachedDynamicPer100 = Double.NaN;
    private static volatile long cachedDynamicAtMs;
    private static volatile boolean loadingDynamicRange;

    private static WindowManager windows;
    private static WindowManager.LayoutParams lp;
    private static FrameLayout root;
    private static FrameLayout outgoingView;
    private static WindowManager outgoingWm;
    private static ValueAnimator snapAnimator;
    private static LinearLayout pillView;
    private static GradientDrawable pillBg;
    private static View panelContainer;
    private static ScrollView panelScroll;
    private static LinearLayout panelView;
    private static GradientDrawable panelBg;

    private static Palette shownPalette = Palette.NAVY_DARK;
    private static TelemetryOverlayModel.ColorPreset shownRequestedPreset = TelemetryOverlayModel.ColorPreset.OEM_AUTO;
    private static String shownThemeKey = "";
    private static String shownLang = "";
    private static int shownDisplayW;
    private static int shownDisplayH;
    private static int shownDensityDpi;
    private static int shownFontScalePct;
    private static int shownOpacity = TelemetryOverlayModel.DEFAULT_OPACITY;
    private static int shownSizePct = TelemetryOverlayModel.DEFAULT_SIZE_PCT;
    private static int shownLayout = TelemetryOverlayModel.LAYOUT_HORIZONTAL;
    private static int shownDisplayMode = TelemetryOverlayModel.DISPLAY_ALL_APPS;

    /** Immutable snapshot published exclusively by the single background UsageStats worker. */
    private static final class UsageSnapshot {
        static final UsageSnapshot UNKNOWN = new UsageSnapshot(TelemetryOverlayModel.LAUNCHER_UNKNOWN, 0L, false);
        final int state;
        final long sampledAtMonoMs;
        final boolean permitted;

        UsageSnapshot(int state, long sampledAtMonoMs, boolean permitted) {
            this.state = state;
            this.sampledAtMonoMs = sampledAtMonoMs;
            this.permitted = permitted;
        }
    }

    private static final long USAGE_POLL_INTERVAL_MS = 350L;
    private static final long USAGE_FRESH_MS = 4000L;
    private static final long USAGE_GAP_RESET_MS = 30_000L;
    private static final long USAGE_BOOTSTRAP_COOLDOWN_MS = 5000L;
    private static final TelemetryOverlayModel.LauncherTracker usageTracker = new TelemetryOverlayModel.LauncherTracker();
    private static final Object USAGE_PUB_LOCK = new Object();
    private static final AtomicBoolean usagePollQueued = new AtomicBoolean(false);
    private static final AtomicBoolean usageResetPending = new AtomicBoolean(false);
    private static final AtomicBoolean usageRerunPending = new AtomicBoolean(false);
    private static int usageGen;
    private static volatile UsageSnapshot latestUsage = UsageSnapshot.UNKNOWN;
    private static volatile boolean usageUsedHelperLast;
    private static ExecutorService usageExecutor;
    // Fields owned strictly by the single-threaded usageExecutor worker:
    private static Set<String> cachedHomeComponents = Collections.emptySet();
    private static Set<String> cachedHomePkgs = Collections.emptySet();
    private static long homePkgsCachedAtMs;
    private static long lastUsageSuccessMonoMs;
    private static long lastBootstrapAttemptMonoMs;
    private static int lastWorkerLoggedState = Integer.MIN_VALUE;
    private static volatile long lastUsageDispatchMonoMs;
    private static String shownMetricsKey = "";
    private static List<TelemetryOverlayModel.Metric> shownMetrics = TelemetryOverlayModel.defaultMetrics();
    private static SharedMotionController.Mode shownMotion = SharedMotionController.Mode.REDUCED;
    private static int generation;

    // Pill views
    private static StatusDotView pillDot;
    private static TextView[] pillValueViews;

    // Expanded panel views
    private static StatusDotView panelDot;
    private static TextView panelStatus;
    private static TextView panelPowerHero;
    private static TextView panelSubline;
    private static PowerSparklineView panelSparkline;
    private static TextView panelTempValue;
    private static TextView panelConsValue;
    private static TextView panelConsSub;
    private static TextView panelCellValue;
    private static TextView panelVoltValue;
    private static TextView panelTripValue;
    private static TextView panelRpmValue;

    // Inline customizer views (updated only on user interaction, never on 1 Hz ticks)
    private static LinearLayout customizeSection;
    private static TextView customizeCount;
    private static TextView customizeToggleText;
    private static TextView[] customizeTabViews;
    private static LinearLayout[] customizeTabPages;
    private static LinearLayout customizeOrderStrip;
    private static TextView customizeOrderHint;
    private static LinearLayout customizeQuickMoveRow;
    private static View[] metricTileViews;
    private static TelemetryIcons.MetricIconView[] metricTileIcons;
    private static TextView[] metricTileLabels;
    private static TextView[] metricTileRanks;
    private static View[] layoutCards;
    private static TelemetryIcons.LayoutSchematicView[] layoutSchematics;
    private static TextView[] layoutLabels;
    private static TextView[] displayModeChips;
    private static View[] paletteSwatches;
    private static View[] accentSwatches;
    private static TextView customizeSizeLabel;
    private static TelemetryIcons.OemSliderView customizeSizeSlider;
    private static TextView[] sizeChips;
    private static TextView customizeOpacityLabel;
    private static TelemetryIcons.OemSliderView customizeOpacitySlider;
    private static TextView[] opacityChips;

    private static boolean expanded;
    private static boolean customizeShown;
    private static int customizeTab; // 0 = Metrics, 1 = Colors, 2 = Layout & Size
    private static int pickedOrderIdx = -1;
    private static int collapsedSavedX = Integer.MIN_VALUE;
    private static int collapsedSavedY = Integer.MIN_VALUE;
    private static long lastSyncAtMs;
    private static Context expiryCtx;
    private static final long EXPIRY_CHECK_MS = 3000L;
    private static final Runnable expiryCheck = new Runnable() {
        @Override public void run() {
            Context ctx = expiryCtx;
            if (root == null || ctx == null) return;
            if (SystemClock.elapsedRealtime() - lastSyncAtMs >= 2500L) {
                syncOnMain(ctx);
            } else {
                mainHandler.postDelayed(this, EXPIRY_CHECK_MS);
            }
        }
    };
    private static TelemetryOverlayModel.Snapshot lastSnap = TelemetryOverlayModel.EMPTY;

    // Rolling bipolar power history (kW)
    private static final int HISTORY_LEN = 24;
    private static final long POWER_HISTORY_EXPIRE_MS = 5000L;
    private static final float[] powerHistory = new float[HISTORY_LEN];
    private static int historyCount;
    private static long lastSampleMs;

    private TelemetryOverlay() {}

    static boolean isShowing() {
        return root != null;
    }

    static boolean canDrawOverlay(Context ctx) {
        return Settings.canDrawOverlays(ctx);
    }

    static boolean hasUsageStatsPermission(Context ctx) {
        try {
            AppOpsManager ops = (AppOpsManager) ctx.getSystemService(Context.APP_OPS_SERVICE);
            if (ops == null) return false;
            int mode = ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(), ctx.getPackageName());
            return mode == AppOpsManager.MODE_ALLOWED;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** True when either the shell helper or Android Usage Access can tell whether Launcher is active. */
    static boolean canDetectLauncher(Context ctx) {
        return Hotspot.helperLauncherState() != TelemetryOverlayModel.LAUNCHER_UNKNOWN
                || hasUsageStatsPermission(ctx);
    }

    static boolean isAppForeground() {
        return appForeground;
    }

    /** Detects whether the car head unit / app is currently in daytime light mode for OEM_AUTO. */
    static boolean isDayLightMode(Context ctx) {
        int appMode = Prefs.appearanceMode(ctx);
        if (appMode == Appearance.LIGHT && Prefs.lightAppearanceSupported(ctx)) return true;
        int nightMask = ctx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return nightMask == Configuration.UI_MODE_NIGHT_NO;
    }

    /** Updates foreground app tracking (called from MainActivity onResume/onPause). */
    static void setAppForeground(Context ctx, boolean foreground) {
        appForeground = foreground;
        sync(ctx);
    }

    /** Notifies watchers when Display mode changes so Helper fg wakes and UsageStats re-bootstraps cleanly. */
    static void onDisplayModeChanged(Context ctx) {
        if (ctx == null) return;
        Context app = ctx.getApplicationContext();
        invalidateUsageState();
        if (Prefs.telemetryDisplayMode(app) == TelemetryOverlayModel.DISPLAY_LAUNCHER_ONLY) {
            Hotspot.wakeFgWatcher(app);
            if (Hotspot.helperLauncherState() == TelemetryOverlayModel.LAUNCHER_UNKNOWN) {
                scheduleUsagePoll(app, true);
            }
        }
        sync(app);
    }

    private static void invalidateUsageState() {
        synchronized (USAGE_PUB_LOCK) {
            usageGen++;
            usageResetPending.set(true);
            latestUsage = UsageSnapshot.UNKNOWN;
        }
    }

    /** Called from RecorderService's 250 ms tick; schedules off-thread UsageStats checks at ~350 ms when needed. */
    static void onServiceTick(Context ctx) {
        if (ctx == null) return;
        Context app = ctx.getApplicationContext();
        if (!Prefs.telemetryFloating(app)) {
            if (root != null) sync(app);
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (Prefs.telemetryDisplayMode(app) == TelemetryOverlayModel.DISPLAY_LAUNCHER_ONLY) {
            int helperFg = Hotspot.helperLauncherState();
            if (helperFg != TelemetryOverlayModel.LAUNCHER_UNKNOWN) {
                usageUsedHelperLast = true;
            } else {
                boolean switchedFromHelper = usageUsedHelperLast;
                if (switchedFromHelper) {
                    usageUsedHelperLast = false;
                    invalidateUsageState();
                }
                if (switchedFromHelper || lastUsageDispatchMonoMs == 0L
                        || now < lastUsageDispatchMonoMs
                        || now - lastUsageDispatchMonoMs >= USAGE_POLL_INTERVAL_MS) {
                    scheduleUsagePoll(app, switchedFromHelper);
                }
            }
        }
        long interval = expanded && Prefs.performanceRefresh(app) ? 750L : 1000L;
        if (now - lastServicePostMs < interval) return;
        lastServicePostMs = now;
        sync(app);
    }

    private static synchronized ExecutorService ensureUsageExecutor() {
        if (usageExecutor == null) {
            usageExecutor = Executors.newSingleThreadExecutor(new ThreadFactory() {
                @Override public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "telemetry-usage");
                    t.setDaemon(true);
                    return t;
                }
            });
        }
        return usageExecutor;
    }

    /** Dispatches a single coalesced background UsageStats poll (never blocks the UI thread; never drops forced resets). */
    private static void scheduleUsagePoll(final Context app, boolean forceReset) {
        if (forceReset) {
            usageResetPending.set(true);
            usageRerunPending.set(true);
        }
        if (!usagePollQueued.compareAndSet(false, true)) return;
        lastUsageDispatchMonoMs = SystemClock.elapsedRealtime();
        try {
            ensureUsageExecutor().execute(new Runnable() {
                @Override public void run() {
                    try {
                        do {
                            usageRerunPending.set(false);
                            runUsagePollOnWorker(app);
                        } while (usageRerunPending.get());
                    } finally {
                        usagePollQueued.set(false);
                        if (usageRerunPending.getAndSet(false)) {
                            scheduleUsagePoll(app, false);
                        }
                    }
                }
            });
        } catch (Throwable ignored) {
            usagePollQueued.set(false);
        }
    }

    /** Grants usage-access permission via ADB loopback ONLY on explicit user permission action. */
    static void allowUsagePermission(Context ctx) {
        final Context app = ctx.getApplicationContext();
        synchronized (PERM_LOCK) {
            if (USAGE_PERM_ACTION.state == Tweaks.Action.BUSY) return;
            USAGE_PERM_ACTION.state = Tweaks.Action.BUSY;
            USAGE_PERM_ACTION.detail = "";
        }
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                String when = new SimpleDateFormat("HH:mm", L.dateLocale()).format(new Date());
                try {
                    AdbLoopback.Result r = new AdbLoopback(app).runShell(
                            Hotspot.usagePermissionCommand(app), 20_000);
                    boolean granted = hasUsageStatsPermission(app);
                    if (r.status == AdbLoopback.Status.OK && granted) {
                        USAGE_PERM_ACTION.detail = "";
                        USAGE_PERM_ACTION.state = Tweaks.Action.OK;
                        scheduleUsagePoll(app, true);
                        sync(app);
                    } else if (r.status != AdbLoopback.Status.OK) {
                        USAGE_PERM_ACTION.detail = L.f("failed at %1$s: %2$s", when,
                                r.status.name().toLowerCase(Locale.US).replace('_', ' '));
                        USAGE_PERM_ACTION.state = Tweaks.Action.FAILED;
                    } else {
                        USAGE_PERM_ACTION.detail = L.f("failed at %1$s: %2$s", when, L.t("permission not granted"));
                        USAGE_PERM_ACTION.state = Tweaks.Action.FAILED;
                    }
                    Diag.log("telemetry usage permission: " + r.status + " granted=" + granted);
                } catch (Throwable e) {
                    USAGE_PERM_ACTION.detail = L.f("failed at %s", when);
                    USAGE_PERM_ACTION.state = Tweaks.Action.FAILED;
                    Diag.log("telemetry usage permissions failed", e);
                }
            }
        }, "telemetry-usage-perm");
        t.setDaemon(true);
        t.start();
    }

    private static void refreshHomeComponentsOnWorker(Context ctx) {
        long now = SystemClock.elapsedRealtime();
        if (homePkgsCachedAtMs > 0L && now >= homePkgsCachedAtMs && now - homePkgsCachedAtMs < 60_000L) {
            return;
        }
        Set<String> pkgs = new HashSet<String>();
        Set<String> comps = new HashSet<String>();
        try {
            PackageManager pm = ctx.getPackageManager();
            if (pm != null) {
                Intent home = new Intent(Intent.ACTION_MAIN);
                home.addCategory(Intent.CATEGORY_HOME);
                List<ResolveInfo> list = pm.queryIntentActivities(home, 0);
                if (list != null) {
                    for (int i = 0; i < list.size(); i++) {
                        ResolveInfo ri = list.get(i);
                        if (ri != null && ri.activityInfo != null && ri.activityInfo.packageName != null) {
                            String pn = ri.activityInfo.packageName;
                            pkgs.add(pn);
                            if (ri.activityInfo.name != null && !ri.activityInfo.name.isEmpty()) {
                                comps.add(pn + "/" + ri.activityInfo.name);
                            }
                            if (ri.activityInfo.targetActivity != null && !ri.activityInfo.targetActivity.isEmpty()) {
                                String ta = ri.activityInfo.targetActivity;
                                comps.add(pn + "/" + (ta.startsWith(".") ? pn + ta : ta));
                            }
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
            // fallback to known BYD launcher packages
        }
        cachedHomePkgs = pkgs;
        cachedHomeComponents = comps;
        homePkgsCachedAtMs = now;
    }

    private static boolean isHomeActivityOnWorker(Context ctx, String pkg, String cls) {
        if (pkg == null || pkg.isEmpty()) return false;
        if (TelemetryOverlayModel.isLauncherSubScreen(cls)) return false;
        refreshHomeComponentsOnWorker(ctx);
        if (cls != null && !cls.isEmpty() && cachedHomeComponents.contains(pkg + "/" + cls)) {
            return true;
        }
        return cachedHomePkgs.contains(pkg) || TelemetryOverlayModel.isKnownLauncherPackage(pkg);
    }

    /** Single-owner background UsageStats poll (never invoked on UI thread; atomic generation-guarded publication). */
    private static void runUsagePollOnWorker(Context ctx) {
        final int myGen;
        synchronized (USAGE_PUB_LOCK) {
            myGen = usageGen;
        }
        UsageSnapshot prev = latestUsage;
        long nowMono = SystemClock.elapsedRealtime();
        if (!hasUsageStatsPermission(ctx)) {
            usageTracker.reset();
            lastUsageSuccessMonoMs = 0L;
            synchronized (USAGE_PUB_LOCK) {
                if (myGen == usageGen) latestUsage = UsageSnapshot.UNKNOWN;
            }
            if (prev.state != TelemetryOverlayModel.LAUNCHER_UNKNOWN || prev.permitted) {
                sync(ctx);
            }
            return;
        }
        try {
            android.app.usage.UsageStatsManager usm =
                    (android.app.usage.UsageStatsManager) ctx.getSystemService(Context.USAGE_STATS_SERVICE);
            if (usm == null) return;

            long nowWall = System.currentTimeMillis();
            boolean forceReset = usageResetPending.getAndSet(false);
            boolean gapTooLong = lastUsageSuccessMonoMs > 0L
                    && (nowMono < lastUsageSuccessMonoMs || nowMono - lastUsageSuccessMonoMs > USAGE_GAP_RESET_MS);
            long lastEv = usageTracker.lastEventTimeMs();
            boolean clockRollback = lastEv > nowWall;

            boolean needsBootstrap = forceReset || gapTooLong || clockRollback
                    || usageTracker.state() == TelemetryOverlayModel.LAUNCHER_UNKNOWN || lastEv <= 0L;
            if (forceReset || gapTooLong || clockRollback) {
                usageTracker.reset();
                lastEv = 0L;
            }

            long fromWall;
            if (needsBootstrap) {
                if (!forceReset && lastBootstrapAttemptMonoMs > 0L
                        && nowMono >= lastBootstrapAttemptMonoMs
                        && nowMono - lastBootstrapAttemptMonoMs < USAGE_BOOTSTRAP_COOLDOWN_MS) {
                    // Rate-limit 6-hour bootstrap scans when UsageEvents history is empty; scan recent 15 s instead.
                    fromWall = nowWall - 15_000L;
                } else {
                    lastBootstrapAttemptMonoMs = nowMono;
                    fromWall = nowWall - 6L * 60L * 60L * 1000L;
                }
            } else {
                // Inclusive from lastEv so equal-ms transitions are never dropped; LauncherTracker deduplicates repeats.
                fromWall = Math.max(nowWall - 120_000L, lastEv);
            }

            UsageEvents events = usm.queryEvents(fromWall, nowWall);
            if (events == null) {
                // Treat null UsageEvents as a failed sample so stale HOME expires cleanly rather than refreshing.
                return;
            }
            UsageEvents.Event ev = new UsageEvents.Event();
            while (events.hasNextEvent()) {
                events.getNextEvent(ev);
                int type = ev.getEventType();
                if (type != TelemetryOverlayModel.LauncherTracker.EVENT_RESUMED
                        && type != TelemetryOverlayModel.LauncherTracker.EVENT_PAUSED
                        && type != TelemetryOverlayModel.LauncherTracker.EVENT_STOPPED) {
                    continue;
                }
                String pkg = ev.getPackageName();
                String cls = ev.getClassName();
                usageTracker.applyEvent(type, pkg, cls, isHomeActivityOnWorker(ctx, pkg, cls), ev.getTimeStamp());
            }
            int nextState = usageTracker.state();
            long doneMono = SystemClock.elapsedRealtime();
            boolean published;
            synchronized (USAGE_PUB_LOCK) {
                published = myGen == usageGen;
                if (published) {
                    latestUsage = new UsageSnapshot(nextState, doneMono, true);
                }
            }
            if (!published) return;
            lastUsageSuccessMonoMs = doneMono;
            if (nextState != lastWorkerLoggedState) {
                lastWorkerLoggedState = nextState;
                Diag.log("telemetry usage launcher state=" + nextState);
            }
            if (nextState != prev.state || !prev.permitted) {
                sync(ctx);
            }
        } catch (Throwable ignored) {
            // Do not refresh sampledAtMonoMs on failure so stale state expires cleanly to LAUNCHER_UNKNOWN.
        }
    }

    /** Strictly lock-free, Binder-free UI-thread read of latest Launcher state (zero I/O on main thread). */
    private static int readLauncherStateFast(Context app) {
        if (appForeground) return TelemetryOverlayModel.LAUNCHER_OTHER;
        int helperFg = Hotspot.helperLauncherState();
        if (helperFg != TelemetryOverlayModel.LAUNCHER_UNKNOWN) {
            usageUsedHelperLast = true;
            return helperFg;
        }
        boolean switchedFromHelper = usageUsedHelperLast;
        if (switchedFromHelper) {
            usageUsedHelperLast = false;
            invalidateUsageState();
            scheduleUsagePoll(app, true);
            return TelemetryOverlayModel.LAUNCHER_UNKNOWN;
        }
        UsageSnapshot us = latestUsage;
        long nowMono = SystemClock.elapsedRealtime();
        boolean fresh = us.permitted && us.sampledAtMonoMs > 0L
                && nowMono >= us.sampledAtMonoMs && (nowMono - us.sampledAtMonoMs) <= USAGE_FRESH_MS;
        if (!fresh) {
            scheduleUsagePoll(app, false);
            return TelemetryOverlayModel.LAUNCHER_UNKNOWN;
        }
        return us.state;
    }

    /** Grants overlay permission via ADB loopback when the vehicle data link is enabled. */
    static void allowPermissions(Context ctx) {
        final Context app = ctx.getApplicationContext();
        synchronized (PERM_LOCK) {
            if (PERM_ACTION.state == Tweaks.Action.BUSY) return;
            PERM_ACTION.state = Tweaks.Action.BUSY;
            PERM_ACTION.detail = "";
        }
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                String when = new SimpleDateFormat("HH:mm", L.dateLocale()).format(new Date());
                try {
                    AdbLoopback.Result r = new AdbLoopback(app).runShell(
                            Hotspot.overlayPermissionCommand(app), 20_000);
                    boolean granted = Settings.canDrawOverlays(app);
                    if (r.status == AdbLoopback.Status.OK && granted) {
                        PERM_ACTION.detail = "";
                        PERM_ACTION.state = Tweaks.Action.OK;
                        sync(app);
                    } else if (r.status != AdbLoopback.Status.OK) {
                        PERM_ACTION.detail = L.f("failed at %1$s: %2$s", when,
                                r.status.name().toLowerCase(Locale.US).replace('_', ' '));
                        PERM_ACTION.state = Tweaks.Action.FAILED;
                    } else {
                        PERM_ACTION.detail = L.f("failed at %1$s: %2$s", when, L.t("permission not granted"));
                        PERM_ACTION.state = Tweaks.Action.FAILED;
                    }
                    Diag.log("telemetry overlay permission: " + r.status + " granted=" + granted);
                } catch (Throwable e) {
                    PERM_ACTION.detail = L.f("failed at %s", when);
                    PERM_ACTION.state = Tweaks.Action.FAILED;
                    Diag.log("telemetry overlay permissions failed", e);
                }
            }
        }, "telemetry-perm");
        t.setDaemon(true);
        t.start();
    }

    /** Immediately detaches the overlay on safety/OEM preemption (screen off, BlindSpot, reverse gear). */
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

    static void shutdown() {
        usageUsedHelperLast = false;
        invalidateUsageState();
        preemptForSafety();
    }

    /** Synchronizes visibility, appearance, layout, and live values. Safe to call from any thread. */
    static void sync(Context ctx) {
        if (ctx == null) return;
        final Context app = ctx.getApplicationContext();
        if (Looper.myLooper() == Looper.getMainLooper()) {
            syncOnMain(app);
        } else {
            mainHandler.post(new Runnable() {
                @Override public void run() {
                    syncOnMain(app);
                }
            });
        }
    }

    /** Resets the saved screen placement back to the default corner and repositions if shown. */
    static void resetPosition(Context ctx) {
        final Context app = ctx.getApplicationContext();
        Prefs.clearTelemetryFloatPlace(app);
        mainHandler.post(new Runnable() {
            @Override public void run() {
                collapsedSavedX = Integer.MIN_VALUE;
                collapsedSavedY = Integer.MIN_VALUE;
                if (root != null && windows != null && lp != null) {
                    lp.x = dp(app, 12);
                    lp.y = dp(app, 8);
                    try {
                        windows.updateViewLayout(root, lp);
                    } catch (Throwable ignored) {
                        // detached
                    }
                    clampOnScreen(app, root);
                }
            }
        });
    }

    private static void syncOnMain(Context app) {
        lastSyncAtMs = SystemClock.elapsedRealtime();
        SharedMotionController.Mode motion = Prefs.motionMode(app);
        shownMotion = motion;
        boolean enabled = Prefs.telemetryFloating(app);
        boolean serviceRunning = RecorderService.live.running;
        if (enabled && serviceRunning && Prefs.linkEnabled(app)) {
            Hotspot.ensureSafetyWatcher(app);
        }
        boolean permitted = Settings.canDrawOverlays(app);
        boolean interactive = isScreenInteractive(app);
        boolean blindSpot = BlindSpot.isSuppressingOverlays() || Hotspot.isOemTurnCameraActive();
        boolean reverse = Hotspot.isReverseGear();
        boolean autoHide = Prefs.telemetryAutoHideInApp(app);
        int displayMode = Prefs.telemetryDisplayMode(app);

        // Evaluate immediate safety & visibility gates BEFORE reading launcher state (zero blocking on safety path).
        if (!enabled || !serviceRunning || !permitted || !interactive || blindSpot || reverse) {
            RecorderService.telemetryOverlayVisible = false;
            boolean immediate = !serviceRunning || !permitted || !interactive || blindSpot || reverse
                    || motion == SharedMotionController.Mode.OFF;
            if (immediate) hide();
            else hideAnimated(motion);
            return;
        }

        int launcherState = displayMode == TelemetryOverlayModel.DISPLAY_LAUNCHER_ONLY
                ? readLauncherStateFast(app) : TelemetryOverlayModel.LAUNCHER_UNKNOWN;

        boolean want = TelemetryOverlayModel.shouldShow(
                enabled, serviceRunning, permitted, interactive, appForeground, autoHide,
                blindSpot, reverse, displayMode, launcherState);

        if (!want) {
            RecorderService.telemetryOverlayVisible = false;
            if (motion == SharedMotionController.Mode.OFF) {
                hide();
            } else {
                hideAnimated(motion);
            }
            return;
        }

        List<TelemetryOverlayModel.Metric> metrics = Prefs.telemetryMetrics(app);
        boolean needRange = expanded || metrics.contains(TelemetryOverlayModel.Metric.RANGE);
        maybeRefreshDynamicRangeAsync(app, needRange);
        TelemetryOverlayModel.Snapshot snap = captureSnapshot(app, needRange);
        lastSnap = snap;
        double effPower = TelemetryOverlayModel.effectivePowerKw(snap);
        if (TelemetryOverlayModel.finite(effPower)) {
            recordPowerSample((float) effPower);
        } else if (historyCount > 0 && (lastSampleMs == 0
                || SystemClock.elapsedRealtime() - lastSampleMs >= POWER_HISTORY_EXPIRE_MS)) {
            resetHistory();
        }

        boolean dayLight = isDayLightMode(app);
        TelemetryOverlayModel.ColorPreset preset = Prefs.telemetryPalette(app);
        TelemetryOverlayModel.AccentPreset accent = Prefs.telemetryAccent(app);
        TelemetryOverlayModel.ColorPreset resolvedPreset = TelemetryOverlayModel.resolvePreset(preset, dayLight);
        String themeKey = resolvedPreset.name() + ":" + accent.name();
        String lang = L.current();
        int opacity = Prefs.telemetryOpacity(app);
        int sizePct = Prefs.telemetrySizePct(app);
        int layout = Prefs.telemetryLayout(app);
        String metricsKey = TelemetryOverlayModel.serializeMetrics(metrics);

        DisplayMetrics dm = app.getResources().getDisplayMetrics();
        Configuration cfg = app.getResources().getConfiguration();
        int dispW = dm.widthPixels;
        int dispH = dm.heightPixels;
        int dispDpi = dm.densityDpi;
        int fontPct = Math.round(cfg.fontScale * 100f);
        boolean displayChanged = shownDisplayW != dispW || shownDisplayH != dispH
                || shownDensityDpi != dispDpi || shownFontScalePct != fontPct;

        boolean needsRebuild = root != null && (!shownThemeKey.equals(themeKey)
                || !shownLang.equals(lang)
                || displayChanged
                || shownSizePct != sizePct
                || shownLayout != layout
                || !shownMetricsKey.equals(metricsKey));

        // Hot-apply opacity or selection-ring changes in place when resolved palette/layout is unchanged
        if (root != null && !needsRebuild) {
            boolean refreshDrawer = false;
            if (shownOpacity != opacity) {
                shownOpacity = opacity;
                int surfaceColor = shownPalette.surface(opacity);
                if (pillBg != null) pillBg.setColor(surfaceColor);
                if (panelBg != null) panelBg.setColor(surfaceColor);
                refreshDrawer = true;
            }
            if (shownRequestedPreset != preset) {
                shownRequestedPreset = preset;
                refreshDrawer = true;
            }
            if (shownDisplayMode != displayMode) {
                shownDisplayMode = displayMode;
                refreshDrawer = true;
            }
            if (refreshDrawer && customizeShown) refreshCustomizeDrawer(app);
        }

        int restoreScrollY = 0;
        if (needsRebuild) {
            boolean keepExpanded = expanded;
            boolean keepCustomize = customizeShown;
            int keepTab = customizeTab;
            int keepPicked = pickedOrderIdx;
            int keepSavedX = displayChanged ? Integer.MIN_VALUE : collapsedSavedX;
            int keepSavedY = displayChanged ? Integer.MIN_VALUE : collapsedSavedY;
            restoreScrollY = panelScroll != null ? panelScroll.getScrollY() : 0;
            detachImmediate();
            expanded = keepExpanded;
            customizeShown = keepCustomize;
            customizeTab = keepTab;
            pickedOrderIdx = keepPicked < metrics.size() ? keepPicked : -1;
            collapsedSavedX = keepSavedX;
            collapsedSavedY = keepSavedY;
        }

        if (root == null) {
            Palette pal = Palette.resolve(preset, accent, dayLight);
            shownPalette = pal;
            shownRequestedPreset = preset;
            shownThemeKey = themeKey;
            shownLang = lang;
            shownDisplayW = dispW;
            shownDisplayH = dispH;
            shownDensityDpi = dispDpi;
            shownFontScalePct = fontPct;
            shownMetrics = metrics;
            shownMetricsKey = metricsKey;
            shownSizePct = sizePct;
            shownLayout = layout;
            shownOpacity = opacity;
            show(app, pal, opacity, sizePct, layout, metrics, motion, !needsRebuild);
            if (expanded && customizeShown) refreshCustomizeDrawer(app);
            if (needsRebuild && restoreScrollY > 0 && panelScroll != null) {
                final ScrollView sv = panelScroll;
                final int sy = restoreScrollY;
                sv.post(new Runnable() {
                    @Override public void run() {
                        if (panelScroll == sv) sv.scrollTo(0, sy);
                    }
                });
            }
        }
        RecorderService.telemetryOverlayVisible = root != null;
        if (root != null) {
            scheduleExpiryWatchdog(app);
        }
        updateLiveViews(snap);
    }

    private static void scheduleExpiryWatchdog(Context app) {
        expiryCtx = app;
        mainHandler.removeCallbacks(expiryCheck);
        mainHandler.postDelayed(expiryCheck, EXPIRY_CHECK_MS);
    }

    private static void cancelExpiryWatchdog() {
        mainHandler.removeCallbacks(expiryCheck);
        expiryCtx = null;
    }

    private static void maybeRefreshDynamicRangeAsync(final Context app, boolean needRange) {
        if (!needRange || !Prefs.dynamicRange(app)) return;
        long now = SystemClock.elapsedRealtime();
        if (loadingDynamicRange || (cachedDynamicAtMs != 0 && now - cachedDynamicAtMs < 60_000L)) return;
        loadingDynamicRange = true;
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    cachedDynamicPer100 = TripDb.get(app).dynamicRangeConsumption();
                    cachedDynamicAtMs = SystemClock.elapsedRealtime();
                    if (root != null) sync(app);
                } catch (Throwable ignored) {
                    // fallback to EPA estimate
                } finally {
                    loadingDynamicRange = false;
                }
            }
        }, "telemetry-range");
        t.setDaemon(true);
        t.start();
    }

    private static TelemetryOverlayModel.Snapshot captureSnapshot(Context app, boolean needRange) {
        RecorderService.Live live = RecorderService.live;
        long now = System.currentTimeMillis();
        boolean fresh = live.running && live.lastTickWall > 0
                && now >= live.lastTickWall && now - live.lastTickWall < 10_000L;
        boolean linked = fresh && !"none".equals(live.vehicle) && !"GPS only".equals(live.vehicle);
        boolean driveFresh = live.running && live.driveWall > 0
                && now >= live.driveWall && now - live.driveWall < 2500L;
        boolean motorFresh = linked && driveFresh && live.motorPowerWall > 0
                && now >= live.motorPowerWall && now - live.motorPowerWall < 3500L;
        boolean rpmFresh = linked && driveFresh && live.frontRpmWall > 0
                && now >= live.frontRpmWall && now - live.frontRpmWall < 3500L;
        boolean telemetryFresh = linked && live.telemetryWall > 0
                && now >= live.telemetryWall && now - live.telemetryWall < 12_000L;

        double speed = driveFresh && TelemetryOverlayModel.finite(live.speed) && live.speed >= 0
                ? live.speed : Double.NaN;
        double motorPower = motorFresh && TelemetryOverlayModel.finite(live.motorPower)
                ? live.motorPower : Double.NaN;
        double frontRpm = rpmFresh && TelemetryOverlayModel.finite(live.frontRpm)
                ? live.frontRpm : Double.NaN;
        double soc = linked && TelemetryOverlayModel.finite(live.soc) && live.soc >= 0 && live.soc <= 100
                ? live.soc : Double.NaN;

        double rangeKm = Double.NaN;
        String rangeLabel = "";
        if (needRange) {
            RangeEstimate.Result range = RangeEstimate.calculateWithConsumption(
                    Prefs.dynamicRange(app), soc, Prefs.epaRangeKm(app),
                    Prefs.nominalBatteryKwh(app), cachedDynamicPer100);
            rangeKm = range.km;
            rangeLabel = range.label;
        }

        double[] tel = live.telemetry;
        double minTemp = telemetryFresh && tel != null && tel.length > 0 ? tel[0] : Double.NaN;
        double maxTemp = telemetryFresh && tel != null && tel.length > 1 ? tel[1] : Double.NaN;
        double chargeV = telemetryFresh && tel != null && tel.length > 3 ? tel[3] : Double.NaN;
        double minCell = telemetryFresh && tel != null && tel.length > 4 ? tel[4] : Double.NaN;
        double maxCell = telemetryFresh && tel != null && tel.length > 5 ? tel[5] : Double.NaN;

        Trip cur = RecorderService.current;
        boolean recording = fresh && cur != null;
        double tripDist = cur != null && TelemetryOverlayModel.finite(cur.distanceKm) ? cur.distanceKm : Double.NaN;
        double tripEnergy = cur != null && TelemetryOverlayModel.finite(cur.energyUsed()) ? cur.energyUsed() : Double.NaN;
        double tripAvg = cur != null && TelemetryOverlayModel.finite(cur.energyPer100Km()) && cur.energyPer100Km() > 0
                ? cur.energyPer100Km() : Double.NaN;
        boolean tripEst = cur != null && cur.energyIsEstimate();
        long tripSec = cur != null ? cur.drivingSec() : 0L;

        String chgStatus = ChargeRecorder.status;
        boolean charging = linked && chgStatus != null && !chgStatus.isEmpty() && ChargeRecorder.current != null;
        double chgPower = charging ? ChargeRecorder.livePowerKw : Double.NaN;

        return new TelemetryOverlayModel.Snapshot(
                live.running, fresh, linked, driveFresh, telemetryFresh, recording,
                charging, chgStatus, chgPower,
                speed, motorPower, frontRpm, soc, rangeKm, rangeLabel,
                minTemp, maxTemp, minCell, maxCell, chargeV,
                tripDist, tripEnergy, tripAvg, tripEst, tripSec);
    }

    private static boolean isScreenInteractive(Context ctx) {
        try {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            return pm != null && pm.isInteractive();
        } catch (Throwable ignored) {
            return false;
        }
    }

    static void hide() {
        generation++;
        RecorderService.telemetryOverlayVisible = false;
        cancelExpiryWatchdog();
        resetHistory();
        cancelSnapAnimator();
        clearOutgoingImmediate();
        detachImmediate();
    }

    private static void hideAnimated(SharedMotionController.Mode motion) {
        final FrameLayout out = root;
        final WindowManager wm = windows;
        final WindowManager.LayoutParams outLp = lp;
        if (out == null || wm == null) {
            cancelExpiryWatchdog();
            resetHistory();
            return;
        }
        final int myGen = ++generation;
        RecorderService.telemetryOverlayVisible = false;
        cancelExpiryWatchdog();
        cancelSnapAnimator();
        clearOutgoingImmediate();
        resetHistory();
        clearRefs();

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

        long dur = motion == SharedMotionController.Mode.FULL ? 150 : 100;
        float endScale = motion == SharedMotionController.Mode.FULL ? 0.94f : 0.97f;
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
        cancelExpiryWatchdog();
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
        pillBg = null;
        panelContainer = null;
        panelScroll = null;
        panelView = null;
        panelBg = null;
        pillDot = null;
        pillValueViews = null;
        panelDot = null;
        panelStatus = null;
        panelPowerHero = null;
        panelSubline = null;
        panelSparkline = null;
        panelTempValue = null;
        panelConsValue = null;
        panelConsSub = null;
        panelCellValue = null;
        panelVoltValue = null;
        panelTripValue = null;
        panelRpmValue = null;
        customizeSection = null;
        customizeCount = null;
        customizeToggleText = null;
        customizeTabViews = null;
        customizeTabPages = null;
        customizeOrderStrip = null;
        customizeOrderHint = null;
        customizeQuickMoveRow = null;
        metricTileViews = null;
        metricTileIcons = null;
        metricTileLabels = null;
        metricTileRanks = null;
        layoutCards = null;
        layoutSchematics = null;
        layoutLabels = null;
        displayModeChips = null;
        paletteSwatches = null;
        accentSwatches = null;
        customizeSizeLabel = null;
        customizeSizeSlider = null;
        sizeChips = null;
        customizeOpacityLabel = null;
        customizeOpacitySlider = null;
        opacityChips = null;
        shownDisplayW = 0;
        shownDisplayH = 0;
        shownDensityDpi = 0;
        shownFontScalePct = 0;
        expanded = false;
        customizeShown = false;
        customizeTab = 0;
        pickedOrderIdx = -1;
        collapsedSavedX = Integer.MIN_VALUE;
        collapsedSavedY = Integer.MIN_VALUE;
    }

    private static void resetHistory() {
        historyCount = 0;
        lastSampleMs = 0;
        for (int i = 0; i < HISTORY_LEN; i++) powerHistory[i] = 0f;
    }

    private static void recordPowerSample(float kw) {
        long now = SystemClock.elapsedRealtime();
        if (historyCount == 0) {
            powerHistory[0] = kw;
            powerHistory[1] = kw;
            historyCount = 2;
            lastSampleMs = now;
            return;
        }
        if (now - lastSampleMs < 750L) {
            powerHistory[historyCount - 1] = kw;
            return;
        }
        lastSampleMs = now;
        if (historyCount < HISTORY_LEN) {
            powerHistory[historyCount++] = kw;
        } else {
            System.arraycopy(powerHistory, 1, powerHistory, 0, HISTORY_LEN - 1);
            powerHistory[HISTORY_LEN - 1] = kw;
        }
    }

    private static void show(final Context ctx, Palette p, int opacity, int sizePct, int layout,
                             List<TelemetryOverlayModel.Metric> metrics, SharedMotionController.Mode motion,
                             boolean animateEntrance) {
        try {
            cancelSnapAnimator();
            clearOutgoingImmediate();
            windows = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            if (windows == null) return;

            generation++;
            shownPalette = p;
            shownOpacity = opacity;
            shownSizePct = sizePct;
            shownLayout = layout;
            shownDisplayMode = Prefs.telemetryDisplayMode(ctx);
            shownMetrics = metrics;
            shownMetricsKey = TelemetryOverlayModel.serializeMetrics(metrics);
            shownMotion = motion;

            float pillScale = TelemetryOverlayModel.scaleFactorFromPct(sizePct);
            float panelScale = Math.max(0.88f, Math.min(1.12f, pillScale));
            int surfaceColor = p.surface(opacity);

            root = new FrameLayout(ctx);
            root.setClipChildren(false);
            root.setClipToPadding(false);
            int pad = dp(ctx, 6);
            root.setPadding(pad, pad, pad, pad);

            DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
            int statusBarH = safeTopInset(ctx);

            int maxAvailW = Math.max(dp(ctx, 200), dm.widthPixels - pad * 2 - dp(ctx, 8));
            int maxAvailH = Math.max(dp(ctx, 160), dm.heightPixels - statusBarH - pad * 2 - dp(ctx, 12));

            // Measure actual built pill using the wider rendered pixel width of live vs worst-case sample values
            // so placeholders ("--") or narrow values never later expand past display bounds.
            pillView = buildPill(ctx, p, surfaceColor, pillScale, layout, metrics);
            if (pillValueViews != null) {
                for (int i = 0; i < pillValueViews.length && i < metrics.size(); i++) {
                    TextView tv = pillValueViews[i];
                    if (tv != null) {
                        TelemetryOverlayModel.Metric m = metrics.get(i);
                        String liveVal = lastSnap != null ? TelemetryOverlayModel.pillValue(m, lastSnap) : "--";
                        String maxVal = TelemetryOverlayModel.maxPillSample(m);
                        float liveW = tv.getPaint().measureText(liveVal);
                        float maxW = tv.getPaint().measureText(maxVal);
                        tv.setText(liveW >= maxW ? liveVal : maxVal);
                    }
                }
            }
            pillView.measure(
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            int measuredW = pillView.getMeasuredWidth();
            int measuredH = pillView.getMeasuredHeight();
            if (measuredW > maxAvailW || measuredH > maxAvailH) {
                float wRatio = measuredW > maxAvailW ? (maxAvailW / (float) measuredW) : 1f;
                float hRatio = measuredH > maxAvailH ? (maxAvailH / (float) measuredH) : 1f;
                float fittedScale = Math.max(0.50f, pillScale * Math.min(wRatio, hRatio) * 0.96f);
                pillView = buildPill(ctx, p, surfaceColor, fittedScale, layout, metrics);
            } else if (pillValueViews != null && lastSnap != null) {
                for (int i = 0; i < pillValueViews.length && i < metrics.size(); i++) {
                    if (pillValueViews[i] != null) {
                        pillValueViews[i].setText(TelemetryOverlayModel.pillValue(metrics.get(i), lastSnap));
                    }
                }
            }

            int panelW = Math.min(dp(ctx, 344 * panelScale), Math.max(dp(ctx, 276), dm.widthPixels - dp(ctx, 24)));
            int maxBodyH = Math.max(dp(ctx, 180), dm.heightPixels - statusBarH - dp(ctx, 148));
            panelContainer = buildPanelCard(ctx, p, surfaceColor, panelScale, panelW, maxBodyH);

            pillView.setVisibility(expanded ? View.GONE : View.VISIBLE);
            panelContainer.setVisibility(expanded ? View.VISIBLE : View.GONE);
            // Pill uses WRAP_CONTENT in both orientations (no MATCH_PARENT children inside) so its
            // border expands freely around live values at 75%-140%; panelContainer keeps bounded panelW.
            root.addView(pillView, new FrameLayout.LayoutParams(-2, -2));
            root.addView(panelContainer, new FrameLayout.LayoutParams(panelW, -2));

            lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    2038, // TYPE_APPLICATION_OVERLAY
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;

            // Without FLAG_LAYOUT_IN_SCREEN, Android already starts lp.y = 0 cleanly below the status bar.
            int[] saved = Prefs.telemetryFloatPlace(ctx);
            if (saved != null) {
                lp.x = Math.max(0, Math.min(Math.max(0, dm.widthPixels - dp(ctx, 100)), saved[0]));
                lp.y = Math.max(0, Math.min(Math.max(0, dm.heightPixels - dp(ctx, 64)), saved[1]));
            } else {
                lp.x = dp(ctx, 12);
                lp.y = dp(ctx, 8);
            }

            final FrameLayout owner = root;
            root.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                @Override public void onLayoutChange(View v, int l, int t, int r, int b,
                                                     int ol, int ot, int or, int ob) {
                    if (v == root && (r - l != or - ol || b - t != ob - ot)) {
                        clampOnScreen(ctx, owner);
                    }
                }
            });

            if (!animateEntrance || motion == SharedMotionController.Mode.OFF) {
                windows.addView(root, lp);
                clampOnScreen(ctx, owner);
            } else {
                boolean full = motion == SharedMotionController.Mode.FULL;
                root.setAlpha(0f);
                root.setScaleX(full ? 0.94f : 0.97f);
                root.setScaleY(full ? 0.94f : 0.97f);
                root.setTranslationY(full ? dp(ctx, 5) : 0f);
                windows.addView(root, lp);
                clampOnScreen(ctx, owner);
                root.animate()
                        .alpha(1f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .translationY(0f)
                        .setDuration(full ? 190 : 100)
                        .setInterpolator(EASE_OUT)
                        .start();
            }
        } catch (Throwable t) {
            Diag.log("telemetry overlay failed", t);
            clearRefs();
        }
    }

    private static LinearLayout buildPill(final Context ctx, Palette p, int surfaceColor, float scale,
                                          int layout, List<TelemetryOverlayModel.Metric> metrics) {
        boolean vertical = layout == TelemetryOverlayModel.LAYOUT_VERTICAL;
        LinearLayout pill = new LinearLayout(ctx);
        pill.setOrientation(vertical ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        pill.setGravity(vertical ? Gravity.START : Gravity.CENTER_VERTICAL);
        if (vertical) {
            pill.setPadding(dp(ctx, 12 * scale), dp(ctx, 10 * scale), dp(ctx, 13 * scale), dp(ctx, 10 * scale));
            pill.setMinimumWidth(dp(ctx, 96 * scale));
            // Use LinearLayout middle dividers instead of MATCH_PARENT views so WRAP_CONTENT never stretches full-screen
            GradientDrawable vDiv = new GradientDrawable();
            vDiv.setColor(p.divider);
            vDiv.setSize(1, Math.max(1, dp(ctx, 0.75f)));
            pill.setDividerDrawable(vDiv);
            pill.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
        } else {
            pill.setPadding(dp(ctx, 13 * scale), dp(ctx, 8.5f * scale), dp(ctx, 15 * scale), dp(ctx, 8.5f * scale));
        }
        pillBg = surfaceBg(ctx, surfaceColor, p.hairline, 18 * scale, 0.85f);
        pill.setBackground(pillBg);
        pill.setElevation(dp(ctx, 4));

        if (vertical) {
            // Slim vertical side-dock header: calm dot + compact EV mark (WRAP_CONTENT so border expands cleanly)
            LinearLayout vHead = new LinearLayout(ctx);
            vHead.setOrientation(LinearLayout.HORIZONTAL);
            vHead.setGravity(Gravity.CENTER_VERTICAL);
            vHead.setPadding(0, 0, 0, dp(ctx, 6 * scale));
            pillDot = new StatusDotView(ctx, p.accent);
            vHead.addView(pillDot, new LinearLayout.LayoutParams(dp(ctx, 10 * scale), dp(ctx, 10 * scale)));
            TextView evTag = text(ctx, "EV", 9.5f * scale, p.textTertiary, true);
            LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(-2, -2);
            elp.setMarginStart(dp(ctx, 8 * scale));
            vHead.addView(evTag, elp);
            pill.addView(vHead, new LinearLayout.LayoutParams(-2, -2));
        } else {
            pillDot = new StatusDotView(ctx, p.accent);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(ctx, 11 * scale), dp(ctx, 11 * scale));
            dlp.setMarginEnd(dp(ctx, 9 * scale));
            pill.addView(pillDot, dlp);
        }

        pillValueViews = new TextView[metrics.size()];
        for (int i = 0; i < metrics.size(); i++) {
            if (!vertical && i > 0) {
                View sep = new View(ctx);
                sep.setBackgroundColor(p.divider);
                LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                        Math.max(1, dp(ctx, 0.75f)), dp(ctx, 24 * scale));
                slp.setMarginStart(dp(ctx, 10 * scale));
                slp.setMarginEnd(dp(ctx, 10 * scale));
                pill.addView(sep, slp);
            }
            TelemetryOverlayModel.Metric m = metrics.get(i);
            LinearLayout cell = new LinearLayout(ctx);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER_VERTICAL);
            if (vertical) {
                int vPad = dp(ctx, 6 * scale);
                cell.setPadding(0, vPad, 0, i == metrics.size() - 1 ? 0 : vPad);
            }

            // Explicit WRAP_CONTENT width is critical: default MATCH_PARENT on a vertical LinearLayout
            // causes single-line TextView.checkForRelayout() to skip requestLayout() when text grows
            // (e.g. "--" -> "≈22.4"), clipping live values instead of expanding the capsule border.
            TextView lbl = text(ctx, shortLabel(m), 9.5f * scale, p.textTertiary, false);
            lbl.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            lbl.setSingleLine(true);
            lbl.setLetterSpacing(0.02f);
            cell.addView(lbl, new LinearLayout.LayoutParams(-2, -2));

            TextView val = tabularText(ctx, "--", 14.5f * scale, p.textPrimary, true);
            val.setSingleLine(true);
            val.setPadding(0, dp(ctx, 2.5f * scale), dp(ctx, 2 * scale), 0);
            cell.addView(val, new LinearLayout.LayoutParams(-2, -2));
            pillValueViews[i] = val;

            pill.addView(cell, new LinearLayout.LayoutParams(-2, -2));
        }

        pill.setClickable(true);
        pill.setContentDescription(L.t("Floating telemetry"));
        pill.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                setExpanded(ctx, true);
            }
        });
        pill.setOnTouchListener(new DragListener(ctx, pill, true, true));
        return pill;
    }

    /**
     * Builds the expanded card with a pinned draggable header, pinned footer action bar, and
     * rounded clipped outer frame so rounded corners never clip flat when scrolling.
     */
    private static LinearLayout buildPanelCard(final Context ctx, final Palette p, int surfaceColor,
                                               final float scale, int panelWidthPx, int maxBodyHeightPx) {
        LinearLayout frame = new LinearLayout(ctx);
        frame.setOrientation(LinearLayout.VERTICAL);
        frame.setPadding(dp(ctx, 15 * scale), dp(ctx, 12 * scale), dp(ctx, 15 * scale), dp(ctx, 13 * scale));
        panelBg = surfaceBg(ctx, surfaceColor, p.hairline, 18 * scale, 0.85f);
        frame.setBackground(panelBg);
        frame.setClipToOutline(true);
        frame.setElevation(dp(ctx, 8));
        frame.setMinimumWidth(panelWidthPx);

        // Pinned draggable header (never scrolls out of reach)
        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        panelDot = new StatusDotView(ctx, p.accent);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(ctx, 11 * scale), dp(ctx, 11 * scale));
        dlp.setMarginEnd(dp(ctx, 8 * scale));
        header.addView(panelDot, dlp);

        TextView title = text(ctx, L.t("EV Telemetry"), 13.5f * scale, p.textPrimary, true);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));

        panelStatus = text(ctx, "", 10.5f * scale, p.textSecondary, false);
        panelStatus.setPadding(dp(ctx, 8 * scale), 0, dp(ctx, 10 * scale), 0);
        header.addView(panelStatus);

        FrameLayout closeBtn = new FrameLayout(ctx);
        closeBtn.setBackground(surfaceBg(ctx, p.surfaceBtn, 0, 14 * scale, 0));
        closeBtn.addView(new Kit.IconView(ctx, Kit.IconView.CLOSE, p.textSecondary),
                new FrameLayout.LayoutParams(dp(ctx, 12 * scale), dp(ctx, 12 * scale), Gravity.CENTER));
        attachPressMotion(closeBtn);
        closeBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                setExpanded(ctx, false);
            }
        });
        closeBtn.setContentDescription(L.t("Collapse"));
        header.addView(closeBtn, new LinearLayout.LayoutParams(dp(ctx, 28 * scale), dp(ctx, 28 * scale)));
        header.setOnTouchListener(new DragListener(ctx, null, false, false));
        frame.addView(header, new LinearLayout.LayoutParams(-1, -2));

        // Scrollable middle body
        LinearLayout body = new LinearLayout(ctx);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setClipChildren(false);
        body.setClipToPadding(false);
        panelView = body;

        // Hero live power + calm bipolar sparkline
        LinearLayout hero = new LinearLayout(ctx);
        hero.setOrientation(LinearLayout.HORIZONTAL);
        hero.setGravity(Gravity.CENTER_VERTICAL);
        hero.setPadding(0, dp(ctx, 10 * scale), 0, 0);

        LinearLayout heroLeft = new LinearLayout(ctx);
        heroLeft.setOrientation(LinearLayout.VERTICAL);
        panelPowerHero = tabularText(ctx, "-- kW", 23.5f * scale, p.textPrimary, true);
        panelPowerHero.setLetterSpacing(-0.02f);
        heroLeft.addView(panelPowerHero);

        panelSubline = tabularText(ctx, "-- km/h · --% · -- km", 11f * scale, p.textSecondary, false);
        panelSubline.setPadding(0, dp(ctx, 3 * scale), 0, 0);
        heroLeft.addView(panelSubline);
        hero.addView(heroLeft, new LinearLayout.LayoutParams(0, -2, 1f));

        panelSparkline = new PowerSparklineView(ctx, p.driveLine, p.driveFillTop, p.regen, p.regenFillTop, p.divider);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(ctx, 104 * scale), dp(ctx, 36 * scale));
        slp.setMarginStart(dp(ctx, 10 * scale));
        hero.addView(panelSparkline, slp);
        body.addView(hero, new LinearLayout.LayoutParams(-1, -2));

        body.addView(hairline(ctx, p.divider, 10 * scale, 9 * scale));

        // Primary EV metrics: Battery Temp & Consumption
        LinearLayout row1 = twoColRow(ctx);
        LinearLayout cTemp = metricCol(ctx, L.t("Battery temp (min/max)"), p, scale, false);
        panelTempValue = tabularText(ctx, "-- °C", 14.5f * scale, p.textPrimary, true);
        panelTempValue.setPadding(0, dp(ctx, 2 * scale), 0, 0);
        cTemp.addView(panelTempValue);
        row1.addView(cTemp, new LinearLayout.LayoutParams(0, -2, 1f));

        LinearLayout cCons = metricCol(ctx, L.t("Consumption (kWh/100km)"), p, scale, true);
        panelConsValue = tabularText(ctx, "--", 14.5f * scale, p.textPrimary, true);
        panelConsValue.setPadding(0, dp(ctx, 2 * scale), 0, 0);
        cCons.addView(panelConsValue);
        panelConsSub = tabularText(ctx, "", 10.5f * scale, p.textTertiary, false);
        panelConsSub.setPadding(0, dp(ctx, 1 * scale), 0, 0);
        cCons.addView(panelConsSub);
        row1.addView(cCons, new LinearLayout.LayoutParams(0, -2, 1f));
        body.addView(row1, new LinearLayout.LayoutParams(-1, -2));

        // Secondary EV metrics: Cell V, Pack V, Trip, Front RPM
        LinearLayout row2 = twoColRow(ctx);
        row2.setPadding(0, dp(ctx, 8 * scale), 0, 0);
        LinearLayout cCell = metricCol(ctx, L.t("Cell voltage"), p, scale, false);
        panelCellValue = tabularText(ctx, "-- V", 12.5f * scale, p.textPrimary, true);
        panelCellValue.setPadding(0, dp(ctx, 2 * scale), 0, 0);
        cCell.addView(panelCellValue);
        row2.addView(cCell, new LinearLayout.LayoutParams(0, -2, 1.25f));

        LinearLayout cVolt = metricCol(ctx, L.t("Pack voltage"), p, scale, true);
        panelVoltValue = tabularText(ctx, "-- V", 12.5f * scale, p.textPrimary, true);
        panelVoltValue.setPadding(0, dp(ctx, 2 * scale), 0, 0);
        cVolt.addView(panelVoltValue);
        row2.addView(cVolt, new LinearLayout.LayoutParams(0, -2, 0.75f));
        body.addView(row2, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout row3 = twoColRow(ctx);
        row3.setPadding(0, dp(ctx, 8 * scale), 0, 0);
        LinearLayout cTrip = metricCol(ctx, L.t("Current trip"), p, scale, false);
        panelTripValue = tabularText(ctx, "--", 12.5f * scale, p.textPrimary, true);
        panelTripValue.setPadding(0, dp(ctx, 2 * scale), 0, 0);
        cTrip.addView(panelTripValue);
        row3.addView(cTrip, new LinearLayout.LayoutParams(0, -2, 1.25f));

        LinearLayout cRpm = metricCol(ctx, L.t("Front motor RPM"), p, scale, true);
        panelRpmValue = tabularText(ctx, "--", 12.5f * scale, p.textPrimary, true);
        panelRpmValue.setPadding(0, dp(ctx, 2 * scale), 0, 0);
        cRpm.addView(panelRpmValue);
        row3.addView(cRpm, new LinearLayout.LayoutParams(0, -2, 0.75f));
        body.addView(row3, new LinearLayout.LayoutParams(-1, -2));

        // Clean 3-tab Inline Customize drawer
        customizeSection = buildCustomizeDrawer(ctx, p, scale);
        customizeSection.setVisibility(expanded && customizeShown ? View.VISIBLE : View.GONE);
        body.addView(customizeSection, new LinearLayout.LayoutParams(-1, -2));

        MaxHeightScrollView sv = new MaxHeightScrollView(ctx, maxBodyHeightPx);
        sv.setVerticalScrollBarEnabled(false);
        sv.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        sv.addView(body, new FrameLayout.LayoutParams(-1, -2));
        panelScroll = sv;
        frame.addView(sv, new LinearLayout.LayoutParams(-1, -2));

        // Pinned flat footer: Customize | Open app | Hide
        LinearLayout actions = new LinearLayout(ctx);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);

        customizeToggleText = text(ctx, customizeShown ? L.t("Done") : L.t("Customize"),
                12f * scale, p.textPrimary, true);
        customizeToggleText.setGravity(Gravity.CENTER);
        customizeToggleText.setSingleLine(true);
        customizeToggleText.setPadding(dp(ctx, 10 * scale), dp(ctx, 8 * scale),
                dp(ctx, 10 * scale), dp(ctx, 8 * scale));
        customizeToggleText.setBackground(surfaceBg(ctx, p.surfaceBtn, 0, 11 * scale, 0));
        attachPressMotion(customizeToggleText);
        customizeToggleText.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                customizeShown = !customizeShown;
                if (!customizeShown) pickedOrderIdx = -1;
                refreshCustomizeDrawer(ctx);
                if (customizeShown && customizeSection != null && shownMotion != SharedMotionController.Mode.OFF) {
                    customizeSection.setAlpha(0f);
                    customizeSection.animate().alpha(1f)
                            .setDuration(shownMotion == SharedMotionController.Mode.FULL ? 150 : 85)
                            .setInterpolator(EASE_OUT).start();
                }
                clampOnScreen(ctx, root);
            }
        });
        LinearLayout.LayoutParams b1 = new LinearLayout.LayoutParams(0, -2, 1.15f);
        b1.setMarginEnd(dp(ctx, 8 * scale));
        actions.addView(customizeToggleText, b1);

        TextView appBtn = text(ctx, L.t("Open app"), 12f * scale, p.accent, true);
        appBtn.setGravity(Gravity.CENTER);
        appBtn.setSingleLine(true);
        appBtn.setPadding(dp(ctx, 10 * scale), dp(ctx, 8 * scale),
                dp(ctx, 10 * scale), dp(ctx, 8 * scale));
        appBtn.setBackground(surfaceBg(ctx, p.surfaceBtn, 0, 11 * scale, 0));
        attachPressMotion(appBtn);
        appBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                openApp(ctx, null);
            }
        });
        LinearLayout.LayoutParams b2 = new LinearLayout.LayoutParams(0, -2, 1f);
        b2.setMarginEnd(dp(ctx, 8 * scale));
        actions.addView(appBtn, b2);

        TextView hideBtn = text(ctx, L.t("Hide"), 12f * scale, p.dangerText, true);
        hideBtn.setGravity(Gravity.CENTER);
        hideBtn.setSingleLine(true);
        hideBtn.setPadding(dp(ctx, 10 * scale), dp(ctx, 8 * scale),
                dp(ctx, 10 * scale), dp(ctx, 8 * scale));
        hideBtn.setBackground(surfaceBg(ctx, p.dangerSurface, 0, 11 * scale, 0));
        attachPressMotion(hideBtn);
        hideBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Prefs.setTelemetryFloating(ctx, false);
                Hotspot.onTelemetryToggleChanged(ctx, false);
                sync(ctx);
            }
        });
        actions.addView(hideBtn, new LinearLayout.LayoutParams(0, -2, 0.85f));

        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(-1, -2);
        alp.topMargin = dp(ctx, 10 * scale);
        frame.addView(actions, alp);

        return frame;
    }

    private static LinearLayout buildCustomizeDrawer(final Context ctx, final Palette p, final float scale) {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setClipChildren(false);
        box.setClipToPadding(false);
        box.addView(hairline(ctx, p.divider, 10 * scale, 8 * scale));

        // Segmented 3-tab switcher: Metrics | Theme | Size
        LinearLayout tabRow = new LinearLayout(ctx);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        tabRow.setPadding(dp(ctx, 3 * scale), dp(ctx, 3 * scale), dp(ctx, 3 * scale), dp(ctx, 3 * scale));
        tabRow.setBackground(surfaceBg(ctx, p.surfaceBtn, 0, 11 * scale, 0));
        String[] tabLabels = new String[]{L.t("Metrics"), L.t("Theme"), L.t("Size")};
        customizeTabViews = new TextView[3];
        for (int i = 0; i < 3; i++) {
            final int ti = i;
            TextView tv = text(ctx, tabLabels[i], 11.5f * scale, p.textSecondary, true);
            tv.setGravity(Gravity.CENTER);
            tv.setSingleLine(true);
            tv.setPadding(dp(ctx, 6 * scale), dp(ctx, 6 * scale), dp(ctx, 6 * scale), dp(ctx, 6 * scale));
            attachPressMotion(tv);
            tv.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (customizeTab != ti) {
                        customizeTab = ti;
                        pickedOrderIdx = -1;
                        refreshCustomizeDrawer(ctx);
                        clampOnScreen(ctx, root);
                    }
                }
            });
            customizeTabViews[i] = tv;
            tabRow.addView(tv, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        box.addView(tabRow, new LinearLayout.LayoutParams(-1, -2));

        customizeTabPages = new LinearLayout[3];

        // ---- TAB 0: Visual Icon Grid + Flexible 1..6 Order Strip ----
        LinearLayout pageMetrics = new LinearLayout(ctx);
        pageMetrics.setOrientation(LinearLayout.VERTICAL);
        pageMetrics.setClipChildren(false);
        pageMetrics.setClipToPadding(false);
        pageMetrics.setPadding(0, dp(ctx, 9 * scale), 0, 0);

        LinearLayout mHead = new LinearLayout(ctx);
        mHead.setOrientation(LinearLayout.HORIZONTAL);
        mHead.setGravity(Gravity.CENTER_VERTICAL);
        customizeOrderHint = text(ctx, L.t("Drag or tap 2 items to reorder"), 10.5f * scale, p.textTertiary, false);
        customizeOrderHint.setSingleLine(true);
        customizeOrderHint.setEllipsize(TextUtils.TruncateAt.END);
        mHead.addView(customizeOrderHint, new LinearLayout.LayoutParams(0, -2, 1f));
        customizeCount = tabularText(ctx, "", 10.5f * scale, p.accent, true);
        customizeCount.setPadding(dp(ctx, 6 * scale), 0, 0, 0);
        mHead.addView(customizeCount);
        pageMetrics.addView(mHead, new LinearLayout.LayoutParams(-1, -2));

        customizeOrderStrip = new LinearLayout(ctx);
        customizeOrderStrip.setOrientation(LinearLayout.HORIZONTAL);
        customizeOrderStrip.setClipChildren(false);
        customizeOrderStrip.setClipToPadding(false);
        LinearLayout.LayoutParams oslp = new LinearLayout.LayoutParams(-1, -2);
        oslp.topMargin = dp(ctx, 6 * scale);
        pageMetrics.addView(customizeOrderStrip, oslp);

        // Quick move controls shown when a slot is tapped (left / right / remove)
        customizeQuickMoveRow = new LinearLayout(ctx);
        customizeQuickMoveRow.setOrientation(LinearLayout.HORIZONTAL);
        customizeQuickMoveRow.setGravity(Gravity.CENTER_VERTICAL);
        customizeQuickMoveRow.setVisibility(View.GONE);
        LinearLayout.LayoutParams qmlp = new LinearLayout.LayoutParams(-1, -2);
        qmlp.topMargin = dp(ctx, 5 * scale);
        pageMetrics.addView(customizeQuickMoveRow, qmlp);

        // 4-column visual icon tile grid (11 metrics = 3 clean compact rows)
        final TelemetryOverlayModel.Metric[] all = TelemetryOverlayModel.Metric.values();
        metricTileViews = new View[all.length];
        metricTileIcons = new TelemetryIcons.MetricIconView[all.length];
        metricTileLabels = new TextView[all.length];
        metricTileRanks = new TextView[all.length];
        int cols = 4;
        LinearLayout gridRow = null;
        for (int i = 0; i < all.length; i++) {
            final TelemetryOverlayModel.Metric m = all[i];
            if (i % cols == 0) {
                gridRow = new LinearLayout(ctx);
                gridRow.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
                rlp.topMargin = dp(ctx, i == 0 ? 8 * scale : 5 * scale);
                pageMetrics.addView(gridRow, rlp);
            }
            FrameLayout tile = new FrameLayout(ctx);
            tile.setPadding(dp(ctx, 4 * scale), dp(ctx, 7 * scale), dp(ctx, 4 * scale), dp(ctx, 6 * scale));

            LinearLayout inner = new LinearLayout(ctx);
            inner.setOrientation(LinearLayout.VERTICAL);
            inner.setGravity(Gravity.CENTER_HORIZONTAL);
            TelemetryIcons.MetricIconView ic = new TelemetryIcons.MetricIconView(ctx, m, p.textSecondary);
            int icSz = dp(ctx, 18 * scale);
            inner.addView(ic, new LinearLayout.LayoutParams(icSz, icSz));

            TextView lbl = text(ctx, shortLabel(m), 9.5f * scale, p.textSecondary, true);
            lbl.setSingleLine(true);
            lbl.setEllipsize(TextUtils.TruncateAt.END);
            lbl.setGravity(Gravity.CENTER);
            lbl.setPadding(0, dp(ctx, 3 * scale), 0, 0);
            inner.addView(lbl, new LinearLayout.LayoutParams(-1, -2));
            tile.addView(inner, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));

            TextView rank = tabularText(ctx, "", 8.5f * scale, p.accent, true);
            rank.setGravity(Gravity.CENTER);
            FrameLayout.LayoutParams rklp = new FrameLayout.LayoutParams(dp(ctx, 14 * scale), dp(ctx, 14 * scale),
                    Gravity.TOP | Gravity.END);
            tile.addView(rank, rklp);

            attachPressMotion(tile);
            tile.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    List<TelemetryOverlayModel.Metric> cur = Prefs.telemetryMetrics(ctx);
                    boolean wasIn = cur.contains(m);
                    if (wasIn && cur.size() <= 1) {
                        android.widget.Toast.makeText(ctx, L.t("Keep at least 1 metric"),
                                android.widget.Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (!wasIn && cur.size() >= TelemetryOverlayModel.MAX_PILL_METRICS) {
                        android.widget.Toast.makeText(ctx, L.t("Maximum 6 metrics on the capsule"),
                                android.widget.Toast.LENGTH_SHORT).show();
                        return;
                    }
                    List<TelemetryOverlayModel.Metric> next = TelemetryOverlayModel.toggleMetric(cur, m);
                    if (!next.equals(cur)) {
                        pickedOrderIdx = -1;
                        Prefs.setTelemetryMetrics(ctx, next);
                        sync(ctx);
                    }
                }
            });

            metricTileViews[i] = tile;
            metricTileIcons[i] = ic;
            metricTileLabels[i] = lbl;
            metricTileRanks[i] = rank;
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 1f);
            if (i % cols > 0) tlp.setMarginStart(dp(ctx, 5 * scale));
            gridRow.addView(tile, tlp);

            if (i == all.length - 1) {
                int rem = cols - 1 - (i % cols);
                for (int r = 0; r < rem; r++) {
                    LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, 1, 1f);
                    sp.setMarginStart(dp(ctx, 5 * scale));
                    gridRow.addView(new View(ctx), sp);
                }
            }
        }
        customizeTabPages[0] = pageMetrics;
        box.addView(pageMetrics, new LinearLayout.LayoutParams(-1, -2));

        // ---- TAB 1: Surface Palette & Accent Swatches ----
        LinearLayout pageTheme = new LinearLayout(ctx);
        pageTheme.setOrientation(LinearLayout.VERTICAL);
        pageTheme.setPadding(0, dp(ctx, 9 * scale), 0, 0);

        TextView palLbl = text(ctx, L.t("Surface palette"), 11f * scale, p.textTertiary, true);
        palLbl.setPadding(0, 0, 0, dp(ctx, 6 * scale));
        pageTheme.addView(palLbl);

        final TelemetryOverlayModel.ColorPreset[] presets = TelemetryOverlayModel.ColorPreset.values();
        paletteSwatches = new View[presets.length];
        LinearLayout palRow = new LinearLayout(ctx);
        palRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < presets.length; i++) {
            final TelemetryOverlayModel.ColorPreset cp = presets[i];
            TextView sw = text(ctx, paletteShortLabel(cp), 10f * scale, p.textPrimary, true);
            sw.setGravity(Gravity.CENTER);
            sw.setSingleLine(true);
            sw.setPadding(dp(ctx, 2 * scale), dp(ctx, 8 * scale), dp(ctx, 2 * scale), dp(ctx, 8 * scale));
            attachPressMotion(sw);
            sw.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (Prefs.telemetryPalette(ctx) != cp) {
                        Prefs.setTelemetryPalette(ctx, cp);
                        sync(ctx);
                    }
                }
            });
            paletteSwatches[i] = sw;
            LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(0, -2, 1f);
            if (i > 0) swLp.setMarginStart(dp(ctx, 5 * scale));
            palRow.addView(sw, swLp);
        }
        pageTheme.addView(palRow, new LinearLayout.LayoutParams(-1, -2));

        TextView accLbl = text(ctx, L.t("Accent color"), 11f * scale, p.textTertiary, true);
        accLbl.setPadding(0, dp(ctx, 10 * scale), 0, dp(ctx, 6 * scale));
        pageTheme.addView(accLbl);

        final TelemetryOverlayModel.AccentPreset[] accents = TelemetryOverlayModel.AccentPreset.values();
        accentSwatches = new View[accents.length];
        LinearLayout accRow = new LinearLayout(ctx);
        accRow.setOrientation(LinearLayout.HORIZONTAL);
        accRow.setGravity(Gravity.CENTER_VERTICAL);
        for (int i = 0; i < accents.length; i++) {
            final TelemetryOverlayModel.AccentPreset ap = accents[i];
            FrameLayout cell = new FrameLayout(ctx);
            int szPx = dp(ctx, 30 * scale);
            View dot = new View(ctx);
            int dotPx = dp(ctx, 18 * scale);
            GradientDrawable dg = new GradientDrawable();
            dg.setShape(GradientDrawable.OVAL);
            dg.setColor(Palette.swatchColor(ap, p.light));
            dot.setBackground(dg);
            cell.addView(dot, new FrameLayout.LayoutParams(dotPx, dotPx, Gravity.CENTER));
            if (ap == TelemetryOverlayModel.AccentPreset.AUTO) {
                TextView aTag = text(ctx, "A", 9.5f * scale, 0xFFFFFFFF, true);
                aTag.setGravity(Gravity.CENTER);
                cell.addView(aTag, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
            }
            attachPressMotion(cell);
            cell.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (Prefs.telemetryAccent(ctx) != ap) {
                        Prefs.setTelemetryAccent(ctx, ap);
                        sync(ctx);
                    }
                }
            });
            accentSwatches[i] = cell;
            LinearLayout.LayoutParams acLp = new LinearLayout.LayoutParams(szPx, szPx);
            if (i > 0) acLp.setMarginStart(dp(ctx, 8 * scale));
            accRow.addView(cell, acLp);
        }
        pageTheme.addView(accRow, new LinearLayout.LayoutParams(-1, -2));
        customizeTabPages[1] = pageTheme;
        box.addView(pageTheme, new LinearLayout.LayoutParams(-1, -2));

        // ---- TAB 2: Display Scope + Layout Schematics + Continuous Size & Opacity Sliders ----
        LinearLayout pageSize = new LinearLayout(ctx);
        pageSize.setOrientation(LinearLayout.VERTICAL);
        pageSize.setPadding(0, dp(ctx, 9 * scale), 0, 0);

        TextView dmLbl = text(ctx, L.t("Display mode"), 11f * scale, p.textTertiary, true);
        dmLbl.setPadding(0, 0, 0, dp(ctx, 5 * scale));
        pageSize.addView(dmLbl);

        LinearLayout dmRow = new LinearLayout(ctx);
        dmRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] dmNames = new String[]{L.t("Launcher only"), L.t("All apps")};
        final int[] dmModes = new int[]{TelemetryOverlayModel.DISPLAY_LAUNCHER_ONLY, TelemetryOverlayModel.DISPLAY_ALL_APPS};
        displayModeChips = new TextView[2];
        for (int i = 0; i < 2; i++) {
            final int mode = dmModes[i];
            TextView ch = text(ctx, dmNames[i], 11f * scale, p.textSecondary, true);
            ch.setGravity(Gravity.CENTER);
            ch.setSingleLine(true);
            ch.setEllipsize(TextUtils.TruncateAt.END);
            ch.setPadding(dp(ctx, 6 * scale), dp(ctx, 6 * scale), dp(ctx, 6 * scale), dp(ctx, 6 * scale));
            attachPressMotion(ch);
            ch.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (Prefs.telemetryDisplayMode(ctx) != mode) {
                        Prefs.setTelemetryDisplayMode(ctx, mode);
                        boolean helperRunning = "BYD API via helper".equals(RecorderService.live.vehicle);
                        if (mode == TelemetryOverlayModel.DISPLAY_LAUNCHER_ONLY
                                && !canDetectLauncher(ctx) && !(Prefs.linkEnabled(ctx) && helperRunning)) {
                            Toast.makeText(ctx, L.t("Allow usage access in Tweaks to detect Launcher"),
                                    Toast.LENGTH_LONG).show();
                        }
                        onDisplayModeChanged(ctx);
                    }
                }
            });
            displayModeChips[i] = ch;
            LinearLayout.LayoutParams lpChip = new LinearLayout.LayoutParams(0, -2, 1f);
            if (i > 0) lpChip.setMarginStart(dp(ctx, 6 * scale));
            dmRow.addView(ch, lpChip);
        }
        LinearLayout.LayoutParams dmRowLp = new LinearLayout.LayoutParams(-1, -2);
        dmRowLp.bottomMargin = dp(ctx, 8 * scale);
        pageSize.addView(dmRow, dmRowLp);

        LinearLayout layRow = new LinearLayout(ctx);
        layRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] layNames = new String[]{L.t("Horizontal (over map)"), L.t("Vertical (side dock)")};
        layoutCards = new View[2];
        layoutSchematics = new TelemetryIcons.LayoutSchematicView[2];
        layoutLabels = new TextView[2];
        for (int i = 0; i < 2; i++) {
            final int mode = i;
            LinearLayout card = new LinearLayout(ctx);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setGravity(Gravity.CENTER_HORIZONTAL);
            card.setPadding(dp(ctx, 8 * scale), dp(ctx, 7 * scale), dp(ctx, 8 * scale), dp(ctx, 6 * scale));

            TelemetryIcons.LayoutSchematicView sch = new TelemetryIcons.LayoutSchematicView(ctx, mode == 1);
            card.addView(sch, new LinearLayout.LayoutParams(dp(ctx, 72 * scale), dp(ctx, 38 * scale)));

            TextView ch = text(ctx, layNames[i], 10.5f * scale, p.textSecondary, true);
            ch.setGravity(Gravity.CENTER);
            ch.setSingleLine(true);
            ch.setEllipsize(TextUtils.TruncateAt.END);
            ch.setPadding(0, dp(ctx, 4 * scale), 0, 0);
            card.addView(ch, new LinearLayout.LayoutParams(-1, -2));

            attachPressMotion(card);
            card.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (Prefs.telemetryLayout(ctx) != mode) {
                        Prefs.setTelemetryLayout(ctx, mode);
                        sync(ctx);
                    }
                }
            });
            layoutCards[i] = card;
            layoutSchematics[i] = sch;
            layoutLabels[i] = ch;
            LinearLayout.LayoutParams lpChip = new LinearLayout.LayoutParams(0, -2, 1f);
            if (i > 0) lpChip.setMarginStart(dp(ctx, 6 * scale));
            layRow.addView(card, lpChip);
        }
        pageSize.addView(layRow, new LinearLayout.LayoutParams(-1, -2));

        // Window size slider + fixed % presets
        customizeSizeLabel = tabularText(ctx, L.t("Window size") + " · " + shownSizePct + "%",
                11f * scale, p.textTertiary, true);
        customizeSizeLabel.setPadding(0, dp(ctx, 9 * scale), 0, dp(ctx, 2 * scale));
        pageSize.addView(customizeSizeLabel);

        customizeSizeSlider = new TelemetryIcons.OemSliderView(ctx,
                TelemetryOverlayModel.MIN_SIZE_PCT, TelemetryOverlayModel.MAX_SIZE_PCT, 5);
        customizeSizeSlider.setTicks(TelemetryOverlayModel.SIZE_PRESETS);
        customizeSizeSlider.setColors(p.surfaceBtn, p.accent,
                p.light ? 0xFFFFFFFF : 0xFFF2F6FA, p.accent, p.divider);
        customizeSizeSlider.setValue(shownSizePct);
        customizeSizeSlider.setListener(new TelemetryIcons.OemSliderView.Listener() {
            @Override public void onChanged(int value, boolean fromUser) {
                if (customizeSizeLabel != null) {
                    setTextIfChanged(customizeSizeLabel, L.t("Window size") + " · " + value + "%");
                }
                if (sizeChips != null) {
                    int[] sp = TelemetryOverlayModel.SIZE_PRESETS;
                    for (int i = 0; i < sizeChips.length && i < sp.length; i++) {
                        boolean sel = value == sp[i];
                        setColorIfChanged(sizeChips[i], sel ? p.accent : p.textSecondary);
                        sizeChips[i].setBackground(surfaceBg(ctx, sel ? p.accentSoft : p.surfaceBtn,
                                sel ? p.accent : 0, 8 * scale, sel ? 0.9f : 0f));
                    }
                }
            }

            @Override public void onReleased(int value) {
                if (Prefs.telemetrySizePct(ctx) != value) {
                    Prefs.setTelemetrySizePct(ctx, value);
                    sync(ctx);
                }
            }
        });
        pageSize.addView(customizeSizeSlider, new LinearLayout.LayoutParams(-1, dp(ctx, 34 * scale)));

        LinearLayout sizeRow = new LinearLayout(ctx);
        sizeRow.setOrientation(LinearLayout.HORIZONTAL);
        final int[] sizePresets = TelemetryOverlayModel.SIZE_PRESETS;
        sizeChips = new TextView[sizePresets.length];
        for (int i = 0; i < sizePresets.length; i++) {
            final int pct = sizePresets[i];
            TextView ch = tabularText(ctx, pct + "%", 11f * scale, p.textPrimary, true);
            ch.setGravity(Gravity.CENTER);
            ch.setSingleLine(true);
            ch.setPadding(dp(ctx, 4 * scale), dp(ctx, 5.5f * scale), dp(ctx, 4 * scale), dp(ctx, 5.5f * scale));
            attachPressMotion(ch);
            ch.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (Prefs.telemetrySizePct(ctx) != pct) {
                        Prefs.setTelemetrySizePct(ctx, pct);
                        sync(ctx);
                    }
                }
            });
            sizeChips[i] = ch;
            LinearLayout.LayoutParams lpChip = new LinearLayout.LayoutParams(0, -2, 1f);
            if (i > 0) lpChip.setMarginStart(dp(ctx, 6 * scale));
            sizeRow.addView(ch, lpChip);
        }
        pageSize.addView(sizeRow, new LinearLayout.LayoutParams(-1, -2));

        // Opacity slider (hot-applied in place!) + fixed % presets
        customizeOpacityLabel = tabularText(ctx, L.t("Opacity") + " · " + shownOpacity + "%",
                11f * scale, p.textTertiary, true);
        customizeOpacityLabel.setPadding(0, dp(ctx, 9 * scale), 0, dp(ctx, 2 * scale));
        pageSize.addView(customizeOpacityLabel);

        customizeOpacitySlider = new TelemetryIcons.OemSliderView(ctx,
                TelemetryOverlayModel.MIN_OPACITY, TelemetryOverlayModel.MAX_OPACITY, 1);
        customizeOpacitySlider.setTicks(TelemetryOverlayModel.OPACITY_PRESETS);
        customizeOpacitySlider.setColors(p.surfaceBtn, p.accent,
                p.light ? 0xFFFFFFFF : 0xFFF2F6FA, p.accent, p.divider);
        customizeOpacitySlider.setValue(shownOpacity);
        customizeOpacitySlider.setListener(new TelemetryIcons.OemSliderView.Listener() {
            @Override public void onChanged(int value, boolean fromUser) {
                shownOpacity = value;
                int sc = shownPalette.surface(value);
                if (pillBg != null) pillBg.setColor(sc);
                if (panelBg != null) panelBg.setColor(sc);
                if (customizeOpacityLabel != null) {
                    setTextIfChanged(customizeOpacityLabel, L.t("Opacity") + " · " + value + "%");
                }
                if (opacityChips != null) {
                    int[] op = TelemetryOverlayModel.OPACITY_PRESETS;
                    for (int i = 0; i < opacityChips.length && i < op.length; i++) {
                        boolean sel = value == op[i];
                        setColorIfChanged(opacityChips[i], sel ? p.accent : p.textSecondary);
                        opacityChips[i].setBackground(surfaceBg(ctx, sel ? p.accentSoft : p.surfaceBtn,
                                sel ? p.accent : 0, 8 * scale, sel ? 0.9f : 0f));
                    }
                }
            }

            @Override public void onReleased(int value) {
                Prefs.setTelemetryOpacity(ctx, value);
            }
        });
        pageSize.addView(customizeOpacitySlider, new LinearLayout.LayoutParams(-1, dp(ctx, 34 * scale)));

        LinearLayout opRow = new LinearLayout(ctx);
        opRow.setOrientation(LinearLayout.HORIZONTAL);
        final int[] opPresets = TelemetryOverlayModel.OPACITY_PRESETS;
        opacityChips = new TextView[opPresets.length];
        for (int i = 0; i < opPresets.length; i++) {
            final int pct = opPresets[i];
            TextView ch = tabularText(ctx, pct + "%", 10.5f * scale, p.textPrimary, true);
            ch.setGravity(Gravity.CENTER);
            ch.setSingleLine(true);
            ch.setPadding(dp(ctx, 2 * scale), dp(ctx, 5.5f * scale), dp(ctx, 2 * scale), dp(ctx, 5.5f * scale));
            attachPressMotion(ch);
            ch.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (Prefs.telemetryOpacity(ctx) != pct) {
                        Prefs.setTelemetryOpacity(ctx, pct);
                        sync(ctx);
                    }
                }
            });
            opacityChips[i] = ch;
            LinearLayout.LayoutParams lpChip = new LinearLayout.LayoutParams(0, -2, 1f);
            if (i > 0) lpChip.setMarginStart(dp(ctx, 5 * scale));
            opRow.addView(ch, lpChip);
        }
        pageSize.addView(opRow, new LinearLayout.LayoutParams(-1, -2));

        TextView moreBtn = text(ctx, L.t("More options in Tweaks"), 11f * scale, p.accent, true);
        moreBtn.setGravity(Gravity.CENTER);
        moreBtn.setPadding(dp(ctx, 10 * scale), dp(ctx, 7 * scale), dp(ctx, 10 * scale), dp(ctx, 2 * scale));
        moreBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                openApp(ctx, "tweaks");
            }
        });
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(-1, -2);
        mlp.topMargin = dp(ctx, 3 * scale);
        pageSize.addView(moreBtn, mlp);

        customizeTabPages[2] = pageSize;
        box.addView(pageSize, new LinearLayout.LayoutParams(-1, -2));

        return box;
    }

    /** Updates ONLY the currently visible view (pill OR expanded panel) to minimize CPU & allocations. */
    private static void updateLiveViews(TelemetryOverlayModel.Snapshot s) {
        if (root == null) return;
        Palette p = shownPalette;
        int dotColor = s.charging ? p.cool : (s.linked ? p.accent : p.textTertiary);
        boolean active = s.linked || s.charging;

        if (!expanded) {
            if (pillDot != null) pillDot.setState(dotColor, active);
            if (pillValueViews != null && shownMetrics != null) {
                int n = Math.min(pillValueViews.length, shownMetrics.size());
                for (int i = 0; i < n; i++) {
                    TelemetryOverlayModel.Metric m = shownMetrics.get(i);
                    TextView tv = pillValueViews[i];
                    if (tv == null) continue;
                    setTextIfChanged(tv, TelemetryOverlayModel.pillValue(m, s));
                    setColorIfChanged(tv, p.toneColor(TelemetryOverlayModel.metricTone(m, s)));
                }
            }
            return;
        }

        if (panelDot != null) panelDot.setState(dotColor, active);

        if (panelStatus != null) {
            String st;
            int stColor;
            if (!s.running) {
                st = L.t("Stopped");
                stColor = p.hot;
            } else if (s.charging) {
                st = s.chargingStatus;
                stColor = p.cool;
            } else if (s.recording) {
                st = L.t("Recording");
                stColor = p.textSecondary;
            } else if (s.linked) {
                st = L.t("Connected");
                stColor = p.textSecondary;
            } else {
                st = L.t("Waiting");
                stColor = p.textTertiary;
            }
            setTextIfChanged(panelStatus, st);
            setColorIfChanged(panelStatus, stColor);
        }

        if (panelPowerHero != null) {
            setTextIfChanged(panelPowerHero, TelemetryOverlayModel.formatHeroPower(s));
            int tone = s.charging ? TelemetryOverlayModel.TONE_COOL
                    : TelemetryOverlayModel.metricTone(TelemetryOverlayModel.Metric.POWER, s);
            setColorIfChanged(panelPowerHero, p.toneColor(tone));
        }

        if (panelSubline != null) {
            String spd = s.driveFresh && TelemetryOverlayModel.finite(s.speedKmh)
                    ? String.format(Locale.US, "%.0f %s", s.speedKmh, L.t("km/h")) : "-- " + L.t("km/h");
            String soc = TelemetryOverlayModel.finite(s.socPercent)
                    ? String.format(Locale.US, "%.0f%%", s.socPercent) : "--%";
            String rng = TelemetryOverlayModel.finite(s.rangeKm)
                    ? String.format(Locale.US, "≈%.0f %s", s.rangeKm, L.t("km")) : "-- " + L.t("km");
            setTextIfChanged(panelSubline, spd + "  ·  " + soc + "  ·  " + rng);
        }

        if (panelSparkline != null) {
            panelSparkline.setSamples(powerHistory, historyCount, s.charging);
        }

        if (panelTempValue != null) {
            setTextIfChanged(panelTempValue, TelemetryOverlayModel.formatTempRange(s));
            setColorIfChanged(panelTempValue, p.toneColor(
                    TelemetryOverlayModel.metricTone(TelemetryOverlayModel.Metric.BATT_TEMP, s)));
        }

        if (panelConsValue != null) {
            setTextIfChanged(panelConsValue, TelemetryOverlayModel.pillValue(TelemetryOverlayModel.Metric.AVG_CONSUMPTION, s));
            setColorIfChanged(panelConsValue, p.toneColor(
                    TelemetryOverlayModel.metricTone(TelemetryOverlayModel.Metric.AVG_CONSUMPTION, s)));
        }
        if (panelConsSub != null) {
            String inst = TelemetryOverlayModel.pillValue(TelemetryOverlayModel.Metric.INST_CONSUMPTION, s);
            setTextIfChanged(panelConsSub, L.t("Now") + ": " + inst);
        }

        if (panelCellValue != null) {
            setTextIfChanged(panelCellValue, TelemetryOverlayModel.formatCellRange(s));
            setColorIfChanged(panelCellValue, p.toneColor(
                    TelemetryOverlayModel.metricTone(TelemetryOverlayModel.Metric.CELL_VOLTAGE, s)));
        }

        if (panelVoltValue != null) {
            String volt = TelemetryOverlayModel.pillValue(TelemetryOverlayModel.Metric.CHARGE_VOLTAGE, s);
            if (s.charging && TelemetryOverlayModel.finite(s.chargingPowerKw) && s.chargingPowerKw > 0) {
                volt += String.format(Locale.US, " · %.1f kW", s.chargingPowerKw);
            }
            setTextIfChanged(panelVoltValue, volt);
        }

        if (panelTripValue != null) {
            String tripText;
            if (TelemetryOverlayModel.finite(s.tripDistanceKm)) {
                String d = String.format(Locale.US, "%.1f %s", s.tripDistanceKm, L.t("km"));
                if (TelemetryOverlayModel.finite(s.tripEnergyKwh)) {
                    String e = String.format(Locale.US, "%.1f kWh", s.tripEnergyKwh);
                    tripText = d + " · " + (s.tripEnergyEstimated ? "≈" + e : e);
                } else {
                    tripText = d;
                }
            } else {
                tripText = "--";
            }
            setTextIfChanged(panelTripValue, tripText);
        }

        if (panelRpmValue != null) {
            String rpm = s.driveFresh && TelemetryOverlayModel.finite(s.frontRpm) && s.frontRpm >= 0
                    ? String.format(Locale.US, "%.0f rpm", s.frontRpm) : "--";
            setTextIfChanged(panelRpmValue, rpm);
        }
    }

    /** Refreshes customizer tab/chip/order states ONLY when opened or when settings change (zero work on 1 Hz ticks). */
    private static void refreshCustomizeDrawer(final Context ctx) {
        final Palette p = shownPalette;
        if (customizeToggleText != null) {
            setTextIfChanged(customizeToggleText, customizeShown ? L.t("Done") : L.t("Customize"));
        }
        if (customizeSection == null) return;
        boolean vis = expanded && customizeShown;
        customizeSection.setVisibility(vis ? View.VISIBLE : View.GONE);
        if (!vis) return;

        final float scale = Math.max(0.88f, Math.min(1.12f, TelemetryOverlayModel.scaleFactorFromPct(shownSizePct)));
        if (customizeTabViews != null && customizeTabPages != null) {
            for (int i = 0; i < customizeTabViews.length && i < customizeTabPages.length; i++) {
                boolean activeTab = i == customizeTab;
                setColorIfChanged(customizeTabViews[i], activeTab ? p.accent : p.textSecondary);
                customizeTabViews[i].setBackground(activeTab
                        ? surfaceBg(ctx, p.accentSoft, p.accent, 8.5f * scale, 0.85f) : null);
                customizeTabPages[i].setVisibility(activeTab ? View.VISIBLE : View.GONE);
            }
        }

        final List<TelemetryOverlayModel.Metric> active = shownMetrics;
        if (pickedOrderIdx >= active.size()) pickedOrderIdx = -1;

        if (customizeCount != null) {
            setTextIfChanged(customizeCount, active.size() + " / " + TelemetryOverlayModel.MAX_PILL_METRICS);
        }
        if (customizeOrderHint != null) {
            setTextIfChanged(customizeOrderHint, pickedOrderIdx >= 0
                    ? L.t("Tap another item to swap or use arrows")
                    : L.t("Drag or tap 2 items to reorder"));
        }
        if (customizeOrderStrip != null) {
            TelemetryIcons.OrderStrip.Style ost = new TelemetryIcons.OrderStrip.Style(
                    p.surfaceBtn, p.divider, p.accentSoft, p.accent,
                    p.textPrimary, p.textSecondary, scale, false);
            TelemetryIcons.OrderStrip.populate(ctx, customizeOrderStrip, active, pickedOrderIdx, ost,
                    new TelemetryIcons.OrderStrip.Listener() {
                        @Override public void onMove(int fromIdx, int toIdx) {
                            List<TelemetryOverlayModel.Metric> next = TelemetryOverlayModel.moveMetricTo(
                                    Prefs.telemetryMetrics(ctx), fromIdx, toIdx);
                            pickedOrderIdx = -1;
                            Prefs.setTelemetryMetrics(ctx, next);
                            sync(ctx);
                        }

                        @Override public void onTapSlot(int idx) {
                            if (pickedOrderIdx < 0) {
                                pickedOrderIdx = idx;
                                refreshCustomizeDrawer(ctx);
                            } else if (pickedOrderIdx == idx) {
                                pickedOrderIdx = -1;
                                refreshCustomizeDrawer(ctx);
                            } else {
                                List<TelemetryOverlayModel.Metric> next = TelemetryOverlayModel.swapMetrics(
                                        Prefs.telemetryMetrics(ctx), pickedOrderIdx, idx);
                                pickedOrderIdx = -1;
                                Prefs.setTelemetryMetrics(ctx, next);
                                sync(ctx);
                            }
                        }
                    });
        }
        if (customizeQuickMoveRow != null) {
            customizeQuickMoveRow.removeAllViews();
            if (pickedOrderIdx >= 0 && pickedOrderIdx < active.size()) {
                final int pIdx = pickedOrderIdx;
                final TelemetryOverlayModel.Metric pm = active.get(pIdx);
                customizeQuickMoveRow.setVisibility(View.VISIBLE);

                TextView leftBtn = text(ctx, "◀", 11f * scale, pIdx > 0 ? p.textPrimary : p.textTertiary, true);
                leftBtn.setGravity(Gravity.CENTER);
                leftBtn.setPadding(dp(ctx, 10 * scale), dp(ctx, 4.5f * scale), dp(ctx, 10 * scale), dp(ctx, 4.5f * scale));
                leftBtn.setBackground(surfaceBg(ctx, p.surfaceBtn, 0, 8 * scale, 0));
                leftBtn.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        if (pIdx > 0) {
                            List<TelemetryOverlayModel.Metric> next = TelemetryOverlayModel.moveMetricTo(
                                    Prefs.telemetryMetrics(ctx), pIdx, pIdx - 1);
                            pickedOrderIdx = pIdx - 1;
                            Prefs.setTelemetryMetrics(ctx, next);
                            sync(ctx);
                        }
                    }
                });
                customizeQuickMoveRow.addView(leftBtn, new LinearLayout.LayoutParams(0, -2, 1f));

                TextView rightBtn = text(ctx, "▶", 11f * scale, pIdx < active.size() - 1 ? p.textPrimary : p.textTertiary, true);
                rightBtn.setGravity(Gravity.CENTER);
                rightBtn.setPadding(dp(ctx, 10 * scale), dp(ctx, 4.5f * scale), dp(ctx, 10 * scale), dp(ctx, 4.5f * scale));
                rightBtn.setBackground(surfaceBg(ctx, p.surfaceBtn, 0, 8 * scale, 0));
                rightBtn.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        if (pIdx < active.size() - 1) {
                            List<TelemetryOverlayModel.Metric> next = TelemetryOverlayModel.moveMetricTo(
                                    Prefs.telemetryMetrics(ctx), pIdx, pIdx + 1);
                            pickedOrderIdx = pIdx + 1;
                            Prefs.setTelemetryMetrics(ctx, next);
                            sync(ctx);
                        }
                    }
                });
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(0, -2, 1f);
                rlp.setMarginStart(dp(ctx, 5 * scale));
                customizeQuickMoveRow.addView(rightBtn, rlp);

                if (active.size() > 1) {
                    TextView remBtn = text(ctx, L.t("Remove"), 10.5f * scale, p.dangerText, true);
                    remBtn.setGravity(Gravity.CENTER);
                    remBtn.setPadding(dp(ctx, 8 * scale), dp(ctx, 4.5f * scale), dp(ctx, 8 * scale), dp(ctx, 4.5f * scale));
                    remBtn.setBackground(surfaceBg(ctx, p.dangerSurface, 0, 8 * scale, 0));
                    remBtn.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            List<TelemetryOverlayModel.Metric> next = TelemetryOverlayModel.toggleMetric(
                                    Prefs.telemetryMetrics(ctx), pm);
                            pickedOrderIdx = -1;
                            Prefs.setTelemetryMetrics(ctx, next);
                            sync(ctx);
                        }
                    });
                    LinearLayout.LayoutParams xlp = new LinearLayout.LayoutParams(0, -2, 1.15f);
                    xlp.setMarginStart(dp(ctx, 5 * scale));
                    customizeQuickMoveRow.addView(remBtn, xlp);
                }
            } else {
                customizeQuickMoveRow.setVisibility(View.GONE);
            }
        }

        TelemetryOverlayModel.Metric[] all = TelemetryOverlayModel.Metric.values();
        if (metricTileViews != null) {
            for (int i = 0; i < all.length && i < metricTileViews.length; i++) {
                int rankIdx = active.indexOf(all[i]);
                boolean sel = rankIdx >= 0;
                metricTileViews[i].setBackground(surfaceBg(ctx, sel ? p.accentSoft : p.surfaceBtn,
                        sel ? p.accent : 0, 10 * scale, sel ? 0.9f : 0f));
                metricTileIcons[i].setColor(sel ? p.accent : p.textSecondary);
                setColorIfChanged(metricTileLabels[i], sel ? p.textPrimary : p.textSecondary);
                if (sel) {
                    setTextIfChanged(metricTileRanks[i], String.valueOf(rankIdx + 1));
                    metricTileRanks[i].setVisibility(View.VISIBLE);
                } else {
                    metricTileRanks[i].setVisibility(View.GONE);
                }
            }
        }
        if (layoutCards != null) {
            for (int i = 0; i < layoutCards.length; i++) {
                boolean sel = i == shownLayout;
                layoutCards[i].setBackground(surfaceBg(ctx, sel ? p.accentSoft : p.surfaceBtn,
                        sel ? p.accent : 0, 10 * scale, sel ? 1.0f : 0f));
                layoutSchematics[i].setColors(
                        p.light ? 0xFFE2E8F0 : 0xFF0C121C,
                        sel ? p.accent : p.divider,
                        p.divider,
                        sel ? p.accent : p.textTertiary,
                        p.light ? 0xCCFFFFFF : 0xCC0E1624);
                setColorIfChanged(layoutLabels[i], sel ? p.accent : p.textSecondary);
            }
        }
        if (displayModeChips != null) {
            int curMode = Prefs.telemetryDisplayMode(ctx);
            int[] dmModes = new int[]{TelemetryOverlayModel.DISPLAY_LAUNCHER_ONLY, TelemetryOverlayModel.DISPLAY_ALL_APPS};
            for (int i = 0; i < displayModeChips.length && i < dmModes.length; i++) {
                boolean sel = curMode == dmModes[i];
                setColorIfChanged(displayModeChips[i], sel ? p.accent : p.textSecondary);
                displayModeChips[i].setBackground(surfaceBg(ctx, sel ? p.accentSoft : p.surfaceBtn,
                        sel ? p.accent : 0, 8 * scale, sel ? 0.95f : 0f));
            }
        }
        TelemetryOverlayModel.ColorPreset curPreset = Prefs.telemetryPalette(ctx);
        TelemetryOverlayModel.ColorPreset[] presets = TelemetryOverlayModel.ColorPreset.values();
        boolean dayLight = isDayLightMode(ctx);
        if (paletteSwatches != null) {
            for (int i = 0; i < presets.length && i < paletteSwatches.length; i++) {
                boolean sel = presets[i] == curPreset;
                Palette preview = Palette.resolve(presets[i], TelemetryOverlayModel.AccentPreset.AUTO, dayLight);
                TextView sw = (TextView) paletteSwatches[i];
                sw.setTextColor(preview.textPrimary);
                sw.setBackground(surfaceBg(ctx, preview.surface(100),
                        sel ? p.accent : preview.hairline, 9 * scale, sel ? 1.8f : 0.85f));
            }
        }
        TelemetryOverlayModel.AccentPreset curAccent = Prefs.telemetryAccent(ctx);
        TelemetryOverlayModel.AccentPreset[] accents = TelemetryOverlayModel.AccentPreset.values();
        if (accentSwatches != null) {
            for (int i = 0; i < accents.length && i < accentSwatches.length; i++) {
                boolean sel = accents[i] == curAccent;
                GradientDrawable ring = new GradientDrawable();
                ring.setShape(GradientDrawable.OVAL);
                ring.setColor(0x00000000);
                if (sel) {
                    ring.setStroke(Math.max(2, dp(ctx, 1.8f)), p.accent);
                }
                accentSwatches[i].setBackground(ring);
            }
        }
        if (customizeSizeLabel != null) {
            setTextIfChanged(customizeSizeLabel, L.t("Window size") + " · " + shownSizePct + "%");
        }
        if (customizeSizeSlider != null) {
            customizeSizeSlider.setValue(shownSizePct);
        }
        if (sizeChips != null) {
            int[] sp = TelemetryOverlayModel.SIZE_PRESETS;
            for (int i = 0; i < sizeChips.length && i < sp.length; i++) {
                boolean sel = shownSizePct == sp[i];
                setColorIfChanged(sizeChips[i], sel ? p.accent : p.textSecondary);
                sizeChips[i].setBackground(surfaceBg(ctx, sel ? p.accentSoft : p.surfaceBtn,
                        sel ? p.accent : 0, 8 * scale, sel ? 0.9f : 0f));
            }
        }
        if (customizeOpacityLabel != null) {
            setTextIfChanged(customizeOpacityLabel, L.t("Opacity") + " · " + shownOpacity + "%");
        }
        if (customizeOpacitySlider != null) {
            customizeOpacitySlider.setValue(shownOpacity);
        }
        if (opacityChips != null) {
            int[] opPresets = TelemetryOverlayModel.OPACITY_PRESETS;
            for (int i = 0; i < opacityChips.length && i < opPresets.length; i++) {
                boolean sel = shownOpacity == opPresets[i];
                setColorIfChanged(opacityChips[i], sel ? p.accent : p.textSecondary);
                opacityChips[i].setBackground(surfaceBg(ctx, sel ? p.accentSoft : p.surfaceBtn,
                        sel ? p.accent : 0, 8 * scale, sel ? 0.9f : 0f));
            }
        }
    }

    private static void setExpanded(Context ctx, boolean open) {
        if (expanded == open && root != null) return;
        if (open && lp != null) {
            collapsedSavedX = lp.x;
            collapsedSavedY = lp.y;
        } else if (!open && lp != null && collapsedSavedX != Integer.MIN_VALUE && collapsedSavedY != Integer.MIN_VALUE) {
            lp.x = collapsedSavedX;
            lp.y = collapsedSavedY;
            collapsedSavedX = Integer.MIN_VALUE;
            collapsedSavedY = Integer.MIN_VALUE;
            try {
                if (windows != null && root != null) windows.updateViewLayout(root, lp);
            } catch (Throwable ignored) {
                // detached
            }
        }

        expanded = open;
        if (!open) {
            customizeShown = false;
            pickedOrderIdx = -1;
        }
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
                showTarget.setScaleX(full ? (open ? 0.94f : 1.03f) : 0.97f);
                showTarget.setScaleY(full ? (open ? 0.94f : 1.03f) : 0.97f);
                showTarget.setTranslationY(full ? (open ? dp(ctx, -3) : dp(ctx, 2)) : 0f);
                showTarget.animate()
                        .alpha(1f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .translationY(0f)
                        .setDuration(full ? 180 : 100)
                        .setInterpolator(EASE_OUT)
                        .start();
            }
        }
        if (open) {
            maybeRefreshDynamicRangeAsync(ctx, true);
            lastSnap = captureSnapshot(ctx, true);
        }
        updateLiveViews(lastSnap);
        refreshCustomizeDrawer(ctx);
        clampOnScreen(ctx, root);
    }

    private static void openApp(Context ctx, String tab) {
        try {
            Intent i = new Intent(ctx, MainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            if (tab != null) i.putExtra("open_tab", tab);
            ctx.startActivity(i);
            setExpanded(ctx, false);
        } catch (Throwable t) {
            Diag.log("telemetry overlay openApp failed", t);
        }
    }

    private static void clampOnScreen(final Context ctx, final FrameLayout owner) {
        if (owner == null || owner != root || windows == null || lp == null) return;
        owner.post(new Runnable() {
            @Override public void run() {
                if (owner != root || windows == null || lp == null) return;
                DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
                int w = Math.max(owner.getWidth(), dp(ctx, 84));
                int h = Math.max(owner.getHeight(), dp(ctx, 48));
                // root already carries 6 dp outer shadow padding and WindowManager starts y=0 below status bar
                int nx = Math.max(0, Math.min(Math.max(0, dm.widthPixels - w), lp.x));
                int ny = Math.max(0, Math.min(Math.max(0, dm.heightPixels - h), lp.y));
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

    private static int safeTopInset(Context ctx) {
        int resId = ctx.getResources().getIdentifier("status_bar_height", "dimen", "android");
        int bar = resId > 0 ? ctx.getResources().getDimensionPixelSize(resId) : dp(ctx, 24);
        return bar + dp(ctx, 8);
    }

    private static void setTextIfChanged(TextView tv, String s) {
        if (tv != null && !s.contentEquals(tv.getText())) tv.setText(s);
    }

    private static void setColorIfChanged(TextView tv, int color) {
        if (tv != null && tv.getCurrentTextColor() != color) tv.setTextColor(color);
    }

    static String metricLabel(TelemetryOverlayModel.Metric m) {
        switch (m) {
            case BATT_TEMP: return L.t("Battery temp");
            case POWER: return L.t("Motor power");
            case AVG_CONSUMPTION: return L.t("Avg. consumption");
            case INST_CONSUMPTION: return L.t("Live consumption");
            case SOC: return L.t("Battery level");
            case RANGE: return L.t("Remaining range");
            case SPEED: return L.t("Speed");
            case CELL_VOLTAGE: return L.t("Cell voltage");
            case CHARGE_VOLTAGE: return L.t("Pack voltage");
            case MOTOR_RPM: return L.t("Front motor RPM");
            case TRIP_ENERGY: return L.t("Current trip");
            default: return "";
        }
    }

    static String shortLabel(TelemetryOverlayModel.Metric m) {
        switch (m) {
            case BATT_TEMP: return L.t("BAT TEMP");
            case POWER: return L.t("POWER");
            case AVG_CONSUMPTION: return L.t("AVG");
            case INST_CONSUMPTION: return L.t("NOW");
            case SOC: return L.t("BAT");
            case RANGE: return L.t("RANGE");
            case SPEED: return L.t("SPEED");
            case CELL_VOLTAGE: return L.t("CELL");
            case CHARGE_VOLTAGE: return L.t("VOLT");
            case MOTOR_RPM: return L.t("RPM");
            case TRIP_ENERGY: return L.t("TRIP");
            default: return "";
        }
    }

    static String sizeName(int size) {
        int s = TelemetryOverlayModel.normalizeSize(size);
        if (s == TelemetryOverlayModel.SIZE_COMPACT) return L.t("Compact");
        if (s == TelemetryOverlayModel.SIZE_LARGE) return L.t("Large");
        return L.t("Standard");
    }

    static String layoutName(int layout) {
        return TelemetryOverlayModel.normalizeLayout(layout) == TelemetryOverlayModel.LAYOUT_VERTICAL
                ? L.t("Vertical (side dock)") : L.t("Horizontal (over map)");
    }

    static String paletteName(TelemetryOverlayModel.ColorPreset preset) {
        if (preset == null) return L.t("Auto (Day/Night)");
        switch (preset) {
            case OEM_AUTO: return L.t("Auto (Day/Night)");
            case NAVY_DARK: return L.t("Midnight Navy");
            case GREY_LIGHT: return L.t("Pearl Grey");
            case GRAPHITE: return L.t("Graphite Matte");
            case OLED_BLACK: return L.t("Pure Black");
            case AMBER_COCKPIT: return L.t("Warm Amber");
            default: return L.t("Auto (Day/Night)");
        }
    }

    private static String paletteShortLabel(TelemetryOverlayModel.ColorPreset preset) {
        switch (preset) {
            case OEM_AUTO: return L.t("Auto");
            case NAVY_DARK: return L.t("Navy");
            case GREY_LIGHT: return L.t("Grey");
            case GRAPHITE: return L.t("Matte");
            case OLED_BLACK: return L.t("Black");
            case AMBER_COCKPIT: return L.t("Amber");
            default: return "";
        }
    }

    static String accentName(TelemetryOverlayModel.AccentPreset accent) {
        if (accent == null) return L.t("Auto");
        switch (accent) {
            case AUTO: return L.t("Auto");
            case STEEL_BLUE: return L.t("Steel Blue");
            case SAGE: return L.t("Sage");
            case SILVER: return L.t("Silver");
            case AMBER: return L.t("Amber");
            case CRIMSON: return L.t("Brick Red");
            default: return L.t("Auto");
        }
    }

    private static LinearLayout twoColRow(Context ctx) {
        LinearLayout r = new LinearLayout(ctx);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.TOP);
        return r;
    }

    private static LinearLayout metricCol(Context ctx, String label, Palette p, float scale, boolean alignEnd) {
        LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);
        if (alignEnd) col.setGravity(Gravity.END);
        TextView lbl = text(ctx, label, 10.5f * scale, p.textTertiary, false);
        lbl.setSingleLine(true);
        lbl.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(lbl);
        return col;
    }

    private static View hairline(Context ctx, int color, float topDp, float bottomDp) {
        View v = new View(ctx);
        v.setBackgroundColor(color);
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(-1, Math.max(1, dp(ctx, 0.5f)));
        dLp.topMargin = dp(ctx, topDp);
        dLp.bottomMargin = dp(ctx, bottomDp);
        v.setLayoutParams(dLp);
        return v;
    }

    private static void attachPressMotion(final View v) {
        v.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View view, MotionEvent e) {
                if (shownMotion == SharedMotionController.Mode.OFF) return false;
                int a = e.getActionMasked();
                if (a == MotionEvent.ACTION_DOWN) {
                    view.animate().scaleX(0.97f).scaleY(0.97f).setDuration(75).setInterpolator(EASE_EXIT).start();
                } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                    view.animate().scaleX(1f).scaleY(1f)
                            .setDuration(shownMotion == SharedMotionController.Mode.FULL ? 135 : 85)
                            .setInterpolator(EASE_OUT)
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
                    if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(true);
                    cancelSnapAnimator();
                    downX = e.getRawX();
                    downY = e.getRawY();
                    startX = lp.x;
                    startY = lp.y;
                    moved = false;
                    if (pressTarget != null && shownMotion != SharedMotionController.Mode.OFF) {
                        pressTarget.animate().scaleX(0.975f).scaleY(0.975f).setDuration(75).setInterpolator(EASE_EXIT).start();
                    }
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = e.getRawX() - downX;
                    float dy = e.getRawY() - downY;
                    if (!moved && Math.abs(dx) < SLOP_PX && Math.abs(dy) < SLOP_PX) return true;
                    moved = true;
                    DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
                    int w = Math.max(root.getWidth(), dp(ctx, 80));
                    int h = Math.max(root.getHeight(), dp(ctx, 48));
                    lp.x = Math.max(0, Math.min(Math.max(0, dm.widthPixels - w), startX + Math.round(dx)));
                    lp.y = Math.max(0, Math.min(Math.max(0, dm.heightPixels - h), startY + Math.round(dy)));
                    try {
                        windows.updateViewLayout(root, lp);
                    } catch (Throwable ignored) {
                        // detached
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(false);
                    if (pressTarget != null && shownMotion != SharedMotionController.Mode.OFF) {
                        pressTarget.animate().scaleX(1f).scaleY(1f)
                                .setDuration(shownMotion == SharedMotionController.Mode.FULL ? 140 : 85)
                                .setInterpolator(EASE_OUT)
                                .start();
                    }
                    if (moved) {
                        collapsedSavedX = Integer.MIN_VALUE;
                        collapsedSavedY = Integer.MIN_VALUE;
                        if (snapEdge) {
                            animateEdgeSnap(ctx);
                        } else {
                            Prefs.setTelemetryFloatPlace(ctx, lp.x, lp.y);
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

    private static void animateEdgeSnap(final Context ctx) {
        if (root == null || windows == null || lp == null) return;
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        int margin = dp(ctx, 10);
        int w = Math.max(root.getWidth(), dp(ctx, 88));
        int snapZone = dp(ctx, 88);
        int fromX = lp.x;
        int targetX = fromX;
        int rightEdge = Math.max(margin, dm.widthPixels - w - margin);
        if (fromX < snapZone) {
            targetX = margin;
        } else if (rightEdge - fromX < snapZone) {
            targetX = rightEdge;
        }
        Prefs.setTelemetryFloatPlace(ctx, targetX, lp.y);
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
        snapAnimator.setDuration(shownMotion == SharedMotionController.Mode.FULL ? 190 : 95);
        snapAnimator.setInterpolator(EASE_OUT);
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

    /** Zero-idle-FPS calm indicator dot (one-shot subtle ripple only on state transitions). */
    private static final class StatusDotView extends View {
        private final Paint corePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int color;
        private boolean active;
        private float ripple = 0f;
        private ValueAnimator oneShot;

        StatusDotView(Context c, int initialColor) {
            super(c);
            this.color = initialColor;
            corePaint.setStyle(Paint.Style.FILL);
            corePaint.setColor(initialColor);
            haloPaint.setStyle(Paint.Style.FILL);
            haloPaint.setColor(initialColor);
        }

        void setState(int newColor, boolean newActive) {
            if (color == newColor && active == newActive) return;
            boolean changedToActive = newActive && (!active || newColor != color);
            color = newColor;
            active = newActive;
            corePaint.setColor(newColor);
            haloPaint.setColor(newColor);
            if (changedToActive && isAttachedToWindow() && isShown()
                    && shownMotion == SharedMotionController.Mode.FULL
                    && ValueAnimator.areAnimatorsEnabled()) {
                if (oneShot != null) oneShot.cancel();
                oneShot = ValueAnimator.ofFloat(0f, 1f);
                oneShot.setDuration(380);
                oneShot.setInterpolator(EASE_OUT);
                oneShot.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                    @Override public void onAnimationUpdate(ValueAnimator a) {
                        ripple = (Float) a.getAnimatedValue();
                        invalidate();
                    }
                });
                oneShot.addListener(new AnimatorListenerAdapter() {
                    @Override public void onAnimationEnd(Animator animation) {
                        ripple = 0f;
                        oneShot = null;
                        invalidate();
                    }
                });
                oneShot.start();
            } else {
                ripple = 0f;
                invalidate();
            }
        }

        @Override protected void onDetachedFromWindow() {
            if (oneShot != null) {
                oneShot.cancel();
                oneShot = null;
            }
            super.onDetachedFromWindow();
        }

        @Override protected void onDraw(Canvas cv) {
            float cx = getWidth() * 0.5f;
            float cy = getHeight() * 0.5f;
            float maxR = Math.min(cx, cy);
            float coreR = maxR * 0.48f;
            if (active && ripple > 0f) {
                float haloR = coreR + (maxR - coreR) * ripple;
                int alpha = Math.round((1f - ripple) * 90f);
                haloPaint.setAlpha(Math.max(0, Math.min(255, alpha)));
                cv.drawCircle(cx, cy, haloR, haloPaint);
            }
            cv.drawCircle(cx, cy, coreR, corePaint);
        }
    }

    /** Zero-allocation-in-onDraw restrained bipolar power sparkline. */
    private static final class PowerSparklineView extends View {
        private final Paint zeroPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path linePath = new Path();
        private final Path fillPath = new Path();
        private final int driveColor;
        private final int driveFill;
        private final int regenColor;
        private final int regenFill;
        private final float[] shown = new float[HISTORY_LEN];
        private final float[] start = new float[HISTORY_LEN];
        private final float[] target = new float[HISTORY_LEN];
        private int count;
        private boolean chargingNow;
        private ValueAnimator morph;

        private int cachedH = -1;
        private int cachedZeroY = -1;
        private int cachedColor;

        PowerSparklineView(Context c, int driveColor, int driveFill, int regenColor, int regenFill, int zeroColor) {
            super(c);
            this.driveColor = driveColor;
            this.driveFill = driveFill;
            this.regenColor = regenColor;
            this.regenFill = regenFill;
            zeroPaint.setStyle(Paint.Style.STROKE);
            zeroPaint.setStrokeWidth(Math.max(1f, dp(c, 0.7f)));
            zeroPaint.setColor(zeroColor);
            linePaint.setStyle(Paint.Style.STROKE);
            linePaint.setStrokeWidth(dp(c, 1.65f));
            linePaint.setStrokeCap(Paint.Cap.ROUND);
            linePaint.setStrokeJoin(Paint.Join.ROUND);
            fillPaint.setStyle(Paint.Style.FILL);
            dotPaint.setStyle(Paint.Style.FILL);
        }

        void setSamples(float[] samples, int n, boolean charging) {
            chargingNow = charging;
            int clamped = Math.min(HISTORY_LEN, Math.max(0, n));
            if (clamped == 0) {
                cancelMorph();
                count = 0;
                invalidate();
                return;
            }
            if (count == 0 || !isShown() || shownMotion == SharedMotionController.Mode.OFF
                    || !ValueAnimator.areAnimatorsEnabled()) {
                cancelMorph();
                for (int i = 0; i < clamped; i++) {
                    shown[i] = samples[i];
                    start[i] = samples[i];
                    target[i] = samples[i];
                }
                count = clamped;
                invalidate();
                return;
            }
            boolean changed = clamped != count;
            for (int i = 0; i < clamped; i++) {
                if (!changed && Math.abs(target[i] - samples[i]) > 0.05f) changed = true;
                start[i] = i < count ? shown[i] : samples[i];
                target[i] = samples[i];
            }
            count = clamped;
            if (!changed) return;

            cancelMorph();
            morph = ValueAnimator.ofFloat(0f, 1f);
            morph.setDuration(shownMotion == SharedMotionController.Mode.FULL ? 220 : 110);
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

        private void cancelMorph() {
            if (morph != null) {
                morph.cancel();
                morph = null;
            }
        }

        @Override protected void onVisibilityChanged(View changedView, int visibility) {
            super.onVisibilityChanged(changedView, visibility);
            if (!isShown()) cancelMorph();
        }

        @Override protected void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged(visibility);
            if (!isShown()) cancelMorph();
        }

        @Override protected void onDetachedFromWindow() {
            cancelMorph();
            super.onDetachedFromWindow();
        }

        @Override protected void onDraw(Canvas cv) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 4 || h <= 4) return;

            float padTop = h * 0.14f;
            float padBot = h * 0.14f;
            float padRight = dp(getContext(), 4);
            float usableW = w - padRight;
            float usableH = h - padTop - padBot;

            float maxPos = 30f;
            float maxNeg = 15f;
            for (int i = 0; i < count; i++) {
                if (shown[i] > maxPos) maxPos = shown[i];
                if (-shown[i] > maxNeg) maxNeg = -shown[i];
            }
            maxPos *= 1.15f;
            maxNeg *= 1.15f;
            float span = maxPos + maxNeg;
            float zeroY = padTop + usableH * (maxPos / span);
            cv.drawLine(0f, zeroY, usableW, zeroY, zeroPaint);

            if (count < 2) return;

            float latest = shown[count - 1];
            boolean isRegen = latest < -0.5f && !chargingNow;
            int activeColor = isRegen ? regenColor : driveColor;
            int activeFill = isRegen ? regenFill : driveFill;
            linePaint.setColor(activeColor);
            dotPaint.setColor(activeColor);

            int zeroKey = Math.round(zeroY);
            if (cachedH != h || cachedZeroY != zeroKey || cachedColor != activeColor) {
                cachedH = h;
                cachedZeroY = zeroKey;
                cachedColor = activeColor;
                fillPaint.setShader(new LinearGradient(0, isRegen ? h : 0, 0, zeroY,
                        activeFill, activeColor & 0x00FFFFFF, Shader.TileMode.CLAMP));
            }

            linePath.reset();
            fillPath.reset();
            float prevX = 0f, prevY = zeroY;
            for (int i = 0; i < count; i++) {
                float x = (usableW * i) / (count - 1);
                float y = padTop + usableH * ((maxPos - shown[i]) / span);
                y = Math.max(padTop, Math.min(h - padBot, y));
                if (i == 0) {
                    linePath.moveTo(x, y);
                    fillPath.moveTo(x, zeroY);
                    fillPath.lineTo(x, y);
                } else {
                    float midX = (prevX + x) * 0.5f;
                    linePath.cubicTo(midX, prevY, midX, y, x, y);
                    fillPath.cubicTo(midX, prevY, midX, y, x, y);
                }
                prevX = x;
                prevY = y;
            }
            fillPath.lineTo(prevX, zeroY);
            fillPath.close();

            cv.drawPath(fillPath, fillPaint);
            cv.drawPath(linePath, linePaint);

            cv.drawCircle(prevX, prevY, dp(getContext(), 2.2f), dotPaint);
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
