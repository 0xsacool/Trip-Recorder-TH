package org.triprecorderng;

import android.content.Context;
import android.net.TrafficStats;
import android.os.Handler;
import android.os.Looper;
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

/**
 * Controls the car's Wi-Fi Hotspot (sharing SIM mobile data), polls live IP address, connected clients,
 * SSID/password and shared data volume, and keeps the draggable floating button in sync.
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
        final long totalBytes;
        final long txBytes;
        final long rxBytes;
        final long rateBytesPerSec;
        final int clients;
        final long startedAtMs;
        final boolean mobileFallback;

        Snapshot(boolean enabled, int apState, String iface, String ip, String ssid, String password,
                 boolean open, long totalBytes, long txBytes, long rxBytes, long rateBytesPerSec,
                 int clients, long startedAtMs, boolean mobileFallback) {
            this.enabled = enabled;
            this.apState = apState;
            this.iface = iface;
            this.ip = ip;
            this.ssid = ssid;
            this.password = password;
            this.open = open;
            this.totalBytes = totalBytes;
            this.txBytes = txBytes;
            this.rxBytes = rxBytes;
            this.rateBytesPerSec = rateBytesPerSec;
            this.clients = clients;
            this.startedAtMs = startedAtMs;
            this.mobileFallback = mobileFallback;
        }
    }

    static final Snapshot EMPTY = new Snapshot(false, -1, "", "", "", "", false, 0, 0, 0, 0, 0, 0, false);

    static final Tweaks.Action ACTION = new Tweaks.Action();
    static final Tweaks.Action PERM_ACTION = new Tweaks.Action();
    static final Tweaks.Action CONFIG_ACTION = new Tweaks.Action();

    /** Target switch state while toggling (1 = turning on, 0 = turning off, -1 = idle). */
    static volatile int targetState = -1;

    private static final long POLL_ACTIVE_MS = 1000;
    private static final long POLL_IDLE_MS = 3000;

    private static final HotspotStats.Counter counter = new HotspotStats.Counter();
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());
    private static volatile Snapshot current = EMPTY;
    private static volatile String detectedSsid = "";
    private static volatile String detectedPass = "";
    private static volatile int detectedOpen = -1; // -1 unknown, 0 WPA, 1 open
    private static volatile long sessionStartedAtMs;
    private static volatile boolean wasEnabled;
    private static volatile long lastPageBoostMs;

    private static Thread watcher;
    private static volatile boolean watcherRunning;
    private static Context appCtx;
    // Preview/test hook (matching BlindSpot.test) for exercising the active floating button without BYD hardware
    private static volatile long testUntilMs;
    private static volatile long testTotalBytes;
    private static volatile long testTxBytes;
    private static volatile long testRxBytes;
    private static volatile long testRateBytesPerSec;

    private Hotspot() {}

    /** Preview hook: simulates an active hotspot for {@code seconds} (or clears immediately when {@code on} is false). */
    static void test(Context ctx, boolean on, int seconds) {
        final Context app = ctx.getApplicationContext();
        appCtx = app;
        if (!on) {
            testUntilMs = 0;
            counter.reset();
            sessionStartedAtMs = 0;
            wasEnabled = false;
            Snapshot s = current;
            current = new Snapshot(false, HotspotTool.AP_STATE_DISABLED, "", "",
                    s.ssid, s.password, s.open, 0, 0, 0, 0, 0, 0, false);
            syncOverlay();
            return;
        }
        testTotalBytes = 134_217_728L; // 128.0 MB
        testTxBytes = 117_440_512L;    // 112.0 MB
        testRxBytes = 16_777_216L;     // 16.0 MB
        testRateBytesPerSec = 1_887_437L; // 1.8 MB/s
        testUntilMs = System.currentTimeMillis() + Math.max(5, seconds) * 1000L;
        sessionStartedAtMs = System.currentTimeMillis();
        wasEnabled = true;
        publishTestSnapshot(app);
        ensureWatcher(app);
    }

    private static void publishTestSnapshot(Context ctx) {
        String ssid = Prefs.hotspotSsid(ctx);
        String pass = Prefs.hotspotPassword(ctx);
        boolean open = Prefs.hotspotOpen(ctx);
        if (ssid.isEmpty()) {
            ssid = "BYD-Atto3-Demo";
            pass = "12345678";
            open = false;
        }
        current = new Snapshot(true, HotspotTool.AP_STATE_ENABLED, "ap0", "192.168.43.1",
                ssid, pass, open, testTotalBytes, testTxBytes, testRxBytes, testRateBytesPerSec,
                2, sessionStartedAtMs, false);
        syncOverlay();
    }

    static Snapshot snapshot() {
        return current;
    }

    /** True when overlay drawing permission is granted (needed for the floating button). */
    static boolean canDrawOverlay(Context ctx) {
        return Settings.canDrawOverlays(ctx);
    }

    /** Command shown in the Tweaks Details sheet. */
    static String permissionCommand(Context ctx) {
        String pkg = ctx.getPackageName();
        return "appops set " + pkg + " SYSTEM_ALERT_WINDOW allow; appops set " + pkg + " WRITE_SETTINGS allow";
    }

    static String permissionCommandText(Context ctx) {
        return permissionCommand(ctx).replace("; ", "\n");
    }

    static String toolCommandText() {
        return "app_process /system/bin org.triprecorderng.HotspotTool start|stop";
    }

    /** Called by TweaksPage while visible so polling runs at 1s responsiveness even before turning on. */
    static void notePageVisible(Context ctx) {
        lastPageBoostMs = System.currentTimeMillis();
        ensureWatcher(ctx);
    }

    /** Ensures the background watcher is running; cheap to call from RecorderService.step(). */
    static synchronized void ensureWatcher(Context ctx) {
        appCtx = ctx.getApplicationContext();
        if (watcherRunning) return;
        watcherRunning = true;
        watcher = new Thread(new Runnable() {
            @Override public void run() {
                watchLoop();
            }
        }, "hotspot-watch");
        watcher.setDaemon(true);
        watcher.start();
    }

    static synchronized void shutdown() {
        watcherRunning = false;
        if (watcher != null) {
            watcher.interrupt();
            watcher = null;
        }
        mainHandler.post(new Runnable() {
            @Override public void run() {
                HotspotOverlay.hide();
            }
        });
    }

    /** Resets the shared-data counter to 0 for the current hotspot session. */
    static void resetUsage() {
        counter.reset();
        testTotalBytes = 0;
        testTxBytes = 0;
        testRxBytes = 0;
        sessionStartedAtMs = current.enabled ? System.currentTimeMillis() : 0;
        Snapshot s = current;
        current = new Snapshot(s.enabled, s.apState, s.iface, s.ip, s.ssid, s.password, s.open,
                0, 0, 0, 0, s.clients, sessionStartedAtMs, s.mobileFallback);
        syncOverlay();
    }

    /** Grants overlay + write_settings permissions through the car's network debugging. */
    static void allowPermissions(Context ctx) {
        final Context app = ctx.getApplicationContext();
        synchronized (Hotspot.class) {
            if (PERM_ACTION.state == Tweaks.Action.BUSY) return;
            PERM_ACTION.state = Tweaks.Action.BUSY;
            PERM_ACTION.detail = "";
        }
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                String when = hhmm();
                try {
                    AdbLoopback.Result r = new AdbLoopback(app).runShell(permissionCommand(app), 20_000);
                    if (r.status == AdbLoopback.Status.OK) {
                        PERM_ACTION.detail = "";
                        PERM_ACTION.state = Tweaks.Action.OK;
                        syncOverlay();
                    } else {
                        PERM_ACTION.detail = L.f("failed at %1$s: %2$s", when, statusWord(r));
                        PERM_ACTION.state = Tweaks.Action.FAILED;
                    }
                    Diag.log("hotspot permissions: " + r.status + " " + r.detail + " | " + r.output.trim());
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

    /** Turns Wi-Fi Hotspot ON or OFF asynchronously. Never blocks the caller. */
    static void setEnabled(Context ctx, final boolean on) {
        final Context app = ctx.getApplicationContext();
        if (!on && testUntilMs > 0) {
            ACTION.detail = "";
            ACTION.state = Tweaks.Action.IDLE;
            targetState = -1;
            test(app, false, 0);
            return;
        }
        ensureWatcher(app);
        synchronized (Hotspot.class) {
            if (ACTION.state == Tweaks.Action.BUSY) return;
            ACTION.state = Tweaks.Action.BUSY;
            ACTION.detail = "";
            targetState = on ? 1 : 0;
        }
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                String when = hhmm();
                try {
                    if (on && !current.enabled) {
                        counter.reset();
                        sessionStartedAtMs = System.currentTimeMillis();
                    }

                    // 1. Fast path: try direct in-process tethering when WRITE_SETTINGS is already granted
                    boolean done = false;
                    if (Settings.System.canWrite(app)) {
                        String err = on ? HotspotTool.startTethering(app, app.getPackageName())
                                : HotspotTool.stopTethering(app, app.getPackageName());
                        if (err == null) {
                            done = true;
                            Diag.log("hotspot " + (on ? "on" : "off") + " via direct tethering");
                        } else {
                            Diag.log("hotspot direct " + (on ? "on" : "off") + " fell back to shell: " + err);
                        }
                    }

                    // 2. Shell path via ADB loopback (also grants overlay + write_settings permissions automatically)
                    if (!done) {
                        String cmd = (on && (!Settings.canDrawOverlays(app) || !Settings.System.canWrite(app))
                                ? permissionCommand(app) + "; " : "")
                                + toolShellCommand(app, on ? "start" : "stop");
                        AdbLoopback.Result r = new AdbLoopback(app).runShell(cmd, 25_000);
                        String out = r.output == null ? "" : r.output;
                        parseToolOutput(out);
                        String word = lineValue(out, "result=");
                        if (r.status == AdbLoopback.Status.OK
                                && ("started".equals(word) || "stopped".equals(word) || "ok".equals(word))) {
                            done = true;
                        } else if (r.status != AdbLoopback.Status.OK) {
                            ACTION.detail = L.f("failed at %1$s: %2$s", when, statusWord(r));
                            ACTION.state = Tweaks.Action.FAILED;
                        } else {
                            ACTION.detail = L.f("failed at %1$s: %2$s", when,
                                    word.isEmpty() ? L.t("hotspot refused by system") : word);
                            ACTION.state = Tweaks.Action.FAILED;
                        }
                        Diag.log("hotspot shell " + (on ? "on" : "off") + ": " + r.status + " "
                                + r.detail + " | " + out.trim().replace('\n', ' '));
                    }

                    if (done) {
                        ACTION.detail = "";
                        ACTION.state = Tweaks.Action.IDLE;
                        if (!on) {
                            // Hide the floating button immediately once tethering stops, before waiting for the next poll
                            counter.reset();
                            sessionStartedAtMs = 0;
                            wasEnabled = false;
                            Snapshot s = current;
                            current = new Snapshot(false, HotspotTool.AP_STATE_DISABLED, "", "",
                                    s.ssid, s.password, s.open, 0, 0, 0, 0, 0, 0, false);
                            syncOverlay();
                        }
                        // Poll immediately so IP, SSID and floating button stay in sync
                        pollOnce(app, null);
                    }
                } catch (Throwable e) {
                    ACTION.detail = L.f("failed at %s", when);
                    ACTION.state = Tweaks.Action.FAILED;
                    Diag.log("hotspot toggle failed", e);
                } finally {
                    targetState = -1;
                }
            }
        }, "hotspot-toggle");
        t.setDaemon(true);
        t.start();
    }

    /**
     * Saves SSID and password locally (used for QR code right away) and attempts to apply them to the car's
     * SoftAP configuration through the shell helper.
     */
    static void saveCredentials(Context ctx, final String ssid, final String pass, final boolean open) {
        final Context app = ctx.getApplicationContext();
        final String cleanSsid = ssid == null ? "" : ssid.trim();
        final String cleanPass = open || pass == null ? "" : pass;
        Prefs.setHotspotCredentials(app, cleanSsid, cleanPass, open);
        // Update snapshot immediately so the QR reflects the user's values right away
        Snapshot s = current;
        current = new Snapshot(s.enabled, s.apState, s.iface, s.ip, cleanSsid, cleanPass, open,
                s.totalBytes, s.txBytes, s.rxBytes, s.rateBytesPerSec, s.clients, s.startedAtMs, s.mobileFallback);
        syncOverlay();

        if (!Prefs.linkEnabled(app) || cleanSsid.isEmpty()) return;
        synchronized (Hotspot.class) {
            if (CONFIG_ACTION.state == Tweaks.Action.BUSY) return;
            CONFIG_ACTION.state = Tweaks.Action.BUSY;
            CONFIG_ACTION.detail = "";
        }
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    String cmd = toolShellCommand(app, "set", cleanSsid, cleanPass);
                    AdbLoopback.Result r = new AdbLoopback(app).runShell(cmd, 20_000);
                    String word = r.status == AdbLoopback.Status.OK ? lineValue(r.output, "result=") : "";
                    if ("saved".equals(word)) {
                        detectedSsid = cleanSsid;
                        detectedPass = cleanPass;
                        detectedOpen = open ? 1 : 0;
                        CONFIG_ACTION.detail = "";
                        CONFIG_ACTION.state = Tweaks.Action.OK;
                    } else {
                        CONFIG_ACTION.detail = word;
                        CONFIG_ACTION.state = Tweaks.Action.FAILED;
                    }
                    Diag.log("hotspot set config: " + r.status + " | " + (r.output == null ? "" : r.output.trim()));
                } catch (Throwable e) {
                    CONFIG_ACTION.state = Tweaks.Action.FAILED;
                    Diag.log("hotspot set config failed", e);
                }
            }
        }, "hotspot-config");
        t.setDaemon(true);
        t.start();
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

    private static void parseToolOutput(String out) {
        if (out == null) return;
        String ssid = lineValue(out, "ssid=");
        String pass = lineValue(out, "pass=");
        String open = lineValue(out, "open=");
        if (!ssid.isEmpty()) detectedSsid = ssid;
        if (!pass.isEmpty() || "1".equals(open)) detectedPass = pass;
        if ("1".equals(open)) detectedOpen = 1;
        else if ("0".equals(open)) detectedOpen = 0;
    }

    // ---- background watcher -----------------------------------------------------------------------------
    private static void watchLoop() {
        HelperLink link = null;
        while (watcherRunning) {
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
                    pollOnce(ctx, link);
                }
                boolean fast = current.enabled || targetState >= 0
                        || (System.currentTimeMillis() - lastPageBoostMs < 5000);
                Thread.sleep(fast ? POLL_ACTIVE_MS : POLL_IDLE_MS);
            } catch (InterruptedException e) {
                break;
            } catch (Throwable t) {
                Diag.log("hotspot watcher error", t);
                try {
                    Thread.sleep(POLL_IDLE_MS);
                } catch (InterruptedException e) {
                    break;
                }
            }
        }
        if (link != null) link.close();
    }

    private static void pollOnce(Context ctx, HelperLink link) {
        long testEnd = testUntilMs;
        if (testEnd > 0) {
            if (System.currentTimeMillis() < testEnd) {
                testTxBytes += 1_572_864L; // ~1.5 MB/s down to clients
                testRxBytes += 314_573L;   // ~0.3 MB/s up from clients
                testTotalBytes = testTxBytes + testRxBytes;
                publishTestSnapshot(ctx);
                return;
            }
            testUntilMs = 0;
        }
        int apState = -1;
        String iface = "";
        String ip = "";
        long rawTx = -1;
        long rawRx = -1;
        int clients = 0;
        boolean mobileFallback = false;

        // 1. Prefer the shell helper when connected (reads /proc/net/dev, /proc/net/arp, SoftAP config cleanly)
        String hLine = link != null && link.connected() ? link.hotspot() : null;
        if (hLine != null) {
            String[] p = hLine.split(" ");
            if (p.length >= 10 && "h1".equals(p[0])) {
                apState = parseInt(p[1], -1);
                iface = "-".equals(p[2]) ? "" : p[2];
                ip = "-".equals(p[3]) ? "" : p[3];
                rawTx = parseLong(p[4], -1);
                rawRx = parseLong(p[5], -1);
                clients = Math.max(0, parseInt(p[6], 0));
                int openFlag = parseInt(p[7], -1);
                String s = decodeB64(p[8]);
                String pw = decodeB64(p[9]);
                if (!s.isEmpty()) detectedSsid = s;
                if (!pw.isEmpty() || openFlag == 1) detectedPass = pw;
                if (openFlag == 0 || openFlag == 1) detectedOpen = openFlag;
            }
        }

        // 2. Local fallbacks when helper did not supply a field
        if (apState < 0) apState = HotspotTool.readApState(ctx);
        if (iface.isEmpty() || ip.isEmpty()) {
            String[] localIf = findHotspotInterface();
            if (iface.isEmpty()) iface = localIf[0];
            if (ip.isEmpty()) ip = localIf[1];
        }
        boolean enabled = apState == HotspotTool.AP_STATE_ENABLED
                || apState == HotspotTool.AP_STATE_ENABLING
                || (apState < 0 && !iface.isEmpty() && !ip.isEmpty());

        if (enabled && (rawTx < 0 || rawRx < 0) && !iface.isEmpty()) {
            long[] bytes = readInterfaceBytes(iface);
            if (bytes != null) {
                rawRx = bytes[0];
                rawTx = bytes[1];
            }
        }
        if (enabled && clients == 0 && !iface.isEmpty()) {
            clients = readArpClients(iface);
        }
        if (enabled && (rawTx < 0 || rawRx < 0)) {
            long mTx = TrafficStats.getMobileTxBytes();
            long mRx = TrafficStats.getMobileRxBytes();
            if (mTx >= 0 && mRx >= 0) {
                rawTx = mTx;
                rawRx = mRx;
                mobileFallback = true;
            }
        }

        if (detectedSsid.isEmpty()) {
            String[] cfg = HotspotTool.readApConfig(ctx);
            if (cfg != null) {
                if (!cfg[0].isEmpty()) detectedSsid = cfg[0];
                if (!cfg[1].isEmpty() || "1".equals(cfg[2])) detectedPass = cfg[1];
                detectedOpen = "1".equals(cfg[2]) ? 1 : 0;
            }
        }

        long now = System.currentTimeMillis();
        if (enabled) {
            if (!wasEnabled) {
                counter.reset();
                sessionStartedAtMs = now;
            }
            if (rawTx >= 0 && rawRx >= 0) {
                String source = mobileFallback ? "mobile" : ("if:" + iface);
                counter.sample(source, rawTx, rawRx, now);
            }
        } else if (wasEnabled) {
            counter.reset();
            sessionStartedAtMs = 0;
        }
        wasEnabled = enabled;

        // Combine user-saved credentials with system-detected ones
        String prefSsid = Prefs.hotspotSsid(ctx);
        String prefPass = Prefs.hotspotPassword(ctx);
        boolean prefOpen = Prefs.hotspotOpen(ctx);
        String finalSsid = !detectedSsid.isEmpty() ? detectedSsid : prefSsid;
        String finalPass = !detectedPass.isEmpty() ? detectedPass : prefPass;
        boolean finalOpen = detectedOpen >= 0 ? (detectedOpen == 1) : prefOpen;
        if (!prefSsid.isEmpty() && detectedSsid.isEmpty()) {
            finalSsid = prefSsid;
            finalPass = prefPass;
            finalOpen = prefOpen;
        } else if (!prefPass.isEmpty() && detectedPass.isEmpty() && !finalOpen) {
            finalPass = prefPass;
        }

        current = new Snapshot(enabled, apState, enabled ? iface : "", enabled ? ip : "",
                finalSsid, finalPass, finalOpen,
                counter.totalBytes(), counter.txBytes(), counter.rxBytes(), counter.rateBytesPerSec(),
                enabled ? clients : 0, sessionStartedAtMs, mobileFallback);
        syncOverlay();
    }

    static void syncOverlay() {
        final Context ctx = appCtx;
        if (ctx == null) return;
        mainHandler.post(new Runnable() {
            @Override public void run() {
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
