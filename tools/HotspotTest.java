package org.triprecorderng;

import java.nio.charset.StandardCharsets;

/** Pure-Java unit tests for QrCode and HotspotStats (run in CI without Android SDK). */
public final class HotspotTest {
    public static void main(String[] args) {
        testWifiPayloadEscaping();
        testCredentialValidation();
        testQrEligibility();
        testApValueAndPropNormalization();
        testTetheringErrorClassification();
        testToolLogSanitization();
        testParseH1();
        testQrCodeStructureAndIndependentDecode();
        testHotspotInterfaceScoring();
        testProcNetDevAndArp();
        testByteAndRateFormatting();
        testSessionCounterAndMixedEstimate();
        testStateGuardUnknownAndTransitions();
        testRelayLogic();
        testDataCapAndKeepAlive();
        System.out.println("HotspotTest passed");
    }

    private static void testWifiPayloadEscaping() {
        eq("WIFI:T:WPA;S:BYD_Atto3;P:pass1234;;", QrCode.wifiPayload("BYD_Atto3", "pass1234", false), "standard WPA");
        eq("WIFI:T:nopass;S:FreeCarWiFi;;", QrCode.wifiPayload("FreeCarWiFi", "", true), "explicit open network");
        eq("", QrCode.wifiPayload("SecuredNoPass", "", false), "secured with empty password must withhold QR (never nopass)");
        eq("", QrCode.wifiPayload("", "pass1234", false), "empty SSID withholds QR");
        eq("WIFI:T:WPA;S:A\\;B\\,C\\:D;P:p\\\\\\\"1;;",
                QrCode.wifiPayload("A;B,C:D", "p\\\"1", false), "special character escaping");
    }

    private static void testCredentialValidation() {
        eq(null, HotspotStats.validateCredentials("BYD-Atto3", "pass1234", false), "valid WPA");
        eq(null, HotspotStats.validateCredentials("BYD-Open", "", true), "valid explicit open");
        eq("empty_ssid", HotspotStats.validateCredentials("   ", "pass1234", false), "blank SSID rejected");
        eq("ssid_too_long", HotspotStats.validateCredentials(repeat('A', 33), "pass1234", false), "33-byte ASCII SSID rejected");
        eq("ssid_too_long", HotspotStats.validateCredentials("รถไฟฟ้าบีวายดีแอตโต้สาม", "pass1234", false), "UTF-8 >32 bytes Thai SSID rejected");
        eq("invalid_chars", HotspotStats.validateCredentials("BYD\nBad", "pass1234", false), "newline in SSID rejected");
        eq("invalid_chars", HotspotStats.validateCredentials("BYD-Atto3", "pass123\n4", false), "newline in WPA password rejected");
        eq("invalid_chars", HotspotStats.validateCredentials("BYD-Atto3", "pass123\0", false), "NUL in WPA password rejected");
        eq("empty_pass", HotspotStats.validateCredentials("BYD-Atto3", "", false), "blank WPA password rejected (never open)");
        eq("short_pass", HotspotStats.validateCredentials("BYD-Atto3", "1234567", false), "7-char WPA password rejected");
        eq("pass_too_long", HotspotStats.validateCredentials("BYD-Atto3", repeat('P', 64), false), "64-byte WPA password rejected");
        eq(null, HotspotStats.validateCredentials("BYD-Atto3", repeat('P', 63), false), "63-byte WPA password accepted");
    }

    private static void testQrEligibility() {
        check(!HotspotStats.qrEligible(false, "BYD_Atto3", "pass1234", false), "unconfirmed WPA must not be eligible for Scan-to-connect QR");
        check(!HotspotStats.qrEligible(false, "BYD_Open", "", true), "unconfirmed Open must not be eligible for Scan-to-connect QR");
        check(HotspotStats.qrEligible(true, "BYD_Atto3", "pass1234", false), "confirmed WPA eligible for QR");
        check(HotspotStats.qrEligible(true, "BYD_Open", "", true), "confirmed Open eligible for QR");
        check(!HotspotStats.qrEligible(true, "BYD_Atto3", "", false), "confirmed WPA with missing pass still withheld");
    }

    private static void testApValueAndPropNormalization() {
        eq("BYD", HotspotStats.cleanApValue(" \"BYD\" "), "strips whitespace and matching quotes");
        eq("", HotspotStats.cleanApValue("*"), "rejects Android redacted asterisk");
        eq("", HotspotStats.cleanApValue("BYD\nBad"), "rejects control characters");
        check(HotspotStats.normalizePropApConfig("", "pass1234") == null, "empty SSID yields null");
        String[] withPass = HotspotStats.normalizePropApConfig("\"BYD\"", "secret1234");
        check(withPass != null && "BYD".equals(withPass[0]) && "secret1234".equals(withPass[1])
                && "0".equals(withPass[2]), "present passphrase maps to WPA (0)");
        String[] noPass = HotspotStats.normalizePropApConfig("BYD", "");
        check(noPass != null && "BYD".equals(noPass[0]) && "".equals(noPass[1])
                && "-1".equals(noPass[2]), "blank passphrase yields unknown (-1), never open (1)");
        String[] redactedPass = HotspotStats.normalizePropApConfig("BYD", "*");
        check(redactedPass != null && "".equals(redactedPass[1]) && "-1".equals(redactedPass[2]),
                "redacted passphrase treated as empty unknown (-1)");
    }

    private static void testTetheringErrorClassification() {
        check(HotspotStats.isTetheringRefusal("SecurityException"), "SecurityException is explicit refusal");
        check(HotspotStats.isTetheringRefusal("tether_refused_5"), "tether_refused_5 is explicit refusal");
        check(HotspotStats.isTetheringRefusal("ap_only_unconfirmed"), "ap_only_unconfirmed must not fall back");
        check(HotspotStats.isTetheringRefusal("timeout"), "timeout must not silently fall back to local AP");
        check(!HotspotStats.isTetheringRefusal("NoSuchMethodException"), "missing API allows next method");
        check(!HotspotStats.isTetheringRefusal("no_tethering_service"), "missing service allows next method");
        check(!HotspotStats.isTetheringRefusal("unsupported"), "unsupported allows next method");
    }

    private static void testToolLogSanitization() {
        String secret = "SuperSecretPass99!";
        String raw = "ready=1\nresult=saved\nstate=13\nssid=MyCar\npass=" + secret + "\nopen=0\n"
                + "result=saved pass=" + secret + "\nstate=13 extra\n";
        String safe = HotspotStats.sanitizeToolLog(raw);
        eq("result=saved state=13", safe, "keeps only strictly allowlisted result and state tokens");
        check(!safe.contains(secret), "synthetic secret must never appear in sanitized diagnostic log");
        check(!safe.contains("pass="), "pass= key stripped from diagnostic log");
        check(!safe.contains("ready="), "ready= marker stripped from diagnostic log");
        eq("result=failed:tether_refused_5 state=-1",
                HotspotStats.sanitizeToolLog("result=failed:tether_refused_5\nstate=-1\n"),
                "valid failure token and negative state preserved");
    }

    private static void testParseH1() {
        String[] ok = HotspotStats.parseH1("h1 13 ap0 192.168.43.1 1000 2000 2 0 QllE cGFzczEyMzQ=");
        check(ok != null && ok.length == 10 && "13".equals(ok[1]), "valid 10-token h1 parsed");
        check(HotspotStats.parseH1("h1 11 - - -1 -1 0 -1 - -") != null, "unknown dash/negative-one fields accepted");
        check(HotspotStats.parseH1("h1 13 ap0 192.168.43.1") == null, "truncated h1 rejected");
        check(HotspotStats.parseH1("h1 99 ap0 192.168.43.1 0 0 0 0 - -") == null, "out-of-range apState rejected");
        check(HotspotStats.parseH1("h1 13 ap0 192.168.43.1 -2 0 0 0 - -") == null, "counter below -1 rejected");
        check(HotspotStats.parseH1("h1 13 ap0 192.168.43.1 0 -5 0 0 - -") == null, "rx counter below -1 rejected");
        check(HotspotStats.parseH1("h1 13 ap0 192.168.43.1 0 0 -1 0 - -") == null, "negative clients rejected");
        check(HotspotStats.parseH1("h1 13 ap0;bad 192.168.43.1 0 0 0 0 - -") == null, "invalid iface syntax rejected");
        check(HotspotStats.parseH1("h1 13 ap0 999.168.43.1 0 0 0 0 - -") == null, "invalid IPv4 rejected");
        check(HotspotStats.parseH1("h1 13 ap0 192.168.43.1 0 0 0 0 bad!b64 -") == null, "invalid Base64 token rejected");
        check(HotspotStats.parseH1("t1 1 2 3 4 5 6 7 8 9") == null, "wrong tag rejected");
    }

    private static void testQrCodeStructureAndIndependentDecode() {
        String[] samples = {
            "WIFI:T:nopass;S:BYD;;", // V2 (1 block)
            QrCode.wifiPayload("BYD_ATTO3_5G", "MySecretPass1234", false), // V3/V4
            QrCode.wifiPayload("VeryLongCarHotspotName_12345678",
                    "SuperLongPassphraseWithNumbersAndSymbols!@#1234567890ABCDEF", false), // V5/V6 (multi-block)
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
            // Independent matrix unmask, de-interleave, and UTF-8 byte-mode decode
            String decoded = independentDecodeByteModeM(qr);
            eq(sample, decoded, "independent QR decode matches payload for v" + qr.version);
        }
        check(QrCode.encode(repeat('X', 250)) == null, "oversized payload returns null");
    }

    /** Independent ISO/IEC 18004 Level-M byte-mode decoder verifying the rendered module matrix directly. */
    private static String independentDecodeByteModeM(QrCode qr) {
        int[][] specM = {
            null,
            {26, 10, 1, 16, 0, 0},
            {44, 16, 1, 28, 0, 0},
            {70, 26, 1, 44, 0, 0},
            {100, 18, 2, 32, 0, 0},
            {134, 24, 2, 43, 0, 0},
            {172, 16, 4, 27, 0, 0},
            {196, 18, 4, 31, 0, 0},
            {242, 22, 2, 38, 2, 39},
            {292, 22, 3, 36, 2, 37},
            {346, 26, 4, 43, 1, 44},
        };
        int[][] align = {
            null, {}, {6, 18}, {6, 22}, {6, 26}, {6, 30}, {6, 34},
            {6, 22, 38}, {6, 24, 42}, {6, 26, 46}, {6, 28, 50},
        };
        int v = qr.version;
        int n = qr.size;
        int fmt = readFormatCopy1(qr) ^ 0x5412;
        int ecIndicator = (fmt >>> 13) & 3;
        eq(0, ecIndicator, "EC level M indicator (00)");
        int mask = (fmt >>> 10) & 7;

        boolean[][] func = new boolean[n][n];
        for (int i = 0; i < n; i++) {
            func[6][i] = true;
            func[i][6] = true;
        }
        markSquare(func, n, 0, 0, 9);
        markSquare(func, n, n - 8, 0, 8);
        markSquare(func, n, 0, n - 8, 8);
        for (int i = 0; i < 9; i++) {
            func[8][i] = true;
            func[i][8] = true;
        }
        for (int i = 0; i < 8; i++) {
            func[8][n - 1 - i] = true;
            func[n - 1 - i][8] = true;
        }
        int[] ap = align[v];
        for (int i = 0; i < ap.length; i++) {
            for (int j = 0; j < ap.length; j++) {
                if ((i == 0 && j == 0) || (i == 0 && j == ap.length - 1) || (i == ap.length - 1 && j == 0)) continue;
                markSquare(func, n, ap[i] - 2, ap[j] - 2, 5);
            }
        }
        if (v >= 7) {
            for (int i = 0; i < 18; i++) {
                int a = n - 11 + (i % 3);
                int b = i / 3;
                func[b][a] = true;
                func[a][b] = true;
            }
        }

        int[] sp = specM[v];
        byte[] raw = new byte[sp[0]];
        int bitIdx = 0;
        boolean up = true;
        for (int right = n - 1; right >= 1; right -= 2) {
            if (right == 6) right = 5;
            for (int step = 0; step < n; step++) {
                int y = up ? n - 1 - step : step;
                for (int j = 0; j < 2; j++) {
                    int x = right - j;
                    if (!func[y][x] && bitIdx < raw.length * 8) {
                        boolean dark = qr.get(x, y) ^ maskBit(mask, x, y);
                        if (dark) raw[bitIdx >>> 3] |= (byte) (1 << (7 - (bitIdx & 7)));
                        bitIdx++;
                    }
                }
            }
            up = !up;
        }

        // De-interleave data codewords from blocks
        int g1B = sp[2], g1D = sp[3], g2B = sp[4], g2D = sp[5];
        int numBlocks = g1B + g2B;
        byte[][] blocks = new byte[numBlocks][];
        for (int b = 0; b < numBlocks; b++) blocks[b] = new byte[b < g1B ? g1D : g2D];
        int pos = 0;
        int maxD = Math.max(g1D, g2D);
        for (int i = 0; i < maxD; i++) {
            for (int b = 0; b < numBlocks; b++) {
                if (i < blocks[b].length) blocks[b][i] = raw[pos++];
            }
        }
        byte[] data = new byte[g1B * g1D + g2B * g2D];
        int dPos = 0;
        for (byte[] blk : blocks) {
            System.arraycopy(blk, 0, data, dPos, blk.length);
            dPos += blk.length;
        }

        int mode = readBits(data, 0, 4);
        eq(4, mode, "byte mode indicator");
        int countBits = v <= 9 ? 8 : 16;
        int len = readBits(data, 4, countBits);
        byte[] payload = new byte[len];
        for (int i = 0; i < len; i++) {
            payload[i] = (byte) readBits(data, 4 + countBits + i * 8, 8);
        }
        return new String(payload, StandardCharsets.UTF_8);
    }

    private static void markSquare(boolean[][] f, int n, int x0, int y0, int side) {
        for (int dy = 0; dy < side; dy++) {
            for (int dx = 0; dx < side; dx++) {
                int x = x0 + dx, y = y0 + dy;
                if (x >= 0 && x < n && y >= 0 && y < n) f[y][x] = true;
            }
        }
    }

    private static boolean maskBit(int mask, int x, int y) {
        switch (mask) {
            case 0: return ((y + x) & 1) == 0;
            case 1: return (y & 1) == 0;
            case 2: return x % 3 == 0;
            case 3: return (y + x) % 3 == 0;
            case 4: return (((y / 2) + (x / 3)) & 1) == 0;
            case 5: return ((y * x) % 2) + ((y * x) % 3) == 0;
            case 6: return ((((y * x) % 2) + ((y * x) % 3)) & 1) == 0;
            case 7: return ((((y + x) % 2) + ((y * x) % 3)) & 1) == 0;
            default: return false;
        }
    }

    private static int readBits(byte[] buf, int bitOffset, int count) {
        int val = 0;
        for (int i = 0; i < count; i++) {
            int pos = bitOffset + i;
            int bit = (buf[pos >>> 3] >>> (7 - (pos & 7))) & 1;
            val = (val << 1) | bit;
        }
        return val;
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

    private static void testSessionCounterAndMixedEstimate() {
        HotspotStats.Counter c = new HotspotStats.Counter();
        c.sample("if:ap0", 1000, 500, 1000);
        eq(0L, c.totalBytes(), "baseline sample is 0");
        check(!c.isMixedEstimate(), "pure ap0 session is not mixed estimate");
        c.sample("if:ap0", 2000, 750, 2000);
        eq(1250L, c.totalBytes(), "first delta total");
        eq(1000L, c.txBytes(), "tx delta");
        eq(250L, c.rxBytes(), "rx delta");
        eq(1250L, c.rateBytesPerSec(), "rate over 1s");
        // Simulate interface counter reset (raw drops below last)
        c.sample("if:ap0", 300, 100, 3000);
        eq(1650L, c.totalBytes(), "handles counter reset cleanly");
        long[] fresh = c.snapshot(4000);
        eq(1650L, fresh[0], "atomic total matches");
        check(fresh[3] > 0L, "rate stays fresh within stale window");
        long[] stale = c.snapshot(7000);
        eq(1650L, stale[0], "total preserved when stale");
        eq(0L, stale[3], "stale rate expires to 0 after 3.5s");
        // Fallback to mobile makes session sticky mixedEstimate even after returning to if:ap0
        c.sample("mobile", 5000, 5000, 8000);
        c.sample("mobile", 5500, 5200, 9000);
        check(c.isMixedEstimate(), "mobile fallback marks session as mixed estimate");
        c.sample("if:ap0", 400, 150, 10000);
        c.sample("if:ap0", 600, 250, 11000);
        check(c.isMixedEstimate(), "mixed estimate remains sticky after returning to ap0");
        c.reset();
        eq(0L, c.totalBytes(), "reset zeroes totals");
        check(!c.isMixedEstimate(), "reset clears mixed estimate flag");
    }

    private static void testStateGuardUnknownAndTransitions() {
        HotspotStats.StateGuard g = new HotspotStats.StateGuard();
        check(!g.apply(-1), "initial unknown does not reset");
        check(!g.isEnabled() && g.effectiveApState() == -1, "initial unknown stays unknown (not Off)");

        check(g.apply(13), "transition to ENABLED starts session");
        check(g.isEnabled() && g.effectiveApState() == 13, "enabled after AP_STATE_ENABLED");

        // 2 transient UNKNOWN polls preserve active state without wiping session counters
        check(!g.apply(-1), "1st unknown poll must not reset counter");
        check(g.isEnabled() && g.effectiveApState() == 13, "1st unknown stays within grace window");
        check(!g.apply(-1), "2nd unknown poll must not reset counter");
        check(g.isEnabled() && g.effectiveApState() == 13, "2nd unknown stays within grace window");

        // 3rd consecutive UNKNOWN exits grace cleanly as UNKNOWN (-1) without wiping counter
        check(!g.apply(-1), "3rd unknown poll does not wipe counter prematurely");
        check(!g.isEnabled() && g.effectiveApState() == -1, "3rd unknown reports UNKNOWN state");

        // Recovery to ENABLED resumes session without wiping counter
        check(!g.apply(13), "recovery from transient unknown preserves counter");
        check(g.isEnabled() && g.effectiveApState() == 13, "recovered to enabled");

        // DISABLING reports 10 without prematurely resetting until confirmed DISABLED
        check(!g.apply(10), "DISABLING does not wipe counter early");
        check(!g.isEnabled() && g.effectiveApState() == 10, "DISABLING state preserved");

        // Confirmed DISABLED resets session
        check(g.apply(11), "confirmed DISABLED resets session");
        check(!g.isEnabled() && g.effectiveApState() == 11, "DISABLED state confirmed");
    }

    private static void testRelayLogic() {
        try {
            // Client subnet restriction (exact /24 + IPv4-mapped IPv6)
            check(RelayLogic.isAllowedClient(java.net.InetAddress.getByName("192.168.43.12"), "192.168.43.1"),
                    "AP subnet IPv4 client allowed");
            check(RelayLogic.isAllowedClient(java.net.InetAddress.getByAddress(
                    new byte[]{0,0,0,0,0,0,0,0,0,0,(byte)0xFF,(byte)0xFF,(byte)192,(byte)168,43,25}), "192.168.43.1"),
                    "IPv4-mapped IPv6 AP subnet client allowed");
            check(!RelayLogic.isAllowedClient(java.net.InetAddress.getByName("192.168.1.10"), "192.168.43.1"),
                    "other LAN subnet rejected");
            check(!RelayLogic.isAllowedClient(java.net.InetAddress.getByName("127.0.0.1"), "192.168.43.1"),
                    "loopback client rejected on AP listener");

            // Destination egress policy
            check(RelayLogic.isAllowedDestination("example.com", java.net.InetAddress.getByName("93.184.216.34")),
                    "public IPv4 allowed");
            check(RelayLogic.isAllowedDestination("example.com", java.net.InetAddress.getByName("64:ff9b::5db8:d822")),
                    "NAT64 IPv6 allowed");
            check(!RelayLogic.isAllowedDestination("localhost", java.net.InetAddress.getByName("93.184.216.34")),
                    "localhost hostname rejected");
            check(!RelayLogic.isAllowedDestination("x.test", java.net.InetAddress.getByName("127.0.0.1")),
                    "loopback destination rejected");
            check(!RelayLogic.isAllowedDestination("x.test", java.net.InetAddress.getByName("192.168.43.1")),
                    "private AP IP destination rejected");
            check(!RelayLogic.isAllowedDestination("x.test", java.net.InetAddress.getByName("10.0.0.1")),
                    "RFC1918 10/8 destination rejected");
            check(!RelayLogic.isAllowedDestination("x.test", java.net.InetAddress.getByName("169.254.169.254")),
                    "link-local destination rejected");
            check(!RelayLogic.isAllowedDestination("x.test", java.net.InetAddress.getByName("0.0.0.0")),
                    "unspecified destination rejected");

            // CONNECT authority parsing
            RelayLogic.Target t1 = RelayLogic.parseConnectTarget("captive.apple.com:443");
            check(t1 != null && "captive.apple.com".equals(t1.host) && t1.port == 443, "standard CONNECT target");
            RelayLogic.Target t2 = RelayLogic.parseConnectTarget("[64:ff9b::1]:443");
            check(t2 != null && "64:ff9b::1".equals(t2.host) && t2.port == 443, "IPv6 CONNECT target");
            check(RelayLogic.parseConnectTarget("bad:0") == null, "port 0 rejected");
            check(RelayLogic.parseConnectTarget("bad:99999") == null, "port >65535 rejected");
            check(RelayLogic.parseConnectTarget("::1:443") == null, "unbracketed IPv6 rejected");

            // Plain HTTP request rewriting and proxy header stripping
            String raw = "GET http://captive.apple.com/hotspot-detect.html?a=1 HTTP/1.1\r\n"
                    + "Host: captive.apple.com\r\n"
                    + "Proxy-Authorization: Bearer secret-token\r\n"
                    + "Proxy-Connection: keep-alive\r\n"
                    + "Authorization: Basic origin-ok\r\n\r\n";
            String rewritten = RelayLogic.buildOriginHttpRequest(raw,
                    RelayLogic.originTarget(new java.net.URI("http://captive.apple.com/hotspot-detect.html?a=1")));
            check(rewritten != null, "valid plain HTTP request rewritten");
            check(rewritten.startsWith("GET /hotspot-detect.html?a=1 HTTP/1.1\r\n"), "rewritten to origin-form");
            check(!rewritten.contains("Proxy-Authorization") && !rewritten.contains("secret-token"),
                    "Proxy-Authorization stripped");
            check(!rewritten.contains("Proxy-Connection"), "Proxy-Connection stripped");
            check(rewritten.contains("Authorization: Basic origin-ok\r\n"), "origin Authorization preserved");
            check(RelayLogic.buildOriginHttpRequest(
                    "GET http://a.test/ HTTP/1.1\r\nHost: a.test\r\n folded: bad\r\n\r\n", "/") == null,
                    "folded header rejected");
            check(RelayLogic.buildOriginHttpRequest(
                    "GET http://a.test/ HTTP/1.1\r\nBad Header: x\r\n\r\n", "/") == null,
                    "invalid header name rejected");

            // Lock-free admission gate
            RelayLogic.AdmissionGate gate = new RelayLogic.AdmissionGate(2);
            check(gate.tryAcquire() && gate.tryAcquire() && !gate.tryAcquire(), "admission gate enforces cap");
            gate.release();
            check(gate.tryAcquire(), "admission gate releases slot");
            gate.release();
            gate.release();
            gate.release();
            eq(0, gate.current(), "admission gate never goes negative");
        } catch (Exception e) {
            throw new AssertionError("RelayLogic test threw: " + e.getMessage(), e);
        }
    }

    private static void testDataCapAndKeepAlive() {
        HotspotStats.DataCap cap = new HotspotStats.DataCap();
        long mb = HotspotStats.DataCap.BYTES_PER_MB;
        cap.init(2L * mb);
        eq(5L * mb, cap.totalBytes(3L * mb), "totalBytes sums persisted + unfolded session");
        eq(-1L, cap.maybeCheckpoint(3L * mb, false), "under 8 MB does not checkpoint");
        eq(11L * mb, cap.maybeCheckpoint(9L * mb, false), "checkpoints at >= 8 MB");
        eq(11L * mb, cap.totalBytes(9L * mb), "checkpoint does not double-count");
        check(!cap.checkTrip(0L, 50L * mb), "cap 0 means unlimited");
        check(!cap.checkTrip(15L, 9L * mb), "under cap does not trip");
        check(cap.checkTrip(15L, 13L * mb), "trips once total reaches cap");
        check(!cap.checkTrip(15L, 14L * mb), "does not re-trip after already tripped");
        eq(15L * mb, cap.foldAndResetSession(13L * mb), "fold keeps prior usage across session restart");
        eq(17L * mb, cap.totalBytes(2L * mb), "new session adds onto persisted usage");
        cap.resetAll();
        eq(0L, cap.totalBytes(0L), "resetAll zeroes cumulative usage");
        check(!cap.isTripped(), "resetAll clears tripped flag");

        HotspotStats.KeepAliveGuard ka = new HotspotStats.KeepAliveGuard();
        check(ka.allowRetry(1000L), "first retry allowed");
        check(!ka.allowRetry(5000L), "cooldown blocks immediate retry");
        check(ka.allowRetry(31_000L), "retry allowed after 30s cooldown");
        check(ka.allowRetry(61_000L), "3rd retry allowed");
        check(ka.allowRetry(91_000L), "4th retry allowed");
        check(ka.allowRetry(121_000L), "5th retry allowed");
        check(!ka.allowRetry(200_000L), "stops after MAX_RETRIES");
        ka.reset();
        eq(0, ka.retries(), "reset clears retry count");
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
