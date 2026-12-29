package org.triprecorderng;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/**
 * Pure-Java data model, metric customization, OEM color presets, layout orientation, visibility
 * policy, and formatting rules for the Floating Telemetry Window. Kept Android-free so every rule
 * is verified directly in plain-JVM unit tests.
 */
final class TelemetryOverlayModel {
    private TelemetryOverlayModel() {}

    static final int MAX_PILL_METRICS = 6;
    static final int MIN_OPACITY = 55;
    static final int MAX_OPACITY = 100;
    static final int DEFAULT_OPACITY = 95;
    /** Shared opacity presets used identically by both Tweaks and the inline overlay drawer. */
    static final int[] OPACITY_PRESETS = {60, 75, 85, 95, 100};

    /** Display visibility scope for the floating telemetry window. */
    static final int DISPLAY_ALL_APPS = 0;
    static final int DISPLAY_LAUNCHER_ONLY = 1;

    /** Resolved foreground Launcher detection state. */
    static final int LAUNCHER_UNKNOWN = -1;
    static final int LAUNCHER_OTHER = 0;
    static final int LAUNCHER_HOME = 1;

    /** Matches ImageSetting values for BYD's "Triggered by Turn Signal" car setting. */
    static final int OEM_CAM_UNKNOWN = -1;
    static final int OEM_CAM_WINDOW_ON_CLUSTER = 0; // left on cluster, right on centre screen (any speed in D)
    static final int OEM_CAM_WINDOW_ON_CENTRE = 1;  // left & right floating window on centre screen (any speed in D)
    static final int OEM_CAM_FULL_SCREEN = 2;       // left & right full-screen on centre screen (<=15 enter, <30 exit)
    static final int OEM_CAM_OFF = 3;               // OEM turn-signal camera disabled

    static final int SIZE_COMPACT = 0;
    static final int SIZE_STANDARD = 1;
    static final int SIZE_LARGE = 2;
    /** Continuous window size scale percentage (75%..140%) with fixed quick presets. */
    static final int MIN_SIZE_PCT = 75;
    static final int MAX_SIZE_PCT = 140;
    static final int DEFAULT_SIZE_PCT = 100;
    static final int[] SIZE_PRESETS = {85, 100, 120};

    static final int LAYOUT_HORIZONTAL = 0;
    static final int LAYOUT_VERTICAL = 1;

    static final int TONE_NORMAL = 0;
    static final int TONE_ACCENT = 1; // restrained regen / recovery highlight
    static final int TONE_COOL = 2;   // cold battery or active charging
    static final int TONE_WARN = 3;   // warm battery / caution
    static final int TONE_HOT = 4;    // hot battery / critical threshold

    /** Minimum moving speed (km/h) required to compute a meaningful instantaneous kWh/100 km reading. */
    static final double MIN_INST_SPEED_KMH = 5.0;

    /** Curated automotive surface themes; OEM_AUTO follows day (grey-white) / night (midnight navy). */
    enum ColorPreset {
        OEM_AUTO,
        NAVY_DARK,
        GREY_LIGHT,
        GRAPHITE,
        OLED_BLACK,
        AMBER_COCKPIT;

        static ColorPreset parse(String raw) {
            if (raw == null || raw.isEmpty()) return OEM_AUTO;
            try {
                return ColorPreset.valueOf(raw);
            } catch (IllegalArgumentException ignored) {
                return OEM_AUTO;
            }
        }
    }

    /** Optional restrained accent swatch for status dot, active chips, and sparkline highlight. */
    enum AccentPreset {
        AUTO,
        STEEL_BLUE,
        SAGE,
        SILVER,
        AMBER,
        CRIMSON;

        static AccentPreset parse(String raw) {
            if (raw == null || raw.isEmpty()) return AUTO;
            try {
                return AccentPreset.valueOf(raw);
            } catch (IllegalArgumentException ignored) {
                return AUTO;
            }
        }
    }

    /** Every real, read-only live signal that can be placed on the floating capsule. */
    enum Metric {
        BATT_TEMP("Battery temp", "TEMP", "°C"),
        POWER("Motor power", "POWER", "kW"),
        AVG_CONSUMPTION("Avg. consumption", "AVG", "kWh/100"),
        INST_CONSUMPTION("Live consumption", "NOW", "kWh/100"),
        SOC("Battery level", "BAT", "%"),
        RANGE("Remaining range", "RANGE", "km"),
        SPEED("Speed", "SPEED", "km/h"),
        CELL_VOLTAGE("Cell voltage", "CELL", "V"),
        CHARGE_VOLTAGE("Pack voltage", "VOLT", "V"),
        MOTOR_RPM("Front motor RPM", "RPM", "rpm"),
        TRIP_ENERGY("Current trip", "TRIP", "km");

        final String labelKey;
        final String shortKey;
        final String unit;

        Metric(String labelKey, String shortKey, String unit) {
            this.labelKey = labelKey;
            this.shortKey = shortKey;
            this.unit = unit;
        }
    }

    /** Immutable read-only telemetry snapshot rendered by TelemetryOverlay. */
    static final class Snapshot {
        final boolean running;
        final boolean fresh;
        final boolean linked;
        final boolean driveFresh;
        final boolean telemetryFresh;
        final boolean recording;
        final boolean charging;
        final String chargingStatus;
        final double chargingPowerKw;
        final double speedKmh;
        final double motorPowerKw;
        final double frontRpm;
        final double socPercent;
        final double rangeKm;
        final String rangeLabel;
        final double minTempC;
        final double maxTempC;
        final double minCellV;
        final double maxCellV;
        final double chargeVoltageV;
        final double tripDistanceKm;
        final double tripEnergyKwh;
        final double tripAvgConsumption;
        final boolean tripEnergyEstimated;
        final long tripDurationSec;

        Snapshot(boolean running, boolean fresh, boolean linked, boolean driveFresh,
                 boolean telemetryFresh, boolean recording, boolean charging, String chargingStatus,
                 double chargingPowerKw, double speedKmh, double motorPowerKw, double frontRpm,
                 double socPercent, double rangeKm, String rangeLabel,
                 double minTempC, double maxTempC, double minCellV, double maxCellV,
                 double chargeVoltageV, double tripDistanceKm, double tripEnergyKwh,
                 double tripAvgConsumption, boolean tripEnergyEstimated, long tripDurationSec) {
            this.running = running;
            this.fresh = fresh;
            this.linked = linked;
            this.driveFresh = driveFresh;
            this.telemetryFresh = telemetryFresh;
            this.recording = recording;
            this.charging = charging;
            this.chargingStatus = chargingStatus == null ? "" : chargingStatus;
            this.chargingPowerKw = chargingPowerKw;
            this.speedKmh = speedKmh;
            this.motorPowerKw = motorPowerKw;
            this.frontRpm = frontRpm;
            this.socPercent = socPercent;
            this.rangeKm = rangeKm;
            this.rangeLabel = rangeLabel == null ? "" : rangeLabel;
            this.minTempC = minTempC;
            this.maxTempC = maxTempC;
            this.minCellV = minCellV;
            this.maxCellV = maxCellV;
            this.chargeVoltageV = chargeVoltageV;
            this.tripDistanceKm = tripDistanceKm;
            this.tripEnergyKwh = tripEnergyKwh;
            this.tripAvgConsumption = tripAvgConsumption;
            this.tripEnergyEstimated = tripEnergyEstimated;
            this.tripDurationSec = Math.max(0L, tripDurationSec);
        }
    }

    static final Snapshot EMPTY = new Snapshot(false, false, false, false, false, false, false, "",
            Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, "",
            Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN,
            Double.NaN, Double.NaN, Double.NaN, false, 0L);

    /** Default capsule selection: Battery temperature, Motor power, and Average consumption. */
    static List<Metric> defaultMetrics() {
        List<Metric> list = new ArrayList<Metric>(3);
        list.add(Metric.BATT_TEMP);
        list.add(Metric.POWER);
        list.add(Metric.AVG_CONSUMPTION);
        return list;
    }

    /** Parses a saved comma-separated list of Metric names, deduplicated, capped, and non-empty. */
    static List<Metric> parseMetrics(String raw) {
        if (raw == null || raw.trim().isEmpty()) return defaultMetrics();
        LinkedHashSet<Metric> seen = new LinkedHashSet<Metric>();
        String[] parts = raw.split(",");
        for (int i = 0; i < parts.length; i++) {
            String token = parts[i].trim();
            if (token.isEmpty()) continue;
            try {
                seen.add(Metric.valueOf(token));
                if (seen.size() >= MAX_PILL_METRICS) break;
            } catch (IllegalArgumentException ignored) {
                // ignore unknown or legacy tokens
            }
        }
        if (seen.isEmpty()) return defaultMetrics();
        return new ArrayList<Metric>(seen);
    }

    /** Serializes a validated metric list back to a compact comma-separated string. */
    static String serializeMetrics(List<Metric> metrics) {
        List<Metric> clean = sanitizeMetrics(metrics);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < clean.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(clean.get(i).name());
        }
        return sb.toString();
    }

    /** Deduplicates, filters nulls, caps at MAX_PILL_METRICS, and falls back to defaults if empty. */
    static List<Metric> sanitizeMetrics(List<Metric> metrics) {
        if (metrics == null || metrics.isEmpty()) return defaultMetrics();
        LinkedHashSet<Metric> seen = new LinkedHashSet<Metric>();
        for (int i = 0; i < metrics.size(); i++) {
            Metric m = metrics.get(i);
            if (m != null) {
                seen.add(m);
                if (seen.size() >= MAX_PILL_METRICS) break;
            }
        }
        return seen.isEmpty() ? defaultMetrics() : new ArrayList<Metric>(seen);
    }

    /** Toggles a metric in the user's selected list while enforcing 1..MAX_PILL_METRICS bounds. */
    static List<Metric> toggleMetric(List<Metric> current, Metric target) {
        List<Metric> list = sanitizeMetrics(current);
        if (target == null) return list;
        if (list.contains(target)) {
            if (list.size() <= 1) return list;
            list.remove(target);
            return list;
        }
        if (list.size() >= MAX_PILL_METRICS) return list;
        list.add(target);
        return list;
    }

    /** Moves a selected metric up (-1) or down (+1) in display order. */
    static List<Metric> moveMetric(List<Metric> current, Metric target, int delta) {
        List<Metric> list = sanitizeMetrics(current);
        int idx = list.indexOf(target);
        if (idx < 0) return list;
        int next = idx + delta;
        if (next < 0 || next >= list.size()) return list;
        Collections.swap(list, idx, next);
        return list;
    }

    /** Moves the metric at {@code fromIdx} to {@code toIdx} (drag-and-drop insertion reorder). */
    static List<Metric> moveMetricTo(List<Metric> current, int fromIdx, int toIdx) {
        List<Metric> list = sanitizeMetrics(current);
        if (fromIdx < 0 || fromIdx >= list.size() || toIdx < 0 || toIdx >= list.size() || fromIdx == toIdx) {
            return list;
        }
        Metric moved = list.remove(fromIdx);
        list.add(toIdx, moved);
        return list;
    }

    /** Swaps two metrics by index (instant tap-to-swap reordering). */
    static List<Metric> swapMetrics(List<Metric> current, int idxA, int idxB) {
        List<Metric> list = sanitizeMetrics(current);
        if (idxA < 0 || idxA >= list.size() || idxB < 0 || idxB >= list.size() || idxA == idxB) {
            return list;
        }
        Collections.swap(list, idxA, idxB);
        return list;
    }

    static int clampOpacity(int pct) {
        if (pct < MIN_OPACITY) return MIN_OPACITY;
        if (pct > MAX_OPACITY) return MAX_OPACITY;
        return pct;
    }

    static int clampSizePct(int pct) {
        if (pct < MIN_SIZE_PCT) return MIN_SIZE_PCT;
        if (pct > MAX_SIZE_PCT) return MAX_SIZE_PCT;
        return pct;
    }

    static int sizePctFromLegacy(int legacySize) {
        int s = normalizeSize(legacySize);
        if (s == SIZE_COMPACT) return 85;
        if (s == SIZE_LARGE) return 120;
        return DEFAULT_SIZE_PCT;
    }

    static float scaleFactorFromPct(int pct) {
        return clampSizePct(pct) / 100f;
    }

    static int normalizeSize(int size) {
        if (size <= SIZE_COMPACT) return SIZE_COMPACT;
        if (size >= SIZE_LARGE) return SIZE_LARGE;
        return SIZE_STANDARD;
    }

    static int normalizeLayout(int layout) {
        return layout == LAYOUT_VERTICAL ? LAYOUT_VERTICAL : LAYOUT_HORIZONTAL;
    }

    static int normalizeDisplayMode(int mode) {
        return mode == DISPLAY_LAUNCHER_ONLY ? DISPLAY_LAUNCHER_ONLY : DISPLAY_ALL_APPS;
    }

    /** Transient system overlays (AC bar, volume, SystemUI) that should not flip Launcher state. */
    static boolean isSystemOverlayPackage(String pkg) {
        if (pkg == null || pkg.isEmpty()) return true;
        return "android".equals(pkg)
                || "com.android.systemui".equals(pkg)
                || "com.byd.systemui".equals(pkg)
                || "com.byd.ac".equals(pkg)
                || "com.byd.avc".equals(pkg)
                || "com.byd.notification".equals(pkg);
    }

    /** Navigation apps commonly embedded inside BYD's Home screen desktop card (ActivityView). */
    static boolean isEmbeddedHomeCandidate(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        return "com.google.android.apps.maps".equals(pkg)
                || "com.autonavi.amapauto".equals(pkg)
                || "com.baidu.navi".equals(pkg)
                || "com.waze".equals(pkg);
    }

    /** Known BYD / Android launcher package names as fallback alongside PackageManager CATEGORY_HOME. */
    static boolean isKnownLauncherPackage(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        return "com.byd.launcher".equals(pkg)
                || "com.byd.carlauncher".equals(pkg)
                || "com.byd.di.launcher".equals(pkg)
                || "com.byd.home".equals(pkg)
                || "com.byd.launcher3".equals(pkg)
                || "com.android.launcher3".equals(pkg);
    }

    /** True when a launcher package's activity class is a settings/customization sub-screen rather than Home. */
    static boolean isLauncherSubScreen(String cls) {
        if (cls == null || cls.isEmpty()) return false;
        String lower = cls.toLowerCase(Locale.US);
        return lower.contains("setting")
                || lower.contains("preference")
                || lower.contains("wallpaper")
                || lower.contains("widget")
                || lower.contains("picker")
                || lower.contains("about")
                || lower.contains("permission");
    }

    /**
     * Validates and parses a Helper "f1 <1|0|-1> <pkg|->" wire reply.
     * Rejects malformed tokens, whitespace injection, missing package on HOME/OTHER, or non-sentinel on UNKNOWN.
     */
    static final class ForegroundReply {
        final int state;
        final String pkg;

        ForegroundReply(int state, String pkg) {
            this.state = state;
            this.pkg = pkg;
        }
    }

    /** Validated Helper "t1 <int|nan> <lamps> <stalk> <gear>" wire reply. */
    static final class TurnReply {
        final int turnState; // -1 when "nan" (turn signal unreadable while gear may still be valid)
        final int gear;

        TurnReply(int turnState, int gear) {
            this.turnState = turnState;
            this.gear = gear;
        }
    }

    private static boolean isStrictAsciiToken(String s) {
        if (s == null || s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            boolean ok = (ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z')
                    || (ch >= '0' && ch <= '9') || ch == '.' || ch == '_' || ch == '-';
            if (!ok) return false;
        }
        return true;
    }

    static ForegroundReply parseF1Reply(String line) {
        if (line == null || line.isEmpty()) return null;
        if (line.indexOf('\t') >= 0 || line.indexOf('\r') >= 0 || line.indexOf('\n') >= 0) return null;
        String[] p = line.split(" ", -1);
        if (p.length != 3 || !"f1".equals(p[0])) return null;
        String tok = p[2];
        if ("1".equals(p[1])) {
            if ("-".equals(tok) || !isStrictAsciiToken(tok)) return null;
            return new ForegroundReply(LAUNCHER_HOME, tok);
        }
        if ("0".equals(p[1])) {
            if ("-".equals(tok) || !isStrictAsciiToken(tok)) return null;
            return new ForegroundReply(LAUNCHER_OTHER, tok);
        }
        if ("-1".equals(p[1])) {
            if (!"-".equals(tok)) return null;
            return new ForegroundReply(LAUNCHER_UNKNOWN, "");
        }
        return null;
    }

    /** Valid BYD gearbox modes: 1=P, 2=R, 3=N, 4=D, 5=M, 6=S. Rejects out-of-range sentinels like 0/24/255. */
    static boolean isValidGear(int gear) {
        return gear >= 1 && gear <= 6;
    }

    /** Worst-case realistic capsule value string per metric for pre-layout screen-fit measurement. */
    static String maxPillSample(Metric m) {
        if (m == null) return "--";
        switch (m) {
            case BATT_TEMP: return "48°C";
            case POWER: return "+120 kW";
            case AVG_CONSUMPTION: return "≈22.4";
            case INST_CONSUMPTION: return "-99.9";
            case SOC: return "100%";
            case RANGE: return "≈450 km";
            case SPEED: return "180";
            case CELL_VOLTAGE: return "3.33-3.33V";
            case CHARGE_VOLTAGE: return "450 V";
            case MOTOR_RPM: return "12.5k";
            case TRIP_ENERGY: return "1234.5 km";
            default: return "--";
        }
    }

    static TurnReply parseT1Reply(String line) {
        if (line == null || line.isEmpty()) return null;
        if (line.indexOf('\t') >= 0 || line.indexOf('\r') >= 0 || line.indexOf('\n') >= 0) return null;
        String[] p = line.split(" ", -1);
        if (p.length != 5 || !"t1".equals(p[0])) return null;
        int turn;
        if ("nan".equals(p[1])) {
            turn = -1;
        } else {
            try {
                turn = Integer.parseInt(p[1]);
                if (turn < 0) return null;
            } catch (NumberFormatException e) {
                return null;
            }
        }
        try {
            Integer.parseInt(p[2]);
            Integer.parseInt(p[3]);
            int gear = Integer.parseInt(p[4]);
            if (gear != -1 && !isValidGear(gear)) return null;
            return new TurnReply(turn, gear);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * Pure UsageEvents state machine determining whether the head-unit Launcher (Home screen) is
     * currently visible. Tracks active home activity components (pkg/cls) and per-component pause
     * state so overlapping same-component instances and launcher settings sub-activities are handled
     * accurately, ignores transient system overlays, and deduplicates all events sharing the same ms.
     */
    static final class LauncherTracker {
        static final int EVENT_RESUMED = 1;
        static final int EVENT_PAUSED = 2;
        static final int EVENT_STOPPED = 23;

        private int state = LAUNCHER_UNKNOWN;
        private boolean launcherPaused;
        private final java.util.HashMap<String, Boolean> activeHomePaused = new java.util.HashMap<String, Boolean>();
        private final LinkedHashSet<String> seenAtLastMs = new LinkedHashSet<String>();
        private long lastEventTimeMs;

        void reset() {
            state = LAUNCHER_UNKNOWN;
            launcherPaused = false;
            activeHomePaused.clear();
            seenAtLastMs.clear();
            lastEventTimeMs = 0L;
        }

        int state() {
            return state;
        }

        long lastEventTimeMs() {
            return lastEventTimeMs;
        }

        boolean isLauncherPaused() {
            return launcherPaused;
        }

        private static String compKey(String pkg, String cls) {
            return pkg + "/" + (cls == null ? "" : cls);
        }

        void applyEvent(int eventType, String pkg, String cls, boolean isHomeActivity, long timeMs) {
            String key = compKey(pkg == null ? "" : pkg, cls);
            if (timeMs < lastEventTimeMs) return;
            String dedupKey = eventType + ":" + key;
            if (timeMs == lastEventTimeMs) {
                if (!seenAtLastMs.add(dedupKey)) return;
            } else {
                lastEventTimeMs = timeMs;
                seenAtLastMs.clear();
                seenAtLastMs.add(dedupKey);
            }

            if (pkg == null || pkg.isEmpty() || isSystemOverlayPackage(pkg)) return;

            if (isHomeActivity) {
                if (eventType == EVENT_RESUMED) {
                    activeHomePaused.put(key, Boolean.FALSE);
                    state = LAUNCHER_HOME;
                    launcherPaused = false;
                } else if (eventType == EVENT_PAUSED) {
                    if (activeHomePaused.containsKey(key)) {
                        activeHomePaused.put(key, Boolean.TRUE);
                    }
                    launcherPaused = true;
                } else if (eventType == EVENT_STOPPED) {
                    if (cls == null || cls.isEmpty()) {
                        String prefix = pkg + "/";
                        ArrayList<String> toRemove = new ArrayList<String>();
                        for (java.util.Map.Entry<String, Boolean> en : activeHomePaused.entrySet()) {
                            if (en.getKey().startsWith(prefix) && Boolean.TRUE.equals(en.getValue())) {
                                toRemove.add(en.getKey());
                            }
                        }
                        for (int i = 0; i < toRemove.size(); i++) {
                            activeHomePaused.remove(toRemove.get(i));
                        }
                    } else {
                        // A component cannot legitimately stop without pausing first; a STOPPED event
                        // while paused==FALSE belongs to an older overlapping instance being destroyed.
                        if (Boolean.TRUE.equals(activeHomePaused.get(key))) {
                            activeHomePaused.remove(key);
                        }
                    }
                    if (activeHomePaused.isEmpty()) {
                        state = LAUNCHER_OTHER;
                        launcherPaused = false;
                    }
                }
                return;
            }

            if (eventType == EVENT_RESUMED) {
                if (state == LAUNCHER_HOME && isEmbeddedHomeCandidate(pkg)) {
                    return;
                }
                activeHomePaused.clear();
                state = LAUNCHER_OTHER;
                launcherPaused = false;
            }
        }
    }

    /** Resolves OEM_AUTO into GREY_LIGHT (day) or NAVY_DARK (night); leaves explicit presets unchanged. */
    static ColorPreset resolvePreset(ColorPreset preset, boolean dayLight) {
        ColorPreset p = preset == null ? ColorPreset.OEM_AUTO : preset;
        if (p == ColorPreset.OEM_AUTO) {
            return dayLight ? ColorPreset.GREY_LIGHT : ColorPreset.NAVY_DARK;
        }
        return p;
    }

    static boolean isLightPreset(ColorPreset resolved) {
        return resolved == ColorPreset.GREY_LIGHT;
    }

    /** Layout/typography multiplier for the floating window. */
    static float scaleFactor(int size) {
        int s = normalizeSize(size);
        if (s == SIZE_COMPACT) return 0.88f;
        if (s == SIZE_LARGE) return 1.16f;
        return 1.0f;
    }

    /** Converts opacity percentage (55..100) into an ARGB alpha-replaced surface color. */
    static int applyOpacity(int baseRgb, int opacityPct) {
        int alpha = Math.round(clampOpacity(opacityPct) * 255f / 100f);
        return (alpha << 24) | (baseRgb & 0x00FFFFFF);
    }

    /** Pure visibility & safety preemption policy. Requires RecorderService running so shutdown stays effective. */
    static boolean shouldShow(boolean enabled, boolean serviceRunning, boolean permitted, boolean interactive,
                              boolean appForeground, boolean autoHideInApp,
                              boolean blindSpotShowing, boolean reverseGear) {
        return shouldShow(enabled, serviceRunning, permitted, interactive, appForeground, autoHideInApp,
                blindSpotShowing, reverseGear, DISPLAY_ALL_APPS, LAUNCHER_UNKNOWN);
    }

    /** Full visibility policy including Launcher-only vs All-apps display scope. */
    static boolean shouldShow(boolean enabled, boolean serviceRunning, boolean permitted, boolean interactive,
                              boolean appForeground, boolean autoHideInApp,
                              boolean blindSpotShowing, boolean reverseGear,
                              int displayMode, int launcherState) {
        if (!enabled || !serviceRunning || !permitted || !interactive) return false;
        if (blindSpotShowing || reverseGear) return false;
        if (normalizeDisplayMode(displayMode) == DISPLAY_LAUNCHER_ONLY) {
            if (appForeground) return false;
            return launcherState == LAUNCHER_HOME;
        }
        if (autoHideInApp && appForeground) return false;
        return true;
    }

    /**
     * Fail-safe reverse-gear latch:
     *  - gear == 2 enters reverse suppression immediately.
     *  - a confirmed positive non-reverse gear (e.g. 1=P, 3=N, 4=D) clears suppression.
     *  - unreadable gear (<= 0) or helper disconnect while watching preserves existing suppression
     *    so the overlay never reappears over the reversing camera during a transient drop.
     *  - turning off overlay watching or disabling the helper link clears suppression.
     */
    static boolean nextReverseState(boolean wasReverse, int gear, boolean linkConnected,
                                    boolean linkEnabled, boolean watchEnabled) {
        if (!watchEnabled || !linkEnabled) return false;
        if (!linkConnected) return wasReverse;
        if (gear == 2) return true;
        if (isValidGear(gear)) return false;
        return wasReverse;
    }

    /**
     * Fail-safe gear safety gate for TelemetryOverlay: when the helper link is enabled, requires
     * a recent confirmed non-reverse gear reading (within {@code maxAgeMs}) before showing the
     * overlay. Prevents the overlay from appearing over the reversing camera on cold start,
     * during helper disconnects before shifting to R, or while the worker is busy.
     */
    static boolean isGearUnsafeForOverlay(boolean linkEnabled, int lastGear,
                                          long lastGearMs, long nowMs, long maxAgeMs) {
        if (!linkEnabled) return false;
        if (!isValidGear(lastGear) || lastGear == 2) return true;
        if (lastGearMs <= 0 || nowMs < lastGearMs) return true;
        return nowMs - lastGearMs > maxAgeMs;
    }

    /**
     * Tracks whether BYD's own OEM turn-signal camera (floating window OR full-screen) may be
     * active on the centre screen, matching docs/byd-internals/image-app.md and ImageSetting:
     *  - Only active when a left (2,3) or right (4,5) turn signal is on and gear is Drive (4) or unreadable (<= 0).
     *  - OEM_CAM_OFF (3): never active.
     *  - OEM_CAM_WINDOW_ON_CLUSTER (0): left goes to instrument cluster; right shows on centre screen at any speed.
     *  - OEM_CAM_WINDOW_ON_CENTRE (1) / OEM_CAM_UNKNOWN (-1): either signal shows on centre screen at any speed.
     *  - OEM_CAM_FULL_SCREEN (2): enters at <= 15 km/h (or unknown speed), stays active while < 30 km/h;
     *    if activation history is not continuous (e.g. cold start, resumed after blocking hotspot work,
     *    or transient helper drop), treats any speed < 30 km/h conservatively as active.
     */
    static boolean nextOemTurnCameraActive(boolean wasActive, boolean historyContinuous,
                                           int imageSetting, int turnSignal, int gear, double speedKmh) {
        boolean leftOn = turnSignal == 2 || turnSignal == 3;
        boolean rightOn = turnSignal == 4 || turnSignal == 5;
        if (!leftOn && !rightOn) return false;
        if (imageSetting == OEM_CAM_OFF) return false;
        if (gear > 0 && gear != 4) return false;
        if (imageSetting == OEM_CAM_WINDOW_ON_CLUSTER) {
            return rightOn;
        }
        if (imageSetting == OEM_CAM_FULL_SCREEN) {
            if (!finite(speedKmh)) return true;
            return (wasActive || !historyContinuous) ? speedKmh < 30.0 : speedKmh <= 15.0;
        }
        // OEM_CAM_WINDOW_ON_CENTRE or OEM_CAM_UNKNOWN (fail-safe)
        return true;
    }

    /**
     * Returns true only when we have a continuous, recent sequence of safety polls (no sleep/stall
     * gap longer than {@code maxGapMs}) so the 15 km/h full-screen entry threshold can be trusted.
     */
    static boolean isOemHistoryContinuous(boolean historyValid, long lastPollMs, long nowMs, long maxGapMs) {
        return historyValid && lastPollMs > 0L && nowMs >= lastPollMs && (nowMs - lastPollMs) <= maxGapMs;
    }

    /**
     * Returns true only when live speed sampling has remained fresh and uninterrupted (both the
     * current sample age and the step since the previous observed speed sample are within {@code maxGapMs}).
     */
    static boolean isSpeedHistoryContinuous(boolean prevSpeedValid, long prevSpeedSampleMs,
                                            long speedSampleMs, long nowMs, long maxGapMs) {
        if (speedSampleMs <= 0L || nowMs < speedSampleMs || (nowMs - speedSampleMs) > maxGapMs) {
            return false;
        }
        if (!prevSpeedValid || prevSpeedSampleMs <= 0L || speedSampleMs < prevSpeedSampleMs) {
            return false;
        }
        return (speedSampleMs - prevSpeedSampleMs) <= maxGapMs;
    }

    /**
     * Returns the effective OEM camera setting to apply: if the cached car setting is unknown,
     * unconfirmed ({@code readAtMs <= 0}), or older than {@code maxAgeMs}, falls back to
     * {@link #OEM_CAM_UNKNOWN} so overlays conservatively hide while the live setting is confirmed.
     */
    static int effectiveImageSetting(int cachedSetting, long readAtMs, long nowMs, long maxAgeMs) {
        if (cachedSetting == OEM_CAM_UNKNOWN || readAtMs <= 0L || nowMs < readAtMs) {
            return OEM_CAM_UNKNOWN;
        }
        return (nowMs - readAtMs) <= maxAgeMs ? cachedSetting : OEM_CAM_UNKNOWN;
    }

    /**
     * Immutable state for BYD OEM turn-signal camera suppression. Separates confirmed camera
     * activity from provisional suppression while ImageSetting is being refreshed, and tracks
     * both helper-poll and speed-sample continuity independently.
     */
    static final class OemCameraState {
        static final OemCameraState IDLE = new OemCameraState(false, false, false, 0L, false, 0L, false, 0L, false);

        final boolean confirmedActive;
        final boolean provisionalActive;
        final boolean provisionalLowSpeedSeen;
        final long holdUntilMs;
        final boolean historyValid;
        final long lastPollMs;
        final boolean speedHistoryValid;
        final long lastSpeedSampleMs;
        final boolean prevSignalOn;

        OemCameraState(boolean confirmedActive, boolean provisionalActive, boolean provisionalLowSpeedSeen,
                       long holdUntilMs, boolean historyValid, long lastPollMs,
                       boolean speedHistoryValid, long lastSpeedSampleMs, boolean prevSignalOn) {
            this.confirmedActive = confirmedActive;
            this.provisionalActive = provisionalActive;
            this.provisionalLowSpeedSeen = provisionalLowSpeedSeen;
            this.holdUntilMs = holdUntilMs;
            this.historyValid = historyValid;
            this.lastPollMs = lastPollMs;
            this.speedHistoryValid = speedHistoryValid;
            this.lastSpeedSampleMs = lastSpeedSampleMs;
            this.prevSignalOn = prevSignalOn;
        }

        boolean isSuppressed(long nowMs) {
            return confirmedActive || provisionalActive || (holdUntilMs > 0L && nowMs < holdUntilMs);
        }

        boolean hasHoldOrActive() {
            return confirmedActive || provisionalActive || holdUntilMs > 0L;
        }

        /**
         * Resets active watching and continuity when overlay watching pauses while optionally
         * preserving an outstanding (or newly started) post-camera hold deadline.
         */
        OemCameraState clearWatching(long nowMs, boolean keepHold, long holdMs) {
            long hold = (keepHold && holdUntilMs > 0L && nowMs < holdUntilMs) ? holdUntilMs : 0L;
            if (keepHold && (confirmedActive || provisionalActive) && holdMs > 0L) {
                hold = Math.max(hold, nowMs + holdMs);
            }
            return new OemCameraState(false, false, false, hold, false, 0L, false, 0L, false);
        }
    }

    /**
     * Pure state transition for OEM turn-signal camera suppression:
     *  - Preserves unexpired holds across provisional ImageSetting refreshes (e.g. right signal ends
     *    starting a 2.2 s hold, then left signal triggers a provisional refresh before resolving to cluster).
     *  - Keeps provisional suppression separate from confirmed full-screen entry so a signal starting at
     *    20 km/h with continuous history does not falsely latch the 30 km/h exit band once FULL_SCREEN confirms.
     *  - Tracks speed-sample continuity independently of helper-poll continuity so stale or interrupted
     *    recorder speed samples trigger conservative suppression and never miss low-speed camera entry.
     */
    static OemCameraState stepOemCamera(OemCameraState prev, boolean readOk, int effectiveSetting,
                                        int turnSignal, int gear, double speedKmh, long speedSampleMs,
                                        long nowMs, long holdMs, long maxGapMs) {
        OemCameraState p = prev != null ? prev : OemCameraState.IDLE;
        long unexpiredHold = (p.holdUntilMs > 0L && nowMs < p.holdUntilMs) ? p.holdUntilMs : 0L;

        if (!readOk) {
            return new OemCameraState(
                    p.confirmedActive, p.provisionalActive, p.provisionalLowSpeedSeen,
                    unexpiredHold, false, 0L, false, 0L, false);
        }

        boolean speedFreshNow = finite(speedKmh) && speedSampleMs > 0L
                && nowMs >= speedSampleMs && (nowMs - speedSampleMs) <= maxGapMs;
        double effSpeed = speedFreshNow ? speedKmh : Double.NaN;
        boolean pollContinuous = isOemHistoryContinuous(p.historyValid, p.lastPollMs, nowMs, maxGapMs);
        boolean speedContinuous = speedFreshNow
                && isSpeedHistoryContinuous(p.speedHistoryValid, p.lastSpeedSampleMs, speedSampleMs, nowMs, maxGapMs);
        boolean historyContinuous = pollContinuous && speedContinuous;

        boolean nextHistoryValid = true;
        long nextLastPollMs = nowMs;
        boolean nextSpeedValid = speedFreshNow;
        long nextSpeedSampleMs = speedFreshNow ? speedSampleMs : 0L;

        boolean leftOn = turnSignal == 2 || turnSignal == 3;
        boolean rightOn = turnSignal == 4 || turnSignal == 5;
        boolean signalOn = leftOn || rightOn;

        if (!signalOn || (gear > 0 && gear != 4)) {
            boolean wasActive = p.confirmedActive || p.provisionalActive;
            // After an outage or polling gap in Drive, a turn signal may have started and ended during
            // the gap, leaving BYD's OEM camera in its ~2 s hold; apply a conservative hold once.
            boolean missedSignalRisk = !signalOn && !pollContinuous
                    && (gear == 4 || gear <= 0) && effectiveSetting != OEM_CAM_OFF;
            long nextHold = unexpiredHold;
            if ((wasActive || missedSignalRisk) && holdMs > 0L) {
                nextHold = Math.max(nextHold, nowMs + holdMs);
            }
            return new OemCameraState(false, false, false, nextHold,
                    nextHistoryValid, nextLastPollMs, nextSpeedValid, nextSpeedSampleMs, signalOn);
        }

        if (effectiveSetting == OEM_CAM_UNKNOWN) {
            boolean lowSpdNow = !finite(effSpeed)
                    || (!historyContinuous ? effSpeed < 30.0 : effSpeed <= 15.0);
            boolean nextLowSpd = p.provisionalLowSpeedSeen || lowSpdNow;
            return new OemCameraState(
                    p.confirmedActive, true, nextLowSpd, unexpiredHold,
                    nextHistoryValid, nextLastPollMs, nextSpeedValid, nextSpeedSampleMs, true);
        }

        boolean enteredBefore = p.confirmedActive || p.provisionalLowSpeedSeen;
        boolean nextConfirmed = nextOemTurnCameraActive(
                enteredBefore, historyContinuous, effectiveSetting, turnSignal, gear, effSpeed);

        long nextHold;
        if (nextConfirmed) {
            nextHold = 0L;
        } else if (p.confirmedActive && holdMs > 0L) {
            nextHold = Math.max(unexpiredHold, nowMs + holdMs);
        } else {
            nextHold = unexpiredHold;
        }
        return new OemCameraState(
                nextConfirmed, false, false, nextHold,
                nextHistoryValid, nextLastPollMs, nextSpeedValid, nextSpeedSampleMs, true);
    }

    /**
     * Computes the monotonic hold-expiry timestamp (ms) for BYD's ~2 s post-turn-signal OEM camera hold:
     *  - While activeNow is true, returns 0 (caller stays suppressed directly via activeNow).
     *  - On the observed falling edge (wasActive && !nowActive), starts a full {@code holdMs} hold at {@code nowMs}.
     *  - Otherwise preserves an unexpired hold deadline and clears it once {@code nowMs >= currentHoldUntilMs}.
     */
    static long nextOemCameraHoldUntil(boolean wasActive, boolean nowActive,
                                       long currentHoldUntilMs, long nowMs, long holdMs) {
        if (nowActive) return 0L;
        if (wasActive) return holdMs > 0L ? nowMs + holdMs : 0L;
        if (currentHoldUntilMs > 0L && nowMs < currentHoldUntilMs) return currentHoldUntilMs;
        return 0L;
    }

    /** True while BYD's OEM turn-signal camera is active OR still within its post-signal hold window. */
    static boolean isOemCameraSuppressed(boolean activeNow, long holdUntilMs, long nowMs) {
        if (activeNow) return true;
        return holdUntilMs > 0L && nowMs < holdUntilMs;
    }

    static boolean finite(double v) {
        return !Double.isNaN(v) && !Double.isInfinite(v);
    }

    /**
     * Instantaneous electric consumption in kWh/100 km derived strictly from real live motor power
     * (kW) and vehicle speed (km/h). Returns NaN when stationary (< 5 km/h) or when inputs are missing.
     */
    static double instantConsumption(double motorPowerKw, double speedKmh) {
        if (!finite(motorPowerKw) || !finite(speedKmh) || speedKmh < MIN_INST_SPEED_KMH) return Double.NaN;
        double raw = (motorPowerKw / speedKmh) * 100.0;
        if (!finite(raw)) return Double.NaN;
        if (raw > 99.9) return 99.9;
        if (raw < -99.9) return -99.9;
        return raw;
    }

    /** Cell voltage imbalance in millivolts (max - min), or NaN when unavailable/invalid. */
    static double cellDeltaMv(double minCellV, double maxCellV) {
        if (!finite(minCellV) || !finite(maxCellV) || maxCellV < minCellV) return Double.NaN;
        return (maxCellV - minCellV) * 1000.0;
    }

    static double primaryBatteryTemp(Snapshot s) {
        if (s == null || !s.telemetryFresh) return Double.NaN;
        if (finite(s.maxTempC)) return s.maxTempC;
        if (finite(s.minTempC)) return s.minTempC;
        return Double.NaN;
    }

    static boolean isChargingPowerPrimary(Snapshot s) {
        return s != null && s.charging && finite(s.chargingPowerKw) && s.chargingPowerKw > 0
                && (!s.driveFresh || !finite(s.motorPowerKw) || Math.abs(s.motorPowerKw) < 0.2);
    }

    static double effectivePowerKw(Snapshot s) {
        if (s == null) return Double.NaN;
        if (isChargingPowerPrimary(s)) return -s.chargingPowerKw;
        if (s.driveFresh && finite(s.motorPowerKw)) return s.motorPowerKw;
        return Double.NaN;
    }

    /** Compact value text for the collapsed capsule (never fabricates zeros for unavailable sensors). */
    static String pillValue(Metric m, Snapshot s) {
        if (m == null || s == null) return "--";
        switch (m) {
            case BATT_TEMP: {
                double t = primaryBatteryTemp(s);
                return finite(t) ? String.format(Locale.US, "%.0f°C", t) : "--°C";
            }
            case POWER: {
                if (isChargingPowerPrimary(s)) {
                    return String.format(Locale.US, "-%.1f kW", s.chargingPowerKw);
                }
                if (!s.driveFresh || !finite(s.motorPowerKw)) return "-- kW";
                double kw = Math.abs(s.motorPowerKw) < 0.05 ? 0.0 : s.motorPowerKw;
                if (Math.abs(kw) >= 100.0) {
                    return String.format(Locale.US, "%+.0f kW", kw);
                }
                if (kw == 0.0) return "0.0 kW";
                return String.format(Locale.US, "%+.1f kW", kw);
            }
            case AVG_CONSUMPTION: {
                if (!finite(s.tripAvgConsumption) || s.tripAvgConsumption <= 0) return "--";
                String val = String.format(Locale.US, "%.1f", s.tripAvgConsumption);
                return s.tripEnergyEstimated ? "≈" + val : val;
            }
            case INST_CONSUMPTION: {
                double inst = s.driveFresh ? instantConsumption(s.motorPowerKw, s.speedKmh) : Double.NaN;
                if (!finite(inst)) return "--";
                if (Math.abs(inst) < 0.05) return "0.0";
                return inst < 0 ? String.format(Locale.US, "-%.1f", -inst)
                        : String.format(Locale.US, "%.1f", inst);
            }
            case SOC:
                return finite(s.socPercent) && s.socPercent >= 0 && s.socPercent <= 100
                        ? String.format(Locale.US, "%.0f%%", s.socPercent) : "--%";
            case RANGE:
                return finite(s.rangeKm) && s.rangeKm >= 0
                        ? String.format(Locale.US, "≈%.0f km", s.rangeKm) : "-- km";
            case SPEED:
                return s.driveFresh && finite(s.speedKmh) && s.speedKmh >= 0
                        ? String.format(Locale.US, "%.0f", s.speedKmh) : "--";
            case CELL_VOLTAGE:
                if (!s.telemetryFresh) return "-- V";
                if (finite(s.minCellV) && finite(s.maxCellV)) {
                    return String.format(Locale.US, "%.2f-%.2fV", s.minCellV, s.maxCellV);
                }
                if (finite(s.maxCellV)) return String.format(Locale.US, "%.3fV", s.maxCellV);
                if (finite(s.minCellV)) return String.format(Locale.US, "%.3fV", s.minCellV);
                return "-- V";
            case CHARGE_VOLTAGE:
                return s.telemetryFresh && finite(s.chargeVoltageV) && s.chargeVoltageV > 0
                        ? String.format(Locale.US, "%.0f V", s.chargeVoltageV) : "-- V";
            case MOTOR_RPM:
                if (!s.driveFresh || !finite(s.frontRpm) || s.frontRpm < 0) return "--";
                if (s.frontRpm >= 1000) return String.format(Locale.US, "%.1fk", s.frontRpm / 1000.0);
                return String.format(Locale.US, "%.0f", s.frontRpm);
            case TRIP_ENERGY:
                if (finite(s.tripDistanceKm) && s.tripDistanceKm >= 0) {
                    return String.format(Locale.US, "%.1f km", s.tripDistanceKm);
                }
                return "-- km";
            default:
                return "--";
        }
    }

    /**
     * Restrained OEM semantic coloring: normal operating readings stay monochrome (TONE_NORMAL).
     * Color only appears when meaningful (active regen, charging, cold battery, warm/hot alert).
     */
    static int metricTone(Metric m, Snapshot s) {
        if (m == null || s == null) return TONE_NORMAL;
        switch (m) {
            case BATT_TEMP: {
                double t = primaryBatteryTemp(s);
                if (!finite(t)) return TONE_NORMAL;
                if (t >= 48.0) return TONE_HOT;
                if (t >= 40.0) return TONE_WARN;
                if (t < 10.0) return TONE_COOL;
                return TONE_NORMAL;
            }
            case POWER: {
                if (isChargingPowerPrimary(s)) {
                    return TONE_COOL;
                }
                double kw = effectivePowerKw(s);
                if (!finite(kw)) return TONE_NORMAL;
                if (kw <= -0.5) return TONE_ACCENT; // regen
                if (kw >= 100.0) return TONE_HOT;
                if (kw >= 55.0) return TONE_WARN;
                return TONE_NORMAL;
            }
            case AVG_CONSUMPTION: {
                if (!finite(s.tripAvgConsumption) || s.tripAvgConsumption <= 0) return TONE_NORMAL;
                if (s.tripAvgConsumption >= 24.0) return TONE_WARN;
                return TONE_NORMAL;
            }
            case INST_CONSUMPTION: {
                double inst = s.driveFresh ? instantConsumption(s.motorPowerKw, s.speedKmh) : Double.NaN;
                if (!finite(inst)) return TONE_NORMAL;
                if (inst < -0.5) return TONE_ACCENT; // regenerating
                if (inst >= 32.0) return TONE_HOT;
                if (inst >= 24.0) return TONE_WARN;
                return TONE_NORMAL;
            }
            case SOC: {
                if (!finite(s.socPercent)) return TONE_NORMAL;
                if (s.socPercent < 15.0) return TONE_HOT;
                if (s.socPercent < 25.0) return TONE_WARN;
                return TONE_NORMAL;
            }
            case CELL_VOLTAGE: {
                double mv = s.telemetryFresh ? cellDeltaMv(s.minCellV, s.maxCellV) : Double.NaN;
                if (!finite(mv)) return TONE_NORMAL;
                if (mv >= 80.0) return TONE_HOT;
                if (mv >= 40.0) return TONE_WARN;
                return TONE_NORMAL;
            }
            default:
                return TONE_NORMAL;
        }
    }

    /** Formats battery min/max temperature for the expanded detail card: "31 / 34 °C" or "-- °C". */
    static String formatTempRange(Snapshot s) {
        if (s == null || !s.telemetryFresh) return "-- °C";
        boolean hasMin = finite(s.minTempC);
        boolean hasMax = finite(s.maxTempC);
        if (hasMin && hasMax) return String.format(Locale.US, "%.0f / %.0f °C", s.minTempC, s.maxTempC);
        if (hasMax) return String.format(Locale.US, "%.0f °C", s.maxTempC);
        if (hasMin) return String.format(Locale.US, "%.0f °C", s.minTempC);
        return "-- °C";
    }

    /** Formats cell voltage min/max + delta for the expanded detail card: "3.285–3.302 V (Δ17 mV)". */
    static String formatCellRange(Snapshot s) {
        if (s == null || !s.telemetryFresh) return "-- V";
        boolean hasMin = finite(s.minCellV);
        boolean hasMax = finite(s.maxCellV);
        if (hasMin && hasMax) {
            double mv = cellDeltaMv(s.minCellV, s.maxCellV);
            String base = String.format(Locale.US, "%.3f–%.3f V", s.minCellV, s.maxCellV);
            return finite(mv) ? base + String.format(Locale.US, " (Δ%.0f mV)", mv) : base;
        }
        if (hasMax) return String.format(Locale.US, "%.3f V", s.maxCellV);
        if (hasMin) return String.format(Locale.US, "%.3f V", s.minCellV);
        return "-- V";
    }

    /** Formats hero live power readout for the expanded detail card. */
    static String formatHeroPower(Snapshot s) {
        if (s == null) return "-- kW";
        if (isChargingPowerPrimary(s)) {
            return String.format(Locale.US, "+%.1f kW", s.chargingPowerKw);
        }
        if (!s.driveFresh || !finite(s.motorPowerKw)) return "-- kW";
        double kw = Math.abs(s.motorPowerKw) < 0.05 ? 0.0 : s.motorPowerKw;
        if (kw == 0.0) return "0.0 kW";
        return String.format(Locale.US, "%+.1f kW", kw);
    }
}
