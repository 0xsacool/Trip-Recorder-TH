package org.triprecorderng;

import android.content.Context;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.InetSocketAddress;
import java.net.Socket;

/**
 * A connection to the helper of its own, for what has to answer within a fraction of a second (the turn signal)
 * and so cannot wait behind the recorder's once-a-second reads on the shared connection.
 */
final class HelperLink {
    private static final int MAX_LINE_CHARS = 1024;
    private final Context ctx;
    private Socket socket;
    private BufferedReader in;
    private PrintWriter out;
    private String lastReply = "";
    private int gear = -1;
    private String lastFgPkg = "";

    HelperLink(Context ctx) {
        this.ctx = ctx.getApplicationContext();
    }

    /** Opens the connection and checks the helper is the exact version this build expects. */
    synchronized boolean connect() {
        close();
        Socket s = null;
        try {
            s = new Socket();
            s.connect(new InetSocketAddress("127.0.0.1", HelperVehicle.PORT), 800);
            s.setSoTimeout(1500);
            socket = s;
            in = new BufferedReader(new InputStreamReader(s.getInputStream()));
            out = new PrintWriter(s.getOutputStream(), true);
            out.println(HelperLauncher.token(ctx));
            String hello = readBoundedLine(in, MAX_LINE_CHARS);
            if (!matchesVersion(hello, Helper.VERSION)) {
                close();
                return false;
            }
            return true;
        } catch (IOException e) {
            if (s != null && socket == null) {
                try { s.close(); } catch (IOException ignored) {}
            }
            close();
            return false;
        }
    }

    /** Matches "ok <version>" or "ok <version> ..." by exact version token rather than substring. */
    private static boolean matchesVersion(String hello, String expected) {
        if (hello == null || expected == null) return false;
        String[] parts = hello.trim().split("\\s+");
        return parts.length >= 2 && "ok".equals(parts[0]) && expected.equals(parts[1]);
    }

    synchronized boolean connected() {
        return socket != null;
    }

    /** The turn signal (1 off, 2 and 3 left, 4 and 5 right), or -1 when it cannot be read. */
    synchronized int turn() {
        if (socket == null) return -1;
        try {
            out.println("turn");
            String line = readBoundedLine(in, MAX_LINE_CHARS);
            if (line == null) throw new IOException("helper closed the connection");
            TelemetryOverlayModel.TurnReply rep = TelemetryOverlayModel.parseT1Reply(line);
            if (rep == null) {
                lastReply = "invalid_t1";
                close();
                return -1;
            }
            lastReply = line;
            gear = rep.gear;
            return rep.turnState;
        } catch (IOException e) {
            close();
            return -1;
        }
    }

    /** Starts (1) or stops (2) the head-unit-to-instrument projection, or just reads it (0); returns the state, or -1. */
    synchronized int projection(int state) {
        return ask("proj " + state, "p1");
    }

    /** Queries hotspot telemetry from the shell helper; returns validated "h1 ..." line or null. */
    synchronized String hotspot() {
        if (socket == null) return null;
        try {
            out.println("hotspot");
            String line = readBoundedLine(in, MAX_LINE_CHARS);
            if (line == null) throw new IOException("helper closed the connection");
            if (HotspotStats.parseH1(line) == null) {
                // Drop desynced or malformed session rather than reusing stale wire bytes
                lastReply = "invalid_h1";
                close();
                return null;
            }
            // Do not store credential-bearing h1 line in lastReply (which may be logged)
            lastReply = "h1 ok";
            return line;
        } catch (IOException e) {
            close();
            return null;
        }
    }

    private int ask(String request, String tag) {
        if (socket == null) return -1;
        try {
            out.println(request);
            String line = readBoundedLine(in, MAX_LINE_CHARS);
            if (line == null) throw new IOException("helper closed the connection");
            lastReply = line;
            String[] p = line.split(" ");
            if (p.length < 2 || !p[0].equals(tag)) {
                close(); // drop desynchronized wire stream
                return -1;
            }
            if ("nan".equals(p[1])) return -1; // legitimate unreadable projection reply (p1 nan); keep socket open
            try {
                return Integer.parseInt(p[1]);
            } catch (NumberFormatException e) {
                close();
                return -1;
            }
        } catch (IOException e) {
            close();
            return -1;
        }
    }

    /** Queries Display 0 foreground home status ("f1 <1|0|-1> <pkg>"); fails closed on protocol error. */
    synchronized int foreground() {
        if (socket == null) return TelemetryOverlayModel.LAUNCHER_UNKNOWN;
        try {
            out.println("fg");
            String line = readBoundedLine(in, MAX_LINE_CHARS);
            if (line == null) throw new IOException("helper closed the connection");
            TelemetryOverlayModel.ForegroundReply rep = TelemetryOverlayModel.parseF1Reply(line);
            if (rep == null) {
                lastReply = "invalid_f1";
                close();
                return TelemetryOverlayModel.LAUNCHER_UNKNOWN;
            }
            lastFgPkg = rep.pkg;
            return rep.state;
        } catch (IOException e) {
            close();
            return TelemetryOverlayModel.LAUNCHER_UNKNOWN;
        }
    }

    synchronized String lastFgPkg() {
        return lastFgPkg;
    }

    /** The gearbox mode from the last turn reading (1 = P, 4 = D), or -1 when it was not there. */
    synchronized int gear() {
        return gear;
    }

    /** The helper's last answer in full, for the log. */
    synchronized String lastReply() {
        return lastReply;
    }

    /**
     * Reads one strictly LF-terminated line up to {@code maxChars}.
     * Rejects unterminated EOF frames and strips only a single trailing CR immediately preceding LF
     * (embedded CR bytes remain in the string so strict parsers reject injected frames).
     */
    private static String readBoundedLine(BufferedReader r, int maxChars) throws IOException {
        StringBuilder sb = new StringBuilder();
        int ch;
        while ((ch = r.read()) != -1) {
            if (ch == '\n') {
                int len = sb.length();
                if (len > 0 && sb.charAt(len - 1) == '\r') {
                    sb.setLength(len - 1);
                }
                return sb.toString();
            }
            if (sb.length() >= maxChars) throw new IOException("helper reply exceeded max length");
            sb.append((char) ch);
        }
        return null; // unterminated EOF is a protocol failure
    }

    synchronized void close() {
        try {
            if (socket != null) socket.close();
        } catch (IOException ignored) {
            // nothing to do
        }
        socket = null;
        in = null;
        out = null;
        gear = -1;
        lastFgPkg = "";
    }
}
