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

    /**
     * Validates SSID (1..32 UTF-8 bytes) and WPA passphrase (at least 8 characters and 8..63 UTF-8 bytes
     * when secured). Rejects ASCII control characters in both fields. Returns null if valid.
     */
    static String validateCredentials(String ssid, String pass, boolean open) {
        String cleanSsid = ssid == null ? "" : ssid.trim();
        if (cleanSsid.isEmpty()) return "empty_ssid";
        if (hasControlChars(cleanSsid)) return "invalid_chars";
        int ssidBytes = cleanSsid.getBytes(StandardCharsets.UTF_8).length;
        if (ssidBytes > 32) return "ssid_too_long";
        if (open) return null;
        String cleanPass = pass == null ? "" : pass;
        if (cleanPass.isEmpty()) return "empty_pass";
        if (hasControlChars(cleanPass)) return "invalid_chars";
        int passBytes = cleanPass.getBytes(StandardCharsets.UTF_8).length;
        if (cleanPass.length() < 8 || passBytes < 8) return "short_pass";
        if (passBytes > 63) return "pass_too_long";
        return null;
    }

    static boolean hasControlChars(String s) {
        if (s == null) return false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch < 0x20 || ch == 0x7F) return true;
        }
        return false;
    }

    /**
     * Cleans a SoftAP SSID or passphrase read from framework config or OEM system properties:
     * trims whitespace, strips one matching pair of double quotes, and rejects Android's redacted
     * "*" marker or ASCII control characters.
     */
    static String cleanApValue(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.length() >= 2 && s.charAt(0) == '"' && s.charAt(s.length() - 1) == '"') {
            s = s.substring(1, s.length() - 1);
        }
        if (s.isEmpty() || "*".equals(s) || hasControlChars(s)) return "";
        return s;
    }

    /**
     * Builds {ssid, pass, openFlag} from OEM system properties (e.g. persist.sys.ap.ssid/password),
     * or null when SSID is absent. Uses "0" (WPA) when passphrase is present and "-1" (unknown)
     * when blank — never infers open mode from an empty or unreadable passphrase.
     */
    static String[] normalizePropApConfig(String rawSsid, String rawPass) {
        String ssid = cleanApValue(rawSsid);
        if (ssid.isEmpty()) return null;
        String pass = cleanApValue(rawPass);
        return new String[]{ssid, pass, pass.isEmpty() ? "-1" : "0"};
    }

    /** True only when credentials are OS-confirmed and produce a non-empty Wi-Fi QR payload. */
    static boolean qrEligible(boolean credentialsConfirmed, String ssid, String pass, boolean open) {
        return credentialsConfirmed && !QrCode.wifiPayload(ssid, pass, open).isEmpty();
    }

    /**
     * Classifies a tethering error token: true means explicit refusal, runtime failure, or timeout
     * (must NOT silently fall back to Wi-Fi-only SoftAP); false means API/service unavailable.
     */
    static boolean isTetheringRefusal(String err) {
        if (err == null || err.isEmpty()) return false;
        return !("unsupported".equals(err)
                || "NoSuchMethodException".equals(err)
                || "ClassNotFoundException".equals(err)
                || "NoSuchFieldException".equals(err)
                || "no_tethering_service".equals(err)
                || "no_connectivity_manager".equals(err)
                || "no_connectivity_service".equals(err));
    }

    /**
     * Extracts only strictly allowlisted non-secret status fields (result=<token> and state=<int>)
     * from child tool output for diagnostics. Arbitrary text or secret lines are dropped.
     */
    static String sanitizeToolLog(String rawOutput) {
        if (rawOutput == null || rawOutput.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (String line : rawOutput.split("\n")) {
            String t = line.trim();
            if (t.startsWith("result=")) {
                String val = t.substring("result=".length());
                if (isSafeStatusToken(val)) {
                    if (sb.length() > 0) sb.append(' ');
                    sb.append("result=").append(val);
                }
            } else if (t.startsWith("state=")) {
                String val = t.substring("state=".length());
                if (isSafeStateInt(val)) {
                    if (sb.length() > 0) sb.append(' ');
                    sb.append("state=").append(val);
                }
            }
        }
        return sb.toString();
    }

    private static boolean isSafeStatusToken(String s) {
        if (s == null || s.isEmpty() || s.length() > 48) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '_' || c == '-' || c == ':' || c == '.';
            if (!ok) return false;
        }
        return true;
    }

    private static boolean isSafeStateInt(String s) {
        if (s == null || s.isEmpty() || s.length() > 4) return false;
        int start = s.charAt(0) == '-' ? 1 : 0;
        if (start >= s.length()) return false;
        for (int i = start; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') return false;
        }
        return true;
    }

    /**
     * Strictly validates a helper "h1 ..." wire reply (exact 10 space-separated tokens, bounded integers,
     * valid interface/IPv4 syntax, non-negative/unknown byte counters, and Base64 credential tokens).
     * Returns the 10 tokens or null if malformed.
     */
    static String[] parseH1(String line) {
        if (line == null || line.length() > 1024 || !line.startsWith("h1 ")) return null;
        String[] p = line.split(" ");
        if (p.length != 10 || !"h1".equals(p[0])) return null;
        if (!isValidIfaceToken(p[2]) || !isValidIpv4Token(p[3])) return null;
        if (!isValidB64Token(p[8]) || !isValidB64Token(p[9])) return null;
        try {
            int apState = Integer.parseInt(p[1]);
            if (apState < -1 || apState > 20) return null;
            long tx = Long.parseLong(p[4]);
            long rx = Long.parseLong(p[5]);
            if (tx < -1L || rx < -1L) return null;
            int clients = Integer.parseInt(p[6]);
            if (clients < 0 || clients > 256) return null;
            int open = Integer.parseInt(p[7]);
            if (open < -1 || open > 1) return null;
            return p;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static boolean isValidIfaceToken(String s) {
        if ("-".equals(s)) return true;
        if (s == null || s.isEmpty() || s.length() > 32) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '_' || c == '-' || c == '.';
            if (!ok) return false;
        }
        return true;
    }

    private static boolean isValidIpv4Token(String s) {
        if ("-".equals(s)) return true;
        if (s == null || s.length() < 7 || s.length() > 15) return false;
        String[] octets = s.split("\\.", -1);
        if (octets.length != 4) return false;
        for (String o : octets) {
            if (o.isEmpty() || o.length() > 3) return false;
            try {
                int v = Integer.parseInt(o);
                if (v < 0 || v > 255) return false;
            } catch (NumberFormatException e) {
                return false;
            }
        }
        return true;
    }

    private static boolean isValidB64Token(String s) {
        if ("-".equals(s)) return true;
        if (s == null || s.isEmpty() || s.length() > 256) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '+' || c == '/' || c == '=';
            if (!ok) return false;
        }
        return true;
    }

    /**
     * Pure-Java session state guard: distinguishes UNKNOWN, DISABLING, and confirmed DISABLED/FAILED so
     * transient unreadable polls do not wipe session totals or flap the overlay off prematurely.
     */
    static final class StateGuard {
        static final int UNKNOWN_GRACE_POLLS = 3;
        private static final int AP_DISABLING = 10;
        private static final int AP_DISABLED = 11;
        private static final int AP_ENABLING = 12;
        private static final int AP_ENABLED = 13;
        private static final int AP_FAILED = 14;

        private boolean sessionActive;
        private boolean enabled;
        private int effectiveApState = -1;
        private int unknownStreak;

        synchronized void reset() {
            sessionActive = false;
            enabled = false;
            effectiveApState = -1;
            unknownStreak = 0;
        }

        /**
         * Applies a new AP state reading. Returns true when a confirmed session boundary requires
         * resetting session counters (new start from non-active, or confirmed stop/fail).
         */
        synchronized boolean apply(int rawApState) {
            if (rawApState == AP_ENABLED) {
                boolean freshStart = !sessionActive;
                sessionActive = true;
                enabled = true;
                effectiveApState = AP_ENABLED;
                unknownStreak = 0;
                return freshStart;
            }
            if (rawApState == AP_DISABLED || rawApState == AP_FAILED) {
                boolean wasActive = sessionActive;
                sessionActive = false;
                enabled = false;
                effectiveApState = rawApState;
                unknownStreak = 0;
                return wasActive;
            }
            if (rawApState == AP_DISABLING || rawApState == AP_ENABLING) {
                enabled = false;
                effectiveApState = rawApState;
                unknownStreak = 0;
                return false;
            }
            // Transient UNKNOWN (< 0): tolerate brief read failures while active without wiping counters
            if (enabled) {
                unknownStreak++;
                if (unknownStreak < UNKNOWN_GRACE_POLLS) {
                    effectiveApState = AP_ENABLED;
                    return false;
                }
                enabled = false;
                effectiveApState = -1;
                return false;
            }
            effectiveApState = -1;
            return false;
        }

        synchronized boolean isEnabled() { return enabled; }
        synchronized int effectiveApState() { return effectiveApState; }
        synchronized int unknownStreak() { return unknownStreak; }
    }

    /**
     * Tracks shared bytes across samples for one session using a monotonic clock.
     * Handles interface changes, counter resets, atomic snapshot reads, mixed-estimate stickiness,
     * and stale-rate expiration.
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
        private boolean mixedEstimate;

        synchronized void reset() {
            lastSource = "";
            lastTx = -1;
            lastRx = -1;
            lastAtMs = 0;
            totalTx = 0;
            totalRx = 0;
            rateBytesPerSec = 0;
            mixedEstimate = false;
        }

        /** Feeds a raw cumulative reading (tx = sent to clients, rx = received from clients) using monotonic nowMs. */
        synchronized void sample(String source, long rawTx, long rawRx, long nowMs) {
            if (source == null || rawTx < 0 || rawRx < 0) {
                rateBytesPerSec = 0;
                return;
            }
            if ("mobile".equals(source)) {
                mixedEstimate = true;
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

        /** True once any sample in this session came from the cellular fallback counter (sticky until reset). */
        synchronized boolean isMixedEstimate() { return mixedEstimate; }

        synchronized long totalBytes() { return totalTx + totalRx; }
        synchronized long txBytes() { return totalTx; }
        synchronized long rxBytes() { return totalRx; }
        synchronized long rateBytesPerSec() { return rateBytesPerSec; }
    }

    /**
     * Pure-Java cumulative data-cap tracker. Persists only in CHECKPOINT_BYTES increments (or on
     * explicit flush/reset) so frequent polling never hammers flash storage, and trips cleanly once
     * total shared bytes reach capMb * 1 MiB.
     */
    static final class DataCap {
        static final long BYTES_PER_MB = 1024L * 1024L;
        static final long CHECKPOINT_BYTES = 8L * BYTES_PER_MB;

        private long persistedBytes;
        private long foldedSessionBytes;
        private boolean tripped;

        synchronized void init(long savedBytes) {
            persistedBytes = Math.max(0L, savedBytes);
            foldedSessionBytes = 0L;
            tripped = false;
        }

        synchronized void resetAll() {
            persistedBytes = 0L;
            foldedSessionBytes = 0L;
            tripped = false;
        }

        /** Called on session boundary so prior session bytes are retained inside persistedBytes. */
        synchronized long foldAndResetSession(long currentSessionBytes) {
            long unfolded = Math.max(0L, currentSessionBytes - foldedSessionBytes);
            persistedBytes += unfolded;
            foldedSessionBytes = 0L;
            return persistedBytes;
        }

        /** Returns total cumulative bytes (persisted + unfolded session bytes). */
        synchronized long totalBytes(long currentSessionBytes) {
            long unfolded = Math.max(0L, currentSessionBytes - foldedSessionBytes);
            return persistedBytes + unfolded;
        }

        /** If unfolded bytes reached CHECKPOINT_BYTES (or force=true), folds them and returns new persisted total; else -1. */
        synchronized long maybeCheckpoint(long currentSessionBytes, boolean force) {
            long unfolded = Math.max(0L, currentSessionBytes - foldedSessionBytes);
            if (unfolded <= 0L) return -1L;
            if (!force && unfolded < CHECKPOINT_BYTES) return -1L;
            persistedBytes += unfolded;
            foldedSessionBytes = currentSessionBytes;
            return persistedBytes;
        }

        /** Returns true exactly once when capMb > 0 and cumulative usage reaches the cap. */
        synchronized boolean checkTrip(long capMb, long currentSessionBytes) {
            if (capMb <= 0L) {
                tripped = false;
                return false;
            }
            if (tripped) return false;
            long limit = capMb > (Long.MAX_VALUE / BYTES_PER_MB) ? Long.MAX_VALUE : capMb * BYTES_PER_MB;
            if (totalBytes(currentSessionBytes) >= limit) {
                tripped = true;
                return true;
            }
            return false;
        }

        synchronized boolean isTripped() { return tripped; }
        synchronized void clearTripped() { tripped = false; }
    }

    /** Pure-Java backoff guard for "Keep hotspot up" so a broken radio never loops endlessly. */
    static final class KeepAliveGuard {
        static final int MAX_RETRIES = 5;
        static final long COOLDOWN_MS = 30_000L;

        private int retries;
        private long lastAttemptMs;

        synchronized void reset() {
            retries = 0;
            lastAttemptMs = 0L;
        }

        /** Returns true when a retry is allowed now, and records the attempt timestamp. */
        synchronized boolean allowRetry(long nowMs) {
            if (retries >= MAX_RETRIES) return false;
            if (lastAttemptMs > 0L && nowMs >= lastAttemptMs && (nowMs - lastAttemptMs) < COOLDOWN_MS) {
                return false;
            }
            retries++;
            lastAttemptMs = nowMs;
            return true;
        }

        synchronized int retries() { return retries; }
    }
}
