package org.triprecorderng;

import android.content.Context;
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
        final boolean credentialsConfirmed;
        final long totalBytes;
        final long txBytes;
        final long rxBytes;
        final long rateBytesPerSec;
        final int clients;
        final long startedAtMs;
        final boolean mobileFallback;

        Snapshot(boolean enabled, int apState, String iface, String ip, String ssid, String password,
                 boolean open, boolean credentialsConfirmed, long totalBytes, long txBytes, long rxBytes,
                 long rateBytesPerSec, int clients, long startedAtMs, boolean mobileFallback) {
            this.enabled = enabled;
            this.apState = apState;
            this.iface = iface;
            this.ip = ip;
            this.ssid = ssid;
            this.password = password;
            this.open = open;
            this.credentialsConfirmed = credentialsConfirmed;
            this.totalBytes = totalBytes;
            this.txBytes = txBytes;
            this.rxBytes = rxBytes;
            this.rateBytesPerSec = rateBytesPerSec;
            this.clients = clients;
            this.startedAtMs = startedAtMs;
            this.mobileFallback = mobileFallback;
        }
    }

    static final Snapshot EMPTY = new Snapshot(false, -1, "", "", "", "", false, false, 0, 0, 0, 0, 0, 0, false);

    static final Tweaks.Action ACTION = new Tweaks.Action();
    static final Tweaks.Action PERM_ACTION = new Tweaks.Action();
    static final Tweaks.Action CONFIG_ACTION = new Tweaks.Action();

    /** Target switch state while toggling (1 = turning on, 0 = turning off, -1 = idle). */
    static volatile int targetState = -1;

    private static final long POLL_ACTIVE_MS = 1000;
    private static final long POLL_IDLE_MS = 3000;

    private static final Object STATE_LOCK = new Object();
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
    private static volatile int serviceGen;
    private static Context appCtx;

    private Hotspot() {}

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

    /** Ensures the background watcher is running; cheap to call from RecorderService.step(). */
    static synchronized void ensureWatcher(Context ctx) {
        appCtx = ctx.getApplicationContext();
        if (watcherRunning) return;
        final int myGen = ++serviceGen;
        watcherRunning = true;
        watcher = new Thread(new Runnable() {
            @Override public void run() {
                watchLoop(myGen);
            }
        }, "hotspot-watch");
        watcher.setDaemon(true);
        watcher.start();
    }

    static synchronized void shutdown() {
        serviceGen++;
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
        synchronized (STATE_LOCK) {
            counter.reset();
            sessionStartedAtMs = current.enabled ? SystemClock.elapsedRealtime() : 0;
            Snapshot s = current;
            current = new Snapshot(s.enabled, s.apState, s.iface, s.ip, s.ssid, s.password, s.open,
                    s.credentialsConfirmed, 0, 0, 0, 0, s.clients, sessionStartedAtMs, s.mobileFallback);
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

    /** Turns Wi-Fi Hotspot ON or OFF asynchronously. Keeps BUSY until terminal readback settles. */
    static void setEnabled(Context ctx, final boolean on) {
        final Context app = ctx.getApplicationContext();
        ensureWatcher(app);
        final int myGen;
        synchronized (STATE_LOCK) {
            if (ACTION.state == Tweaks.Action.BUSY) return;
            ACTION.state = Tweaks.Action.BUSY;
            ACTION.detail = "";
            targetState = on ? 1 : 0;
            myGen = serviceGen;
        }
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                String when = hhmm();
                try {
                    if (on && !current.enabled) {
                        counter.reset();
                        sessionStartedAtMs = SystemClock.elapsedRealtime();
                    }

                    // 1. Fast path: try direct in-process tethering when WRITE_SETTINGS is already granted
                    boolean done = false;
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
                            ACTION.detail = L.f("failed at %1$s: %2$s", when, statusWord(r));
                            ACTION.state = Tweaks.Action.FAILED;
                        } else {
                            ACTION.detail = L.f("failed at %1$s: %2$s", when,
                                    word.isEmpty() ? L.t("hotspot refused by system") : word);
                            ACTION.state = Tweaks.Action.FAILED;
                        }
                        // Sanitize child output so secrets can never enter diagnostics
                        Diag.log("hotspot shell " + (on ? "on" : "off") + ": " + r.status
                                + " | " + HotspotStats.sanitizeToolLog(r.output));
                    }

                    // Poll readback while still BUSY so targetState and snapshot settle cleanly together
                    if (myGen == serviceGen) {
                        pollOnce(app, null, myGen);
                    }
                    if (done) {
                        ACTION.detail = "";
                        ACTION.state = Tweaks.Action.IDLE;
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
     * Validates and saves SSID and explicit security mode locally, then applies to SoftAP via shell helper
     * when the vehicle data link is enabled. Never infers open mode from a blank password, and never logs secrets.
     */
    static String saveCredentials(Context ctx, final String ssid, final String pass, final boolean open) {
        String validErr = HotspotStats.validateCredentials(ssid, pass, open);
        if (validErr != null) return validErr;

        final Context app = ctx.getApplicationContext();
        final String cleanSsid = ssid.trim();
        final String cleanPass = open ? "" : pass;
        Prefs.setHotspotCredentials(app, cleanSsid, cleanPass, open);

        if (!Prefs.linkEnabled(app)) {
            synchronized (STATE_LOCK) {
                Snapshot s = current;
                boolean matchesDetected = detectedSsid.isEmpty() || detectedSsid.equals(cleanSsid);
                if (matchesDetected) {
                    current = new Snapshot(s.enabled, s.apState, s.iface, s.ip, cleanSsid, cleanPass, open,
                            false, s.totalBytes, s.txBytes, s.rxBytes, s.rateBytesPerSec,
                            s.clients, s.startedAtMs, s.mobileFallback);
                }
                CONFIG_ACTION.state = Tweaks.Action.IDLE;
                CONFIG_ACTION.detail = "";
            }
            syncOverlay();
            return null;
        }

        final int myGen;
        synchronized (STATE_LOCK) {
            if (CONFIG_ACTION.state == Tweaks.Action.BUSY) return "busy";
            CONFIG_ACTION.state = Tweaks.Action.BUSY;
            CONFIG_ACTION.detail = "";
            myGen = serviceGen;
        }
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                String when = hhmm();
                try {
                    String mode = open ? "open" : "wpa";
                    String cmd = open
                            ? toolShellCommand(app, "set", cleanSsid, mode)
                            : toolShellCommand(app, "set", cleanSsid, mode, cleanPass);
                    AdbLoopback.Result r = new AdbLoopback(app).runShell(cmd, 20_000);
                    String word = r.status == AdbLoopback.Status.OK ? lineValue(r.output, "result=") : "";
                    if ("saved".equals(word)) {
                        synchronized (STATE_LOCK) {
                            detectedSsid = cleanSsid;
                            detectedPass = cleanPass;
                            detectedOpen = open ? 1 : 0;
                            CONFIG_ACTION.detail = "";
                            CONFIG_ACTION.state = Tweaks.Action.OK;
                        }
                        if (myGen == serviceGen) {
                            pollOnce(app, null, myGen);
                        }
                    } else {
                        String reason = r.status != AdbLoopback.Status.OK ? statusWord(r)
                                : word.isEmpty() ? L.t("rejected") : word;
                        CONFIG_ACTION.detail = L.f("failed at %1$s: %2$s", when, reason);
                        CONFIG_ACTION.state = Tweaks.Action.FAILED;
                    }
                    // Never log raw shell output or credentials
                    Diag.log("hotspot set config: " + r.status + " mode=" + mode
                            + " | " + HotspotStats.sanitizeToolLog(r.output));
                } catch (Throwable e) {
                    CONFIG_ACTION.detail = L.f("failed at %s", when);
                    CONFIG_ACTION.state = Tweaks.Action.FAILED;
                    Diag.log("hotspot set config failed", e);
                }
            }
        }, "hotspot-config");
        t.setDaemon(true);
        t.start();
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

    // ---- background watcher -----------------------------------------------------------------------------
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
                    pollOnce(ctx, link, myGen);
                }
                boolean fast = current.enabled || targetState >= 0
                        || (SystemClock.elapsedRealtime() - lastPageBoostMs < 5000);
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

    private static void pollOnce(Context ctx, HelperLink link, int expectedGen) {
        if (expectedGen != serviceGen) return;

        int apState = -1;
        String iface = "";
        String ip = "";
        long rawTx = -1;
        long rawRx = -1;
        int clients = 0;
        boolean mobileFallback = false;

        // 1. Prefer the shell helper when connected (strictly parsed h1 wire format)
        String hLine = link != null && link.connected() ? link.hotspot() : null;
        String[] p = HotspotStats.parseH1(hLine);
        if (p != null) {
            apState = parseInt(p[1], -1);
            iface = "-".equals(p[2]) ? "" : p[2];
            ip = "-".equals(p[3]) ? "" : p[3];
            rawTx = parseLong(p[4], -1);
            rawRx = parseLong(p[5], -1);
            clients = Math.max(0, parseInt(p[6], 0));
            int openFlag = parseInt(p[7], -1);
            String s = decodeB64(p[8]);
            String pw = decodeB64(p[9]);
            synchronized (STATE_LOCK) {
                if (!s.isEmpty()) {
                    // Update detected tuple atomically so SSID and passphrase never cross-mix
                    detectedSsid = s;
                    detectedOpen = openFlag;
                    detectedPass = openFlag == 1 ? "" : pw;
                }
            }
        }

        // 2. Local fallbacks when helper did not supply AP state or local config
        if (apState < 0) apState = HotspotTool.readApState(ctx);
        // Only treat hotspot as active when OS explicitly confirms AP_STATE_ENABLED (never infer from client Wi-Fi)
        boolean enabled = apState == HotspotTool.AP_STATE_ENABLED;

        if (enabled && (iface.isEmpty() || ip.isEmpty())) {
            String[] localIf = findHotspotInterface();
            if (iface.isEmpty()) iface = localIf[0];
            if (ip.isEmpty()) ip = localIf[1];
        }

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

        // Refresh local AP config when helper didn't supply one
        if (p == null) {
            String[] cfg = HotspotTool.readApConfig(ctx);
            if (cfg != null && !cfg[0].isEmpty()) {
                synchronized (STATE_LOCK) {
                    detectedSsid = cfg[0];
                    detectedOpen = "1".equals(cfg[2]) ? 1 : 0;
                    detectedPass = detectedOpen == 1 ? "" : cfg[1];
                }
            }
        }

        long monoNow = SystemClock.elapsedRealtime();
        synchronized (STATE_LOCK) {
            if (expectedGen != serviceGen) return;

            if (enabled) {
                if (!wasEnabled) {
                    counter.reset();
                    sessionStartedAtMs = monoNow;
                }
                if (rawTx >= 0 && rawRx >= 0) {
                    String source = mobileFallback ? "mobile" : ("if:" + iface);
                    counter.sample(source, rawTx, rawRx, monoNow);
                }
            } else if (wasEnabled) {
                counter.reset();
                sessionStartedAtMs = 0;
            }
            wasEnabled = enabled;

            long[] stats = counter.snapshot(monoNow);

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
                    // Same SSID saved locally; passphrase unreadable from OS, use matching saved secret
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

            current = new Snapshot(enabled, apState, enabled ? iface : "", enabled ? ip : "",
                    finalSsid, finalPass, finalOpen, confirmed,
                    stats[0], stats[1], stats[2], stats[3],
                    enabled ? clients : 0, sessionStartedAtMs, enabled && mobileFallback);
        }
        syncOverlay();
    }

    static void syncOverlay() {
        final Context ctx = appCtx;
        if (ctx == null) return;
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
