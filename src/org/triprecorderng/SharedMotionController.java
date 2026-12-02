package org.triprecorderng;

/** Presentation timing for the dashboard and shell. Never writes telemetry. */
final class SharedMotionController {
    enum Mode { OFF, REDUCED, FULL }
    /** A slow compositor can cost more than drawing the destination directly. No idle polling. */
    static final class NavigationBudget {
        private long lastFrame, retryAfter;
        private int lateFrames;

        boolean available(long now) { return now >= retryAfter; }
        void begin() { lastFrame = 0; lateFrames = 0; }
        boolean frame(long now) {
            long gap = now - lastFrame;
            if (lastFrame != 0 && gap >= 32) lateFrames++;
            else if (gap > 0) lateFrames = 0;
            lastFrame = now;
            if (lateFrames < 2) return true;
            retryAfter = now + 10000;
            return false;
        }
    }
    static Mode navigationMode(Mode requested, boolean enabled, boolean touchExploration, boolean parked) {
        if (!enabled || touchExploration || requested == Mode.OFF) return Mode.OFF;
        return parked ? requested : Mode.REDUCED;
    }

    enum NavigationProfile {
        CLASSIC(150, 4, 1f, false), GTR(150, 7, 1.5f), NISMO(140, 6, 1.4f),
        TYPE_R(145, 6, 1.6f), GR(160, 6, 1.3f), N(155, 6, 1.4f),
        RS(165, 5, 1.2f), TAYCAN(200, 8, 1.1f), XTREME(175, 7, 1.3f), EVO(150, 6, 1.4f);

        final int duration, distanceDp;
        final float deceleration;
        final boolean horizontal;
        NavigationProfile(int duration, int distanceDp, float deceleration) {
            this(duration, distanceDp, deceleration, true);
        }
        NavigationProfile(int duration, int distanceDp, float deceleration, boolean horizontal) {
            this.duration = duration;
            this.distanceDp = distanceDp;
            this.deceleration = deceleration;
            this.horizontal = horizontal;
        }
        int duration(Mode mode) { return mode == Mode.FULL ? duration : mode == Mode.REDUCED ? 100 : 0; }
    }
    private boolean consumed;
    private long start = -1;
    private int duration;
    static boolean stationary(double speed) {
        return !Double.isNaN(speed) && !Double.isInfinite(speed) && speed == 0;
    }
    void begin(long now, Mode mode, double speed, boolean parkedConfirmed) {
        if (consumed) return;
        consumed = true;
        if (mode == Mode.OFF || !parkedConfirmed || !stationary(speed)) return;
        duration = mode == Mode.FULL ? 1200 : 650;
        start = now;
    }
    void cancel() { start = -1; consumed = true; }
    float frame(long now, double speed, boolean parkedConfirmed) {
        if (start < 0) return 0;
        if (!parkedConfirmed || !stationary(speed) || now < start || now-start >= duration) {
            cancel(); return 0;
        }
        float t = (float)(now-start)/duration;
        return t < .65f ? t/.65f : (1-t)/.35f;
    }
    // Decorative intensity only; the actual power needle and number remain direct.
    private float accent;
    private long accentStart = -1;
    private float from, target;
    private int accentDuration;
    float powerAccent(long now, Mode mode, double power) {
        if (mode == Mode.OFF || Double.isNaN(power) || Double.isInfinite(power)) {
            accent = from = target = 0; accentStart = -1; return 0;
        }
        if (accentStart >= 0) {
            float t = Math.max(0, Math.min(1, (float)(now-accentStart)/accentDuration));
            accent = from + (target-from)*t;
            if (t >= 1) accentStart = -1;
        }
        float next = (float)Math.min(1, Math.abs(power)/100);
        if (Math.abs(next-target) >= .02f || (next == 0 && target != 0)) {
            from = accent; target = next; accentStart = now;
            accentDuration = mode == Mode.FULL ? 180 : 100;
        }
        return accent;
    }
    boolean powerActive() { return accentStart >= 0; }
    /** Interpolate only instrument geometry, never a displayed measurement. */
    static final class Gauge {
        private double value = Double.NaN, from, target;
        private long start = -1;
        private int duration;

        double update(long now, Mode mode, double reading) {
            if (!Double.isFinite(reading) || !Double.isFinite(value) || mode == Mode.OFF || reading == 0) {
                start = -1;
                return value = target = reading;
            }
            if (start >= 0) {
                double t = Math.max(0, Math.min(1, (double)(now - start) / duration));
                value = from + (target - from) * t * (2 - t);
                if (t == 1) start = -1;
            }
            if (target != reading) {
                if (value * reading < 0) value = 0;
                from = value;
                target = reading;
                start = now;
                duration = mode == Mode.FULL ? 130 : 100;
            }
            return value;
        }
        boolean active() { return start >= 0; }
    }
    boolean active() { return start >= 0; }
}
