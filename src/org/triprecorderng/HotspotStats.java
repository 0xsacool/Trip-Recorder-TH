package org.triprecorderng;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Pure-Java helpers for Wi-Fi Hotspot telemetry: parsing /proc/net/dev, scoring hotspot interface names,
 * accumulating shared-data byte deltas across counter resets, and formatting bytes and transfer speeds.
 */
final class HotspotStats {
    private HotspotStats() {}

    /** Priority rank for a Linux network interface being the Wi-Fi SoftAP interface; 0 means unlikely. */
    static int interfaceScore(String name, String ipv4) {
        if (name == null || name.isEmpty() || ipv4 == null || ipv4.isEmpty()) return 0;
        String n = name.toLowerCase(Locale.US);
        if (n.equals("lo") || n.startsWith("rmnet") || n.startsWith("ccmni") || n.startsWith("p2p")
                || n.startsWith("tun") || n.startsWith("dummy") || n.startsWith("sit")
                || n.startsWith("v4-") || n.startsWith("eth") || n.startsWith("bt-pan")) {
            return 0;
        }
        int score = 0;
        if (n.startsWith("ap_br_") || n.equals("ap0") || n.equals("softap0") || n.equals("swlan0")
                || n.startsWith("softap") || n.startsWith("swlan")) {
            score = 100;
        } else if (n.equals("wlan1") || n.startsWith("ap")) {
            score = 85;
        } else if (n.equals("wlan0") || n.startsWith("wlan")) {
            score = 60;
        } else if (n.startsWith("rndis") || n.startsWith("usb")) {
            score = 20;
        } else {
            return 0;
        }
        // Standard Android SoftAP subnets boost confidence strongly
        if (ipv4.startsWith("192.168.43.") || ipv4.startsWith("192.168.49.")
                || ipv4.startsWith("192.168.137.") || ipv4.endsWith(".1")) {
            score += 20;
        }
        return score;
    }

    /**
     * Parses one interface's {rxBytes, txBytes} from /proc/net/dev text, or null if not found.
     * Standard format: "iface: rx_bytes rx_packets ... (8 rx fields) tx_bytes tx_packets ..."
     */
    static long[] parseProcNetDev(String content, String iface) {
        if (content == null || iface == null || iface.isEmpty()) return null;
        String target = iface + ":";
        for (String line : content.split("\n")) {
            String t = line.trim();
            if (!t.startsWith(target)) continue;
            String rest = t.substring(target.length()).trim();
            if (rest.isEmpty()) return null;
            String[] cols = rest.split("\\s+");
            if (cols.length < 9) return null;
            try {
                long rx = Long.parseLong(cols[0]);
                long tx = Long.parseLong(cols[8]);
                if (rx >= 0 && tx >= 0) return new long[]{rx, tx};
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    /** Counts active (reachable/complete) neighbors on {@code iface} from /proc/net/arp text. */
    static int countArpClients(String arpContent, String iface) {
        if (arpContent == null || iface == null || iface.isEmpty()) return 0;
        int count = 0;
        String[] lines = arpContent.split("\n");
        for (int i = 1; i < lines.length; i++) {
            String[] cols = lines[i].trim().split("\\s+");
            if (cols.length < 6) continue;
            if (!iface.equals(cols[5])) continue;
            String flags = cols[2];
            String mac = cols[3];
            // flags 0x2 = ATF_COM (complete ARP entry); ignore incomplete 0x0 and zero MAC
            if (!"0x0".equals(flags) && !"00:00:00:00:00:00".equals(mac)) {
                count++;
            }
        }
        return count;
    }

    /** Formats a byte total cleanly: "0 B", "512 KB", "12.4 MB", "1.25 GB". */
    static String formatBytes(long bytes) {
        if (bytes <= 0) return "0 B";
        if (bytes < 1024L) return bytes + " B";
        if (bytes < 1024L * 1024L) {
            double kb = bytes / 1024.0;
            return kb < 100 ? String.format(Locale.US, "%.1f KB", kb)
                    : String.format(Locale.US, "%.0f KB", kb);
        }
        if (bytes < 1024L * 1024L * 1024L) {
            double mb = bytes / (1024.0 * 1024.0);
            return mb < 100 ? String.format(Locale.US, "%.1f MB", mb)
                    : String.format(Locale.US, "%.0f MB", mb);
        }
        double gb = bytes / (1024.0 * 1024.0 * 1024.0);
        return String.format(Locale.US, "%.2f GB", gb);
    }

    /** Formats a transfer rate in bytes/sec cleanly: "0 KB/s", "245 KB/s", "3.4 MB/s". */
    static String formatRate(long bytesPerSec) {
        if (bytesPerSec <= 0) return "0 KB/s";
        if (bytesPerSec < 1024L * 1024L) {
            double kb = bytesPerSec / 1024.0;
            return kb < 10 ? String.format(Locale.US, "%.1f KB/s", kb)
                    : String.format(Locale.US, "%.0f KB/s", kb);
        }
        double mb = bytesPerSec / (1024.0 * 1024.0);
        return String.format(Locale.US, "%.1f MB/s", mb);
    }

    /** Validates SSID (1..32 UTF-8 bytes) and WPA passphrase (8..63 UTF-8 bytes when secured). Returns null if valid. */
    static String validateCredentials(String ssid, String pass, boolean open) {
        String cleanSsid = ssid == null ? "" : ssid.trim();
        if (cleanSsid.isEmpty()) return "empty_ssid";
        int ssidBytes = cleanSsid.getBytes(StandardCharsets.UTF_8).length;
        if (ssidBytes > 32) return "ssid_too_long";
        if (open) return null;
        String cleanPass = pass == null ? "" : pass;
        if (cleanPass.isEmpty()) return "empty_pass";
        int passBytes = cleanPass.getBytes(StandardCharsets.UTF_8).length;
        if (cleanPass.length() < 8 || passBytes < 8) return "short_pass";
        if (passBytes > 63) return "pass_too_long";
        return null;
    }

    /**
     * Extracts only non-secret status fields (result= and state=) from child tool output for diagnostics.
     * Any credential-bearing or unrecognized lines are dropped so secrets never reach Diag logs.
     */
    static String sanitizeToolLog(String rawOutput) {
        if (rawOutput == null || rawOutput.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (String line : rawOutput.split("\n")) {
            String t = line.trim();
            if (t.startsWith("result=") || t.startsWith("state=")) {
                if (sb.length() > 0) sb.append(' ');
                sb.append(t);
            }
        }
        return sb.toString();
    }

    /**
     * Strictly validates a helper "h1 ..." wire reply (exact 10 space-separated tokens, bounded integers).
     * Returns the 10 tokens or null if malformed.
     */
    static String[] parseH1(String line) {
        if (line == null || !line.startsWith("h1 ")) return null;
        String[] p = line.split(" ");
        if (p.length != 10 || !"h1".equals(p[0])) return null;
        try {
            int apState = Integer.parseInt(p[1]);
            if (apState < -1 || apState > 20) return null;
            Long.parseLong(p[4]);
            Long.parseLong(p[5]);
            int clients = Integer.parseInt(p[6]);
            if (clients < 0 || clients > 256) return null;
            int open = Integer.parseInt(p[7]);
            if (open < -1 || open > 1) return null;
            return p;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * Tracks shared bytes across samples for one session using a monotonic clock.
     * Handles interface changes, counter resets, atomic snapshot reads, and stale-rate expiration.
     */
    static final class Counter {
        static final long RATE_STALE_MS = 3500L;

        private String lastSource = "";
        private long lastTx = -1;
        private long lastRx = -1;
        private long lastAtMs;
        private long totalTx;
        private long totalRx;
        private long rateBytesPerSec;

        synchronized void reset() {
            lastSource = "";
            lastTx = -1;
            lastRx = -1;
            lastAtMs = 0;
            totalTx = 0;
            totalRx = 0;
            rateBytesPerSec = 0;
        }

        /** Feeds a raw cumulative reading (tx = sent to clients, rx = received from clients) using monotonic nowMs. */
        synchronized void sample(String source, long rawTx, long rawRx, long nowMs) {
            if (source == null || rawTx < 0 || rawRx < 0) {
                rateBytesPerSec = 0;
                return;
            }
            if (!source.equals(lastSource) || lastTx < 0 || lastRx < 0 || nowMs < lastAtMs) {
                lastSource = source;
                lastTx = rawTx;
                lastRx = rawRx;
                lastAtMs = nowMs;
                rateBytesPerSec = 0;
                return;
            }
            long dTx = rawTx >= lastTx ? rawTx - lastTx : rawTx;
            long dRx = rawRx >= lastRx ? rawRx - lastRx : rawRx;
            totalTx += dTx;
            totalRx += dRx;
            long dt = nowMs - lastAtMs;
            if (dt >= 250) {
                rateBytesPerSec = ((dTx + dRx) * 1000L) / dt;
            } else if (dTx + dRx == 0) {
                rateBytesPerSec = 0;
            }
            lastTx = rawTx;
            lastRx = rawRx;
            lastAtMs = nowMs;
        }

        /** Atomic read of {totalBytes, txBytes, rxBytes, rateBytesPerSec}, expiring stale rates. */
        synchronized long[] snapshot(long nowMs) {
            long rate = (lastAtMs > 0 && nowMs >= lastAtMs && (nowMs - lastAtMs) <= RATE_STALE_MS)
                    ? rateBytesPerSec : 0L;
            return new long[]{totalTx + totalRx, totalTx, totalRx, rate};
        }

        synchronized long totalBytes() { return totalTx + totalRx; }
        synchronized long txBytes() { return totalTx; }
        synchronized long rxBytes() { return totalRx; }
        synchronized long rateBytesPerSec() { return rateBytesPerSec; }
    }
}
