package org.triprecorderng;

import java.util.Collections;
import java.util.List;

/** Pure-Java unit tests for TelemetryOverlayModel (runs in CI without Android SDK). */
public final class TelemetryOverlayTest {
    public static void main(String[] args) {
        testMetricSelectionAndOrder();
        testColorPaletteAndLayoutNormalization();
        testOpacityAndSizeNormalization();
        testVisibilityAndSafetyPreemption();
        testLauncherOnlyVisibilityAndTracker();
        testCalculationsAndFormatting();
        testRestrainedOemSemanticTones();
        System.out.println("TelemetryOverlayTest passed");
    }

    private static void testMetricSelectionAndOrder() {
        List<TelemetryOverlayModel.Metric> def = TelemetryOverlayModel.defaultMetrics();
        check(def.size() == 3, "default has 3 metrics");
        eq(TelemetryOverlayModel.Metric.BATT_TEMP, def.get(0), "default 0 is battery temp");
        eq(TelemetryOverlayModel.Metric.POWER, def.get(1), "default 1 is motor power");
        eq(TelemetryOverlayModel.Metric.AVG_CONSUMPTION, def.get(2), "default 2 is avg consumption");

        eq(def, TelemetryOverlayModel.parseMetrics(""), "empty string falls back to default");
        eq(def, TelemetryOverlayModel.parseMetrics(null), "null falls back to default");
        eq(def, TelemetryOverlayModel.parseMetrics("UNKNOWN_1,BAD"), "unknown tokens fall back to default");

        List<TelemetryOverlayModel.Metric> parsed = TelemetryOverlayModel.parseMetrics(
                "SOC, BATT_TEMP, SOC, BAD, POWER, SPEED, RANGE, CELL_VOLTAGE, MOTOR_RPM, TRIP_ENERGY");
        eq(TelemetryOverlayModel.MAX_PILL_METRICS, parsed.size(), "capped at 6 metrics");
        eq(TelemetryOverlayModel.Metric.SOC, parsed.get(0), "order preserved 0");
        eq(TelemetryOverlayModel.Metric.BATT_TEMP, parsed.get(1), "order preserved 1");
        eq(TelemetryOverlayModel.Metric.CELL_VOLTAGE, parsed.get(5), "6th metric retained");

        String ser = TelemetryOverlayModel.serializeMetrics(parsed);
        eq(parsed, TelemetryOverlayModel.parseMetrics(ser), "round-trip serialize/parse");

        List<TelemetryOverlayModel.Metric> one = Collections.singletonList(TelemetryOverlayModel.Metric.BATT_TEMP);
        eq(one, TelemetryOverlayModel.toggleMetric(one, TelemetryOverlayModel.Metric.BATT_TEMP),
                "cannot remove last remaining metric");

        List<TelemetryOverlayModel.Metric> added = TelemetryOverlayModel.toggleMetric(one, TelemetryOverlayModel.Metric.POWER);
        eq(2, added.size(), "adding second metric succeeds");
        eq(TelemetryOverlayModel.Metric.POWER, added.get(1), "new metric appended");

        List<TelemetryOverlayModel.Metric> full = TelemetryOverlayModel.toggleMetric(parsed, TelemetryOverlayModel.Metric.MOTOR_RPM);
        eq(parsed, full, "cannot exceed MAX_PILL_METRICS");

        List<TelemetryOverlayModel.Metric> movedUp = TelemetryOverlayModel.moveMetric(def, TelemetryOverlayModel.Metric.AVG_CONSUMPTION, -1);
        eq(TelemetryOverlayModel.Metric.AVG_CONSUMPTION, movedUp.get(1), "moved up");
        eq(TelemetryOverlayModel.Metric.POWER, movedUp.get(2), "swapped neighbor");
        eq(def, TelemetryOverlayModel.moveMetric(def, TelemetryOverlayModel.Metric.BATT_TEMP, -1), "top item move up is no-op");
        eq(def, TelemetryOverlayModel.moveMetric(def, TelemetryOverlayModel.Metric.AVG_CONSUMPTION, 1), "bottom item move down is no-op");

        // Drag-to-reorder (moveMetricTo) & instant tap-to-swap (swapMetrics)
        List<TelemetryOverlayModel.Metric> dragged = TelemetryOverlayModel.moveMetricTo(def, 2, 0);
        eq(TelemetryOverlayModel.Metric.AVG_CONSUMPTION, dragged.get(0), "dragged index 2 to 0");
        eq(TelemetryOverlayModel.Metric.BATT_TEMP, dragged.get(1), "shifted 0 -> 1");
        eq(TelemetryOverlayModel.Metric.POWER, dragged.get(2), "shifted 1 -> 2");
        List<TelemetryOverlayModel.Metric> swapped = TelemetryOverlayModel.swapMetrics(def, 0, 2);
        eq(TelemetryOverlayModel.Metric.AVG_CONSUMPTION, swapped.get(0), "swapped 2 -> 0");
        eq(TelemetryOverlayModel.Metric.POWER, swapped.get(1), "middle unchanged on swap");
        eq(TelemetryOverlayModel.Metric.BATT_TEMP, swapped.get(2), "swapped 0 -> 2");
        eq(def, TelemetryOverlayModel.moveMetricTo(def, -1, 2), "invalid fromIdx no-op");
        eq(def, TelemetryOverlayModel.swapMetrics(def, 0, 9), "invalid swap no-op");
    }

    private static void testColorPaletteAndLayoutNormalization() {
        eq(TelemetryOverlayModel.ColorPreset.OEM_AUTO, TelemetryOverlayModel.ColorPreset.parse(null), "null preset -> OEM_AUTO");
        eq(TelemetryOverlayModel.ColorPreset.OEM_AUTO, TelemetryOverlayModel.ColorPreset.parse("INVALID"), "unknown preset -> OEM_AUTO");
        eq(TelemetryOverlayModel.ColorPreset.GRAPHITE, TelemetryOverlayModel.ColorPreset.parse("GRAPHITE"), "valid preset parsed");

        // OEM_AUTO resolves to GREY_LIGHT in day and NAVY_DARK at night
        eq(TelemetryOverlayModel.ColorPreset.GREY_LIGHT,
                TelemetryOverlayModel.resolvePreset(TelemetryOverlayModel.ColorPreset.OEM_AUTO, true),
                "OEM_AUTO daytime -> grey-white");
        eq(TelemetryOverlayModel.ColorPreset.NAVY_DARK,
                TelemetryOverlayModel.resolvePreset(TelemetryOverlayModel.ColorPreset.OEM_AUTO, false),
                "OEM_AUTO nighttime -> midnight navy");
        eq(TelemetryOverlayModel.ColorPreset.AMBER_COCKPIT,
                TelemetryOverlayModel.resolvePreset(TelemetryOverlayModel.ColorPreset.AMBER_COCKPIT, true),
                "explicit preset ignores dayLight");

        check(TelemetryOverlayModel.isLightPreset(TelemetryOverlayModel.ColorPreset.GREY_LIGHT), "GREY_LIGHT is light");
        check(!TelemetryOverlayModel.isLightPreset(TelemetryOverlayModel.ColorPreset.NAVY_DARK), "NAVY_DARK is dark");

        eq(TelemetryOverlayModel.AccentPreset.AUTO, TelemetryOverlayModel.AccentPreset.parse(""), "empty accent -> AUTO");
        eq(TelemetryOverlayModel.AccentPreset.SAGE, TelemetryOverlayModel.AccentPreset.parse("SAGE"), "valid accent parsed");

        eq(TelemetryOverlayModel.LAYOUT_HORIZONTAL, TelemetryOverlayModel.normalizeLayout(0), "horizontal layout");
        eq(TelemetryOverlayModel.LAYOUT_VERTICAL, TelemetryOverlayModel.normalizeLayout(1), "vertical side-dock layout");
        eq(TelemetryOverlayModel.LAYOUT_HORIZONTAL, TelemetryOverlayModel.normalizeLayout(99), "invalid layout defaults horizontal");
    }

    private static void testOpacityAndSizeNormalization() {
        eq(TelemetryOverlayModel.MIN_OPACITY, TelemetryOverlayModel.clampOpacity(10), "opacity floor");
        eq(TelemetryOverlayModel.MAX_OPACITY, TelemetryOverlayModel.clampOpacity(150), "opacity ceil");
        eq(80, TelemetryOverlayModel.clampOpacity(80), "opacity in range");
        eq(95, TelemetryOverlayModel.DEFAULT_OPACITY, "default opacity is 95%");
        check(TelemetryOverlayModel.OPACITY_PRESETS.length >= 3, "shared opacity presets defined");
        boolean hasDefaultOpacity = false;
        for (int i = 0; i < TelemetryOverlayModel.OPACITY_PRESETS.length; i++) {
            int p = TelemetryOverlayModel.OPACITY_PRESETS[i];
            eq(p, TelemetryOverlayModel.clampOpacity(p), "preset opacity in bounds: " + p);
            if (p == TelemetryOverlayModel.DEFAULT_OPACITY) hasDefaultOpacity = true;
        }
        check(hasDefaultOpacity, "DEFAULT_OPACITY is one of the shared OPACITY_PRESETS");

        int argb = TelemetryOverlayModel.applyOpacity(0x000E1624, 55);
        eq(0x0E1624, argb & 0x00FFFFFF, "RGB preserved");
        int alpha = (argb >>> 24) & 0xFF;
        check(alpha >= 139 && alpha <= 142, "55% alpha mapped accurately: " + alpha);

        eq(TelemetryOverlayModel.SIZE_COMPACT, TelemetryOverlayModel.normalizeSize(-2), "size floor");
        eq(TelemetryOverlayModel.SIZE_LARGE, TelemetryOverlayModel.normalizeSize(9), "size ceil");
        check(TelemetryOverlayModel.scaleFactor(TelemetryOverlayModel.SIZE_COMPACT) < 1.0f, "compact scale < 1");
        check(TelemetryOverlayModel.scaleFactor(TelemetryOverlayModel.SIZE_STANDARD) == 1.0f, "standard scale == 1");
        check(TelemetryOverlayModel.scaleFactor(TelemetryOverlayModel.SIZE_LARGE) > 1.0f, "large scale > 1");
        eq(TelemetryOverlayModel.MIN_SIZE_PCT, TelemetryOverlayModel.clampSizePct(20), "sizePct floor");
        eq(TelemetryOverlayModel.MAX_SIZE_PCT, TelemetryOverlayModel.clampSizePct(250), "sizePct ceil");
        eq(110, TelemetryOverlayModel.clampSizePct(110), "sizePct in range");
        eq(85, TelemetryOverlayModel.sizePctFromLegacy(TelemetryOverlayModel.SIZE_COMPACT), "legacy compact -> 85%");
        eq(100, TelemetryOverlayModel.sizePctFromLegacy(TelemetryOverlayModel.SIZE_STANDARD), "legacy standard -> 100%");
        eq(120, TelemetryOverlayModel.sizePctFromLegacy(TelemetryOverlayModel.SIZE_LARGE), "legacy large -> 120%");
        check(Math.abs(TelemetryOverlayModel.scaleFactorFromPct(125) - 1.25f) < 0.001f, "125% -> 1.25f scale");
    }

    private static void testVisibilityAndSafetyPreemption() {
        check(TelemetryOverlayModel.shouldShow(true, true, true, true, false, true, false, false),
                "visible over other apps when enabled, service running, and safe");
        check(!TelemetryOverlayModel.shouldShow(true, false, true, true, false, true, false, false),
                "stays closed after RecorderService shutdown even when leaving app");
        check(!TelemetryOverlayModel.shouldShow(true, true, true, true, true, true, false, false),
                "auto-hides inside EV TripLog when autoHideInApp is on");
        check(TelemetryOverlayModel.shouldShow(true, true, true, true, true, false, false, false),
                "visible inside EV TripLog when autoHideInApp is off");
        check(!TelemetryOverlayModel.shouldShow(true, true, true, false, false, false, false, false),
                "hidden when screen off");
        check(!TelemetryOverlayModel.shouldShow(true, true, true, true, false, false, true, false),
                "hidden when BlindSpot camera is showing");
        check(!TelemetryOverlayModel.shouldShow(true, true, true, true, false, false, false, true),
                "hidden in Reverse gear");
        check(!TelemetryOverlayModel.shouldShow(true, true, false, true, false, false, false, false),
                "hidden without overlay permission");
        check(!TelemetryOverlayModel.shouldShow(false, true, true, true, false, false, false, false),
                "hidden when user toggle is off");

        // Fail-safe reverse-gear latch tests
        check(TelemetryOverlayModel.nextReverseState(false, 2, true, true, true),
                "gear 2 enters reverse suppression");
        check(TelemetryOverlayModel.nextReverseState(true, -1, true, true, true),
                "unreadable gear (-1) preserves reverse suppression");
        check(TelemetryOverlayModel.nextReverseState(true, 0, true, true, true),
                "zero/unknown gear preserves reverse suppression");
        check(TelemetryOverlayModel.nextReverseState(true, -1, false, true, true),
                "transient helper disconnect preserves reverse suppression");
        check(!TelemetryOverlayModel.nextReverseState(true, 4, true, true, true),
                "confirmed Drive (4) safely clears reverse suppression");
        check(!TelemetryOverlayModel.nextReverseState(true, 1, true, true, true),
                "confirmed Park (1) safely clears reverse suppression");
        check(!TelemetryOverlayModel.nextReverseState(true, -1, false, false, true),
                "disabling helper link clears reverse latch");
        check(!TelemetryOverlayModel.nextReverseState(true, -1, false, true, false),
                "disabling overlay watch clears reverse latch");

        // Fresh gear safety gate tests (fail-safe on cold start / stale / disconnect)
        check(!TelemetryOverlayModel.isGearUnsafeForOverlay(false, -1, 0L, 50_000L, 10_000L),
                "no helper link configured -> gear gate does not block");
        check(TelemetryOverlayModel.isGearUnsafeForOverlay(true, -1, 0L, 50_000L, 10_000L),
                "cold start with no gear sample yet -> fail-safe blocked");
        check(TelemetryOverlayModel.isGearUnsafeForOverlay(true, 2, 49_000L, 50_000L, 10_000L),
                "fresh Reverse (2) -> blocked");
        check(!TelemetryOverlayModel.isGearUnsafeForOverlay(true, 4, 45_000L, 50_000L, 10_000L),
                "fresh Drive (4) within window -> safe");
        check(!TelemetryOverlayModel.isGearUnsafeForOverlay(true, 1, 40_000L, 50_000L, 10_000L),
                "fresh Park (1) right on boundary -> safe");
        check(TelemetryOverlayModel.isGearUnsafeForOverlay(true, 4, 39_999L, 50_000L, 10_000L),
                "stale Drive reading (>10s old) -> fail-safe blocked");
        check(TelemetryOverlayModel.isGearUnsafeForOverlay(true, 0, 49_000L, 50_000L, 10_000L),
                "unknown gear 0 -> fail-safe blocked");

        // OEM turn-signal camera suppression across all BYD ImageSetting modes + hysteresis + missed-transition safety
        int camUnknown = TelemetryOverlayModel.OEM_CAM_UNKNOWN;
        int camCluster = TelemetryOverlayModel.OEM_CAM_WINDOW_ON_CLUSTER;
        int camCentre = TelemetryOverlayModel.OEM_CAM_WINDOW_ON_CENTRE;
        int camFull = TelemetryOverlayModel.OEM_CAM_FULL_SCREEN;
        int camOff = TelemetryOverlayModel.OEM_CAM_OFF;

        // Floating window modes (active at ANY speed in Drive)
        check(TelemetryOverlayModel.nextOemTurnCameraActive(false, true, camCluster, 4, 4, 20.0),
                "WINDOW_ON_CLUSTER: right signal in Drive at 20 km/h shows OEM window on centre screen");
        check(TelemetryOverlayModel.nextOemTurnCameraActive(false, true, camCluster, 5, 4, 80.0),
                "WINDOW_ON_CLUSTER: right signal at highway speed suppresses centre-screen overlays");
        check(!TelemetryOverlayModel.nextOemTurnCameraActive(false, true, camCluster, 2, 4, 20.0),
                "WINDOW_ON_CLUSTER: left signal goes to instrument cluster, not centre screen");
        check(TelemetryOverlayModel.nextOemTurnCameraActive(false, true, camCentre, 2, 4, 60.0),
                "WINDOW_ON_CENTRE: left signal in Drive at 60 km/h suppresses overlays");
        check(TelemetryOverlayModel.nextOemTurnCameraActive(false, true, camCentre, 4, 4, 60.0),
                "WINDOW_ON_CENTRE: right signal in Drive at 60 km/h suppresses overlays");
        check(TelemetryOverlayModel.nextOemTurnCameraActive(false, true, camUnknown, 2, 4, 60.0),
                "UNKNOWN car setting is fail-safe and suppresses on turn signal at any Drive speed");
        check(!TelemetryOverlayModel.nextOemTurnCameraActive(false, true, camOff, 2, 4, 5.0),
                "OFF car setting does not trigger OEM camera suppression");
        check(!TelemetryOverlayModel.nextOemTurnCameraActive(false, true, camCentre, 4, 1, 0.0),
                "turn signal in Park (1) does not trigger OEM Drive camera");

        // Full-screen mode: 15 km/h entry, 30 km/h exit hysteresis + conservative unobserved history
        check(TelemetryOverlayModel.nextOemTurnCameraActive(false, true, camFull, 2, 4, 10.0),
                "FULL_SCREEN: left turn signal in Drive at <= 15 km/h enters OEM camera suppression");
        check(TelemetryOverlayModel.nextOemTurnCameraActive(true, true, camFull, 2, 4, 20.0),
                "FULL_SCREEN: once entered, stays active at 20 km/h (< 30 km/h exit threshold)");
        check(TelemetryOverlayModel.nextOemTurnCameraActive(true, true, camFull, 2, 4, 29.9),
                "FULL_SCREEN: once entered, stays active at 29.9 km/h");
        check(!TelemetryOverlayModel.nextOemTurnCameraActive(true, true, camFull, 2, 4, 30.0),
                "FULL_SCREEN: exits OEM camera suppression at >= 30 km/h");
        check(!TelemetryOverlayModel.nextOemTurnCameraActive(false, true, camFull, 2, 4, 20.0),
                "FULL_SCREEN: with continuous history, does not enter fresh at 20 km/h (> 15 km/h)");
        check(TelemetryOverlayModel.nextOemTurnCameraActive(false, false, camFull, 2, 4, 20.0),
                "FULL_SCREEN: with discontinuous history (cold start / resumed after blocking task), 20 km/h is conservatively suppressed");
        check(!TelemetryOverlayModel.nextOemTurnCameraActive(false, false, camFull, 2, 4, 30.0),
                "FULL_SCREEN: even with discontinuous history, >= 30 km/h is outside OEM camera range");
        check(TelemetryOverlayModel.nextOemTurnCameraActive(false, true, camFull, 4, 4, Double.NaN),
                "FULL_SCREEN: unknown speed triggers fail-safe OEM camera suppression");
        check(TelemetryOverlayModel.nextOemTurnCameraActive(true, true, camFull, 2, 0, 10.0),
                "unreadable gear (0) while signal stays on preserves active OEM camera suppression");
        check(!TelemetryOverlayModel.nextOemTurnCameraActive(true, true, camFull, 1, 4, 5.0),
                "turn signal off (1) clears active state so falling-edge hold begins");

        // Polling-gap expiry for OEM history continuity (e.g. head-unit sleep or stall)
        check(TelemetryOverlayModel.isOemHistoryContinuous(true, 10_000L, 10_200L, 1500L),
                "recent poll within 1.5s maintains history continuity");
        check(!TelemetryOverlayModel.isOemHistoryContinuous(true, 10_000L, 12_000L, 1500L),
                "2s gap expires history continuity so 30 km/h conservative rule applies");
        check(!TelemetryOverlayModel.isOemHistoryContinuous(false, 10_000L, 10_150L, 1500L),
                "invalid history flag is not continuous");

        // Cached OEM ImageSetting freshness / fail-safe fallback
        eq(camOff, TelemetryOverlayModel.effectiveImageSetting(camOff, 10_000L, 15_000L, 20_000L),
                "fresh OFF setting respected within staleness window");
        eq(camUnknown, TelemetryOverlayModel.effectiveImageSetting(camOff, 10_000L, 35_000L, 20_000L),
                "stale OFF setting falls back to UNKNOWN fail-safe");
        eq(camUnknown, TelemetryOverlayModel.effectiveImageSetting(camOff, 0L, 15_000L, 20_000L),
                "invalidated/unconfirmed OFF setting falls back to UNKNOWN while refreshing");

        // Multi-step OemCameraState transitions (provisional refresh vs confirmed entry + hold preservation + speed continuity)
        // Scenario 1: WINDOW_ON_CLUSTER right signal -> ends (starts 2.2s hold) -> left signal provisional refresh -> resolves cluster
        TelemetryOverlayModel.OemCameraState s = TelemetryOverlayModel.OemCameraState.IDLE;
        s = TelemetryOverlayModel.stepOemCamera(s, true, camCluster, 4, 4, 20.0, 9_950L, 10_000L, 2200L, 1500L);
        check(s.confirmedActive && s.isSuppressed(10_000L), "right signal confirmed active on centre screen");
        s = TelemetryOverlayModel.stepOemCamera(s, true, camCluster, 1, 4, 20.0, 11_950L, 12_000L, 2200L, 1500L);
        check(!s.confirmedActive && s.holdUntilMs == 14_200L && s.isSuppressed(12_100L),
                "right signal off starts full 2.2s hold until 14200");
        s = TelemetryOverlayModel.stepOemCamera(s, true, camUnknown, 2, 4, 20.0, 12_450L, 12_500L, 2200L, 1500L);
        check(s.provisionalActive && !s.confirmedActive && s.holdUntilMs == 14_200L,
                "provisional refresh on left signal preserves existing right-camera hold deadline");
        s = TelemetryOverlayModel.stepOemCamera(s, true, camCluster, 2, 4, 20.0, 12_500L, 12_550L, 2200L, 1500L);
        check(!s.confirmedActive && !s.provisionalActive && s.holdUntilMs == 14_200L && s.isSuppressed(12_550L),
                "after resolving left signal to cluster-only, prior right-camera hold remains active until 14200");
        // Pausing overlay watching mid-hold preserves unexpired hold deadline while link remains enabled
        TelemetryOverlayModel.OemCameraState paused = s.clearWatching(12_700L, true, 2200L);
        check(paused.holdUntilMs == 14_200L && paused.isSuppressed(12_700L),
                "clearing watcher during 2.2s hold preserves deadline when link remains enabled");
        s = TelemetryOverlayModel.stepOemCamera(paused, true, camCluster, 1, 4, 20.0, 12_800L, 12_850L, 2200L, 1500L);
        check(s.isSuppressed(12_850L) && s.holdUntilMs >= 14_200L,
                "re-enabling overlay during hold keeps overlay suppressed at least until prior hold + missed-signal guard");
        long afterHold = s.holdUntilMs + 50L;
        s = TelemetryOverlayModel.stepOemCamera(s, true, camCluster, 2, 4, 20.0, afterHold - 50L, afterHold, 2200L, 1500L);
        check(!s.isSuppressed(afterHold) && s.holdUntilMs == 0L,
                "overlays restore once hold actually expires");

        // Scenario 2: FULL_SCREEN at 20 km/h with continuous poll & speed history + rising-edge provisional refresh
        TelemetryOverlayModel.OemCameraState fs = TelemetryOverlayModel.OemCameraState.IDLE;
        // Cold start in Drive applies a one-time conservative 2.2s hold (in case a signal just ended); once continuous & past hold:
        fs = TelemetryOverlayModel.stepOemCamera(fs, true, camFull, 1, 4, 20.0, 17_000L, 17_050L, 2200L, 1500L);
        check(fs.holdUntilMs == 19_250L && fs.isSuppressed(17_050L),
                "cold start in Drive applies conservative hold in case a signal just ended");
        fs = TelemetryOverlayModel.stepOemCamera(fs, true, camFull, 1, 4, 20.0, 18_400L, 18_450L, 2200L, 1500L);
        fs = TelemetryOverlayModel.stepOemCamera(fs, true, camFull, 1, 4, 20.0, 19_850L, 19_900L, 2200L, 1500L);
        check(!fs.isSuppressed(19_900L) && fs.historyValid && fs.speedHistoryValid,
                "continuous Drive poll after hold expiry is unsuppressed");
        fs = TelemetryOverlayModel.stepOemCamera(fs, true, camUnknown, 2, 4, 20.0, 20_000L, 20_050L, 2200L, 1500L);
        check(fs.provisionalActive && !fs.confirmedActive && !fs.provisionalLowSpeedSeen,
                "rising-edge refresh at 20 km/h suppresses provisionally without faking full-screen entry");
        fs = TelemetryOverlayModel.stepOemCamera(fs, true, camFull, 2, 4, 20.0, 20_050L, 20_100L, 2200L, 1500L);
        check(!fs.confirmedActive && !fs.provisionalActive && !fs.isSuppressed(20_100L),
                "once FULL_SCREEN confirms at 20 km/h with continuous history, entry threshold (<=15) applies and overlays restore");

        // Scenario 2b: Helper outage while signal was off, then recovers with signal off in Drive -> conservative 2.2s hold
        TelemetryOverlayModel.OemCameraState out = TelemetryOverlayModel.OemCameraState.IDLE;
        out = TelemetryOverlayModel.stepOemCamera(out, true, camCentre, 1, 4, 20.0, 70_000L, 70_050L, 2200L, 1500L);
        out = TelemetryOverlayModel.stepOemCamera(out, true, camCentre, 1, 4, 20.0, 71_400L, 71_450L, 2200L, 1500L);
        out = TelemetryOverlayModel.stepOemCamera(out, true, camCentre, 1, 4, 20.0, 72_500L, 72_550L, 2200L, 1500L);
        check(!out.isSuppressed(72_550L), "steady continuous Drive with signal off is unsuppressed");
        // Helper outage happens (turn signal could activate and end during outage!)
        out = TelemetryOverlayModel.stepOemCamera(out, false, camCentre, -1, -1, Double.NaN, 0L, 73_000L, 2200L, 1500L);
        // Helper recovers with signal OFF in Drive -> must apply conservative 2.2s hold
        out = TelemetryOverlayModel.stepOemCamera(out, true, camCentre, 1, 4, 20.0, 74_950L, 75_000L, 2200L, 1500L);
        check(out.holdUntilMs == 77_200L && out.isSuppressed(76_500L),
                "recovering from helper outage in Drive with signal off applies conservative 2.2s hold");
        out = TelemetryOverlayModel.stepOemCamera(out, true, camCentre, 1, 4, 20.0, 76_450L, 76_500L, 2200L, 1500L);
        out = TelemetryOverlayModel.stepOemCamera(out, true, camCentre, 1, 4, 20.0, 77_200L, 77_250L, 2200L, 1500L);
        check(!out.isSuppressed(77_250L), "outage-recovery hold expires cleanly after 2.2s");
        // In Park (gear == 1) or when OEM camera is OFF, recovery does NOT add an unnecessary hold
        TelemetryOverlayModel.OemCameraState parkRec = TelemetryOverlayModel.stepOemCamera(
                TelemetryOverlayModel.OemCameraState.IDLE, true, camCentre, 1, 1, 0.0, 80_000L, 80_050L, 2200L, 1500L);
        check(!parkRec.isSuppressed(80_050L), "cold start / recovery in Park (1) needs no OEM Drive camera hold");
        TelemetryOverlayModel.OemCameraState offRec = TelemetryOverlayModel.stepOemCamera(
                TelemetryOverlayModel.OemCameraState.IDLE, true, camOff, 1, 4, 20.0, 80_000L, 80_050L, 2200L, 1500L);
        check(!offRec.isSuppressed(80_050L), "recovery in Drive with OEM_CAM_OFF needs no hold");

        // Scenario 3: FULL_SCREEN after sleep gap (>1.5s) at 20 km/h + rising-edge provisional refresh
        TelemetryOverlayModel.OemCameraState gap = TelemetryOverlayModel.OemCameraState.IDLE;
        gap = TelemetryOverlayModel.stepOemCamera(gap, true, camFull, 1, 4, 20.0, 29_950L, 30_000L, 2200L, 1500L);
        gap = TelemetryOverlayModel.stepOemCamera(gap, true, camUnknown, 2, 4, 20.0, 34_950L, 35_000L, 2200L, 1500L);
        check(gap.provisionalActive && gap.provisionalLowSpeedSeen,
                "after 5s sleep gap, 20 km/h signal conservatively marks provisional entry");
        gap = TelemetryOverlayModel.stepOemCamera(gap, true, camFull, 2, 4, 20.0, 35_000L, 35_050L, 2200L, 1500L);
        check(gap.confirmedActive && gap.isSuppressed(35_050L),
                "once FULL_SCREEN confirms after gap, stays conservatively suppressed until >=30 km/h");

        // Scenario 4: Recorder speed stall while 150ms helper polls keep running -> stale speed suppresses & breaks continuity
        TelemetryOverlayModel.OemCameraState stall = TelemetryOverlayModel.OemCameraState.IDLE;
        stall = TelemetryOverlayModel.stepOemCamera(stall, true, camFull, 2, 4, 25.0, 50_000L, 50_100L, 2200L, 1500L);
        // Speed sample stays stuck at 50_000L while helper keeps polling at 52_000L (>1.5s stale)
        stall = TelemetryOverlayModel.stepOemCamera(stall, true, camFull, 2, 4, 25.0, 50_000L, 52_000L, 2200L, 1500L);
        check(stall.confirmedActive && !stall.speedHistoryValid,
                "stale speed (>1.5s) fails safe to suppressed and breaks speed continuity");
        // Even if stall happened while signal was off, resuming speed after a 2s jump forces conservative <30 km/h rule
        TelemetryOverlayModel.OemCameraState jump = TelemetryOverlayModel.OemCameraState.IDLE;
        jump = TelemetryOverlayModel.stepOemCamera(jump, true, camFull, 1, 4, 25.0, 60_000L, 60_100L, 2200L, 1500L);
        jump = TelemetryOverlayModel.stepOemCamera(jump, true, camFull, 2, 4, 20.0, 62_000L, 62_050L, 2200L, 1500L);
        check(jump.confirmedActive && jump.isSuppressed(62_050L),
                "2s jump between observed speed samples breaks speed continuity and suppresses at 20 km/h");

        // Scenario 5: Persistent UNKNOWN setting (e.g. AutoVideoService unreachable) still holds 2.2s after signal off
        TelemetryOverlayModel.OemCameraState unk = TelemetryOverlayModel.OemCameraState.IDLE;
        unk = TelemetryOverlayModel.stepOemCamera(unk, true, camUnknown, 2, 4, 25.0, 39_950L, 40_000L, 2200L, 1500L);
        check(unk.provisionalActive && unk.isSuppressed(40_000L), "unknown setting suppresses while signal on");
        unk = TelemetryOverlayModel.stepOemCamera(unk, true, camUnknown, 1, 4, 25.0, 40_950L, 41_000L, 2200L, 1500L);
        check(!unk.provisionalActive && unk.holdUntilMs == 43_200L && unk.isSuppressed(42_000L),
                "signal ending while still unknown runs full 2.2s hold");

        // Scenario 6: Unreadable gear (-1) with continuous turn-signal-off polls must NOT slide hold forever!
        TelemetryOverlayModel.OemCameraState unkGear = TelemetryOverlayModel.OemCameraState.IDLE;
        unkGear = TelemetryOverlayModel.stepOemCamera(unkGear, true, camCentre, 1, -1, Double.NaN, 0L, 90_000L, 2200L, 1500L);
        check(unkGear.holdUntilMs == 92_200L && unkGear.isSuppressed(90_000L),
                "cold start with unreadable gear (-1) applies one-time conservative 2.2s hold");
        unkGear = TelemetryOverlayModel.stepOemCamera(unkGear, true, camCentre, 1, -1, Double.NaN, 0L, 90_150L, 2200L, 1500L);
        eq(92_200L, unkGear.holdUntilMs, "continuous turn-off polls with gear=-1 do NOT extend hold forever");
        unkGear = TelemetryOverlayModel.stepOemCamera(unkGear, true, camCentre, 1, -1, Double.NaN, 0L, 91_200L, 2200L, 1500L);
        eq(92_200L, unkGear.holdUntilMs, "hold deadline stays fixed while signal stays off");
        unkGear = TelemetryOverlayModel.stepOemCamera(unkGear, true, camCentre, 1, -1, Double.NaN, 0L, 92_250L, 2200L, 1500L);
        check(!unkGear.isSuppressed(92_250L) && unkGear.holdUntilMs == 0L,
                "one-time hold expires cleanly even when gearbox sensor is unreadable (-1)");

        // Falling-edge hold: stays active with no premature timeout while signal stays on, then holds full 2.2s after falling edge
        long holdWhileOn = TelemetryOverlayModel.nextOemCameraHoldUntil(false, true, 0L, 10_000L, 2200L);
        eq(0L, holdWhileOn, "no hold countdown while active");
        check(TelemetryOverlayModel.isOemCameraSuppressed(true, holdWhileOn, 50_000L),
                "remains suppressed indefinitely while OEM camera stays active (even across slow polls)");

        long holdOnFall = TelemetryOverlayModel.nextOemCameraHoldUntil(true, false, 0L, 15_000L, 2200L);
        eq(17_200L, holdOnFall, "falling edge starts full 2.2s hold anchored at observed falling edge");
        check(TelemetryOverlayModel.isOemCameraSuppressed(false, holdOnFall, 17_100L),
                "still suppressed 2.1s after falling edge");
        eq(17_200L, TelemetryOverlayModel.nextOemCameraHoldUntil(false, false, holdOnFall, 16_500L, 2200L),
                "unexpired hold deadline preserved across polls");
        check(!TelemetryOverlayModel.isOemCameraSuppressed(false, holdOnFall, 17_200L),
                "hold expires cleanly at exact deadline");
        eq(0L, TelemetryOverlayModel.nextOemCameraHoldUntil(false, false, holdOnFall, 17_200L, 2200L),
                "expired hold deadline clears to 0");
    }

    private static void testLauncherOnlyVisibilityAndTracker() {
        eq(TelemetryOverlayModel.DISPLAY_ALL_APPS, TelemetryOverlayModel.normalizeDisplayMode(0), "all apps mode");
        eq(TelemetryOverlayModel.DISPLAY_LAUNCHER_ONLY, TelemetryOverlayModel.normalizeDisplayMode(1), "launcher only mode");
        eq(TelemetryOverlayModel.DISPLAY_ALL_APPS, TelemetryOverlayModel.normalizeDisplayMode(99), "invalid display mode defaults all apps");

        // Launcher-only mode visibility rules
        check(TelemetryOverlayModel.shouldShow(true, true, true, true, false, true, false, false,
                        TelemetryOverlayModel.DISPLAY_LAUNCHER_ONLY, TelemetryOverlayModel.LAUNCHER_HOME),
                "shows when on Launcher in Launcher-only mode");
        check(!TelemetryOverlayModel.shouldShow(true, true, true, true, false, true, false, false,
                        TelemetryOverlayModel.DISPLAY_LAUNCHER_ONLY, TelemetryOverlayModel.LAUNCHER_OTHER),
                "hides over YouTube Music / Google Home in Launcher-only mode");
        check(!TelemetryOverlayModel.shouldShow(true, true, true, true, false, true, false, false,
                        TelemetryOverlayModel.DISPLAY_LAUNCHER_ONLY, TelemetryOverlayModel.LAUNCHER_UNKNOWN),
                "hides when Launcher state is unknown in Launcher-only mode");
        check(!TelemetryOverlayModel.shouldShow(true, true, true, true, true, false, false, false,
                        TelemetryOverlayModel.DISPLAY_LAUNCHER_ONLY, TelemetryOverlayModel.LAUNCHER_HOME),
                "hides inside EV TripLog even if autoHideInApp is false when Launcher-only is active");
        check(!TelemetryOverlayModel.shouldShow(true, true, true, true, false, true, false, true,
                        TelemetryOverlayModel.DISPLAY_LAUNCHER_ONLY, TelemetryOverlayModel.LAUNCHER_HOME),
                "reverse gear still preempts Launcher-only mode");

        // LauncherTracker UsageEvents state machine (BYD embedded map vs full-screen apps)
        TelemetryOverlayModel.LauncherTracker tr = new TelemetryOverlayModel.LauncherTracker();
        eq(TelemetryOverlayModel.LAUNCHER_UNKNOWN, tr.state(), "starts unknown");

        // 1. User lands on BYD Home / Launcher
        tr.applyEvent(TelemetryOverlayModel.LauncherTracker.EVENT_RESUMED,
                "com.byd.launcher", "com.byd.launcher.Main", true, 1000L);
        eq(TelemetryOverlayModel.LAUNCHER_HOME, tr.state(), "launcher resumed -> HOME");

        // 2. User adjusts AC bar / volume (SystemUI) -> stays HOME
        tr.applyEvent(TelemetryOverlayModel.LauncherTracker.EVENT_RESUMED,
                "com.byd.ac", "com.byd.ac.Bar", false, 1500L);
        eq(TelemetryOverlayModel.LAUNCHER_HOME, tr.state(), "BYD AC popup does not leave HOME");

        // 3. User touches embedded Google Maps widget inside BYD Home (Launcher pauses without stopping) -> stays HOME
        tr.applyEvent(TelemetryOverlayModel.LauncherTracker.EVENT_PAUSED,
                "com.byd.launcher", "com.byd.launcher.Main", true, 2000L);
        tr.applyEvent(TelemetryOverlayModel.LauncherTracker.EVENT_RESUMED,
                "com.google.android.apps.maps", "com.google.android.maps.MapsActivity", false, 2050L);
        eq(TelemetryOverlayModel.LAUNCHER_HOME, tr.state(), "embedded Google Maps on Home stays HOME");

        // 4. User opens full-screen YouTube Music -> immediately OTHER
        tr.applyEvent(TelemetryOverlayModel.LauncherTracker.EVENT_RESUMED,
                "com.google.android.apps.youtube.music", "com.ytm.Main", false, 3000L);
        eq(TelemetryOverlayModel.LAUNCHER_OTHER, tr.state(), "YouTube Music -> OTHER");

        // 5. User presses Home -> back to HOME
        tr.applyEvent(TelemetryOverlayModel.LauncherTracker.EVENT_RESUMED,
                "com.byd.launcher", "com.byd.launcher.Main", true, 4000L);
        eq(TelemetryOverlayModel.LAUNCHER_HOME, tr.state(), "back to Launcher -> HOME");

        // 6. User opens full-screen Google Maps -> Launcher pauses then receives EVENT_STOPPED -> OTHER
        tr.applyEvent(TelemetryOverlayModel.LauncherTracker.EVENT_PAUSED,
                "com.byd.launcher", "com.byd.launcher.Main", true, 4450L);
        tr.applyEvent(TelemetryOverlayModel.LauncherTracker.EVENT_RESUMED,
                "com.google.android.apps.maps", "com.google.android.maps.MapsActivity", false, 4500L);
        tr.applyEvent(TelemetryOverlayModel.LauncherTracker.EVENT_STOPPED,
                "com.byd.launcher", "com.byd.launcher.Main", true, 4700L);
        eq(TelemetryOverlayModel.LAUNCHER_OTHER, tr.state(), "full-screen Maps stopping Launcher -> OTHER");

        // 7. HOME -> Google Home directly -> OTHER
        tr.applyEvent(TelemetryOverlayModel.LauncherTracker.EVENT_RESUMED,
                "com.byd.launcher", "com.byd.launcher.Main", true, 4900L);
        eq(TelemetryOverlayModel.LAUNCHER_HOME, tr.state(), "returned to HOME before Google Home");
        tr.applyEvent(TelemetryOverlayModel.LauncherTracker.EVENT_RESUMED,
                "com.google.android.apps.chromecast.app", "com.gh.Main", false, 5000L);
        eq(TelemetryOverlayModel.LAUNCHER_OTHER, tr.state(), "HOME -> Google Home directly -> OTHER");

        // 8. HOME -> SystemUI -> launcher paused & STOPPED -> OTHER
        tr.applyEvent(TelemetryOverlayModel.LauncherTracker.EVENT_RESUMED,
                "com.byd.launcher", "com.byd.launcher.Main", true, 5500L);
        tr.applyEvent(TelemetryOverlayModel.LauncherTracker.EVENT_RESUMED,
                "com.android.systemui", "com.android.systemui.Panel", false, 5600L);
        eq(TelemetryOverlayModel.LAUNCHER_HOME, tr.state(), "SystemUI alone stays HOME");
        tr.applyEvent(TelemetryOverlayModel.LauncherTracker.EVENT_PAUSED,
                "com.byd.launcher", "com.byd.launcher.Main", true, 5650L);
        tr.applyEvent(TelemetryOverlayModel.LauncherTracker.EVENT_STOPPED,
                "com.byd.launcher", "com.byd.launcher.Main", true, 5700L);
        eq(TelemetryOverlayModel.LAUNCHER_OTHER, tr.state(), "Launcher STOPPED after SystemUI -> OTHER");

        // 9. Multi-activity AND same-component overlapping launcher instances + non-home launcher settings activity
        tr.applyEvent(TelemetryOverlayModel.LauncherTracker.EVENT_RESUMED,
                "com.byd.launcher", "com.byd.launcher.HomeA", true, 6000L);
        tr.applyEvent(TelemetryOverlayModel.LauncherTracker.EVENT_PAUSED,
                "com.byd.launcher", "com.byd.launcher.HomeA", true, 6050L);
        tr.applyEvent(TelemetryOverlayModel.LauncherTracker.EVENT_RESUMED,
                "com.byd.launcher", "com.byd.launcher.HomeB", true, 6100L);
        tr.applyEvent(TelemetryOverlayModel.LauncherTracker.EVENT_STOPPED,
                "com.byd.launcher", "com.byd.launcher.HomeA", true, 6200L);
        eq(TelemetryOverlayModel.LAUNCHER_HOME, tr.state(), "overlapping HomeA stop keeps HomeB as HOME");
        // Same-component overlapping recreation: HomeB(1) pauses -> HomeB(2) resumes -> HomeB(1) stops -> stays HOME
        tr.applyEvent(TelemetryOverlayModel.LauncherTracker.EVENT_PAUSED,
                "com.byd.launcher", "com.byd.launcher.HomeB", true, 6220L);
        tr.applyEvent(TelemetryOverlayModel.LauncherTracker.EVENT_RESUMED,
                "com.byd.launcher", "com.byd.launcher.HomeB", true, 6240L);
        tr.applyEvent(TelemetryOverlayModel.LauncherTracker.EVENT_STOPPED,
                "com.byd.launcher", "com.byd.launcher.HomeB", true, 6260L);
        eq(TelemetryOverlayModel.LAUNCHER_HOME, tr.state(), "same-component stale stop after newer resume stays HOME");
        // Launcher's own settings activity is NOT a CATEGORY_HOME component (isHomeActivity=false)
        tr.applyEvent(TelemetryOverlayModel.LauncherTracker.EVENT_RESUMED,
                "com.byd.launcher", "com.byd.launcher.SettingsActivity", false, 6300L);
        eq(TelemetryOverlayModel.LAUNCHER_OTHER, tr.state(), "launcher Settings sub-activity -> OTHER");

        // 10. Multi-event equal-millisecond inclusive replay deduplication
        tr.applyEvent(TelemetryOverlayModel.LauncherTracker.EVENT_RESUMED,
                "com.byd.launcher", "com.byd.launcher.Main", true, 7000L);
        tr.applyEvent(TelemetryOverlayModel.LauncherTracker.EVENT_PAUSED,
                "com.byd.launcher", "com.byd.launcher.Main", true, 7000L);
        tr.applyEvent(TelemetryOverlayModel.LauncherTracker.EVENT_RESUMED,
                "com.google.android.apps.youtube.music", "com.ytm.Main", false, 7000L);
        eq(TelemetryOverlayModel.LAUNCHER_OTHER, tr.state(), "distinct equal-ms events all applied");
        // Replaying the exact same 7000L batch on next inclusive query must NOT flip back to HOME!
        tr.applyEvent(TelemetryOverlayModel.LauncherTracker.EVENT_RESUMED,
                "com.byd.launcher", "com.byd.launcher.Main", true, 7000L);
        tr.applyEvent(TelemetryOverlayModel.LauncherTracker.EVENT_PAUSED,
                "com.byd.launcher", "com.byd.launcher.Main", true, 7000L);
        tr.applyEvent(TelemetryOverlayModel.LauncherTracker.EVENT_RESUMED,
                "com.google.android.apps.youtube.music", "com.ytm.Main", false, 7000L);
        eq(TelemetryOverlayModel.LAUNCHER_OTHER, tr.state(), "replayed equal-ms batch does not revert to HOME");

        // 11. Reset after clock rollback allows earlier timestamps cleanly
        tr.reset();
        tr.applyEvent(TelemetryOverlayModel.LauncherTracker.EVENT_RESUMED,
                "com.byd.launcher", "com.byd.launcher.Main", true, 100L);
        eq(TelemetryOverlayModel.LAUNCHER_HOME, tr.state(), "reset clears watermark for clock rollback");

        // 12. Strict Helper f1 wire-protocol parser rejects all malformed / displaced / sentinel-mismatch replies
        TelemetryOverlayModel.ForegroundReply rHome = TelemetryOverlayModel.parseF1Reply("f1 1 com.byd.launcher");
        check(rHome != null && rHome.state == TelemetryOverlayModel.LAUNCHER_HOME && "com.byd.launcher".equals(rHome.pkg),
                "valid f1 home reply");
        TelemetryOverlayModel.ForegroundReply rOther = TelemetryOverlayModel.parseF1Reply("f1 0 com.ytm");
        check(rOther != null && rOther.state == TelemetryOverlayModel.LAUNCHER_OTHER && "com.ytm".equals(rOther.pkg),
                "valid f1 other reply");
        TelemetryOverlayModel.ForegroundReply rUnk = TelemetryOverlayModel.parseF1Reply("f1 -1 -");
        check(rUnk != null && rUnk.state == TelemetryOverlayModel.LAUNCHER_UNKNOWN && rUnk.pkg.isEmpty(),
                "valid f1 unknown reply");
        check(TelemetryOverlayModel.parseF1Reply("f1 1") == null, "incomplete f1 rejected");
        check(TelemetryOverlayModel.parseF1Reply("f1 1 -") == null, "HOME with '-' sentinel rejected");
        check(TelemetryOverlayModel.parseF1Reply("f1 0 -") == null, "OTHER with '-' sentinel rejected");
        check(TelemetryOverlayModel.parseF1Reply("f1 -1 com.x") == null, "UNKNOWN with non-sentinel pkg rejected");
        check(TelemetryOverlayModel.parseF1Reply("f1 1 pkg\tbad") == null, "f1 with tab injection rejected");
        check(TelemetryOverlayModel.parseF1Reply("f1 1 com.byd.laun\rcher") == null, "f1 with embedded CR rejected");
        check(TelemetryOverlayModel.parseF1Reply("f1 2 com.byd.launcher") == null, "out-of-range f1 state rejected");
        check(TelemetryOverlayModel.parseF1Reply("t1 1 1 1 4") == null, "displaced t1 reply rejected");
        check(TelemetryOverlayModel.parseF1Reply("f1 bad com.x") == null, "non-numeric f1 rejected");

        // 13. Strict Helper t1 wire-protocol parser validates all 5 fields, gear bounds (1..6 or -1), and legitimate nan + gear
        TelemetryOverlayModel.TurnReply tDrive = TelemetryOverlayModel.parseT1Reply("t1 1 1 1 4");
        check(tDrive != null && tDrive.turnState == 1 && tDrive.gear == 4, "valid t1 drive reply");
        TelemetryOverlayModel.TurnReply tNanRev = TelemetryOverlayModel.parseT1Reply("t1 nan -1 -1 2");
        check(tNanRev != null && tNanRev.turnState == -1 && tNanRev.gear == 2, "valid t1 nan turn with reverse gear");
        TelemetryOverlayModel.TurnReply tUnkGear = TelemetryOverlayModel.parseT1Reply("t1 1 1 1 -1");
        check(tUnkGear != null && tUnkGear.turnState == 1 && tUnkGear.gear == -1, "valid t1 unreadable gear -1");
        check(TelemetryOverlayModel.parseT1Reply("t1 1 1 1 255") == null, "out-of-range gear 255 rejected");
        check(TelemetryOverlayModel.parseT1Reply("t1 1 1 1 24") == null, "out-of-range gear 24 rejected");
        check(TelemetryOverlayModel.parseT1Reply("t1 1 1 1 0") == null, "gear 0 rejected");
        check(TelemetryOverlayModel.parseT1Reply("t1 1 1 1 2\r4") == null, "t1 with embedded CR rejected");
        check(TelemetryOverlayModel.parseT1Reply("t1 1") == null, "truncated t1 rejected");
        check(TelemetryOverlayModel.parseT1Reply("t1 bad") == null, "malformed t1 rejected");
        check(TelemetryOverlayModel.parseT1Reply("t1 1 1 1 bad") == null, "non-numeric gear in t1 rejected");
        check(TelemetryOverlayModel.parseT1Reply("f1 1 com.byd.launcher") == null, "displaced f1 rejected by t1 parser");
        check(TelemetryOverlayModel.parseT1Reply("t1 1 1\t1 4") == null, "tab injection in t1 rejected");

        // 14. Out-of-range direct gear values (255, 24, 0) never clear reverse latch or pass gear safety gate
        check(TelemetryOverlayModel.nextReverseState(true, 255, true, true, true), "gear 255 keeps reverse latched");
        check(TelemetryOverlayModel.nextReverseState(true, 24, true, true, true), "gear 24 keeps reverse latched");
        check(TelemetryOverlayModel.nextReverseState(true, 0, true, true, true), "gear 0 keeps reverse latched");
        check(!TelemetryOverlayModel.nextReverseState(true, 4, true, true, true), "valid gear D (4) clears reverse");
        check(TelemetryOverlayModel.isGearUnsafeForOverlay(true, 255, 1000L, 1100L, 10_000L), "gear 255 stays unsafe");
        check(TelemetryOverlayModel.isGearUnsafeForOverlay(true, 24, 1000L, 1100L, 10_000L), "gear 24 stays unsafe");
        check(!TelemetryOverlayModel.isGearUnsafeForOverlay(true, 4, 1000L, 1100L, 10_000L), "fresh valid gear 4 is safe");

        // 15. Launcher sub-screen filter rejects settings/picker/wallpaper activities while allowing BYD home hosts
        check(TelemetryOverlayModel.isLauncherSubScreen("com.byd.launcher.SettingsActivity"), "launcher settings -> sub-screen");
        check(TelemetryOverlayModel.isLauncherSubScreen("com.byd.launcher.LauncherPreferenceActivity"), "launcher preference -> sub-screen");
        check(TelemetryOverlayModel.isLauncherSubScreen("com.byd.launcher.WallpaperPicker"), "wallpaper picker -> sub-screen");
        check(TelemetryOverlayModel.isLauncherSubScreen("com.byd.launcher.WidgetListActivity"), "widget list -> sub-screen");
        check(!TelemetryOverlayModel.isLauncherSubScreen("com.byd.launcher.MainActivity"), "MainActivity is not sub-screen");
        check(!TelemetryOverlayModel.isLauncherSubScreen("com.byd.launcher.HomeActivity"), "HomeActivity is not sub-screen");
        check(!TelemetryOverlayModel.isLauncherSubScreen("com.byd.di.launcher.DesktopActivity"), "DesktopActivity is not sub-screen");
        check(!TelemetryOverlayModel.isLauncherSubScreen(null), "null cls is not sub-screen");
        check(!TelemetryOverlayModel.isLauncherSubScreen(""), "empty cls is not sub-screen");
    }

    private static void testCalculationsAndFormatting() {
        check(Double.isNaN(TelemetryOverlayModel.instantConsumption(12.0, 0.0)), "0 km/h yields NaN");
        check(Double.isNaN(TelemetryOverlayModel.instantConsumption(12.0, 4.9)), "below 5 km/h yields NaN");
        check(Math.abs(TelemetryOverlayModel.instantConsumption(15.0, 100.0) - 15.0) < 0.001, "15 kW @ 100 km/h = 15 kWh/100km");
        check(Math.abs(TelemetryOverlayModel.instantConsumption(-10.0, 50.0) - (-20.0)) < 0.001, "regen -10 kW @ 50 km/h = -20");
        check(Math.abs(TelemetryOverlayModel.instantConsumption(250.0, 10.0) - 99.9) < 0.001, "clamped at 99.9");

        check(Math.abs(TelemetryOverlayModel.cellDeltaMv(3.280, 3.297) - 17.0) < 0.01, "17 mV delta");
        check(Double.isNaN(TelemetryOverlayModel.cellDeltaMv(3.31, 3.28)), "inverted min/max rejected");

        eq("--°C", TelemetryOverlayModel.pillValue(TelemetryOverlayModel.Metric.BATT_TEMP, TelemetryOverlayModel.EMPTY), "empty temp");
        eq("-- kW", TelemetryOverlayModel.pillValue(TelemetryOverlayModel.Metric.POWER, TelemetryOverlayModel.EMPTY), "empty power");
        eq("--", TelemetryOverlayModel.pillValue(TelemetryOverlayModel.Metric.AVG_CONSUMPTION, TelemetryOverlayModel.EMPTY), "empty avg");
        eq("--", TelemetryOverlayModel.pillValue(TelemetryOverlayModel.Metric.INST_CONSUMPTION, TelemetryOverlayModel.EMPTY), "empty inst");
        eq("--%", TelemetryOverlayModel.pillValue(TelemetryOverlayModel.Metric.SOC, TelemetryOverlayModel.EMPTY), "empty soc");
        eq("-- V", TelemetryOverlayModel.formatCellRange(TelemetryOverlayModel.EMPTY), "empty cell range");

        TelemetryOverlayModel.Snapshot driving = new TelemetryOverlayModel.Snapshot(
                true, true, true, true, true, true, false, "", Double.NaN,
                72.0, 14.4, 3450.0, 78.0, 273.0, "EPA Estimate",
                31.0, 34.0, 3.285, 3.302, 402.0,
                12.4, 1.8, 14.5, false, 720L);

        eq("34°C", TelemetryOverlayModel.pillValue(TelemetryOverlayModel.Metric.BATT_TEMP, driving), "temp max");
        eq("+14.4 kW", TelemetryOverlayModel.pillValue(TelemetryOverlayModel.Metric.POWER, driving), "signed drive power");
        eq("14.5", TelemetryOverlayModel.pillValue(TelemetryOverlayModel.Metric.AVG_CONSUMPTION, driving), "avg consumption");
        eq("20.0", TelemetryOverlayModel.pillValue(TelemetryOverlayModel.Metric.INST_CONSUMPTION, driving), "live consumption");
        eq("78%", TelemetryOverlayModel.pillValue(TelemetryOverlayModel.Metric.SOC, driving), "soc");
        eq("≈273 km", TelemetryOverlayModel.pillValue(TelemetryOverlayModel.Metric.RANGE, driving), "range");
        eq("72", TelemetryOverlayModel.pillValue(TelemetryOverlayModel.Metric.SPEED, driving), "speed");
        eq("3.29-3.30V", TelemetryOverlayModel.pillValue(TelemetryOverlayModel.Metric.CELL_VOLTAGE, driving), "cell voltage pill");
        eq("402 V", TelemetryOverlayModel.pillValue(TelemetryOverlayModel.Metric.CHARGE_VOLTAGE, driving), "pack voltage");
        eq("3.5k", TelemetryOverlayModel.pillValue(TelemetryOverlayModel.Metric.MOTOR_RPM, driving), "rpm pill");
        eq("12.4 km", TelemetryOverlayModel.pillValue(TelemetryOverlayModel.Metric.TRIP_ENERGY, driving), "trip pill");
        eq("31 / 34 °C", TelemetryOverlayModel.formatTempRange(driving), "temp min/max");
        eq("3.285–3.302 V (Δ17 mV)", TelemetryOverlayModel.formatCellRange(driving), "cell range + delta");

        TelemetryOverlayModel.Snapshot charging = new TelemetryOverlayModel.Snapshot(
                true, true, true, true, true, false, true, "Charging (DC)", 48.5,
                0.0, 0.0, Double.NaN, 52.0, 182.0, "EPA Estimate",
                36.0, 41.0, 3.310, 3.320, 410.0,
                Double.NaN, Double.NaN, Double.NaN, false, 0L);
        eq("-48.5 kW", TelemetryOverlayModel.pillValue(TelemetryOverlayModel.Metric.POWER, charging), "charging inflow in pill");
        eq("+48.5 kW", TelemetryOverlayModel.formatHeroPower(charging), "charging hero power");
        eq(TelemetryOverlayModel.TONE_COOL, TelemetryOverlayModel.metricTone(TelemetryOverlayModel.Metric.POWER, charging), "charging tone is cool");
        check(Math.abs(TelemetryOverlayModel.effectivePowerKw(charging) - (-48.5)) < 0.001,
                "power sparkline history uses charging power when motor is idle (0 kW)");
    }

    private static void testRestrainedOemSemanticTones() {
        // Normal cruising stays monochrome (TONE_NORMAL), never garish neon!
        TelemetryOverlayModel.Snapshot cruise = new TelemetryOverlayModel.Snapshot(
                true, true, true, true, true, true, false, "", Double.NaN,
                72.0, 16.0, 3400.0, 78.0, 270.0, "",
                31.0, 34.0, 3.285, 3.300, 402.0,
                12.0, 1.7, 14.2, false, 600L);
        eq(TelemetryOverlayModel.TONE_NORMAL, TelemetryOverlayModel.metricTone(TelemetryOverlayModel.Metric.BATT_TEMP, cruise), "normal 34C stays monochrome");
        eq(TelemetryOverlayModel.TONE_NORMAL, TelemetryOverlayModel.metricTone(TelemetryOverlayModel.Metric.POWER, cruise), "normal 16kW stays monochrome");
        eq(TelemetryOverlayModel.TONE_NORMAL, TelemetryOverlayModel.metricTone(TelemetryOverlayModel.Metric.SOC, cruise), "normal 78% stays monochrome");
        eq(TelemetryOverlayModel.TONE_NORMAL, TelemetryOverlayModel.metricTone(TelemetryOverlayModel.Metric.AVG_CONSUMPTION, cruise), "normal 14.2 stays monochrome");

        // Thermal / load / critical thresholds
        TelemetryOverlayModel.Snapshot hot = new TelemetryOverlayModel.Snapshot(
                true, true, true, true, true, true, false, "", Double.NaN,
                100.0, 105.0, 7000.0, 12.0, 40.0, "",
                45.0, 50.0, 3.100, 3.200, 380.0,
                5.0, 1.5, 25.0, false, 180L);
        eq(TelemetryOverlayModel.TONE_HOT, TelemetryOverlayModel.metricTone(TelemetryOverlayModel.Metric.BATT_TEMP, hot), "50C is hot");
        eq(TelemetryOverlayModel.TONE_HOT, TelemetryOverlayModel.metricTone(TelemetryOverlayModel.Metric.POWER, hot), "105kW is hot");
        eq(TelemetryOverlayModel.TONE_HOT, TelemetryOverlayModel.metricTone(TelemetryOverlayModel.Metric.SOC, hot), "12% is hot");
        eq(TelemetryOverlayModel.TONE_WARN, TelemetryOverlayModel.metricTone(TelemetryOverlayModel.Metric.AVG_CONSUMPTION, hot), "25 kWh/100km is warn");
        eq(TelemetryOverlayModel.TONE_HOT, TelemetryOverlayModel.metricTone(TelemetryOverlayModel.Metric.CELL_VOLTAGE, hot), "100 mV delta is hot");

        // Regen & cold battery
        TelemetryOverlayModel.Snapshot regen = new TelemetryOverlayModel.Snapshot(
                true, true, true, true, true, true, false, "", Double.NaN,
                60.0, -18.0, 2000.0, 80.0, 280.0, "",
                8.0, 9.0, 3.300, 3.305, 405.0,
                10.0, 1.3, 13.0, false, 600L);
        eq(TelemetryOverlayModel.TONE_COOL, TelemetryOverlayModel.metricTone(TelemetryOverlayModel.Metric.BATT_TEMP, regen), "9C is cool");
        eq(TelemetryOverlayModel.TONE_ACCENT, TelemetryOverlayModel.metricTone(TelemetryOverlayModel.Metric.POWER, regen), "regen is accent");
        eq(TelemetryOverlayModel.TONE_ACCENT, TelemetryOverlayModel.metricTone(TelemetryOverlayModel.Metric.INST_CONSUMPTION, regen), "regen inst cons is accent");
        eq(TelemetryOverlayModel.TONE_NORMAL, TelemetryOverlayModel.metricTone(TelemetryOverlayModel.Metric.AVG_CONSUMPTION, regen), "13 kWh/100km stays normal monochrome");
    }

    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    private static void eq(Object expected, Object actual, String msg) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(msg + ": expected=" + expected + " actual=" + actual);
        }
    }
}
