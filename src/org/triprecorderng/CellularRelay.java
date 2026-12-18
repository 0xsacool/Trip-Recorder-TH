package org.triprecorderng;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Cellular-bound HTTP CONNECT / plain HTTP / SOCKS5 proxy relay for BYD DiLink 3.0 head units.
 *
 * When a BYD car enables Wi-Fi Hotspot without working kernel NAT forwarding from the carrier PDN,
 * tethered phones connect and receive DHCP (192.168.43.x) but have no internet. Binding outbound
 * sockets explicitly to Android's TRANSPORT_CELLULAR Network and resolving DNS on that Network
 * (so NAT64/DNS64 synthesis works) restores internet egress without root.
 *
 * Security & lifecycle invariants:
 * - Listens ONLY on the active SoftAP IPv4 address (never 0.0.0.0) and enforces /24 subnet checks.
 * - Blocks local/private/link-local/loopback/multicast destinations (internet egress only).
 * - Strips Proxy-Authorization and Proxy-Connection from plain HTTP requests before forwarding.
 * - Uses a generation counter so stop() invalidates stale callbacks/accept loops and closes every
 *   tracked client and cellular socket immediately.
 * - Never logs hostnames, URLs, headers or credentials.
 */
final class CellularRelay {
    static final int PORT = 8121;
    private static final int MAX_TUNNELS = 64;
    private static final int CONNECT_TIMEOUT_MS = 15_000;
    private static final int IO_TIMEOUT_MS = 60_000;
    private static final int MAX_HEADER_BYTES = 32 * 1024;
    private static final int BUF_SIZE = 16 * 1024;

    private static final Object LOCK = new Object();
    private static final AtomicBoolean running = new AtomicBoolean(false);
    private static final AtomicLong generation = new AtomicLong(0);
    private static final RelayLogic.AdmissionGate admissions = new RelayLogic.AdmissionGate(MAX_TUNNELS);
    private static final Set<Socket> openSockets =
            Collections.newSetFromMap(new ConcurrentHashMap<Socket, Boolean>());
    private static final AtomicLong toClientBytes = new AtomicLong(0);   // phone download
    private static final AtomicLong fromClientBytes = new AtomicLong(0); // phone upload

    private static final ExecutorService pool = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "cell-relay");
        t.setDaemon(true);
        return t;
    });

    private static volatile ServerSocket apServer;
    private static volatile String apAddress = "";
    private static volatile Network cellularNet;
    private static volatile ConnectivityManager connMgr;
    private static volatile ConnectivityManager.NetworkCallback netCallback;

    private CellularRelay() {}

    static boolean isRunning() {
        return running.get();
    }

    static boolean isBound() {
        ServerSocket ss = apServer;
        return running.get() && ss != null && !ss.isClosed() && !apAddress.isEmpty();
    }

    static boolean hasCellular() {
        return running.get() && cellularNet != null;
    }

    static String endpoint() {
        String ip = apAddress;
        return (isBound() && !ip.isEmpty()) ? (ip + ":" + PORT) : "";
    }

    /** Returns {toClientBytes (download), fromClientBytes (upload)} for the current session. */
    static long[] relayedBytes() {
        return new long[]{toClientBytes.get(), fromClientBytes.get()};
    }

    static void resetCounters() {
        toClientBytes.set(0);
        fromClientBytes.set(0);
    }

    /** Idempotent lifecycle sync driven by Hotspot.pollOnce(). */
    static void sync(Context ctx, boolean shouldRun, String hotspotIp) {
        if (!shouldRun || ctx == null) {
            if (running.get()) stop();
            return;
        }
        String targetIp = (hotspotIp == null) ? "" : hotspotIp.trim();
        synchronized (LOCK) {
            if (!running.get()) {
                startLocked(ctx.getApplicationContext());
            }
            if (!running.get()) return;
            if (cellularNet == null) {
                scanCellular(generation.get());
            }
            if (targetIp.isEmpty()) {
                closeListenerLocked();
                return;
            }
            if (targetIp.equals(apAddress) && apServer != null && !apServer.isClosed()) {
                return;
            }
            bindListenerLocked(targetIp);
        }
    }

    /** Invalidates the active session, closes all sockets, and releases the cellular network request. */
    static void stop() {
        synchronized (LOCK) {
            if (!running.get() && apServer == null && netCallback == null) return;
            running.set(false);
            generation.incrementAndGet();
            closeListenerLocked();
            for (Socket s : openSockets) {
                try { s.close(); } catch (Throwable ignored) {}
            }
            openSockets.clear();
            ConnectivityManager cm = connMgr;
            ConnectivityManager.NetworkCallback cb = netCallback;
            netCallback = null;
            connMgr = null;
            cellularNet = null;
            if (cm != null && cb != null) {
                try { cm.unregisterNetworkCallback(cb); } catch (Throwable ignored) {}
            }
            Diag.log("cellular relay stopped");
        }
    }

    private static void startLocked(Context app) {
        ConnectivityManager cm = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) return;
        final long epoch = generation.incrementAndGet();
        running.set(true);
        connMgr = cm;
        try {
            NetworkRequest req = new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build();
            ConnectivityManager.NetworkCallback cb = new ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(Network network) {
                    synchronized (LOCK) {
                        if (isCurrent(epoch)) {
                            cellularNet = network;
                            Diag.log("cellular relay network ready");
                        }
                    }
                }

                @Override public void onLost(Network network) {
                    synchronized (LOCK) {
                        if (isCurrent(epoch) && network.equals(cellularNet)) {
                            cellularNet = null;
                            Diag.log("cellular relay network lost");
                        }
                    }
                }
            };
            netCallback = cb;
            cm.requestNetwork(req, cb);
            // Warm the handle immediately in case cellular is already connected
            scanCellular(epoch);
            Diag.log("cellular relay started");
        } catch (Throwable t) {
            Diag.log("cellular relay start failed: " + t.getClass().getSimpleName());
            stop();
        }
    }

    private static void bindListenerLocked(String ip) {
        closeListenerLocked();
        final long epoch = generation.get();
        ServerSocket ss = null;
        try {
            ss = new ServerSocket();
            ss.setReuseAddress(true);
            ss.bind(new InetSocketAddress(ip, PORT));
            apServer = ss;
            apAddress = ip;
            final ServerSocket bound = ss;
            Thread acceptThread = new Thread(() -> acceptLoop(bound, ip, epoch), "cell-relay-accept");
            acceptThread.setDaemon(true);
            acceptThread.start();
            Diag.log("cellular relay listening on " + ip + ":" + PORT);
        } catch (Throwable t) {
            if (ss != null) {
                try { ss.close(); } catch (Throwable ignored) {}
            }
            Diag.log("cellular relay bind failed: " + t.getClass().getSimpleName());
        }
    }

    private static void closeListenerLocked() {
        ServerSocket old = apServer;
        apServer = null;
        apAddress = "";
        if (old != null) {
            try { old.close(); } catch (Throwable ignored) {}
        }
    }

    private static boolean isCurrent(long epoch) {
        return running.get() && generation.get() == epoch;
    }

    private static boolean trackSocket(Socket s, long epoch) {
        synchronized (LOCK) {
            if (!isCurrent(epoch)) return false;
            return openSockets.add(s);
        }
    }

    private static void closeTracked(Socket s) {
        if (s == null) return;
        openSockets.remove(s);
        try { s.close(); } catch (Throwable ignored) {}
    }

    private static Network cellular(long epoch) {
        if (!isCurrent(epoch)) return null;
        Network n = cellularNet;
        if (n != null) return n;
        return scanCellular(epoch);
    }

    @SuppressWarnings("deprecation")
    private static Network scanCellular(long epoch) {
        ConnectivityManager cm = connMgr;
        if (cm == null || !isCurrent(epoch)) return null;
        try {
            Network[] nets = cm.getAllNetworks();
            if (nets == null) return null;
            for (Network n : nets) {
                NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                if (nc != null
                        && nc.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
                        && nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                    synchronized (LOCK) {
                        if (isCurrent(epoch)) cellularNet = n;
                    }
                    return n;
                }
            }
        } catch (Throwable ignored) {
            // network scan unavailable
        }
        return null;
    }

    private static void acceptLoop(ServerSocket ss, String boundIp, long epoch) {
        while (isCurrent(epoch)) {
            final Socket client;
            try {
                client = ss.accept();
            } catch (Throwable t) {
                synchronized (LOCK) {
                    if (apServer == ss) {
                        apServer = null;
                        apAddress = "";
                    }
                }
                try { ss.close(); } catch (Throwable ignored) {}
                return;
            }
            if (!isCurrent(epoch)) {
                try { client.close(); } catch (Throwable ignored) {}
                return;
            }
            if (!RelayLogic.isAllowedClient(client.getInetAddress(), boundIp)) {
                try { client.close(); } catch (Throwable ignored) {}
                continue;
            }
            if (!admissions.tryAcquire()) {
                try { client.close(); } catch (Throwable ignored) {}
                continue;
            }
            if (!trackSocket(client, epoch)) {
                admissions.release();
                try { client.close(); } catch (Throwable ignored) {}
                return;
            }
            try {
                pool.execute(() -> serve(client, epoch));
            } catch (RejectedExecutionException e) {
                closeTracked(client);
                admissions.release();
            }
        }
    }

    private static void serve(Socket client, long epoch) {
        Socket upstream = null;
        try {
            if (!isCurrent(epoch)) return;
            client.setSoTimeout(IO_TIMEOUT_MS);
            client.setTcpNoDelay(true);
            InputStream in = client.getInputStream();
            int first = in.read();
            if (first < 0 || !isCurrent(epoch)) return;
            upstream = (first == 0x05)
                    ? handleSocks5(client, in, epoch)
                    : handleHttp(client, in, first, epoch);
            if (upstream == null || !isCurrent(epoch)) return;

            final Socket up = upstream;
            Thread rxThread = new Thread(() -> pipe(up, client, toClientBytes), "cell-relay-rx");
            rxThread.setDaemon(true);
            rxThread.start();
            pipe(client, up, fromClientBytes);
            rxThread.join(IO_TIMEOUT_MS);
        } catch (Throwable ignored) {
            // normal disconnect or timeout
        } finally {
            closeTracked(upstream);
            closeTracked(client);
            admissions.release();
        }
    }

    private static Socket dial(String host, int port, long epoch) {
        Network net = cellular(epoch);
        if (net == null) return null;
        final InetAddress[] addrs;
        try {
            addrs = net.getAllByName(host);
        } catch (Throwable t) {
            return null;
        }
        if (addrs == null || addrs.length == 0) return null;
        InetAddress target = addrs[0];
        // Fail closed if any resolved address violates egress policy (prevents DNS-rebinding bypass)
        for (InetAddress a : addrs) {
            if (!RelayLogic.isAllowedDestination(host, a)) return null;
        }
        Socket s = new Socket();
        if (!trackSocket(s, epoch)) {
            try { s.close(); } catch (Throwable ignored) {}
            return null;
        }
        try {
            net.bindSocket(s);
            s.setTcpNoDelay(true);
            s.connect(new InetSocketAddress(target, port), CONNECT_TIMEOUT_MS);
            s.setSoTimeout(IO_TIMEOUT_MS);
            if (!isCurrent(epoch)) {
                closeTracked(s);
                return null;
            }
            return s;
        } catch (Throwable t) {
            closeTracked(s);
            return null;
        }
    }

    private static Socket handleHttp(Socket client, InputStream in, int firstByte, long epoch) throws IOException {
        StringBuilder head = new StringBuilder();
        head.append((char) firstByte);
        int lfStreak = 0;
        while (lfStreak < 2) {
            int b = in.read();
            if (b < 0) return null;
            char c = (char) b;
            head.append(c);
            if (c == '\n') lfStreak++;
            else if (c != '\r') lfStreak = 0;
            if (head.length() > MAX_HEADER_BYTES) return null;
        }
        String rawHead = head.toString();
        int eol = rawHead.indexOf("\r\n");
        if (eol <= 0) return null;
        String[] req = rawHead.substring(0, eol).split(" ", -1);
        if (req.length != 3) return null;

        OutputStream clientOut = client.getOutputStream();
        if ("CONNECT".equalsIgnoreCase(req[0])) {
            RelayLogic.Target t = RelayLogic.parseConnectTarget(req[1]);
            if (t == null) return null;
            Socket up = dial(t.host, t.port, epoch);
            if (up == null) {
                writeAscii(clientOut, "HTTP/1.1 502 Bad Gateway\r\nConnection: close\r\n\r\n");
                return null;
            }
            writeAscii(clientOut, "HTTP/1.1 200 Connection Established\r\n\r\n");
            return up;
        }

        // Plain HTTP proxy: absolute-URI request line
        URI uri;
        try {
            uri = new URI(req[1]);
        } catch (Throwable t) {
            return null;
        }
        String host = uri.getHost();
        if (host == null || host.isEmpty()) return null;
        int port = uri.getPort() > 0 ? uri.getPort() : 80;
        String originReq = RelayLogic.buildOriginHttpRequest(rawHead, RelayLogic.originTarget(uri));
        if (originReq == null) return null;

        Socket up = dial(host, port, epoch);
        if (up == null) {
            writeAscii(clientOut, "HTTP/1.1 502 Bad Gateway\r\nConnection: close\r\n\r\n");
            return null;
        }
        OutputStream upOut = up.getOutputStream();
        upOut.write(originReq.getBytes(StandardCharsets.ISO_8859_1));
        upOut.flush();
        return up;
    }

    private static Socket handleSocks5(Socket client, InputStream in, long epoch) throws IOException {
        OutputStream out = client.getOutputStream();
        int nMethods = in.read();
        if (nMethods <= 0) return null;
        for (int i = 0; i < nMethods; i++) {
            if (in.read() < 0) return null;
        }
        out.write(new byte[]{0x05, 0x00}); // no auth (subnet-restricted AP listener only)
        out.flush();

        if (in.read() != 0x05) return null;
        int cmd = in.read();
        if (in.read() < 0) return null; // reserved
        int atyp = in.read();
        String host;
        if (atyp == 0x01) {
            byte[] b = new byte[4];
            if (!readFully(in, b)) return null;
            host = (b[0] & 0xFF) + "." + (b[1] & 0xFF) + "." + (b[2] & 0xFF) + "." + (b[3] & 0xFF);
        } else if (atyp == 0x03) {
            int len = in.read();
            if (len <= 0) return null;
            byte[] b = new byte[len];
            if (!readFully(in, b)) return null;
            host = new String(b, StandardCharsets.ISO_8859_1);
        } else if (atyp == 0x04) {
            byte[] b = new byte[16];
            if (!readFully(in, b)) return null;
            host = InetAddress.getByAddress(b).getHostAddress();
            if (host == null) return null;
        } else {
            return null;
        }
        byte[] p = new byte[2];
        if (!readFully(in, p)) return null;
        int port = ((p[0] & 0xFF) << 8) | (p[1] & 0xFF);
        if (port < 1 || port > 65535) return null;

        Socket up = (cmd == 0x01) ? dial(host, port, epoch) : null;
        if (up == null) {
            out.write(new byte[]{0x05, 0x05, 0x00, 0x01, 0, 0, 0, 0, 0, 0});
            out.flush();
            return null;
        }
        out.write(new byte[]{0x05, 0x00, 0x00, 0x01, 0, 0, 0, 0, 0, 0});
        out.flush();
        return up;
    }

    private static boolean readFully(InputStream in, byte[] buf) throws IOException {
        int off = 0;
        while (off < buf.length) {
            int r = in.read(buf, off, buf.length - off);
            if (r < 0) return false;
            off += r;
        }
        return true;
    }

    private static void writeAscii(OutputStream out, String s) throws IOException {
        out.write(s.getBytes(StandardCharsets.ISO_8859_1));
        out.flush();
    }

    private static void pipe(Socket from, Socket to, AtomicLong counter) {
        try {
            InputStream in = from.getInputStream();
            OutputStream out = to.getOutputStream();
            byte[] buf = new byte[BUF_SIZE];
            int r;
            while ((r = in.read(buf)) > 0) {
                out.write(buf, 0, r);
                out.flush();
                counter.addAndGet(r);
            }
        } catch (Throwable ignored) {
            // normal peer close or timeout
        }
        try { to.shutdownOutput(); } catch (Throwable ignored) {}
        try { from.shutdownInput(); } catch (Throwable ignored) {}
    }
}
