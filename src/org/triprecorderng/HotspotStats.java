package org.triprecorderng;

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

    /**
     * Tracks shared bytes across samples for one session. Handles interface changes and counter resets
     * gracefully without ever producing negative deltas or sudden jumps.
     */
    static final class Counter {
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

        /** Feeds a raw cumulative reading (tx = sent to clients, rx = received from clients). */
        synchronized void sample(String source, long rawTx, long rawRx, long nowMs) {
            if (source == null || rawTx < 0 || rawRx < 0) {
                rateBytesPerSec = 0;
                return;
            }
            if (!source.equals(lastSource) || lastTx < 0 || lastRx < 0) {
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

        synchronized long totalBytes() { return totalTx + totalRx; }
        synchronized long txBytes() { return totalTx; }
        synchronized long rxBytes() { return totalRx; }
        synchronized long rateBytesPerSec() { return rateBytesPerSec; }
    }
}
