package org.triprecorderng;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Looper;
import android.os.ResultReceiver;
import android.os.SystemClock;
import android.util.Base64;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.BitSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Runs as the shell user (started through ADB with app_process, like AvasTool) to toggle Wi-Fi tethering
 * (hotspot sharing the car's SIM internet) and read or update the hotspot SSID and password.
 *
 * Arguments:
 *   start                      - starts Wi-Fi tethering (TETHERING_WIFI = 0)
 *   stop                       - stops Wi-Fi tethering
 *   status                     - prints state only (never secrets)
 *   set <ssid> <open|wpa> [pw] - updates SoftAP SSID and security mode
 *   set-stdin                  - reads "<open|wpa> <ssidB64> <passB64>" from stdin (keeps secrets out of argv)
 *
 * Prints only "result=<ok|started|stopped|saved|failed:...>" and "state=<int>".
 */
public final class HotspotTool {
    static final int AP_STATE_DISABLING = 10;
    static final int AP_STATE_DISABLED = 11;
    static final int AP_STATE_ENABLING = 12;
    static final int AP_STATE_ENABLED = 13;
    static final int AP_STATE_FAILED = 14;
    private static final int TETHERING_WIFI = 0;

    private HotspotTool() {}

    public static void main(String[] args) {
        String cmd = args.length > 0 ? args[0] : "status";
        try {
            HiddenApi.exempt();
            Looper.prepareMainLooper();
            Context ctx = shellContext();
            String callingPkg = ctx.getPackageName();

            if ("start".equals(cmd)) {
                String err = startTethering(ctx, callingPkg);
                if (err == null) {
                    waitApState(ctx, AP_STATE_ENABLED, 7000);
                    int st = readApState(ctx);
                    if (st == AP_STATE_ENABLED) {
                        System.out.println("result=started");
                    } else {
                        System.out.println("result=failed:state_" + st);
                    }
                } else {
                    System.out.println("result=failed:" + err);
                }
            } else if ("stop".equals(cmd)) {
                String err = stopTethering(ctx, callingPkg);
                if (err == null) {
                    waitApState(ctx, AP_STATE_DISABLED, 6000);
                    int st = readApState(ctx);
                    if (st == AP_STATE_DISABLED) {
                        System.out.println("result=stopped");
                    } else {
                        System.out.println("result=failed:state_" + st);
                    }
                } else {
                    System.out.println("result=failed:" + err);
                }
            } else if ("set-stdin".equals(cmd)) {
                // Signal readiness so the caller writes credentials only after echo is disabled
                System.out.println("ready=1");
                System.out.flush();
                String line = readBoundedStdinLine(1024);
                String[] parts = line != null ? line.trim().split(" ", -1) : null;
                if (parts == null || parts.length != 3
                        || (!"open".equals(parts[0]) && !"wpa".equals(parts[0]))) {
                    System.out.println("result=failed:invalid_stdin_payload");
                } else {
                    boolean open = "open".equals(parts[0]);
                    String ssid = decodeB64(parts[1]);
                    String pass = open ? "" : decodeB64(parts[2]);
                    String err = setApConfig(ctx, ssid, open, pass);
                    System.out.println(err == null ? "result=saved" : "result=failed:" + err);
                }
            } else if ("set".equals(cmd)) {
                // Explicit security mode required: set <ssid> <open|wpa> [pass]
                String ssid = args.length > 1 ? args[1] : "";
                String mode = args.length > 2 ? args[2] : "";
                String pass = args.length > 3 ? args[3] : "";
                if (!"open".equals(mode) && !"wpa".equals(mode)) {
                    System.out.println("result=failed:invalid_security_mode");
                } else {
                    boolean open = "open".equals(mode);
                    String err = setApConfig(ctx, ssid, open, pass);
                    System.out.println(err == null ? "result=saved" : "result=failed:" + err);
                }
            } else {
                System.out.println("result=ok");
            }
            // Never print passphrases or secrets to stdout (prevents accidental capture in diagnostics)
            System.out.println("state=" + readApState(ctx));
        } catch (Throwable t) {
            Throwable x = t.getCause() != null ? t.getCause() : t;
            System.out.println("result=failed:" + x.getClass().getSimpleName());
        }
        System.out.flush();
        System.exit(0);
    }

    /** Creates a Context whose package name is com.android.shell to match uid 2000 AppOps checks. */
    private static Context shellContext() throws Exception {
        Class<?> at = Class.forName("android.app.ActivityThread");
        Object thread = at.getMethod("systemMain").invoke(null);
        Context sys = (Context) at.getMethod("getSystemContext").invoke(thread);
        try {
            return sys.createPackageContext("com.android.shell", 0);
        } catch (Throwable ignored) {
            return sys;
        }
    }

    private static String readBoundedStdinLine(int maxChars) throws Exception {
        BufferedReader r = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        int ch;
        while ((ch = r.read()) != -1) {
            if (ch == '\n') break;
            if (ch == '\r') continue;
            if (sb.length() >= maxChars) return null;
            sb.append((char) ch);
        }
        return sb.toString();
    }

    private static String decodeB64(String s) {
        if (s == null || s.isEmpty() || "-".equals(s)) return "";
        try {
            return new String(Base64.decode(s, Base64.DEFAULT), StandardCharsets.UTF_8);
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static void waitApState(Context ctx, int want, long timeoutMs) {
        long deadline = SystemClock.elapsedRealtime() + timeoutMs;
        while (SystemClock.elapsedRealtime() < deadline) {
            if (readApState(ctx) == want) return;
            try {
                Thread.sleep(250);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    private static WifiManager wifiManager(Context ctx) {
        if (ctx == null) return null;
        // Use the caller's own context first: in the shell process this is the com.android.shell package
        // context. getApplicationContext() can resolve to the "android" system package, whose name does not
        // belong to uid 2000, so WifiService rejects setSoftApConfiguration/setWifiApConfiguration with
        // SecurityException (package/uid mismatch).
        Object svc = ctx.getSystemService(Context.WIFI_SERVICE);
        if (svc == null) {
            Context app = ctx.getApplicationContext();
            if (app != null) svc = app.getSystemService(Context.WIFI_SERVICE);
        }
        return (WifiManager) svc;
    }

    /** Reads WifiManager.getWifiApState() (10..14), or -1 if unavailable. Safe to call in-process too. */
    static int readApState(Context ctx) {
        try {
            HiddenApi.exempt();
            WifiManager wm = wifiManager(ctx);
            if (wm == null) return -1;
            Method m = wm.getClass().getMethod("getWifiApState");
            return ((Number) m.invoke(wm)).intValue();
        } catch (Throwable t) {
            return -1;
        }
    }

    private static volatile boolean sysPropsUnavailable;

    /**
     * Reads the current SoftAP {ssid, passphrase, open("1", "0", or "-1" unknown)}, or null when unavailable.
     * Tries Android 11+ getSoftApConfiguration(), then Android 10 getWifiApConfiguration(), then the OEM
     * properties persist.sys.ap.ssid / persist.sys.ap.password (readable by shell UID 2000 on BYD DiLink
     * firmware where WifiManager getters require signature|privileged OVERRIDE_WIFI_CONFIG).
     */
    static String[] readApConfig(Context ctx) {
        try {
            HiddenApi.exempt();
            WifiManager wm = wifiManager(ctx);
            if (wm != null) {
                if (Build.VERSION.SDK_INT >= 30) {
                    try {
                        Object cfg = wm.getClass().getMethod("getSoftApConfiguration").invoke(wm);
                        if (cfg != null) {
                            String ssid = HotspotStats.cleanApValue(
                                    (String) cfg.getClass().getMethod("getSsid").invoke(cfg));
                            String pass = HotspotStats.cleanApValue(
                                    (String) cfg.getClass().getMethod("getPassphrase").invoke(cfg));
                            int sec = ((Number) cfg.getClass().getMethod("getSecurityType").invoke(cfg)).intValue();
                            if (!ssid.isEmpty()) {
                                if (sec != 0 && pass.isEmpty()) {
                                    pass = HotspotStats.cleanApValue(readProp("persist.sys.ap.password"));
                                }
                                return new String[]{ssid, sec == 0 ? "" : pass, sec == 0 ? "1" : "0"};
                            }
                        }
                    } catch (Throwable ignored) {
                        // fall back to legacy WifiConfiguration
                    }
                }

                try {
                    Object wc = wm.getClass().getMethod("getWifiApConfiguration").invoke(wm);
                    if (wc != null) {
                        String ssid = HotspotStats.cleanApValue((String) wc.getClass().getField("SSID").get(wc));
                        String pass = HotspotStats.cleanApValue((String) wc.getClass().getField("preSharedKey").get(wc));
                        BitSet km = (BitSet) wc.getClass().getField("allowedKeyManagement").get(wc);
                        boolean open = pass.isEmpty() && (km == null || km.get(0) || km.isEmpty());
                        if (!ssid.isEmpty()) {
                            if (!open && pass.isEmpty()) {
                                pass = HotspotStats.cleanApValue(readProp("persist.sys.ap.password"));
                            }
                            return new String[]{ssid, open ? "" : pass, open ? "1" : "0"};
                        }
                    }
                } catch (Throwable ignored) {
                    // Expected without OVERRIDE_WIFI_CONFIG; fall through to OEM properties
                }
            }
        } catch (Throwable ignored) {
            // fall through to OEM properties
        }

        // BYD DiLink 3.0 stores the live SoftAP credentials in persist.sys.ap.* properties
        return HotspotStats.normalizePropApConfig(
                readProp("persist.sys.ap.ssid"),
                readProp("persist.sys.ap.password"));
    }

    /** Reads a system property via SystemProperties, falling back to /system/bin/getprop only if unavailable. */
    private static String readProp(String key) {
        if (!sysPropsUnavailable) {
            try {
                Class<?> sp = Class.forName("android.os.SystemProperties");
                String v = (String) sp.getMethod("get", String.class, String.class).invoke(null, key, "");
                return v == null ? "" : v.trim();
            } catch (Throwable ignored) {
                sysPropsUnavailable = true;
            }
        }
        Process p = null;
        try {
            p = new ProcessBuilder("/system/bin/getprop", key).redirectErrorStream(true).start();
            final java.io.InputStream is = p.getInputStream();
            final StringBuilder sb = new StringBuilder();
            Thread drainer = new Thread(new Runnable() {
                @Override public void run() {
                    try {
                        BufferedReader r = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
                        String line = r.readLine();
                        if (line != null) sb.append(line.trim());
                        while (r.readLine() != null) { /* drain */ }
                    } catch (Throwable ignored) {
                        // ignore read failure
                    }
                }
            }, "hotspot-getprop");
            drainer.setDaemon(true);
            drainer.start();
            if (!p.waitFor(2, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return "";
            }
            drainer.join(200);
            return sb.toString();
        } catch (Throwable ignored) {
            return "";
        } finally {
            if (p != null) p.destroy();
        }
    }

    static String stripQuotes(String s) {
        if (s == null) return "";
        if (s.length() >= 2 && s.charAt(0) == '"' && s.charAt(s.length() - 1) == '"') {
            return s.substring(1, s.length() - 1);
        }
        return s;
    }

    /** Updates SoftAP SSID and explicit security mode/passphrase. Never infers open mode from a blank password. */
    static String setApConfig(Context ctx, String ssid, boolean open, String pass) {
        String validErr = HotspotStats.validateCredentials(ssid, pass, open);
        if (validErr != null) return validErr;
        String cleanSsid = ssid.trim();
        String cleanPass = open ? "" : pass;
        try {
            HiddenApi.exempt();
            WifiManager wm = wifiManager(ctx);
            if (wm == null) return "no_wifi_manager";

            if (Build.VERSION.SDK_INT >= 30) {
                try {
                    Class<?> bCls = Class.forName("android.net.wifi.SoftApConfiguration$Builder");
                    Object b = bCls.getConstructor().newInstance();
                    bCls.getMethod("setSsid", String.class).invoke(b, cleanSsid);
                    if (open) {
                        bCls.getMethod("setPassphrase", String.class, int.class).invoke(b, null, 0);
                    } else {
                        bCls.getMethod("setPassphrase", String.class, int.class).invoke(b, cleanPass, 1);
                    }
                    Object cfg = bCls.getMethod("build").invoke(b);
                    boolean ok = (Boolean) wm.getClass().getMethod("setSoftApConfiguration", cfg.getClass())
                            .invoke(wm, cfg);
                    if (ok) return null;
                } catch (Throwable ignored) {
                    // fall back to Android 10 WifiConfiguration
                }
            }

            Class<?> wcCls = Class.forName("android.net.wifi.WifiConfiguration");
            Object wc = wcCls.getConstructor().newInstance();
            wcCls.getField("SSID").set(wc, cleanSsid);
            BitSet km = (BitSet) wcCls.getField("allowedKeyManagement").get(wc);
            km.clear();
            if (open) {
                km.set(0); // KeyMgmt.NONE
            } else {
                wcCls.getField("preSharedKey").set(wc, cleanPass);
                km.set(4); // KeyMgmt.WPA2_PSK
            }
            boolean ok = (Boolean) wm.getClass().getMethod("setWifiApConfiguration", wcCls).invoke(wm, wc);
            return ok ? null : "rejected";
        } catch (Throwable t) {
            Throwable x = t.getCause() != null ? t.getCause() : t;
            // On Android 10 / BYD DiLink 3.0, setWifiApConfiguration requires signature|privileged
            // OVERRIDE_WIFI_CONFIG, which neither app UID nor shell UID 2000 holds.
            if (x instanceof SecurityException) return "vehicle_locked";
            return x.getClass().getSimpleName();
        }
    }

    /**
     * Starts Wi-Fi tethering (SoftAP + SIM internet NAT/DHCP). Returns null on confirmed tethering start,
     * or a classified error word. Never masks an explicit permission/tethering refusal by falling back to
     * Wi-Fi-only SoftAP (which cannot provide DHCP/NAT internet sharing).
     */
    static String startTethering(Context ctx, String callingPkg) {
        HiddenApi.exempt();
        String firstErr = null;

        // 1. Android 11+ (API 30+): TetheringManager.startTethering
        if (Build.VERSION.SDK_INT >= 30) {
            String err = startViaTetheringManager(ctx);
            if (err == null) return null;
            if (HotspotStats.isTetheringRefusal(err)) return err;
            firstErr = err;
        }

        // 2. Android 10 (API 29) & fallback: IConnectivityManager.startTethering(TETHERING_WIFI, receiver, false, pkg)
        String err = startViaConnectivityService(ctx, callingPkg);
        if (err == null) return null;
        if (HotspotStats.isTetheringRefusal(err)) return err;
        if (firstErr == null) firstErr = err;

        // 3. Only when tethering services are completely unavailable on the ROM, try tethered hotspot wrapper
        err = startViaWifiManager(ctx);
        if (err == null) return null;
        return firstErr != null ? firstErr : err;
    }

    /** Stops Wi-Fi tethering. Returns null on success, or an error word. */
    static String stopTethering(Context ctx, String callingPkg) {
        HiddenApi.exempt();
        String lastErr = "unsupported";

        if (Build.VERSION.SDK_INT >= 30) {
            try {
                Object tm = ctx.getSystemService("tethering");
                if (tm != null) {
                    tm.getClass().getMethod("stopTethering", int.class).invoke(tm, TETHERING_WIFI);
                    return null;
                }
            } catch (Throwable t) {
                Throwable x = t.getCause() != null ? t.getCause() : t;
                lastErr = x.getClass().getSimpleName();
            }
        }

        // Android 10 IConnectivityManager (reflect on declared interface, not non-public Stub$Proxy)
        ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm != null) {
            try {
                Object svc = getConnectivityService(cm);
                if (svc != null) {
                    Class<?> iface = connectivityInterface(svc);
                    Method m;
                    try {
                        m = iface.getMethod("stopTethering", int.class, String.class);
                        m.setAccessible(true);
                        m.invoke(svc, TETHERING_WIFI, callingPkg);
                        return null;
                    } catch (NoSuchMethodException ignored) {
                        m = iface.getMethod("stopTethering", int.class);
                        m.setAccessible(true);
                        m.invoke(svc, TETHERING_WIFI);
                        return null;
                    }
                }
            } catch (Throwable t) {
                Throwable x = t.getCause() != null ? t.getCause() : t;
                lastErr = x.getClass().getSimpleName();
            }
            // Fall through to ConnectivityManager wrapper even if direct proxy call threw
            try {
                Method m = ConnectivityManager.class.getMethod("stopTethering", int.class);
                m.setAccessible(true);
                m.invoke(cm, TETHERING_WIFI);
                return null;
            } catch (Throwable t) {
                Throwable x = t.getCause() != null ? t.getCause() : t;
                lastErr = x.getClass().getSimpleName();
            }
        }

        // Fallback WifiManager.stopSoftAp()
        try {
            WifiManager wm = (WifiManager) ctx.getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                try {
                    wm.getClass().getMethod("stopSoftAp").invoke(wm);
                    return null;
                } catch (NoSuchMethodException ignored) {
                    Class<?> wcCls = Class.forName("android.net.wifi.WifiConfiguration");
                    wm.getClass().getMethod("setWifiApEnabled", wcCls, boolean.class).invoke(wm, null, false);
                    return null;
                }
            }
        } catch (Throwable t) {
            Throwable x = t.getCause() != null ? t.getCause() : t;
            lastErr = x.getClass().getSimpleName();
        }
        return lastErr;
    }

    private static String startViaTetheringManager(Context ctx) {
        try {
            Object tm = ctx.getSystemService("tethering");
            if (tm == null) return "no_tethering_service";
            Class<?> reqBuilderCls = Class.forName("android.net.TetheringManager$TetheringRequest$Builder");
            Object builder = reqBuilderCls.getConstructor(int.class).newInstance(TETHERING_WIFI);
            try {
                reqBuilderCls.getMethod("setShouldShowEntitlementUi", boolean.class).invoke(builder, false);
            } catch (Throwable ignored) {
                // optional on some versions
            }
            Object req = reqBuilderCls.getMethod("build").invoke(builder);
            Class<?> cbCls = Class.forName("android.net.TetheringManager$StartTetheringCallback");
            final CountDownLatch latch = new CountDownLatch(1);
            final AtomicInteger code = new AtomicInteger(-1);
            Object cb = Proxy.newProxyInstance(cbCls.getClassLoader(), new Class<?>[]{cbCls}, new InvocationHandler() {
                @Override public Object invoke(Object proxy, Method method, Object[] args) {
                    String name = method.getName();
                    if ("onTetheringStarted".equals(name)) {
                        code.set(0);
                        latch.countDown();
                    } else if ("onTetheringFailed".equals(name)) {
                        code.set(args != null && args.length > 0 && args[0] instanceof Number
                                ? ((Number) args[0]).intValue() : 1);
                        latch.countDown();
                    }
                    return null;
                }
            });
            Executor direct = new Executor() {
                @Override public void execute(Runnable command) {
                    command.run();
                }
            };
            tm.getClass().getMethod("startTethering", req.getClass(), Executor.class, cbCls)
                    .invoke(tm, req, direct, cb);
            latch.await(5, TimeUnit.SECONDS);
            int c = code.get();
            if (c == 0) return null;
            if (c > 0) return "tether_refused_" + c;
            return readApState(ctx) == AP_STATE_ENABLED ? "ap_only_unconfirmed" : "timeout";
        } catch (Throwable t) {
            Throwable x = t.getCause() != null ? t.getCause() : t;
            return x.getClass().getSimpleName();
        }
    }

    private static String startViaConnectivityService(Context ctx, String callingPkg) {
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return "no_connectivity_manager";
            Object svc = getConnectivityService(cm);
            if (svc == null) return "no_connectivity_service";

            final CountDownLatch latch = new CountDownLatch(1);
            final AtomicInteger resultCode = new AtomicInteger(-1);
            // null Handler runs onReceiveResult directly on the Binder thread so latch.await() never deadlocks
            ResultReceiver receiver = new ResultReceiver(null) {
                @Override protected void onReceiveResult(int code, Bundle resultData) {
                    resultCode.set(code);
                    latch.countDown();
                }
            };

            Class<?> iface = connectivityInterface(svc);
            try {
                Method m = iface.getMethod("startTethering", int.class, ResultReceiver.class, boolean.class, String.class);
                m.setAccessible(true);
                m.invoke(svc, TETHERING_WIFI, receiver, false, callingPkg);
            } catch (NoSuchMethodException ignored) {
                Method m = iface.getMethod("startTethering", int.class, ResultReceiver.class, boolean.class);
                m.setAccessible(true);
                m.invoke(svc, TETHERING_WIFI, receiver, false);
            }

            latch.await(6, TimeUnit.SECONDS);
            int c = resultCode.get();
            if (c == 0) return null;
            if (c > 0) return "tether_refused_" + c;
            return readApState(ctx) == AP_STATE_ENABLED ? "ap_only_unconfirmed" : "timeout";
        } catch (Throwable t) {
            Throwable x = t.getCause() != null ? t.getCause() : t;
            return x.getClass().getSimpleName();
        }
    }

    private static Class<?> connectivityInterface(Object svc) {
        try {
            return Class.forName("android.net.IConnectivityManager");
        } catch (Throwable ignored) {
            return svc.getClass();
        }
    }

    private static String startViaWifiManager(Context ctx) {
        try {
            WifiManager wm = (WifiManager) ctx.getSystemService(Context.WIFI_SERVICE);
            if (wm == null) return "no_wifi_manager";
            if (Build.VERSION.SDK_INT >= 30) {
                try {
                    Class<?> scCls = Class.forName("android.net.wifi.SoftApConfiguration");
                    Method m = WifiManager.class.getMethod("startTetheredHotspot", scCls);
                    m.setAccessible(true);
                    boolean ok = (Boolean) m.invoke(wm, new Object[]{null});
                    if (ok) return null;
                    return "softap_refused";
                } catch (NoSuchMethodException ignored) {
                    // fall through to legacy pre-Q API
                }
            }
            // Do not call Android 10 WifiManager.startSoftAp() as a tethering fallback: on AOSP Q it starts
            // local-only SoftAP without ConnectivityService DHCP/NAT internet sharing.
            Class<?> wcCls = Class.forName("android.net.wifi.WifiConfiguration");
            Method m = WifiManager.class.getMethod("setWifiApEnabled", wcCls, boolean.class);
            m.setAccessible(true);
            boolean ok = (Boolean) m.invoke(wm, null, true);
            return ok ? null : "ap_refused";
        } catch (Throwable t) {
            Throwable x = t.getCause() != null ? t.getCause() : t;
            return x.getClass().getSimpleName();
        }
    }

    private static Object getConnectivityService(ConnectivityManager cm) {
        try {
            Field f = ConnectivityManager.class.getDeclaredField("mService");
            f.setAccessible(true);
            Object svc = f.get(cm);
            if (svc != null) return svc;
        } catch (Throwable ignored) {
            // try ServiceManager
        }
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            Object binder = sm.getMethod("getService", String.class).invoke(null, "connectivity");
            if (binder == null) return null;
            Class<?> stub = Class.forName("android.net.IConnectivityManager$Stub");
            return stub.getMethod("asInterface", Class.forName("android.os.IBinder")).invoke(null, binder);
        } catch (Throwable ignored) {
            return null;
        }
    }
}
