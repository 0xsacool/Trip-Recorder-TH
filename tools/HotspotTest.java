package org.triprecorderng;

/** Pure-Java unit tests for QrCode and HotspotStats (run in CI without Android SDK). */
public final class HotspotTest {
    public static void main(String[] args) {
        testWifiPayloadEscaping();
        testQrCodeStructureAcrossVersions();
        testHotspotInterfaceScoring();
        testProcNetDevAndArp();
        testByteAndRateFormatting();
        testSessionCounter();
        System.out.println("HotspotTest passed");
    }

    private static void testWifiPayloadEscaping() {
        eq("WIFI:T:WPA;S:BYD_Atto3;P:pass1234;;", QrCode.wifiPayload("BYD_Atto3", "pass1234", false), "standard WPA");
        eq("WIFI:T:nopass;S:FreeCarWiFi;;", QrCode.wifiPayload("FreeCarWiFi", "", true), "open network");
        eq("WIFI:T:nopass;S:FreeCarWiFi;;", QrCode.wifiPayload("FreeCarWiFi", "", false), "empty password -> nopass");
        eq("WIFI:T:WPA;S:A\\;B\\,C\\:D;P:p\\\\\\\"1;;",
                QrCode.wifiPayload("A;B,C:D", "p\\\"1", false), "special character escaping");
    }

    private static void testQrCodeStructureAcrossVersions() {
        String[] samples = {
            "WIFI:T:nopass;S:BYD;;", // V2
            QrCode.wifiPayload("BYD_ATTO3_5G", "MySecretPass1234", false), // V3/V4
            QrCode.wifiPayload("VeryLongCarHotspotName_12345678",
                    "SuperLongPassphraseWithNumbersAndSymbols!@#1234567890ABCDEF", false), // V5/V6
            repeat('A', 130), // V8 (multi-group RS)
            repeat('B', 200), // V10 (16-bit byte length indicator + multi-group RS)
        };
        for (String sample : samples) {
            QrCode qr = QrCode.encode(sample);
            check(qr != null, "QR should encode length " + sample.length());
            check(qr.size == 17 + 4 * qr.version, "QR size formula");
            // Check 7x7 finder outer border and 3x3 center at top-left, top-right, bottom-left
            checkFinder(qr, 0, 0);
            checkFinder(qr, qr.size - 7, 0);
            checkFinder(qr, 0, qr.size - 7);
            // Fixed dark module at (8, size - 8)
            check(qr.get(8, qr.size - 8), "dark module");
            // Timing pattern on row 6 and col 6 between finders
            for (int i = 8; i < qr.size - 8; i++) {
                boolean expected = (i & 1) == 0;
                check(qr.get(i, 6) == expected, "horizontal timing at " + i);
                check(qr.get(6, i) == expected, "vertical timing at " + i);
            }
            // Format bits copy 1 and copy 2 must match bit-for-bit
            int c1 = readFormatCopy1(qr);
            int c2 = readFormatCopy2(qr);
            eq(c1, c2, "format info copies match for v" + qr.version);
        }
        check(QrCode.encode(repeat('X', 250)) == null, "oversized payload returns null");
    }

    private static void checkFinder(QrCode qr, int ox, int oy) {
        for (int dy = 0; dy < 7; dy++) {
            for (int dx = 0; dx < 7; dx++) {
                boolean outer = dx == 0 || dx == 6 || dy == 0 || dy == 6;
                boolean inner = dx >= 2 && dx <= 4 && dy >= 2 && dy <= 4;
                check(qr.get(ox + dx, oy + dy) == (outer || inner),
                        "finder at (" + (ox + dx) + "," + (oy + dy) + ")");
            }
        }
    }

    private static int readFormatCopy1(QrCode qr) {
        int bits = 0;
        for (int i = 0; i <= 5; i++) if (qr.get(8, i)) bits |= 1 << i;
        if (qr.get(8, 7)) bits |= 1 << 6;
        if (qr.get(8, 8)) bits |= 1 << 7;
        if (qr.get(7, 8)) bits |= 1 << 8;
        for (int i = 9; i < 15; i++) if (qr.get(14 - i, 8)) bits |= 1 << i;
        return bits;
    }

    private static int readFormatCopy2(QrCode qr) {
        int bits = 0;
        for (int i = 0; i < 8; i++) if (qr.get(qr.size - 1 - i, 8)) bits |= 1 << i;
        for (int i = 8; i < 15; i++) if (qr.get(8, qr.size - 15 + i)) bits |= 1 << i;
        return bits;
    }

    private static void testHotspotInterfaceScoring() {
        check(HotspotStats.interfaceScore("ap0", "192.168.43.1")
                > HotspotStats.interfaceScore("wlan0", "192.168.1.55"), "ap0 beats client wlan0");
        check(HotspotStats.interfaceScore("swlan0", "192.168.43.1") >= 120, "swlan0 high priority");
        eq(0, HotspotStats.interfaceScore("rmnet_data0", "10.0.0.1"), "cellular ignored");
        eq(0, HotspotStats.interfaceScore("lo", "127.0.0.1"), "loopback ignored");
        eq(0, HotspotStats.interfaceScore("eth0", "192.168.1.1"), "ethernet ignored");
    }

    private static void testProcNetDevAndArp() {
        String dev = "Inter-|   Receive |  Transmit\n"
                + " face |bytes packets errs drop fifo frame compressed multicast|bytes packets errs drop fifo colls carrier compressed\n"
                + "    lo: 100 1 0 0 0 0 0 0 100 1 0 0 0 0 0 0\n"
                + "   ap0: 123456 500 0 0 0 0 0 0 987654 800 0 0 0 0 0 0\n";
        long[] parsed = HotspotStats.parseProcNetDev(dev, "ap0");
        check(parsed != null, "ap0 found");
        eq(123456L, parsed[0], "rx bytes");
        eq(987654L, parsed[1], "tx bytes");
        check(HotspotStats.parseProcNetDev(dev, "wlan1") == null, "missing iface returns null");

        String arp = "IP address       HW type     Flags       HW address            Mask     Device\n"
                + "192.168.43.12    0x1         0x2         aa:bb:cc:dd:ee:01     *        ap0\n"
                + "192.168.43.15    0x1         0x2         aa:bb:cc:dd:ee:02     *        ap0\n"
                + "192.168.43.18    0x1         0x0         00:00:00:00:00:00     *        ap0\n"
                + "192.168.1.1      0x1         0x2         11:22:33:44:55:66     *        wlan0\n";
        eq(2, HotspotStats.countArpClients(arp, "ap0"), "2 complete ap0 clients");
        eq(1, HotspotStats.countArpClients(arp, "wlan0"), "1 complete wlan0 client");
    }

    private static void testByteAndRateFormatting() {
        eq("0 B", HotspotStats.formatBytes(0), "zero bytes");
        eq("512 B", HotspotStats.formatBytes(512), "sub-KB");
        eq("1.5 KB", HotspotStats.formatBytes(1536), "KB decimal");
        eq("12.5 MB", HotspotStats.formatBytes(12L * 1024 * 1024 + 512 * 1024), "MB decimal");
        eq("1.50 GB", HotspotStats.formatBytes(1536L * 1024 * 1024), "GB decimal");
        eq("0 KB/s", HotspotStats.formatRate(0), "zero rate");
        eq("256 KB/s", HotspotStats.formatRate(256L * 1024), "KB/s");
        eq("2.5 MB/s", HotspotStats.formatRate(2560L * 1024), "MB/s");
    }

    private static void testSessionCounter() {
        HotspotStats.Counter c = new HotspotStats.Counter();
        c.sample("if:ap0", 1000, 500, 1000);
        eq(0L, c.totalBytes(), "baseline sample is 0");
        c.sample("if:ap0", 2000, 750, 2000);
        eq(1250L, c.totalBytes(), "first delta total");
        eq(1000L, c.txBytes(), "tx delta");
        eq(250L, c.rxBytes(), "rx delta");
        eq(1250L, c.rateBytesPerSec(), "rate over 1s");
        // Simulate interface counter reset (raw drops below last)
        c.sample("if:ap0", 300, 100, 3000);
        eq(1650L, c.totalBytes(), "handles counter reset cleanly");
        c.reset();
        eq(0L, c.totalBytes(), "reset zeroes totals");
    }

    private static String repeat(char ch, int n) {
        StringBuilder sb = new StringBuilder(n);
        for (int i = 0; i < n; i++) sb.append(ch);
        return sb.toString();
    }

    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    private static void eq(Object want, Object got, String msg) {
        if (want == null ? got != null : !want.equals(got)) {
            throw new AssertionError(msg + ": expected " + want + ", got " + got);
        }
    }
}
