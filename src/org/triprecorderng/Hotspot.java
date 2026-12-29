package org.triprecorderng;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.TrafficStats;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Base64;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Enumeration;
import java.util.Locale;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Controls the car's Wi-Fi Hotspot (sharing SIM mobile data), polls live IP address, connected clients,
 * SSID/security state and shared data volume, and keeps the floating overlay in sync.
 */
final class Hotspot {
    /** Immutable snapshot read by TweaksPage and HotspotOverlay. */
    static final class Snapshot {
        final boolean enabled;
        final int apState;
        final String iface;
        final String ip;
        final String ssid;
        final String password;
        final boolean open;
        final boolean ssidConfirmed;
        final boolean credentialsConfirmed;
        final long totalBytes;
        final long txBytes;
        final long rxBytes;
        final long rateBytesPerSec;
        final int clients;
        final long startedAtMs;
        final boolean mobileFallback;
        final boolean relayActive;
        final boolean relayHasCellular;
        final String relayEndpoint;
        final long totalUsedBytes;
        final boolean capTripped;

        Snapshot(boolean enabled, int apState, String iface, String ip, String ssid, String password,
                 boolean open, boolean ssidConfirmed, boolean credentialsConfirmed, long totalBytes,
                 long txBytes, long rxBytes, long rateBytesPerSec, int clients, long startedAtMs,
                 boolean mobileFallback, boolean relayActive, boolean relayHasCellular, String relayEndpoint,
                 long totalUsedBytes, boolean capTripped) {
            this.enabled = enabled;
            this.apState = apState;
            this.iface = iface;
            this.ip = ip;
            this.ssid = ssid;
            this.password = password;
            this.open = open;
            this.ssidConfirmed = ssidConfirmed;
            this.credentialsConfirmed = credentialsConfirmed;
            this.totalBytes = totalBytes;
            this.txBytes = txBytes;
            this.rxBytes = rxBytes;
            this.rateBytesPerSec = rateBytesPerSec;
            this.clients = clients;
            this.startedAtMs = startedAtMs;
            this.mobileFallback = mobileFallback;
            this.relayActive = relayActive;
            this.relayHasCellular = relayHasCellular;
            this.relayEndpoint = relayEndpoint;
            this.totalUsedBytes = totalUsedBytes;
            this.capTripped = capTripped;
        }
    }

    static final Snapshot EMPTY = new Snapshot(false, -1, "", "", "", "", false, false, false,
            0, 0, 0, 0, 0, 0, false, false, false, "", 0, false);

    static final Tweaks.Action ACTION = new Tweaks.Action();
    static final Tweaks.Action PERM_ACTION = new Tweaks.Action();
    static final Tweaks.Action CONFIG_ACTION = new Tweaks.Action();

    /** Target switch state while toggling (1 = turning on, 0 = turning off, -1 = idle). */
    static volatile int targetState = -1;

    private static final long POLL_ACTIVE_MS = 1000;
    private static final long POLL_IDLE_MS = 3000;

    private static final Object STATE_LOCK = new Object();
    private static final HotspotStats.Counter counter = new HotspotStats.Counter();
    private static final HotspotStats.StateGuard stateGuard = new HotspotStats.StateGuard();
    private static final HotspotStats.DataCap dataCap = new HotspotStats.DataCap();
    private static final HotspotStats.KeepAliveGuard keepAliveGuard = new HotspotStats.KeepAliveGuard();
    private static boolean dataCapLoaded;
    private static boolean autoStartFired;
    private static final LinkedBlockingQueue<WorkerTask> workQueue = new LinkedBlockingQueue<>();
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());
    private static volatile Snapshot current = EMPTY;
    private static volatile String detectedSsid = "";
    private static volatile String detectedPass = "";
    private static volatile int detectedOpen = -1; // -1 unknown, 0 WPA, 1 open
    private static volatile long sessionStartedAtMs;
    private static volatile long lastPageBoostMs;
    private static final Object SAFETY_LOCK = new Object();
    private static final Object SAFETY_WAIT = new Object();
    private static final Object FG_LOCK = new Object();
    private static final Object FG_WAIT = new Object();
    private static volatile boolean reverseGear;
    private static int lastKnownGear = -1;
    private static long lastGearReadMs;
    private static boolean safetyHelperConnected;
    private static boolean everConnectedSafetyHelper;
    private static boolean everHadLiveGear;
    private static int helperLauncherState = TelemetryOverlayModel.LAUNCHER_UNKNOWN;
    private static long helperLauncherReadMs;
    private static final long FG_FRESH_MS = 2500L;
    private static final long FG_POLL_MS = 300L;
    private static final long FG_IDLE_MS = 1200L;
    private static TelemetryOverlayModel.OemCameraState oemCamState = TelemetryOverlayModel.OemCameraState.IDLE;
    private static int oemImageSetting = ImageSetting.UNKNOWN;
    private static long oemImageSettingReadAtMs;
    private static long imageSettingInvalidateAtMs;
    private static boolean askingImageSetting;
    private static boolean imageSettingReaskNeeded;
    private static long imageSettingAskedAt;
    private static final long GEAR_FRESH_MS = 10_000L;
    private static final long SAFETY_POLL_MS = 150L;
    private static final long SAFETY_IDLE_MS = 1000L;
    private static final long SAFETY_RETRY_MS = 1000L;
    private static final long OEM_CAMERA_HOLD_MS = 2200L;
    private static final long OEM_HISTORY_MAX_GAP_MS = 1500L;
    private static final long IMAGE_SETTING_RISING_FRESH_MS = 1000L;
    private static final long IMAGE_SETTING_REFRESH_MS = 15_000L;
    private static final long IMAGE_SETTING_STALE_MS = 20_000L;

    private static Thread watcher;
    private static Thread safetyWatcher;
    private static Thread fgWatcher;
    private static volatile boolean watcherRunning;
    private static volatile int serviceGen;
    private static Context appCtx;
    private static BroadcastReceiver screenReceiver;
    private static Object directGearbox;
    private static Method directGearMethod;
    private static boolean directGearUnavailable;

    private interface WorkerTask {
        void run(Context ctx, HelperLink link, int myGen);
    }

    private Hotspot() {}

    static boolean isReverseGear() {
        return reverseGear;
    }

    /**
     * Fail-safe fresh-gear gate for overlays:
     *  - Always true while reverseGear is latched.
     *  - When Vehicle data link is actively connected (or delivered live gear in this session),
     *    requires a fresh confirmed non-reverse gear reading (protects cold connect & mid-drive dropouts).
     *  - When ADB helper has never connected in this session (e.g. debugging off on head unit),
     *    avoids permanently blocking the overlay while Tweaks shows the waiting-for-link notice.
     */
    static boolean isGearUnsafeForOverlay(Context ctx) {
        if (reverseGear) return true;
        boolean linkEnabled = ctx != null && Prefs.linkEnabled(ctx);
        if (!linkEnabled) return false;
        int g;
        long ts;
        boolean enforce;
        synchronized (SAFETY_LOCK) {
            g = lastKnownGear;
            ts = lastGearReadMs;
            enforce = safetyHelperConnected || everConnectedSafetyHelper || everHadLiveGear;
        }
        if (!enforce) return false;
        return TelemetryOverlayModel.isGearUnsafeForOverlay(true, g, ts, SystemClock.elapsedRealtime(), GEAR_FRESH_MS);
    }

    /** True when the safety watcher currently has a fresh live gear reading (from helper or direct BYD API). */
    static boolean isGearSensorLive() {
        int g;
        long ts;
        synchronized (SAFETY_LOCK) {
            g = lastKnownGear;
            ts = lastGearReadMs;
        }
        long now = SystemClock.elapsedRealtime();
        return g > 0 && ts > 0L && now >= ts && (now - ts) <= GEAR_FRESH_MS;
    }

    /** Fresh Display 0 Launcher state from the dedicated fg helper worker, or LAUNCHER_UNKNOWN if stale/unavailable. */
    static int helperLauncherState() {
        int st;
        long ts;
        synchronized (FG_LOCK) {
            st = helperLauncherState;
            ts = helperLauncherReadMs;
        }
        long now = SystemClock.elapsedRealtime();
        return st != TelemetryOverlayModel.LAUNCHER_UNKNOWN && ts > 0L && now >= ts && (now - ts) <= FG_FRESH_MS
                ? st : TelemetryOverlayModel.LAUNCHER_UNKNOWN;
    }

    /** Read-only direct BYD framework gear fallback when the ADB shell helper is not connected. */
    private static int readDirectGear(Context ctx) {
        if (directGearUnavailable || ctx == null) return -1;
        try {
            if (directGearbox == null || directGearMethod == null) {
                HiddenApi.exempt();
                Class<?> cls = Class.forName("android.hardware.bydauto.gearbox.BYDAutoGearboxDevice");
                Object dev = cls.getMethod("getInstance", Context.class).invoke(null, ctx.getApplicationContext());
                if (dev == null) {
                    directGearUnavailable = true;
                    return -1;
                }
                Method m = dev.getClass().getMethod("getGearboxAutoModeType");
                directGearbox = dev;
                directGearMethod = m;
            }
            Object r = directGearMethod.invoke(directGearbox);
            int g = r instanceof Number ? ((Number) r).intValue() : -1;
            return TelemetryOverlayModel.isValidGear(g) ? g : -1;
        } catch (Throwable ignored) {
            directGearUnavailable = true;
            directGearbox = null;
            directGearMethod = null;
            return -1;
        }
    }

    /** True while BYD's OEM turn-signal camera may be active on the centre screen (including 2 s falling-edge hold). */
    static boolean isOemTurnCameraActive() {
        TelemetryOverlayModel.OemCameraState s;
        synchronized (SAFETY_LOCK) {
            s = oemCamState;
        }
        return s.isSuppressed(SystemClock.elapsedRealtime());
    }

    private static void invalidateGearCache(boolean preserveReverse) {
        synchronized (SAFETY_LOCK) {
            if (!preserveReverse || lastKnownGear != 2) lastKnownGear = -1;
            lastGearReadMs = 0L;
            oemCamState = new TelemetryOverlayModel.OemCameraState(
                    oemCamState.confirmedActive, oemCamState.provisionalActive,
                    oemCamState.provisionalLowSpeedSeen, oemCamState.holdUntilMs,
                    false, 0L, false, 0L, oemCamState.prevSignalOn);
        }
    }

    private static void wakeSafetyLoop() {
        synchronized (SAFETY_WAIT) {
            SAFETY_WAIT.notifyAll();
        }
    }

    static void wakeFgWatcher(Context ctx) {
        if (ctx != null && RecorderService.live.running && !watcherRunning) {
            ensureWatcher(ctx);
        }
        synchronized (FG_WAIT) {
            FG_WAIT.notifyAll();
        }
    }

    /** Fast-path safety watcher startup for Floating Telemetry on cold boot (even when hotspot auto-start is off). */
    static void ensureSafetyWatcher(Context ctx) {
        if (ctx == null || watcherRunning || !RecorderService.live.running) return;
        ensureWatcher(ctx);
    }

    /** Refreshes BYD's read-only "Triggered by Turn Signal" Image app setting off the safety watcher thread. */
    private static void askImageSettingAsync(Context ctx, final int expectedGen, boolean force) {
        long now = SystemClock.elapsedRealtime();
        synchronized (SAFETY_LOCK) {
            if (expectedGen != serviceGen) return;
            if (askingImageSetting) {
                if (force) imageSettingReaskNeeded = true;
                return;
            }
            if (!force && imageSettingAskedAt > 0L && now - imageSettingAskedAt < IMAGE_SETTING_REFRESH_MS) {
                return;
            }
            imageSettingAskedAt = now;
            askingImageSetting = true;
            imageSettingReaskNeeded = false;
        }
        final Context app = ctx.getApplicationContext();
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    while (true) {
                        long reqStart = SystemClock.elapsedRealtime();
                        int v = ImageSetting.read(app, 1500);
                        long reqEnd = SystemClock.elapsedRealtime();
                        int prev;
                        boolean applied = false;
                        boolean again = false;
                        synchronized (SAFETY_LOCK) {
                            prev = oemImageSetting;
                            if (expectedGen == serviceGen && reqStart >= imageSettingInvalidateAtMs) {
                                oemImageSetting = v;
                                oemImageSettingReadAtMs = v != ImageSetting.UNKNOWN ? reqEnd : 0L;
                                applied = true;
                            }
                            if (expectedGen == serviceGen && imageSettingReaskNeeded) {
                                imageSettingReaskNeeded = false;
                                imageSettingAskedAt = reqEnd;
                                again = true;
                            } else {
                                askingImageSetting = false;
                            }
                        }
                        if (applied) {
                            if (v != prev) {
                                Diag.log("overlay safety: car turn-signal view = " + ImageSetting.describe(v));
                            }
                            wakeSafetyLoop();
                        }
                        if (!again) return;
                    }
                } finally {
                    synchronized (SAFETY_LOCK) {
                        askingImageSetting = false;
                        imageSettingReaskNeeded = false;
                    }
                }
            }
        }, "overlay-image-setting");
        t.setDaemon(true);
        t.start();
    }

    /** Called when Floating Telemetry is toggled: clears cached safe gear if no overlay remains watched, wakes watcher on enable. */
    static void onTelemetryToggleChanged(Context ctx, boolean enabled) {
        if (!enabled) {
            boolean hotspotWatching = ctx != null
                    && (current.enabled || targetState == 1) && Prefs.hotspotFloating(ctx);
            if (!hotspotWatching) {
                invalidateGearCache(true);
            }
            wakeSafetyLoop();
            return;
        }
        if (ctx == null || !RecorderService.live.running) return;
        if (!watcherRunning) ensureWatcher(ctx);
        wakeSafetyLoop();
    }

    static Snapshot snapshot() {
        return current;
    }

    /** True when overlay drawing permission is granted (needed for the floating button). */
    static boolean canDrawOverlay(Context ctx) {
        return Settings.canDrawOverlays(ctx);
    }

    /** Command to grant overlay permission explicitly initiated by the user. */
    static String overlayPermissionCommand(Context ctx) {
        String pkg = ctx.getPackageName();
        return "appops set " + pkg + " SYSTEM_ALERT_WINDOW allow";
    }

    /** Command to grant usage-access permission for Launcher-only telemetry visibility. */
    static String usagePermissionCommand(Context ctx) {
        String pkg = ctx.getPackageName();
        return "appops set " + pkg + " GET_USAGE_STATS allow";
    }

    /** Command to grant write-settings permission for hotspot control. */
    static String writeSettingsCommand(Context ctx) {
        String pkg = ctx.getPackageName();
        return "appops set " + pkg + " WRITE_SETTINGS allow";
    }

    /** Combined commands shown in the Tweaks Details sheet. */
    static String permissionCommandText(Context ctx) {
        return overlayPermissionCommand(ctx) + "\n" + writeSettingsCommand(ctx);
    }

    static String toolCommandText() {
        return "CLASSPATH=<apk> app_process /system/bin org.triprecorderng.HotspotTool start|stop";
    }

    /** Called by TweaksPage while visible so polling runs at 1s responsiveness even before turning on. */
    static void notePageVisible(Context ctx) {
        lastPageBoostMs = SystemClock.elapsedRealtime();
        ensureWatcher(ctx);
    }

    /** Ensures the single-owner background worker and screen-state receiver are running. */
    static synchronized void ensureWatcher(Context ctx) {
        appCtx = ctx.getApplicationContext();
        if (!dataCapLoaded) {
            dataCap.init(Prefs.hotspotDataUsedBytes(appCtx));
            dataCapLoaded = true;
        }
        if (watcherRunning) return;
        final int myGen;
        synchronized (SAFETY_LOCK) {
            myGen = ++serviceGen;
            watcherRunning = true;
        }
        workQueue.clear();
        registerScreenReceiver(appCtx);
        watcher = new Thread(new Runnable() {
            @Override public void run() {
                watchLoop(myGen);
            }
        }, "hotspot-watch");
        watcher.setDaemon(true);
        watcher.start();
        safetyWatcher = new Thread(new Runnable() {
            @Override public void run() {
                safetyLoop(myGen);
            }
        }, "overlay-safety");
        safetyWatcher.setDaemon(true);
        safetyWatcher.start();
        fgWatcher = new Thread(new Runnable() {
            @Override public void run() {
                fgLoop(myGen);
            }
        }, "overlay-fg");
        fgWatcher.setDaemon(true);
        fgWatcher.start();
    }

    static synchronized void shutdown() {
        synchronized (SAFETY_LOCK) {
            serviceGen++;
            watcherRunning = false;
            reverseGear = false;
            lastKnownGear = -1;
            lastGearReadMs = 0L;
            safetyHelperConnected = false;
            everConnectedSafetyHelper = false;
            everHadLiveGear = false;
            oemCamState = TelemetryOverlayModel.OemCameraState.IDLE;
            oemImageSetting = ImageSetting.UNKNOWN;
            oemImageSettingReadAtMs = 0L;
            imageSettingInvalidateAtMs = 0L;
            imageSettingAskedAt = 0L;
            imageSettingReaskNeeded = false;
        }
        synchronized (FG_LOCK) {
            helperLauncherState = TelemetryOverlayModel.LAUNCHER_UNKNOWN;
            helperLauncherReadMs = 0L;
        }
        wakeSafetyLoop();
        synchronized (FG_WAIT) {
            FG_WAIT.notifyAll();
        }
        workQueue.clear();
        CellularRelay.stop();
        unregisterScreenReceiver();
        if (watcher != null) {
            watcher.interrupt();
            watcher = null;
        }
        if (safetyWatcher != null) {
            safetyWatcher.interrupt();
            safetyWatcher = null;
        }
        if (fgWatcher != null) {
            fgWatcher.interrupt();
            fgWatcher = null;
        }
        synchronized (STATE_LOCK) {
            if (appCtx != null && dataCapLoaded) {
                long flushed = dataCap.maybeCheckpoint(counter.totalBytes(), true);
                if (flushed >= 0L) Prefs.setHotspotDataUsedBytes(appCtx, flushed);
            }
            stateGuard.reset();
            targetState = -1;
            autoStartFired = false;
            keepAliveGuard.reset();
            if (ACTION.state == Tweaks.Action.BUSY) ACTION.state = Tweaks.Action.IDLE;
            if (CONFIG_ACTION.state == Tweaks.Action.BUSY) CONFIG_ACTION.state = Tweaks.Action.IDLE;
        }
        mainHandler.post(new Runnable() {
            @Override public void run() {
                HotspotOverlay.hide();
            }
        });
    }

    private static void registerScreenReceiver(Context ctx) {
        if (screenReceiver != null) return;
        BroadcastReceiver r = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                if (intent == null) return;
                String action = intent.getAction();
                if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                    HotspotOverlay.preemptForSafety();
                    TelemetryOverlay.preemptForSafety();
                } else if (Intent.ACTION_SCREEN_ON.equals(action)) {
                    syncOverlay();
                    TelemetryOverlay.sync(context);
                }
            }
        };
        try {
            IntentFilter f = new IntentFilter();
            f.addAction(Intent.ACTION_SCREEN_OFF);
            f.addAction(Intent.ACTION_SCREEN_ON);
            ctx.registerReceiver(r, f);
            screenReceiver = r;
        } catch (Throwable ignored) {
            // receiver registration unavailable
        }
    }

    private static void unregisterScreenReceiver() {
        if (screenReceiver != null && appCtx != null) {
            try {
                appCtx.unregisterReceiver(screenReceiver);
            } catch (Throwable ignored) {
                // already unregistered
            }
        }
        screenReceiver = null;
    }

    /** Resets both session and cumulative shared-data counters to 0, clearing any data-limit trip. */
    static void resetUsage() {
        synchronized (STATE_LOCK) {
            counter.reset();
            CellularRelay.resetCounters();
            dataCap.resetAll();
            if (appCtx != null) Prefs.setHotspotDataUsedBytes(appCtx, 0L);
            sessionStartedAtMs = current.enabled ? SystemClock.elapsedRealtime() : 0;
            Snapshot s = current;
            current = new Snapshot(s.enabled, s.apState, s.iface, s.ip, s.ssid, s.password, s.open,
                    s.ssidConfirmed, s.credentialsConfirmed, 0, 0, 0, 0, s.clients, sessionStartedAtMs,
                    false, s.relayActive, s.relayHasCellular, s.relayEndpoint, 0, false);
        }
        syncOverlay();
    }

    /** Grants overlay permission through the car's network debugging, then verifies actual OS state. */
    static void allowPermissions(Context ctx) {
        final Context app = ctx.getApplicationContext();
        synchronized (STATE_LOCK) {
            if (PERM_ACTION.state == Tweaks.Action.BUSY) return;
            PERM_ACTION.state = Tweaks.Action.BUSY;
            PERM_ACTION.detail = "";
        }
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                String when = hhmm();
                try {
                    AdbLoopback.Result r = new AdbLoopback(app).runShell(overlayPermissionCommand(app), 20_000);
                    boolean granted = Settings.canDrawOverlays(app);
                    if (r.status == AdbLoopback.Status.OK && granted) {
                        PERM_ACTION.detail = "";
                        PERM_ACTION.state = Tweaks.Action.OK;
                        syncOverlay();
                    } else if (r.status != AdbLoopback.Status.OK) {
                        PERM_ACTION.detail = L.f("failed at %1$s: %2$s", when, statusWord(r));
                        PERM_ACTION.state = Tweaks.Action.FAILED;
                    } else {
                        PERM_ACTION.detail = L.f("failed at %1$s: %2$s", when, L.t("permission not granted"));
                        PERM_ACTION.state = Tweaks.Action.FAILED;
                    }
                    Diag.log("hotspot overlay permission: " + r.status + " granted=" + granted);
                } catch (Throwable e) {
                    PERM_ACTION.detail = L.f("failed at %s", when);
                    PERM_ACTION.state = Tweaks.Action.FAILED;
                    Diag.log("hotspot permissions failed", e);
                }
            }
        }, "hotspot-perm");
        t.setDaemon(true);
        t.start();
    }

    /** Updates the total data limit in MB (0 = unlimited) and clears any stale trip when raised or disabled. */
    static void setDataCapMb(Context ctx, long capMb) {
        final Context app = ctx.getApplicationContext();
        long clean = Math.min(Math.max(0L, capMb), 10_000_000L);
        Prefs.setHotspotDataCapMb(app, clean);
        synchronized (STATE_LOCK) {
            if (!dataCapLoaded) {
                dataCap.init(Prefs.hotspotDataUsedBytes(app));
                dataCapLoaded = true;
            }
            if (clean <= 0L || dataCap.totalBytes(counter.totalBytes()) < clean * HotspotStats.DataCap.BYTES_PER_MB) {
                dataCap.clearTripped();
            }
        }
        syncOverlay();
    }

    /** Auto-starts the hotspot once per service start / ignition-on edge when opted in. */
    static void autoStart(Context ctx, String why) {
        final Context app = ctx.getApplicationContext();
        if (!Prefs.hotspotAutoStart(app)) return;
        ensureWatcher(app);
        synchronized (STATE_LOCK) {
            if ("ignition on".equals(why)) autoStartFired = false;
            if (autoStartFired || current.enabled || dataCap.isTripped()) return;
            autoStartFired = true;
        }
        Diag.log("hotspot auto-start: " + why);
        setEnabledInternal(app, true, true);
    }

    /** Turns Wi-Fi Hotspot ON or OFF asynchronously on the single-owner worker. Keeps BUSY until readback settles. */
    static void setEnabled(Context ctx, final boolean on) {
        setEnabledInternal(ctx, on, true);
    }

    private static void setEnabledInternal(Context ctx, final boolean on, final boolean userInitiated) {
        final Context app = ctx.getApplicationContext();
        ensureWatcher(app);
        final int myGen;
        synchronized (STATE_LOCK) {
            if (ACTION.state == Tweaks.Action.BUSY) return;
            if (userInitiated) {
                Prefs.setHotspotUserWanted(app, on);
                if (on) {
                    dataCap.clearTripped();
                    keepAliveGuard.reset();
                }
            }
            ACTION.state = Tweaks.Action.BUSY;
            ACTION.detail = "";
            targetState = on ? 1 : 0;
            myGen = serviceGen;
        }
        if (on) wakeSafetyLoop();
        workQueue.offer(new WorkerTask() {
            @Override public void run(Context wCtx, HelperLink link, int activeGen) {
                if (myGen != activeGen || myGen != serviceGen) return;
                String when = hhmm();
                boolean done = false;
                String failDetail = "";
                try {
                    // 1. Fast path: try direct in-process tethering when WRITE_SETTINGS is already granted
                    if (Settings.System.canWrite(app)) {
                        String err = on ? HotspotTool.startTethering(app, app.getPackageName())
                                : HotspotTool.stopTethering(app, app.getPackageName());
                        if (err == null) {
                            int wantState = on ? HotspotTool.AP_STATE_ENABLED : HotspotTool.AP_STATE_DISABLED;
                            if (waitLocalApState(app, wantState, 5000)) {
                                done = true;
                                Diag.log("hotspot " + (on ? "on" : "off") + " via direct tethering");
                            } else {
                                Diag.log("hotspot direct " + (on ? "on" : "off") + " did not reach terminal state");
                            }
                        } else {
                            Diag.log("hotspot direct " + (on ? "on" : "off") + " fell back to shell: " + err);
                        }
                    }

                    // 2. Shell path via ADB loopback (grants WRITE_SETTINGS only; overlay stays user-initiated)
                    if (!done) {
                        String cmd = (on && !Settings.System.canWrite(app)
                                ? writeSettingsCommand(app) + "; " : "")
                                + toolShellCommand(app, on ? "start" : "stop");
                        AdbLoopback.Result r = new AdbLoopback(app).runShell(cmd, 25_000);
                        String word = lineValue(r.output, "result=");
                        if (r.status == AdbLoopback.Status.OK
                                && ((on && "started".equals(word)) || (!on && "stopped".equals(word)))) {
                            done = true;
                        } else if (r.status != AdbLoopback.Status.OK) {
                            failDetail = L.f("failed at %1$s: %2$s", when, statusWord(r));
                        } else {
                            failDetail = L.f("failed at %1$s: %2$s", when,
                                    word.isEmpty() ? L.t("hotspot refused by system") : word);
                        }
                        Diag.log("hotspot shell " + (on ? "on" : "off") + ": " + r.status
                                + " | " + HotspotStats.sanitizeToolLog(r.output));
                    }

                    // Poll readback on this same single thread before releasing BUSY/targetState
                    if (myGen == serviceGen) {
                        pollOnce(app, link, myGen);
                    }
                    synchronized (STATE_LOCK) {
                        if (myGen == serviceGen) {
                            if (done) {
                                ACTION.detail = "";
                                ACTION.state = Tweaks.Action.IDLE;
                            } else {
                                ACTION.detail = failDetail;
                                ACTION.state = Tweaks.Action.FAILED;
                            }
                            targetState = -1;
                        }
                    }
                } catch (Throwable e) {
                    synchronized (STATE_LOCK) {
                        if (myGen == serviceGen) {
                            ACTION.detail = L.f("failed at %s", when);
                            ACTION.state = Tweaks.Action.FAILED;
                            targetState = -1;
                        }
                    }
                    Diag.log("hotspot toggle failed: " + e.getClass().getSimpleName());
                }
            }
        });
    }

    private static boolean waitLocalApState(Context ctx, int wantState, long timeoutMs) {
        long deadline = SystemClock.elapsedRealtime() + timeoutMs;
        while (SystemClock.elapsedRealtime() < deadline) {
            if (HotspotTool.readApState(ctx) == wantState) return true;
            try {
                Thread.sleep(250);
            } catch (InterruptedException e) {
                return false;
            }
        }
        return HotspotTool.readApState(ctx) == wantState;
    }

    /**
     * Validates and saves SSID and explicit security mode locally after acquiring operation ownership,
     * then applies to SoftAP via stdin-backed shell helper when the vehicle data link is enabled.
     * Never promotes unconfirmed values to OS-confirmed state, never puts passphrases in argv, and never logs secrets.
     */
    static String saveCredentials(Context ctx, final String ssid, final String pass, final boolean open) {
        String validErr = HotspotStats.validateCredentials(ssid, pass, open);
        if (validErr != null) return validErr;

        final Context app = ctx.getApplicationContext();
        final String cleanSsid = ssid.trim();
        final String cleanPass = open ? "" : pass;

        if (!Prefs.linkEnabled(app)) {
            synchronized (STATE_LOCK) {
                if (CONFIG_ACTION.state == Tweaks.Action.BUSY) return "busy";
                Prefs.setHotspotCredentials(app, cleanSsid, cleanPass, open);
                Snapshot s = current;
                boolean matchesDetected = detectedSsid.isEmpty() || detectedSsid.equals(cleanSsid);
                if (matchesDetected) {
                    current = new Snapshot(s.enabled, s.apState, s.iface, s.ip, cleanSsid, cleanPass, open,
                            false, false, s.totalBytes, s.txBytes, s.rxBytes, s.rateBytesPerSec,
                            s.clients, s.startedAtMs, s.mobileFallback,
                            s.relayActive, s.relayHasCellular, s.relayEndpoint,
                            s.totalUsedBytes, s.capTripped);
                }
                CONFIG_ACTION.state = Tweaks.Action.IDLE;
                CONFIG_ACTION.detail = "";
            }
            syncOverlay();
            return null;
        }

        ensureWatcher(app);
        final int myGen;
        synchronized (STATE_LOCK) {
            if (CONFIG_ACTION.state == Tweaks.Action.BUSY) return "busy";
            CONFIG_ACTION.state = Tweaks.Action.BUSY;
            CONFIG_ACTION.detail = "";
            myGen = serviceGen;
        }
        workQueue.offer(new WorkerTask() {
            @Override public void run(Context wCtx, HelperLink link, int activeGen) {
                if (myGen != activeGen || myGen != serviceGen) return;
                String when = hhmm();
                try {
                    String mode = open ? "open" : "wpa";
                    String ssidB64 = Base64.encodeToString(cleanSsid.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
                    String passB64 = open ? "-"
                            : Base64.encodeToString(cleanPass.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
                    byte[] stdinPayload = (mode + " " + ssidB64 + " " + passB64 + "\n").getBytes(StandardCharsets.UTF_8);
                    String cmd = "stty -echo 2>/dev/null; " + toolShellCommand(app, "set-stdin");
                    AdbLoopback.Result r = new AdbLoopback(app).runShellWithStdin(cmd, stdinPayload, "ready=1", 20_000);
                    String word = r.status == AdbLoopback.Status.OK ? lineValue(r.output, "result=") : "";
                    if ("saved".equals(word)) {
                        // Do not assume OS accepted values without readback; clear stale detected tuple first
                        synchronized (STATE_LOCK) {
                            if (myGen == serviceGen) {
                                Prefs.setHotspotCredentials(app, cleanSsid, cleanPass, open);
                                detectedSsid = "";
                                detectedPass = "";
                                detectedOpen = -1;
                                CONFIG_ACTION.detail = "";
                                CONFIG_ACTION.state = Tweaks.Action.OK;
                            }
                        }
                    } else {
                        boolean locked = "failed:vehicle_locked".equals(word)
                                || "failed:SecurityException".equals(word);
                        String reason = r.status != AdbLoopback.Status.OK ? statusWord(r)
                                : locked ? L.t("Car locks hotspot name/password. Change it in System Settings.")
                                : word.isEmpty() ? L.t("rejected") : word;
                        synchronized (STATE_LOCK) {
                            if (myGen == serviceGen) {
                                // Only save locally when matching the car's live SSID whose password is unreadable
                                if (locked && !detectedSsid.isEmpty() && detectedSsid.equals(cleanSsid)
                                        && detectedPass.isEmpty()) {
                                    Prefs.setHotspotCredentials(app, cleanSsid, cleanPass, open);
                                }
                                CONFIG_ACTION.detail = locked ? reason : L.f("failed at %1$s: %2$s", when, reason);
                                CONFIG_ACTION.state = Tweaks.Action.FAILED;
                            }
                        }
                    }
                    // Always re-read live OS credentials so the UI reflects the real broadcast SSID
                    if (myGen == serviceGen) {
                        pollOnce(app, link, myGen);
                    }
                    // Strictly allowlisted status only; never log raw shell output or credentials
                    Diag.log("hotspot set config: " + r.status + " mode=" + mode
                            + " | " + HotspotStats.sanitizeToolLog(r.output));
                } catch (Throwable e) {
                    synchronized (STATE_LOCK) {
                        if (myGen == serviceGen) {
                            CONFIG_ACTION.detail = L.f("failed at %s", when);
                            CONFIG_ACTION.state = Tweaks.Action.FAILED;
                        }
                    }
                    // Log exception class only so messages can never leak credential fragments
                    Diag.log("hotspot set config failed: " + e.getClass().getSimpleName());
                }
            }
        });
        return null;
    }

    private static String toolShellCommand(Context ctx, String... args) {
        StringBuilder sb = new StringBuilder();
        sb.append("CLASSPATH=").append(shellQuote(ctx.getApplicationInfo().sourceDir))
                .append(" app_process /system/bin --nice-name=triprecng_hotspot org.triprecorderng.HotspotTool");
        for (String a : args) {
            sb.append(' ').append(shellQuote(a));
        }
        return sb.toString();
    }

    static String shellQuote(String s) {
        return "'" + (s == null ? "" : s.replace("'", "'\\''")) + "'";
    }

    private static String lineValue(String text, String prefix) {
        if (text == null) return "";
        for (String line : text.split("\n")) {
            String t = line.trim();
            if (t.startsWith(prefix)) return t.substring(prefix.length());
        }
        return "";
    }

    // ---- single-owner serialized worker -----------------------------------------------------------------
    private static void watchLoop(int myGen) {
        HelperLink link = null;
        while (watcherRunning && myGen == serviceGen) {
            try {
                Context ctx = appCtx;
                if (ctx != null) {
                    if (Prefs.linkEnabled(ctx)) {
                        if (link == null) link = new HelperLink(ctx);
                        if (!link.connected()) link.connect();
                    } else if (link != null) {
                        link.close();
                        link = null;
                    }

                    // Drain any queued toggle/save operations first on this same thread
                    WorkerTask pending = workQueue.poll();
                    if (pending != null) {
                        pending.run(ctx, link, myGen);
                        continue;
                    }

                    pollOnce(ctx, link, myGen);
                }
                boolean fast = current.enabled || targetState >= 0
                        || (SystemClock.elapsedRealtime() - lastPageBoostMs < 5000);
                long waitMs = fast ? POLL_ACTIVE_MS : POLL_IDLE_MS;
                WorkerTask next = workQueue.poll(waitMs, TimeUnit.MILLISECONDS);
                if (next != null && watcherRunning && myGen == serviceGen && appCtx != null) {
                    next.run(appCtx, link, myGen);
                }
            } catch (InterruptedException e) {
                break;
            } catch (Throwable t) {
                Diag.log("hotspot watcher error: " + t.getClass().getSimpleName());
                try {
                    Thread.sleep(POLL_IDLE_MS);
                } catch (InterruptedException e) {
                    break;
                }
            }
        }
        if (link != null) link.close();
    }

    /**
     * Dedicated fast safety watcher (150 ms) with its own HelperLink socket, fully decoupled from
     * Hotspot telemetry polling and 20-25 s blocking Hotspot shell/tethering operations.
     */
    private static void safetyLoop(int myGen) {
        HelperLink safetyLink = null;
        try {
            while (watcherRunning && myGen == serviceGen) {
                Context ctx = appCtx;
                boolean watchOverlays = ctx != null
                        && (((current.enabled || targetState == 1) && Prefs.hotspotFloating(ctx))
                                || Prefs.telemetryFloating(ctx));
                boolean linkEnabled = ctx != null && Prefs.linkEnabled(ctx);

                if (!watchOverlays || !linkEnabled) {
                    if (safetyLink != null) {
                        safetyLink.close();
                        safetyLink = null;
                    }
                    long nowMono = SystemClock.elapsedRealtime();
                    boolean wasSuppressed = false;
                    synchronized (SAFETY_LOCK) {
                        if (myGen != serviceGen) break;
                        boolean wasUnsafe = TelemetryOverlayModel.isGearUnsafeForOverlay(
                                linkEnabled, lastKnownGear, lastGearReadMs, nowMono, GEAR_FRESH_MS);
                        wasSuppressed = reverseGear || wasUnsafe || oemCamState.hasHoldOrActive();
                        reverseGear = false;
                        lastKnownGear = -1;
                        lastGearReadMs = 0L;
                        safetyHelperConnected = false;
                        if (!linkEnabled) {
                            everConnectedSafetyHelper = false;
                            everHadLiveGear = false;
                        }
                        // Preserve any outstanding post-camera hold while link stays enabled so
                        // toggling overlays off and back on during the 2.2 s hold stays suppressed.
                        oemCamState = oemCamState.clearWatching(nowMono, linkEnabled, OEM_CAMERA_HOLD_MS);
                    }
                    if (wasSuppressed && ctx != null && myGen == serviceGen) {
                        if (Prefs.telemetryFloating(ctx) || TelemetryOverlay.isShowing()) {
                            TelemetryOverlay.sync(ctx);
                        }
                        if (current.enabled && Prefs.hotspotFloating(ctx)) {
                            syncOverlay();
                        }
                    }
                    waitSafety(SAFETY_IDLE_MS);
                    continue;
                }

                if (safetyLink == null) safetyLink = new HelperLink(ctx);
                if (!safetyLink.connected()) {
                    // Connect first; invoke HelperLauncher only when the helper itself is unavailable.
                    if (!safetyLink.connect()) {
                        HelperLauncher.ensureAsync(ctx, false);
                    }
                }

                boolean linkConn = safetyLink.connected();
                boolean firstConnectPendingGear = false;
                if (linkConn) {
                    synchronized (SAFETY_LOCK) {
                        if (myGen != serviceGen) break;
                        boolean wasEnforced = safetyHelperConnected || everConnectedSafetyHelper || everHadLiveGear;
                        safetyHelperConnected = true;
                        everConnectedSafetyHelper = true;
                        firstConnectPendingGear = !wasEnforced;
                    }
                    if (firstConnectPendingGear) {
                        // Fail-safe: suppress immediately once helper connects until first confirmed non-reverse gear arrives
                        TelemetryOverlay.preemptForSafety();
                    }
                }
                int turnSig = -1;
                int gear = -1;
                boolean readOk = false;
                double liveSpd = Double.NaN;
                long liveSpdMono = 0L;
                if (linkConn) {
                    turnSig = safetyLink.turn();
                    if (turnSig >= 0) {
                        readOk = true;
                        gear = safetyLink.gear();
                        RecorderService.Live liveSnap = RecorderService.live;
                        String veh = liveSnap.vehicle;
                        // Reject GPS-only speed for OEM camera gating: GpsVehicle accepts 4 s old fixes.
                        if (liveSnap.running && veh != null && !"none".equals(veh) && !"GPS only".equals(veh)) {
                            liveSpdMono = liveSnap.driveMono;
                            liveSpd = liveSnap.speed;
                        }
                    } else {
                        // HelperLink already closed the socket on I/O errors; leave healthy sockets open
                        // when a vehicle simply returns an unreadable turn signal (e.g. "t1 nan -1 -1 <gear>").
                        linkConn = safetyLink.connected();
                        if (linkConn) gear = safetyLink.gear();
                    }
                }
                if (!TelemetryOverlayModel.isValidGear(gear)) {
                    gear = readDirectGear(ctx);
                }
                if (!TelemetryOverlayModel.isValidGear(gear)) {
                    gear = -1;
                }
                // Capture monotonic timestamp immediately after vehicle I/O so camera safety is never delayed.
                long readMono = SystemClock.elapsedRealtime();

                boolean wasReverse;
                boolean nextReverse;
                boolean wasOemSuppressed;
                boolean nowOemCam;
                boolean wasGearUnsafe;
                boolean nowGearUnsafe;
                boolean needSettingRefresh = false;
                boolean forceSettingRefresh = false;
                synchronized (SAFETY_LOCK) {
                    if (myGen != serviceGen) break;
                    wasReverse = reverseGear;
                    TelemetryOverlayModel.OemCameraState prevCam = oemCamState;
                    wasOemSuppressed = prevCam.hasHoldOrActive();
                    boolean prevEnforce = safetyHelperConnected || everConnectedSafetyHelper || everHadLiveGear;
                    wasGearUnsafe = wasReverse || (prevEnforce
                            && TelemetryOverlayModel.isGearUnsafeForOverlay(
                                    linkEnabled, lastKnownGear, lastGearReadMs, readMono, GEAR_FRESH_MS));

                    if (TelemetryOverlayModel.isValidGear(gear)) {
                        lastKnownGear = gear;
                        lastGearReadMs = readMono;
                        everHadLiveGear = true;
                    } else {
                        if (lastKnownGear != 2) lastKnownGear = -1;
                        lastGearReadMs = 0L;
                    }
                    safetyHelperConnected = linkConn;

                    int effectiveSetting = TelemetryOverlayModel.OEM_CAM_UNKNOWN;
                    if (readOk) {
                        boolean signalOn = turnSig == 2 || turnSig == 3 || turnSig == 4 || turnSig == 5;
                        boolean signalRisingEdge = signalOn && !prevCam.prevSignalOn;
                        if (signalRisingEdge
                                && (oemImageSettingReadAtMs == 0L
                                        || readMono < oemImageSettingReadAtMs
                                        || readMono - oemImageSettingReadAtMs > IMAGE_SETTING_RISING_FRESH_MS)) {
                            // Conservatively suppress provisionally while confirming live car setting on signal activation
                            oemImageSettingReadAtMs = 0L;
                            imageSettingInvalidateAtMs = readMono;
                            needSettingRefresh = true;
                            forceSettingRefresh = true;
                        } else if (oemImageSettingReadAtMs == 0L
                                || readMono < oemImageSettingReadAtMs
                                || readMono - oemImageSettingReadAtMs >= IMAGE_SETTING_REFRESH_MS) {
                            needSettingRefresh = true;
                        }
                        effectiveSetting = TelemetryOverlayModel.effectiveImageSetting(
                                oemImageSetting, oemImageSettingReadAtMs, readMono, IMAGE_SETTING_STALE_MS);
                    }

                    TelemetryOverlayModel.OemCameraState nextCam = TelemetryOverlayModel.stepOemCamera(
                            prevCam, readOk, effectiveSetting, turnSig, gear, liveSpd, liveSpdMono,
                            readMono, OEM_CAMERA_HOLD_MS, OEM_HISTORY_MAX_GAP_MS);
                    oemCamState = nextCam;

                    nextReverse = TelemetryOverlayModel.nextReverseState(
                            wasReverse, gear, gear > 0 || (linkConn && readOk), linkEnabled, watchOverlays);
                    reverseGear = nextReverse;
                    nowOemCam = nextCam.isSuppressed(readMono);
                    boolean nextEnforce = safetyHelperConnected || everConnectedSafetyHelper || everHadLiveGear;
                    nowGearUnsafe = nextReverse || (nextEnforce
                            && TelemetryOverlayModel.isGearUnsafeForOverlay(
                                    linkEnabled, lastKnownGear, lastGearReadMs, readMono, GEAR_FRESH_MS));
                }

                if (myGen != serviceGen) break;
                if (needSettingRefresh) {
                    askImageSettingAsync(ctx, myGen, forceSettingRefresh);
                }
                if (nextReverse || nowOemCam) {
                    HotspotOverlay.preemptForSafety();
                    TelemetryOverlay.preemptForSafety();
                } else {
                    if (nowGearUnsafe) {
                        // Immediate 0 ms telemetry preemption whenever the enforced gear gate turns unsafe
                        TelemetryOverlay.preemptForSafety();
                    } else if (wasReverse || wasOemSuppressed || wasGearUnsafe) {
                        if (Prefs.telemetryFloating(ctx) || TelemetryOverlay.isShowing()) {
                            TelemetryOverlay.sync(ctx);
                        }
                    }
                    if ((wasReverse || wasOemSuppressed) && current.enabled && Prefs.hotspotFloating(ctx)) {
                        syncOverlay();
                    }
                }

                waitSafety(readOk || gear > 0 ? SAFETY_POLL_MS : SAFETY_RETRY_MS);
            }
        } catch (InterruptedException ignored) {
            // shutdown
        } catch (Throwable t) {
            Diag.log("overlay safety watcher error: " + t.getClass().getSimpleName());
        } finally {
            if (safetyLink != null) safetyLink.close();
        }
    }

    /**
     * Independent Display 0 Launcher watcher on its own HelperLink socket so ActivityTaskManager
     * Binder latency can never delay reverse-gear or turn-signal camera preemption in safetyLoop.
     */
    private static void fgLoop(int myGen) {
        HelperLink fgLink = null;
        try {
            while (watcherRunning && myGen == serviceGen) {
                Context ctx = appCtx;
                boolean wantFg = ctx != null
                        && Prefs.telemetryFloating(ctx)
                        && Prefs.telemetryDisplayMode(ctx) == TelemetryOverlayModel.DISPLAY_LAUNCHER_ONLY
                        && Prefs.linkEnabled(ctx);
                if (!wantFg) {
                    if (fgLink != null) {
                        fgLink.close();
                        fgLink = null;
                    }
                    synchronized (FG_LOCK) {
                        if (myGen != serviceGen) break;
                        helperLauncherState = TelemetryOverlayModel.LAUNCHER_UNKNOWN;
                        helperLauncherReadMs = 0L;
                    }
                    waitFg(FG_IDLE_MS);
                    continue;
                }

                if (fgLink == null) fgLink = new HelperLink(ctx);
                if (!fgLink.connected()) {
                    fgLink.connect();
                }

                int fgState = TelemetryOverlayModel.LAUNCHER_UNKNOWN;
                boolean connected = fgLink.connected();
                if (connected) {
                    fgState = fgLink.foreground();
                }
                long nowMono = SystemClock.elapsedRealtime();
                boolean changed;
                synchronized (FG_LOCK) {
                    if (myGen != serviceGen) break;
                    changed = fgState != helperLauncherState;
                    helperLauncherState = fgState;
                    helperLauncherReadMs = fgState != TelemetryOverlayModel.LAUNCHER_UNKNOWN ? nowMono : 0L;
                }
                if (changed && myGen == serviceGen) {
                    Diag.log("telemetry fg helper state=" + fgState);
                    TelemetryOverlay.sync(ctx);
                }
                waitFg(connected ? FG_POLL_MS : FG_IDLE_MS);
            }
        } catch (InterruptedException ignored) {
            // shutdown
        } catch (Throwable t) {
            Diag.log("overlay fg watcher error: " + t.getClass().getSimpleName());
        } finally {
            if (fgLink != null) fgLink.close();
        }
    }

    private static void waitFg(long ms) throws InterruptedException {
        synchronized (FG_WAIT) {
            FG_WAIT.wait(ms);
        }
    }

    private static void waitSafety(long ms) throws InterruptedException {
        synchronized (SAFETY_WAIT) {
            SAFETY_WAIT.wait(ms);
        }
    }

    private static void pollOnce(Context ctx, HelperLink link, int expectedGen) {
        if (expectedGen != serviceGen) return;

        int rawApState = -1;
        String iface = "";
        String ip = "";
        long rawTx = -1;
        long rawRx = -1;
        int clients = 0;
        boolean mobileFallback = false;
        String readSsid = "";
        String readPass = "";
        int readOpen = -1;

        // 1. Prefer the shell helper when connected (strictly parsed h1 wire format)
        String hLine = link != null && link.connected() ? link.hotspot() : null;
        String[] p = HotspotStats.parseH1(hLine);
        if (p != null) {
            rawApState = parseInt(p[1], -1);
            iface = "-".equals(p[2]) ? "" : p[2];
            ip = "-".equals(p[3]) ? "" : p[3];
            rawTx = parseLong(p[4], -1);
            rawRx = parseLong(p[5], -1);
            clients = Math.max(0, parseInt(p[6], 0));
            int openFlag = parseInt(p[7], -1);
            String s = decodeB64(p[8]);
            String pw = decodeB64(p[9]);
            if (!s.isEmpty()) {
                readSsid = s;
                readOpen = openFlag;
                readPass = openFlag == 1 ? "" : pw;
            }
        }

        // 2. Local fallbacks when helper did not supply AP state or SSID
        if (rawApState < 0) rawApState = HotspotTool.readApState(ctx);
        boolean apConfirmedOn = rawApState == HotspotTool.AP_STATE_ENABLED;

        if (apConfirmedOn && (iface.isEmpty() || ip.isEmpty())) {
            String[] localIf = findHotspotInterface();
            if (iface.isEmpty()) iface = localIf[0];
            if (ip.isEmpty()) ip = localIf[1];
        }

        if (apConfirmedOn && (rawTx < 0 || rawRx < 0) && !iface.isEmpty()) {
            long[] bytes = readInterfaceBytes(iface);
            if (bytes != null) {
                rawRx = bytes[0];
                rawTx = bytes[1];
            }
        }
        if (apConfirmedOn && clients == 0 && !iface.isEmpty()) {
            clients = readArpClients(iface);
        }
        if (apConfirmedOn && (rawTx < 0 || rawRx < 0)) {
            long mTx = TrafficStats.getMobileTxBytes();
            long mRx = TrafficStats.getMobileRxBytes();
            if (mTx >= 0 && mRx >= 0) {
                rawTx = mTx;
                rawRx = mRx;
                mobileFallback = true;
            }
        }

        // Always try local AP config readback whenever helper didn't supply an SSID
        if (readSsid.isEmpty()) {
            String[] cfg = HotspotTool.readApConfig(ctx);
            if (cfg != null && !cfg[0].isEmpty()) {
                readSsid = cfg[0];
                readOpen = "1".equals(cfg[2]) ? 1 : "0".equals(cfg[2]) ? 0 : -1;
                readPass = readOpen == 1 ? "" : cfg[1];
            }
        }

        long monoNow = SystemClock.elapsedRealtime();
        boolean tripCutoff = false;
        boolean triggerKeepAlive = false;
        synchronized (STATE_LOCK) {
            if (expectedGen != serviceGen) return;

            if (!readSsid.isEmpty()) {
                // Atomic update of OS-confirmed tuple inside the generation-guarded lock
                detectedSsid = readSsid;
                detectedOpen = readOpen;
                detectedPass = readPass;
            }

            boolean shouldReset = stateGuard.apply(rawApState);
            boolean enabled = stateGuard.isEnabled();
            int effectiveState = stateGuard.effectiveApState();

            if (shouldReset) {
                long folded = dataCap.foldAndResetSession(counter.totalBytes());
                Prefs.setHotspotDataUsedBytes(ctx, folded);
                counter.reset();
                CellularRelay.resetCounters();
                sessionStartedAtMs = enabled ? monoNow : 0;
            }
            boolean relayActive = CellularRelay.isBound();
            boolean relayCell = relayActive && CellularRelay.hasCellular();
            String relayEp = relayActive ? CellularRelay.endpoint() : "";
            long[] rBytes = relayActive ? CellularRelay.relayedBytes() : new long[]{0, 0};
            boolean useRelayBytes = relayActive && (rBytes[0] > 0 || rBytes[1] > 0);
            if (useRelayBytes) {
                // rBytes[0] = toClient (download -> tx), rBytes[1] = fromClient (upload -> rx)
                counter.sample("relay:" + relayEp, rBytes[0], rBytes[1], monoNow);
            } else if (apConfirmedOn && enabled && rawTx >= 0 && rawRx >= 0) {
                String source = mobileFallback ? "mobile" : ("if:" + iface);
                counter.sample(source, rawTx, rawRx, monoNow);
            }

            long[] stats = counter.snapshot(monoNow);
            boolean mixedEstimate = enabled && !useRelayBytes && (mobileFallback || counter.isMixedEstimate());
            long totalUsed = dataCap.totalBytes(stats[0]);
            long savedTotal = dataCap.maybeCheckpoint(stats[0], false);
            if (savedTotal >= 0L) Prefs.setHotspotDataUsedBytes(ctx, savedTotal);
            long capMb = Prefs.hotspotDataCapMb(ctx);
            if (enabled && dataCap.checkTrip(capMb, stats[0])) {
                long flushed = dataCap.maybeCheckpoint(stats[0], true);
                if (flushed >= 0L) Prefs.setHotspotDataUsedBytes(ctx, flushed);
                Prefs.setHotspotUserWanted(ctx, false);
                tripCutoff = true;
            }
            if (enabled) {
                keepAliveGuard.reset();
            } else if (rawApState == HotspotTool.AP_STATE_DISABLED
                    && Prefs.hotspotKeepAlive(ctx)
                    && Prefs.hotspotUserWanted(ctx)
                    && !dataCap.isTripped()
                    && ACTION.state != Tweaks.Action.BUSY
                    && keepAliveGuard.allowRetry(monoNow)) {
                triggerKeepAlive = true;
            }
            boolean capTripped = dataCap.isTripped();

            // Resolve credentials atomically: never attach a stored password from a different SSID
            String prefSsid = Prefs.hotspotSsid(ctx);
            String prefPass = Prefs.hotspotPassword(ctx);
            boolean prefOpen = Prefs.hotspotOpen(ctx);
            String finalSsid;
            String finalPass;
            boolean finalOpen;
            boolean confirmed;
            if (!detectedSsid.isEmpty()) {
                finalSsid = detectedSsid;
                finalOpen = detectedOpen == 1;
                if (finalOpen) {
                    finalPass = "";
                    confirmed = true;
                } else if (!detectedPass.isEmpty()) {
                    finalPass = detectedPass;
                    confirmed = true;
                } else if (detectedSsid.equals(prefSsid) && !prefOpen && !prefPass.isEmpty()) {
                    // Same SSID saved locally; passphrase unreadable from OS, mark unconfirmed
                    finalPass = prefPass;
                    confirmed = false;
                } else {
                    // External SSID changed or secret unreadable: withhold passphrase (and QR)
                    finalPass = "";
                    confirmed = false;
                }
            } else {
                finalSsid = prefSsid;
                finalOpen = prefOpen;
                finalPass = prefOpen ? "" : prefPass;
                confirmed = false;
            }

            // Preserve last known iface/ip/clients during brief UNKNOWN grace polls
            Snapshot prev = current;
            String shownIface = apConfirmedOn ? iface : (enabled ? prev.iface : "");
            String shownIp = apConfirmedOn ? ip : (enabled ? prev.ip : "");
            int shownClients = apConfirmedOn ? clients : (enabled ? prev.clients : 0);

            boolean ssidConfirmed = !detectedSsid.isEmpty();
            current = new Snapshot(enabled, effectiveState, shownIface, shownIp,
                    finalSsid, finalPass, finalOpen, ssidConfirmed, confirmed,
                    stats[0], stats[1], stats[2], stats[3],
                    shownClients, sessionStartedAtMs, mixedEstimate,
                    relayActive, relayCell, relayEp, totalUsed, capTripped);
        }
        if (tripCutoff) {
            Diag.log("hotspot data limit reached; stopping hotspot");
            CellularRelay.stop();
            setEnabledInternal(ctx, false, false);
        } else if (triggerKeepAlive) {
            Diag.log("hotspot keep-alive restarting hotspot");
            setEnabledInternal(ctx, true, false);
        }
        // Sync relay socket & cellular NetworkCallback outside STATE_LOCK to avoid lock nesting
        Snapshot snap = current;
        if (snap.enabled) wakeSafetyLoop();
        boolean wantRelay = !tripCutoff && apConfirmedOn && snap.enabled && Prefs.hotspotRelay(ctx);
        CellularRelay.sync(ctx, wantRelay, apConfirmedOn ? ip : "");
        syncOverlay();
    }

    static void syncOverlay() {
        final Context ctx = appCtx;
        if (ctx == null) return;
        if (current.enabled) wakeSafetyLoop();
        final int myGen = serviceGen;
        mainHandler.post(new Runnable() {
            @Override public void run() {
                if (myGen != serviceGen) return;
                HotspotOverlay.sync(ctx, current);
            }
        });
    }

    // ---- network interface & byte counter readers (shared with Helper.java) ----------------------------
    /** Finds the highest-scoring active SoftAP interface and its IPv4 address: {iface, ipv4} or {"", ""}. */
    static String[] findHotspotInterface() {
        String bestIface = "";
        String bestIp = "";
        int bestScore = 0;
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface ni = ifaces.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                String name = ni.getName();
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs != null && addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (!(addr instanceof Inet4Address) || addr.isLoopbackAddress()) continue;
                    String ip = addr.getHostAddress();
                    int score = HotspotStats.interfaceScore(name, ip);
                    if (score > bestScore) {
                        bestScore = score;
                        bestIface = name;
                        bestIp = ip;
                    }
                }
            }
        } catch (Throwable ignored) {
            // network enumeration unavailable
        }
        return new String[]{bestIface, bestIp};
    }

    /** Reads {rxBytes, txBytes} for {@code iface} from sysfs, /proc/net/dev, or hidden TrafficStats. */
    static long[] readInterfaceBytes(String iface) {
        if (iface == null || iface.isEmpty()) return null;
        // 1. /sys/class/net/<iface>/statistics/{rx_bytes,tx_bytes}
        long rx = readLongFile("/sys/class/net/" + iface + "/statistics/rx_bytes");
        long tx = readLongFile("/sys/class/net/" + iface + "/statistics/tx_bytes");
        if (rx >= 0 && tx >= 0) return new long[]{rx, tx};

        // 2. /proc/net/dev
        String dev = readTextFile("/proc/net/dev");
        long[] parsed = HotspotStats.parseProcNetDev(dev, iface);
        if (parsed != null) return parsed;

        // 3. Hidden TrafficStats.getRxBytes(String) / getTxBytes(String)
        try {
            HiddenApi.exempt();
            Method mRx = TrafficStats.class.getMethod("getRxBytes", String.class);
            Method mTx = TrafficStats.class.getMethod("getTxBytes", String.class);
            long hRx = ((Number) mRx.invoke(null, iface)).longValue();
            long hTx = ((Number) mTx.invoke(null, iface)).longValue();
            if (hRx >= 0 && hTx >= 0) return new long[]{hRx, hTx};
        } catch (Throwable ignored) {
            // unavailable
        }
        return null;
    }

    /** Counts connected clients on {@code iface} from /proc/net/arp. */
    static int readArpClients(String iface) {
        if (iface == null || iface.isEmpty()) return 0;
        String arp = readTextFile("/proc/net/arp");
        return HotspotStats.countArpClients(arp, iface);
    }

    private static long readLongFile(String path) {
        String s = readTextFile(path);
        if (s == null) return -1;
        try {
            return Long.parseLong(s.trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static String readTextFile(String path) {
        File f = new File(path);
        if (!f.canRead()) return null;
        BufferedReader r = null;
        try {
            r = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(line);
            }
            return sb.toString();
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (r != null) {
                try { r.close(); } catch (Throwable ignored) {}
            }
        }
    }

    private static int parseInt(String s, int def) {
        try { return Integer.parseInt(s); } catch (NumberFormatException e) { return def; }
    }

    private static long parseLong(String s, long def) {
        try { return Long.parseLong(s); } catch (NumberFormatException e) { return def; }
    }

    private static String decodeB64(String s) {
        if (s == null || s.isEmpty() || "-".equals(s)) return "";
        try {
            return new String(Base64.decode(s, Base64.DEFAULT), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return "";
        }
    }

    private static String hhmm() {
        return new SimpleDateFormat("HH:mm", L.dateLocale()).format(new Date());
    }

    private static String statusWord(AdbLoopback.Result r) {
        return r.status.name().toLowerCase(Locale.US).replace('_', ' ');
    }
}
