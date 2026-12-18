package org.triprecorderng;

import java.net.InetAddress;
import java.net.URI;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Pure-Java security, parsing and admission helpers for {@link CellularRelay}.
 * Kept free of Android SDK imports so CI can unit-test every rule directly.
 */
final class RelayLogic {
    private RelayLogic() {}

    /** Lock-free bounded concurrency gate reserved on the accept thread before pool dispatch. */
    static final class AdmissionGate {
        private final int max;
        private final AtomicInteger active = new AtomicInteger(0);

        AdmissionGate(int max) {
            this.max = Math.max(1, max);
        }

        boolean tryAcquire() {
            while (true) {
                int cur = active.get();
                if (cur >= max) return false;
                if (active.compareAndSet(cur, cur + 1)) return true;
            }
        }

        void release() {
            while (true) {
                int cur = active.get();
                if (cur <= 0) return;
                if (active.compareAndSet(cur, cur - 1)) return;
            }
        }

        int current() {
            return active.get();
        }
    }

    /** Parsed host and TCP port for CONNECT or HTTP proxy targets. */
    static final class Target {
        final String host;
        final int port;

        Target(String host, int port) {
            this.host = host;
            this.port = port;
        }
    }

    /**
     * Allows a client socket only when its IPv4 address (including IPv4-mapped IPv6 ::ffff:a.b.c.d)
     * is in the exact /24 subnet of the bound hotspot IPv4 address.
     */
    static boolean isAllowedClient(InetAddress client, String apIp) {
        if (client == null || apIp == null || apIp.isEmpty()) return false;
        byte[] c = toIpv4(client.getAddress());
        byte[] ap = parseIpv4(apIp);
        if (c == null || ap == null) return false;
        return c[0] == ap[0] && c[1] == ap[1] && c[2] == ap[2];
    }

    /**
     * Allows internet egress only. Blocks localhost, unspecified (0.0.0.0/::), loopback, link-local,
     * site-local (private RFC1918 / fc00::/7), and multicast destinations so tethered clients cannot
     * probe local head-unit services through the relay.
     */
    static boolean isAllowedDestination(String host, InetAddress addr) {
        if (host == null || host.isEmpty() || addr == null) return false;
        String h = host.trim();
        if (h.equalsIgnoreCase("localhost") || h.toLowerCase(java.util.Locale.US).endsWith(".localhost")) {
            return false;
        }
        return !(addr.isAnyLocalAddress()
                || addr.isLoopbackAddress()
                || addr.isLinkLocalAddress()
                || addr.isSiteLocalAddress()
                || addr.isMulticastAddress());
    }

    /** Parses a CONNECT authority ("host:port" or "[ipv6]:port"), or null if invalid. */
    static Target parseConnectTarget(String authority) {
        if (authority == null || authority.isEmpty()) return null;
        String host;
        String portStr;
        if (authority.startsWith("[")) {
            int close = authority.indexOf(']');
            if (close <= 1 || close + 2 >= authority.length() || authority.charAt(close + 1) != ':') {
                return null;
            }
            host = authority.substring(1, close);
            portStr = authority.substring(close + 2);
        } else {
            int colon = authority.lastIndexOf(':');
            if (colon <= 0 || colon + 1 >= authority.length()) return null;
            host = authority.substring(0, colon);
            if (host.indexOf(':') >= 0) return null; // bare IPv6 without brackets is invalid
            portStr = authority.substring(colon + 1);
        }
        if (host.isEmpty() || hasControlOrSpace(host)) return null;
        int port;
        try {
            port = Integer.parseInt(portStr);
        } catch (NumberFormatException e) {
            return null;
        }
        if (port < 1 || port > 65535) return null;
        return new Target(host, port);
    }

    /** Builds the origin-form request target ("/path?query") from a parsed absolute HTTP URI. */
    static String originTarget(URI uri) {
        if (uri == null) return "/";
        String path = uri.getRawPath();
        if (path == null || path.isEmpty()) path = "/";
        String query = uri.getRawQuery();
        return (query == null || query.isEmpty()) ? path : path + "?" + query;
    }

    /**
     * Validates CRLF framing, rewrites the absolute-URI request line to origin-form, and removes
     * proxy-only headers (Proxy-Authorization, Proxy-Connection) before forwarding to an origin server.
     * Rejects folded or malformed headers by returning null.
     */
    static String buildOriginHttpRequest(String rawHead, String newTarget) {
        if (rawHead == null || !rawHead.endsWith("\r\n\r\n")) return null;
        String[] lines = rawHead.split("\r\n", -1);
        // Trailing \r\n\r\n produces two empty elements at the end
        if (lines.length < 3 || lines[0].isEmpty()) return null;
        String[] reqParts = lines[0].split(" ", -1);
        if (reqParts.length != 3 || reqParts[0].isEmpty() || reqParts[2].isEmpty()) return null;
        if (newTarget == null || newTarget.isEmpty() || hasControlOrSpace(newTarget)) return null;

        StringBuilder out = new StringBuilder(rawHead.length());
        out.append(reqParts[0]).append(' ').append(newTarget).append(' ').append(reqParts[2]).append("\r\n");
        for (int i = 1; i < lines.length - 2; i++) {
            String line = lines[i];
            if (line.isEmpty() || line.charAt(0) == ' ' || line.charAt(0) == '\t') return null;
            int colon = line.indexOf(':');
            if (colon <= 0) return null;
            String name = line.substring(0, colon);
            if (!name.equals(name.trim()) || hasControlOrSpace(name)) return null;
            if (!name.equalsIgnoreCase("Proxy-Authorization")
                    && !name.equalsIgnoreCase("Proxy-Connection")) {
                out.append(line).append("\r\n");
            }
        }
        out.append("\r\n");
        return out.toString();
    }

    private static byte[] toIpv4(byte[] raw) {
        if (raw == null) return null;
        if (raw.length == 4) return raw;
        if (raw.length == 16) {
            for (int i = 0; i < 10; i++) {
                if (raw[i] != 0) return null;
            }
            if (raw[10] != (byte) 0xFF || raw[11] != (byte) 0xFF) return null;
            return new byte[]{raw[12], raw[13], raw[14], raw[15]};
        }
        return null;
    }

    private static byte[] parseIpv4(String s) {
        String[] parts = s.split("\\.", -1);
        if (parts.length != 4) return null;
        byte[] out = new byte[4];
        for (int i = 0; i < 4; i++) {
            if (parts[i].isEmpty() || parts[i].length() > 3) return null;
            try {
                int v = Integer.parseInt(parts[i]);
                if (v < 0 || v > 255) return null;
                out[i] = (byte) v;
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return out;
    }

    private static boolean hasControlOrSpace(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c <= 0x20 || c == 0x7F) return true;
        }
        return false;
    }
}
