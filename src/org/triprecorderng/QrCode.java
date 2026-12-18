package org.triprecorderng;

import java.nio.charset.StandardCharsets;

/**
 * Pure-Java ISO/IEC 18004 QR Code encoder (Byte mode, Error Correction Level M, Versions 1..10)
 * plus Wi-Fi QR payload formatting ("WIFI:T:WPA;S:...;P:...;;"). No external dependencies.
 */
final class QrCode {
    final int version;
    final int size;
    private final boolean[][] modules;

    private QrCode(int version, int size, boolean[][] modules) {
        this.version = version;
        this.size = size;
        this.modules = modules;
    }

    boolean get(int x, int y) {
        return x >= 0 && x < size && y >= 0 && y < size && modules[y][x];
    }

    /**
     * Formats a standard Wi-Fi QR payload recognized by iOS and Android cameras.
     * Returns "" when SSID is missing or when a secured network has an unknown/empty password
     * (never downgrades a secured network with missing passphrase to nopass).
     */
    static String wifiPayload(String ssid, String password, boolean open) {
        String s = ssid == null ? "" : ssid;
        String p = password == null ? "" : password;
        if (s.isEmpty()) return "";
        if (open) {
            return "WIFI:T:nopass;S:" + escapeWifi(s) + ";;";
        }
        if (p.isEmpty()) return "";
        return "WIFI:T:WPA;S:" + escapeWifi(s) + ";P:" + escapeWifi(p) + ";;";
    }

    /** Escapes \, ;, ,, ", and : as required by the Wi-Fi QR URI convention. */
    static String escapeWifi(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 4);
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '\\' || ch == ';' || ch == ',' || ch == '"' || ch == ':') {
                sb.append('\\');
            }
            sb.append(ch);
        }
        return sb.toString();
    }

    // ISO/IEC 18004 Table 9 for EC Level M, versions 1..10:
    // {totalCodewords, ecPerBlock, g1Blocks, g1Data, g2Blocks, g2Data}
    private static final int[][] SPEC_M = {
        null,
        {26, 10, 1, 16, 0, 0},   // V1
        {44, 16, 1, 28, 0, 0},   // V2
        {70, 26, 1, 44, 0, 0},   // V3
        {100, 18, 2, 32, 0, 0},  // V4
        {134, 24, 2, 43, 0, 0},  // V5
        {172, 16, 4, 27, 0, 0},  // V6
        {196, 18, 4, 31, 0, 0},  // V7
        {242, 22, 2, 38, 2, 39}, // V8
        {292, 22, 3, 36, 2, 37}, // V9
        {346, 26, 4, 43, 1, 44}, // V10
    };

    private static final int[][] ALIGN = {
        null,
        {},
        {6, 18},
        {6, 22},
        {6, 26},
        {6, 30},
        {6, 34},
        {6, 22, 38},
        {6, 24, 42},
        {6, 26, 46},
        {6, 28, 50},
    };

    /** Encodes UTF-8 text into a QR Code (EC Level M). Returns null if text exceeds V10 capacity (213 bytes). */
    static QrCode encode(String text) {
        if (text == null) return null;
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        int version = pickVersion(bytes.length);
        if (version < 0) return null;
        int[] sp = SPEC_M[version];
        int dataCodewords = sp[2] * sp[3] + sp[4] * sp[5];

        byte[] data = buildDataCodewords(bytes, version, dataCodewords);
        byte[] allCodewords = addErrorCorrection(data, sp);

        int size = 17 + 4 * version;
        boolean[][] func = new boolean[size][size];
        boolean[][] base = new boolean[size][size];
        drawFunctionPatterns(version, size, base, func);
        drawCodewords(allCodewords, size, base, func);

        int bestMask = 0;
        int bestPenalty = Integer.MAX_VALUE;
        boolean[][] bestModules = null;
        for (int mask = 0; mask < 8; mask++) {
            boolean[][] cand = applyMask(base, func, size, mask);
            drawFormatBits(size, cand, mask);
            int p = penaltyScore(cand, size);
            if (p < bestPenalty) {
                bestPenalty = p;
                bestMask = mask;
                bestModules = cand;
            }
        }
        if (bestModules == null) {
            bestModules = applyMask(base, func, size, bestMask);
            drawFormatBits(size, bestModules, bestMask);
        }
        return new QrCode(version, size, bestModules);
    }

    private static int pickVersion(int byteLen) {
        for (int v = 1; v < SPEC_M.length; v++) {
            int[] sp = SPEC_M[v];
            int dataBytes = sp[2] * sp[3] + sp[4] * sp[5];
            int countBits = v <= 9 ? 8 : 16;
            int neededBits = 4 + countBits + byteLen * 8;
            if (neededBits <= dataBytes * 8) return v;
        }
        return -1;
    }

    private static byte[] buildDataCodewords(byte[] bytes, int version, int dataCodewords) {
        int capBits = dataCodewords * 8;
        byte[] out = new byte[dataCodewords];
        int bitPos = 0;
        bitPos = appendBits(out, bitPos, 0x4, 4); // Byte mode
        bitPos = appendBits(out, bitPos, bytes.length, version <= 9 ? 8 : 16);
        for (byte b : bytes) {
            bitPos = appendBits(out, bitPos, b & 0xFF, 8);
        }
        int term = Math.min(4, capBits - bitPos);
        bitPos = appendBits(out, bitPos, 0, term);
        int rem = bitPos & 7;
        if (rem != 0) bitPos += 8 - rem;
        int padIdx = 0;
        for (int i = bitPos >>> 3; i < dataCodewords; i++) {
            out[i] = (byte) ((padIdx++ & 1) == 0 ? 0xEC : 0x11);
        }
        return out;
    }

    private static int appendBits(byte[] buf, int bitPos, int value, int len) {
        for (int i = len - 1; i >= 0; i--) {
            if (((value >>> i) & 1) != 0) {
                buf[bitPos >>> 3] |= (byte) (1 << (7 - (bitPos & 7)));
            }
            bitPos++;
        }
        return bitPos;
    }

    private static byte[] addErrorCorrection(byte[] data, int[] sp) {
        int total = sp[0];
        int ecLen = sp[1];
        int g1Blocks = sp[2], g1Data = sp[3];
        int g2Blocks = sp[4], g2Data = sp[5];
        int numBlocks = g1Blocks + g2Blocks;
        byte[][] dataBlocks = new byte[numBlocks][];
        byte[][] ecBlocks = new byte[numBlocks][];
        byte[] gen = rsGenerator(ecLen);

        int offset = 0;
        for (int b = 0; b < numBlocks; b++) {
            int len = b < g1Blocks ? g1Data : g2Data;
            byte[] block = new byte[len];
            System.arraycopy(data, offset, block, 0, len);
            offset += len;
            dataBlocks[b] = block;
            ecBlocks[b] = rsRemainder(block, gen);
        }

        byte[] result = new byte[total];
        int pos = 0;
        int maxData = Math.max(g1Data, g2Data);
        for (int i = 0; i < maxData; i++) {
            for (int b = 0; b < numBlocks; b++) {
                if (i < dataBlocks[b].length) result[pos++] = dataBlocks[b][i];
            }
        }
        for (int i = 0; i < ecLen; i++) {
            for (int b = 0; b < numBlocks; b++) {
                result[pos++] = ecBlocks[b][i];
            }
        }
        return result;
    }

    private static byte[] rsGenerator(int degree) {
        byte[] gen = new byte[degree];
        gen[degree - 1] = 1;
        int root = 1;
        for (int i = 0; i < degree; i++) {
            for (int j = 0; j < degree; j++) {
                gen[j] = (byte) gfMul(gen[j] & 0xFF, root);
                if (j + 1 < degree) gen[j] ^= gen[j + 1];
            }
            root = gfMul(root, 2);
        }
        return gen;
    }

    private static byte[] rsRemainder(byte[] data, byte[] gen) {
        int degree = gen.length;
        byte[] rem = new byte[degree];
        for (byte b : data) {
            int factor = (b ^ rem[0]) & 0xFF;
            System.arraycopy(rem, 1, rem, 0, degree - 1);
            rem[degree - 1] = 0;
            for (int i = 0; i < degree; i++) {
                rem[i] ^= (byte) gfMul(gen[i] & 0xFF, factor);
            }
        }
        return rem;
    }

    private static int gfMul(int x, int y) {
        int z = 0;
        for (int i = 7; i >= 0; i--) {
            z = (z << 1) ^ ((z >>> 7) * 0x11D);
            z ^= ((y >>> i) & 1) * x;
        }
        return z;
    }

    private static void setFunc(boolean[][] m, boolean[][] func, int x, int y, boolean dark) {
        m[y][x] = dark;
        func[y][x] = true;
    }

    private static void drawFunctionPatterns(int version, int size, boolean[][] m, boolean[][] func) {
        // Timing patterns
        for (int i = 0; i < size; i++) {
            setFunc(m, func, 6, i, (i & 1) == 0);
            setFunc(m, func, i, 6, (i & 1) == 0);
        }
        // Finder patterns + separators
        drawFinder(m, func, size, 3, 3);
        drawFinder(m, func, size, size - 4, 3);
        drawFinder(m, func, size, 3, size - 4);

        // Alignment patterns
        int[] pos = ALIGN[version];
        for (int i = 0; i < pos.length; i++) {
            for (int j = 0; j < pos.length; j++) {
                if ((i == 0 && j == 0) || (i == 0 && j == pos.length - 1) || (i == pos.length - 1 && j == 0)) {
                    continue;
                }
                drawAlignment(m, func, pos[i], pos[j]);
            }
        }

        // Reserve format info cells (drawn properly per mask)
        for (int i = 0; i <= 5; i++) setFunc(m, func, 8, i, false);
        setFunc(m, func, 8, 7, false);
        setFunc(m, func, 8, 8, false);
        setFunc(m, func, 7, 8, false);
        for (int i = 9; i < 15; i++) setFunc(m, func, 14 - i, 8, false);
        for (int i = 0; i < 8; i++) setFunc(m, func, size - 1 - i, 8, false);
        for (int i = 8; i < 15; i++) setFunc(m, func, 8, size - 15 + i, false);
        setFunc(m, func, 8, size - 8, true); // Dark module

        // Version info (V7+)
        if (version >= 7) {
            int rem = version << 12;
            for (int i = 17; i >= 12; i--) {
                if (((rem >>> i) & 1) != 0) rem ^= (0x1F25 << (i - 12));
            }
            int bits = (version << 12) | rem;
            for (int i = 0; i < 18; i++) {
                boolean bit = ((bits >>> i) & 1) != 0;
                int a = size - 11 + (i % 3);
                int b = i / 3;
                setFunc(m, func, a, b, bit);
                setFunc(m, func, b, a, bit);
            }
        }
    }

    private static void drawFinder(boolean[][] m, boolean[][] func, int size, int cx, int cy) {
        for (int dy = -4; dy <= 4; dy++) {
            for (int dx = -4; dx <= 4; dx++) {
                int x = cx + dx, y = cy + dy;
                if (x < 0 || x >= size || y < 0 || y >= size) continue;
                int dist = Math.max(Math.abs(dx), Math.abs(dy));
                setFunc(m, func, x, y, dist != 2 && dist != 4);
            }
        }
    }

    private static void drawAlignment(boolean[][] m, boolean[][] func, int cx, int cy) {
        for (int dy = -2; dy <= 2; dy++) {
            for (int dx = -2; dx <= 2; dx++) {
                int dist = Math.max(Math.abs(dx), Math.abs(dy));
                setFunc(m, func, cx + dx, cy + dy, dist != 1);
            }
        }
    }

    private static void drawFormatBits(int size, boolean[][] m, int mask) {
        // EC Level M has 2-bit indicator 00
        int data = mask & 7;
        int rem = data << 10;
        for (int i = 14; i >= 10; i--) {
            if (((rem >>> i) & 1) != 0) rem ^= (0x537 << (i - 10));
        }
        int bits = ((data << 10) | rem) ^ 0x5412;

        for (int i = 0; i <= 5; i++) m[i][8] = ((bits >>> i) & 1) != 0;
        m[7][8] = ((bits >>> 6) & 1) != 0;
        m[8][8] = ((bits >>> 7) & 1) != 0;
        m[8][7] = ((bits >>> 8) & 1) != 0;
        for (int i = 9; i < 15; i++) m[8][14 - i] = ((bits >>> i) & 1) != 0;

        for (int i = 0; i < 8; i++) m[8][size - 1 - i] = ((bits >>> i) & 1) != 0;
        for (int i = 8; i < 15; i++) m[size - 15 + i][8] = ((bits >>> i) & 1) != 0;
        m[size - 8][8] = true;
    }

    private static void drawCodewords(byte[] data, int size, boolean[][] m, boolean[][] func) {
        int bitIdx = 0;
        int totalBits = data.length * 8;
        boolean upward = true;
        for (int right = size - 1; right >= 1; right -= 2) {
            if (right == 6) right = 5;
            for (int step = 0; step < size; step++) {
                int y = upward ? size - 1 - step : step;
                for (int j = 0; j < 2; j++) {
                    int x = right - j;
                    if (!func[y][x] && bitIdx < totalBits) {
                        m[y][x] = ((data[bitIdx >>> 3] >>> (7 - (bitIdx & 7))) & 1) != 0;
                        bitIdx++;
                    }
                }
            }
            upward = !upward;
        }
    }

    private static boolean[][] applyMask(boolean[][] base, boolean[][] func, int size, int mask) {
        boolean[][] out = new boolean[size][size];
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                boolean invert = false;
                if (!func[y][x]) {
                    switch (mask) {
                        case 0: invert = ((y + x) & 1) == 0; break;
                        case 1: invert = (y & 1) == 0; break;
                        case 2: invert = x % 3 == 0; break;
                        case 3: invert = (y + x) % 3 == 0; break;
                        case 4: invert = (((y / 2) + (x / 3)) & 1) == 0; break;
                        case 5: invert = ((y * x) % 2) + ((y * x) % 3) == 0; break;
                        case 6: invert = ((((y * x) % 2) + ((y * x) % 3)) & 1) == 0; break;
                        case 7: invert = ((((y + x) % 2) + ((y * x) % 3)) & 1) == 0; break;
                        default: break;
                    }
                }
                out[y][x] = base[y][x] ^ invert;
            }
        }
        return out;
    }

    private static int penaltyScore(boolean[][] m, int size) {
        int score = 0;
        // Rule 1: adjacent modules in row/col with same color
        for (int y = 0; y < size; y++) {
            int run = 1;
            for (int x = 1; x < size; x++) {
                if (m[y][x] == m[y][x - 1]) {
                    run++;
                } else {
                    if (run >= 5) score += 3 + (run - 5);
                    run = 1;
                }
            }
            if (run >= 5) score += 3 + (run - 5);
        }
        for (int x = 0; x < size; x++) {
            int run = 1;
            for (int y = 1; y < size; y++) {
                if (m[y][x] == m[y - 1][x]) {
                    run++;
                } else {
                    if (run >= 5) score += 3 + (run - 5);
                    run = 1;
                }
            }
            if (run >= 5) score += 3 + (run - 5);
        }
        // Rule 2: 2x2 blocks of same color
        for (int y = 0; y < size - 1; y++) {
            for (int x = 0; x < size - 1; x++) {
                boolean c = m[y][x];
                if (c == m[y][x + 1] && c == m[y + 1][x] && c == m[y + 1][x + 1]) score += 3;
            }
        }
        // Rule 3: finder-like 1:1:3:1:1 patterns with 4 light modules on either side
        for (int y = 0; y < size; y++) {
            for (int x = 0; x <= size - 11; x++) {
                if (finderLikeRow(m, y, x)) score += 40;
            }
        }
        for (int x = 0; x < size; x++) {
            for (int y = 0; y <= size - 11; y++) {
                if (finderLikeCol(m, x, y)) score += 40;
            }
        }
        // Rule 4: balance of dark modules
        int dark = 0;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                if (m[y][x]) dark++;
            }
        }
        int total = size * size;
        int k = Math.abs(dark * 20 - total * 10) / total;
        score += k * 10;
        return score;
    }

    private static boolean finderLikeRow(boolean[][] m, int y, int x) {
        boolean a = m[y][x] && !m[y][x + 1] && m[y][x + 2] && m[y][x + 3] && m[y][x + 4]
                && !m[y][x + 5] && m[y][x + 6] && !m[y][x + 7] && !m[y][x + 8] && !m[y][x + 9] && !m[y][x + 10];
        boolean b = !m[y][x] && !m[y][x + 1] && !m[y][x + 2] && !m[y][x + 3] && m[y][x + 4]
                && !m[y][x + 5] && m[y][x + 6] && m[y][x + 7] && m[y][x + 8] && !m[y][x + 9] && m[y][x + 10];
        return a || b;
    }

    private static boolean finderLikeCol(boolean[][] m, int x, int y) {
        boolean a = m[y][x] && !m[y + 1][x] && m[y + 2][x] && m[y + 3][x] && m[y + 4][x]
                && !m[y + 5][x] && m[y + 6][x] && !m[y + 7][x] && !m[y + 8][x] && !m[y + 9][x] && !m[y + 10][x];
        boolean b = !m[y][x] && !m[y + 1][x] && !m[y + 2][x] && !m[y + 3][x] && m[y + 4][x]
                && !m[y + 5][x] && m[y + 6][x] && m[y + 7][x] && m[y + 8][x] && !m[y + 9][x] && m[y + 10][x];
        return a || b;
    }
}
