package org.triprecorderng;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.location.Location;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.SystemClock;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * Foreground service that records trips the way the stock My Car app does:
 *  - a trip is one ignition cycle (power level ON ... OFF); if the ignition level cannot be read,
 *    a trip starts when the car moves and ends after a few minutes standing still;
 *  - at the start it takes 7 baseline samples of the cumulative counters (median);
 *  - speed is sampled several times a second and integrated into distance;
 *  - the trip row is rewritten every 30 seconds and once more at the end.
 * It never writes anything to the vehicle: it only reads.
 */
public class RecorderService extends Service {
    // ---- timing and thresholds -------------------------------------------------------------
    private static final long TICK_MS = 250;
    private static final long POWER_POLL_MS = 1000;
    private static final long NET_POLL_MS = 30_000;
    private static final long SLOW_POLL_MS = 5000;
    private static final long SAVE_MOVING_MS = 30_000;
    private static final long SAVE_IDLE_MS = 10_000;
    private static final long POINT_MS = 3000;
    /** While standing still a point is still stored (speed 0, battery, position), just less often. */
    private static final long IDLE_POINT_MS = 10_000;
    private static final double MOTION_START_KMH = 5.0;
    private static final long MOTION_START_HOLD_MS = 3000;
    private static final double MOVING_KMH = 1.0;
    private static final int BASELINE_SAMPLES = 7;
    private static final double MIN_KEEP_KM = 0.05;
    private static final long RESUME_WINDOW_MS = 10 * 60_000;
    // approximate "harsh" thresholds (the stock app downloads its own from BYD's server)
    private static final double HARD_ACCEL_MS2 = 2.8;
    private static final double HARD_BRAKE_MS2 = -3.3;
    private static final long EVENT_DEBOUNCE_MS = 2000;

    private static final String CHANNEL = "recorder";
    private static final int NOTIF_ID = 1;

    /** Snapshot read by the UI. */
    static final class Live {
        volatile boolean running;
        volatile long startedWall;
        volatile long lastTickWall;
        volatile String vehicle = "none";
        volatile String error = "";
        volatile double speed = Double.NaN;
        volatile double motorPower = Double.NaN;
        volatile long motorPowerWall;
        volatile double frontRpm = Double.NaN;
        volatile long frontRpmWall;
        volatile long driveWall;
        volatile long driveMono;
        volatile double power = Double.NaN;
        volatile double soc = Double.NaN;
        volatile double elec = Double.NaN;
        volatile double odo = Double.NaN;
        volatile double fuelPct = Double.NaN;
        volatile double elecRange = Double.NaN;
        volatile double fuelRange = Double.NaN;
        // Replace one whole snapshot atomically; no synthetic zeros for missing sensors.
        volatile double[] telemetry = new double[]{Double.NaN, Double.NaN, Double.NaN,
                Double.NaN, Double.NaN, Double.NaN};
        volatile long telemetryWall;
        volatile boolean tripActive;
        volatile double tripKm;
        volatile long tripSec;
        volatile boolean gps;
        volatile boolean gpsFix;
    }

    static final Live live = new Live();
    /** Set by the resumed Activity only while a live dashboard is visible. */
    static volatile boolean dashboardVisible;
    /** Set by TelemetryOverlay while the floating telemetry window is visible on screen. */
    static volatile boolean telemetryOverlayVisible;
    /** The trip being recorded right now (read-only for the UI), or null. */
    static volatile Trip current;
    static final VehicleProviderHolder holder = new VehicleProviderHolder();

    static final class VehicleProviderHolder {
        volatile VehicleProvider provider;
    }

    private HandlerThread thread;
    private Handler handler;
    private VehicleProvider provider;
    private Gps gps;
    private TripDb db;
    private ChargeRecorder charges;
    private NotificationManager nm;

    // ---- trip state ------------------------------------------------------------------------
    private Trip trip;
    /** Tells the driving of the running trip from the car standing parked (see DriveSplit). */
    private DriveSplit split;
    private int baselineLeft;
    private final List<Double> bOdo = new ArrayList<>();
    private final List<Double> bElec = new ArrayList<>();
    private final List<Double> bSoc = new ArrayList<>();
    private final List<Double> bFuel = new ArrayList<>();
    private final List<Double> bEv = new ArrayList<>();
    private final List<Double> bHev = new ArrayList<>();
    private final List<double[]> pending = new ArrayList<>();
    private final List<double[]> pendingEvents = new ArrayList<>();
    private final ArrayDeque<double[]> speedHist = new ArrayDeque<>(); // {elapsedMs, kmh}

    private long lastTickMs;
    private long lastPowerPollMs;
    private long lastNetPollMs;
    private long lastSlowPollMs;
    private long lastSaveMs;
    private long lastPointMs;
    private long lastOnMs;
    private long lastMoveMs;
    private long lastAccelEvt;
    private long lastBrakeEvt;
    private long lastNotifMs;
    private long lastLiveMs;
    private long lastMotorPollMs;
    private boolean rpmAvailable;
    private final Trip.MotorEnergy motorEnergy = new Trip.MotorEnergy();
    private int lastTelemetryMask = -1;
    private double lastAlt;
    private double lastBearing;
    private boolean ignitionWasKnown = true;
    private boolean ignitionWasOn;
    private long lastDistLogMs;
    private long lastDataMs;
    private long motionSinceMs;
    private long serviceStartMs;
    private double power = Double.NaN;

    @Override public void onCreate() {
        super.onCreate();
        Diag.init(this);
        Diag.log("service onCreate");
        serviceStartMs = SystemClock.elapsedRealtime();
        Prefs.noteRun(this);
        nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel(
                CHANNEL, L.t("Trip recording"), NotificationManager.IMPORTANCE_LOW));
        startForeground(NOTIF_ID, buildNotification(L.t("Starting...")));
        if (!Prefs.isMainUser()) {
            // BYD runs a second Android user for its other display; recording there would only duplicate work
            Diag.log("service not needed in secondary user " + android.os.Process.myUid() / 100000);
            stopForeground(true);
            stopSelf();
            return;
        }

        db = TripDb.get(this);
        gps = new Gps(this);
        charges = new ChargeRecorder(this, db, gps);
        provider = new VehicleProvider(this, gps);
        holder.provider = provider;
        thread = new HandlerThread("trip-recorder");
        thread.start();
        handler = new Handler(thread.getLooper());
        handler.post(() -> {
            gps.start(thread.getLooper());
            provider.probe();
            resumeOrCloseOpenTrip();
            charges.resume();
            ChargeRecorder.repairSplits(this, db);
            Tweaks.ensureRoaming(this, true, "service start");
            Tweaks.avasStart(this, "service start", false);
            Hotspot.autoStart(this, "service start");
            lastTickMs = SystemClock.elapsedRealtime();
            handler.postDelayed(tick, TICK_MS);
            final Context app = getApplicationContext();
            Thread st = new Thread(() -> DriveSplit.backfill(app), "drive-split");
            st.setDaemon(true);
            st.start();
            if (Prefs.autoBackup(this)) {
                Thread bt = new Thread(() -> {
                    Backup.migrateOldFolders(app);
                    Backup.writeMissing(app);
                }, "backup-catchup");
                bt.setDaemon(true);
                bt.start();
            }
        });

        registerReceiver(shutdownReceiver, new IntentFilter(Intent.ACTION_SHUTDOWN));
        live.running = true;
        live.startedWall = System.currentTimeMillis();
        if (Prefs.telemetryFloating(this) && Prefs.linkEnabled(this)) {
            Hotspot.ensureSafetyWatcher(this);
        }
        TelemetryOverlay.sync(this);
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        TelemetryOverlay.sync(this);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (!Prefs.isMainUser()) return START_NOT_STICKY;
        if (gps != null && handler != null) handler.post(() -> gps.start(thread.getLooper()));
        return START_STICKY;
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }

    @Override public void onDestroy() {
        Diag.log("service onDestroy");
        live.running = false;
        if (!Prefs.isMainUser()) {
            super.onDestroy();
            return;
        }
        BlindSpot.shutdown();
        Hotspot.shutdown();
        TelemetryOverlay.shutdown();
        try {
            unregisterReceiver(shutdownReceiver);
        } catch (Throwable ignored) {
            // not registered
        }
        if (handler != null) {
            handler.removeCallbacksAndMessages(null);
            handler.post(() -> {
                if (trip != null) saveTrip(true);
                if (charges != null) charges.flush();
                gps.stop();
            });
        }
        if (thread != null) thread.quitSafely();
        super.onDestroy();
    }

    private final class ShutdownReceiver extends BroadcastReceiver {
        @Override public void onReceive(Context c, Intent i) {
            onShutdownBroadcast();
        }
    }

    private final BroadcastReceiver shutdownReceiver = new ShutdownReceiver();

    private void onShutdownBroadcast() {
        Diag.log("shutdown broadcast");
        if (handler == null) return;
        handler.post(() -> {
            if (trip != null) endTrip("shutdown");
        });
    }

    // ---- main loop -------------------------------------------------------------------------
    private final class Tick implements Runnable {
        @Override public void run() {
            try {
                step();
            } catch (Throwable t) {
                Diag.log("tick error", t);
            }
            if (handler != null) handler.postDelayed(this, TICK_MS);
        }
    }

    private final Runnable tick = new Tick();

    private void step() {
        long now = SystemClock.elapsedRealtime();
        long wall = System.currentTimeMillis();
        double dt = Math.min(2.0, (now - lastTickMs) / 1000.0);
        lastTickMs = now;

        Vehicle v = provider.get();
        if (Prefs.linkEnabled(this) && (v == null || v instanceof GpsVehicle)) {
            HelperLauncher.ensureAsync(this, false); // throttled by its own back-off
        }
        Tweaks.ensureRoaming(this, false, "periodic check");
        Tweaks.ensureAvas(this, "periodic check");
        BlindSpot.sync(this);
        Hotspot.ensureWatcher(this);
        if (v instanceof HelperVehicle && now - lastNetPollMs >= NET_POLL_MS) {
            lastNetPollMs = now;
            Tweaks.noteNet(this, ((HelperVehicle) v).net());
        }
        live.lastTickWall = wall;
        live.gps = gps.isStarted();
        live.gpsFix = gps.fresh(5000) != null;
        if (v == null) {
            motorEnergy.reset();
            live.vehicle = "none";
            live.soc = live.elecRange = live.speed = Double.NaN;
            live.motorPower = Double.NaN;
            live.motorPowerWall = 0;
            live.frontRpm=Double.NaN;live.frontRpmWall=0;rpmAvailable=false;
            lastMotorPollMs = 0;
            live.driveWall = 0;
            live.driveMono = 0;
            live.telemetryWall = 0;
            live.error = "no vehicle data path (" + provider.report().replace('\n', ' ') + ")";
            TelemetryOverlay.onServiceTick(this);
            maybeNotify(now, L.t("No vehicle data"));
            return;
        }
        if (!v.name().equals(live.vehicle)) {
            motorEnergy.reset();
            live.telemetryWall = 0;
            live.driveWall = 0;
            live.driveMono = 0;
            live.motorPower = Double.NaN;
            live.motorPowerWall = 0;
            live.frontRpm=Double.NaN;live.frontRpmWall=0;rpmAvailable=false;
            lastMotorPollMs = 0;
            live.soc = live.elecRange = Double.NaN;
            lastLiveMs = 0;
        }
        live.vehicle = v.name();
        live.error = v.lastError();
        // Preserve speed sampling and trip recording cadence. Collect motor power at 1 Hz
        // while recording off-screen or showing the floating telemetry window; the visible dashboard may request faster updates.
        boolean visible = dashboardVisible;
        boolean overlayActive = telemetryOverlayVisible;
        long motorInterval = (trip != null || overlayActive) && !visible ? 1000
                : DashboardRefresh.motorMs(Prefs.performanceRefresh(this), visible);
        boolean pollMotor = (visible || overlayActive || trip != null)
                && DashboardRefresh.due(now, lastMotorPollMs, motorInterval);
        double speed = v.sampleSpeed(pollMotor);
        live.speed = speed;
        if (pollMotor) {
            live.motorPower = v.motorPowerKw();
            live.frontRpm = MotorRpm.plausible(v.frontMotorRpm(),speed);
            live.frontRpmWall = System.currentTimeMillis();
            boolean available=Double.isFinite(live.frontRpm);
            if(available!=rpmAvailable){rpmAvailable=available;Diag.log("front motor RPM "+(available?"available ("+Math.round(live.frontRpm)+" rpm)":"unavailable")+" via "+v.name());}
            if (trip != null) motorEnergy.add(trip, SystemClock.elapsedRealtime(), live.motorPower);
            live.motorPowerWall = System.currentTimeMillis();
            lastMotorPollMs = now;
        }
        live.driveWall = System.currentTimeMillis();
        live.driveMono = SystemClock.elapsedRealtime();
        if (!Double.isNaN(speed)) lastDataMs = now;
        charges.update(v, wall, now);
        if (now - lastLiveMs >= 5000) {
            lastLiveMs = now;
            live.soc = v.socPercent();
            live.telemetry = v.telemetry();
            live.telemetryWall = wall;
            // Reuse the existing slow telemetry outside the dashboard/overlay, avoiding a second power read.
            if (!visible && !overlayActive && trip == null) {
                live.motorPower = live.telemetry[2];
                live.motorPowerWall = System.currentTimeMillis();
                lastMotorPollMs = now;
            }
            int mask = 0;
            for (int i = 0; i < live.telemetry.length; i++)
                if (Vehicle.valid(live.telemetry[i])) mask |= 1 << i;
            if (mask != lastTelemetryMask) {
                lastTelemetryMask = mask;
                Diag.log("telemetry " + v.name() + " [tempMin,tempMax,driveKW,chargeV,cellMin,cellMax] "
                        + java.util.Arrays.toString(live.telemetry));
            }
            live.fuelPct = v.fuelPercent();
            live.elecRange = v.elecRangeKm();
            live.fuelRange = v.fuelRangeKm();
        }
        TelemetryOverlay.onServiceTick(this);

        if (now - lastPowerPollMs >= POWER_POLL_MS) {
            power = v.powerLevel();
            lastPowerPollMs = now;
            live.power = power;
        }
        boolean ignitionKnown = !Double.isNaN(power) && power != 255;
        boolean ignitionOn = ignitionKnown && (power == 2 || power == 3 || power == 4);
        if (ignitionOn && !ignitionWasOn) {
            Tweaks.avasStart(this, "ignition on", false);
            Hotspot.autoStart(this, "ignition on");
        }
        if (ignitionKnown) ignitionWasOn = ignitionOn;
        boolean moving = !Double.isNaN(speed) && speed >= MOVING_KMH;

        if (trip == null) {
            // right after the service starts, give the data link a moment so the trip's baseline
            // (battery, energy, odometer) is taken from BYD data rather than missing
            if (Prefs.linkEnabled(this) && v instanceof GpsVehicle
                    && now - serviceStartMs < 25_000) {
                maybeNotify(now, L.t("Connecting to the car's data..."));
                return;
            }
            boolean start;
            if (ignitionKnown) {
                start = ignitionOn;
            } else {
                // movement must be real: at least 5 km/h for 3 seconds in a row
                if (!Double.isNaN(speed) && speed >= MOTION_START_KMH) {
                    if (motionSinceMs == 0) motionSinceMs = now;
                } else {
                    motionSinceMs = 0;
                }
                start = motionSinceMs != 0 && now - motionSinceMs >= MOTION_START_HOLD_MS;
            }
            if (start) motionSinceMs = 0;
            if (start) startTrip(v, ignitionKnown ? "ignition" : "motion", now, wall);
            else maybeNotify(now, ignitionKnown ? L.t("Waiting for ignition") : L.t("Waiting for movement"));
            return;
        }

        // ---- running trip ----
        trip.lastUpdateMs = wall;
        if (ignitionOn) lastOnMs = now;
        if (moving) lastMoveMs = now;

        Location distanceFix = gps.fresh(3000);
        double gpsSpeed = distanceFix != null && distanceFix.hasSpeed() && (!distanceFix.hasAccuracy() || distanceFix.getAccuracy() <= 50) ? distanceFix.getSpeed() * 3.6 : Double.NaN;
        DistanceCalibration.sampleGps(trip, gpsSpeed, speed, dt);
        if (!Double.isNaN(speed)) {
            if (v instanceof GpsVehicle) trip.gpsFallbackKm += speed * dt / 3600.0;
            integrate(speed, dt, now);
            detectEvents(speed, now);
        }
        updateJourney(v, wall);

        if (baselineLeft > 0) {
            takeBaselineSample(v);
        } else if (now - lastSlowPollMs >= SLOW_POLL_MS) {
            lastSlowPollMs = now;
            refreshEnd(v);
        }

        if (!Double.isNaN(speed) && now - lastPointMs >= (moving ? POINT_MS : IDLE_POINT_MS)) {
            lastPointMs = now;
            recordPoint(wall, speed, moving);
            feedSplit(wall, speed);
        }

        long saveEvery = moving ? SAVE_MOVING_MS : SAVE_IDLE_MS;
        if (now - lastSaveMs >= saveEvery) saveTrip(false);
        if (moving && now - lastDistLogMs >= 300_000) {
            lastDistLogMs = now;
            Diag.log(String.format(java.util.Locale.US, "distance: shown %.2f km, speed integral %.2f, car counter %s",
                    trip.distanceKm, trip.speedKm, Double.isNaN(trip.journeyAcc) ? "n/a"
                    : String.format(java.util.Locale.US, "%.2f", trip.journeyAcc)));
        }

        live.tripActive = true;
        live.tripKm = trip.distanceKm;
        live.tripSec = trip.durationSec();
        maybeNotify(now, L.f("Recording: %.1f km", trip.distanceKm));

        // ---- end conditions ----
        boolean ignitionTrip = "ignition".equals(trip.mode);
        if (ignitionTrip && ignitionKnown != ignitionWasKnown) {
            ignitionWasKnown = ignitionKnown;
            Diag.log(ignitionKnown ? "ignition readable again, trip rules back to normal"
                    : "ignition not readable (data link down?): keeping the trip open");
        }
        TripEnd.Reason why = TripEnd.decide(ignitionTrip, ignitionKnown, ignitionOn, now, lastOnMs, lastMoveMs, lastDataMs);
        switch (why) {
            case NONE:
                break;
            case IGNITION_OFF:
                endTrip("ignition off");
                break;
            case IGNITION_UNREADABLE:
                // the time of the last sign of life, not now, is when the trip really ended
                endTrip("ignition unreadable for a long time", wall - (now - Math.max(lastOnMs, lastMoveMs)));
                break;
            case NO_DATA:
                endTrip("no speed data");
                break;
            default:
                endTrip("stopped");
        }
    }

    // ---- trip lifecycle --------------------------------------------------------------------
    private void startTrip(Vehicle v, String mode, long now, long wall) {
        motorEnergy.reset();
        trip = new Trip();
        trip.distanceMode = Prefs.distanceMode(this);
        trip.distanceFactor = trip.distanceMode == DistanceCalibration.CALIBRATED ? Prefs.distanceFactor(this) : 1.0;
        trip.id = UUID.randomUUID().toString();
        trip.startMs = wall;
        trip.lastUpdateMs = wall;
        trip.mode = mode;
        baselineLeft = BASELINE_SAMPLES;
        bOdo.clear();
        bElec.clear();
        bSoc.clear();
        bFuel.clear();
        bEv.clear();
        bHev.clear();
        pending.clear();
        pendingEvents.clear();
        speedHist.clear();
        lastOnMs = now;
        lastMoveMs = now;
        lastDataMs = now;
        lastSaveMs = now;
        lastSlowPollMs = now;
        lastPointMs = 0;
        Location l = Prefs.recordRoute(this) ? gps.fresh(10_000) : null;
        if (l != null) {
            trip.startLat = l.getLatitude();
            trip.startLon = l.getLongitude();
        }
        split = new DriveSplit();
        db.upsert(trip);
        current = trip;
        Diag.log("trip started (" + mode + ") " + trip.id);
    }

    private void takeBaselineSample(Vehicle v) {
        bOdo.add(v.odometerKm());
        bElec.add(v.totalElecConsumption());
        bSoc.add(v.socPercent());
        bFuel.add(v.totalFuelLitres());
        bEv.add(v.evMileageKm());
        bHev.add(v.hevMileageKm());
        baselineLeft--;
        if (baselineLeft == 0) {
            trip.odoStartKm = median(bOdo);
            trip.elecStart = median(bElec);
            trip.socStart = median(bSoc);
            trip.fuelStart = median(bFuel);
            trip.evStart = median(bEv);
            trip.hevStart = median(bHev);
            trip.odoEndKm = trip.odoStartKm;
            trip.elecEnd = trip.elecStart;
            trip.socEnd = trip.socStart;
            trip.fuelEnd = trip.fuelStart;
            trip.evEnd = trip.evStart;
            trip.hevEnd = trip.hevStart;
            Diag.log("baseline: odo=" + trip.odoStartKm + " elec=" + trip.elecStart
                    + " soc=" + trip.socStart);
        }
    }

    /** Adds what the car's own trip counter says; this, not the speedometer integral, is the trip distance. */
    private void updateJourney(Vehicle v, long wall) {
        double reading = v.journeyKm();
        double scale = Prefs.speedScale(this);
        if (Double.isNaN(trip.journeyAcc) && !Double.isNaN(reading) && reading >= 0 && reading <= 999_999) {
            trip.journeyGpsSeedKm = trip.gpsFallbackKm;
            trip.journeyGpsSeedRawKm = trip.gpsFallbackKm * scale;
        }
        JourneyTracker.update(trip, reading, scale, wall);
        DistanceCalibration.update(trip);
    }

    private void refreshEnd(Vehicle v) {
        updateJourney(v, System.currentTimeMillis());
        double odo = v.odometerKm();
        double elec = v.totalElecConsumption();
        double soc = v.socPercent();
        if (!Double.isNaN(odo)) {
            if (Double.isNaN(trip.odoStartKm)) trip.odoStartKm = odo; // data link came up late
            trip.odoEndKm = odo;
        }
        if (!Double.isNaN(elec)) {
            if (Double.isNaN(trip.elecStart)) trip.elecStart = elec;
            trip.elecEnd = elec;
        }
        if (!Double.isNaN(soc)) {
            if (Double.isNaN(trip.socStart)) trip.socStart = soc;
            trip.socEnd = soc;
        }
        double fuel = v.totalFuelLitres();
        double ev = v.evMileageKm();
        double hev = v.hevMileageKm();
        if (!Double.isNaN(fuel)) {
            if (Double.isNaN(trip.fuelStart)) trip.fuelStart = fuel;
            trip.fuelEnd = fuel;
        }
        if (!Double.isNaN(ev)) {
            if (Double.isNaN(trip.evStart)) trip.evStart = ev;
            trip.evEnd = ev;
        }
        if (!Double.isNaN(hev)) {
            if (Double.isNaN(trip.hevStart)) trip.hevStart = hev;
            trip.hevEnd = hev;
        }
        live.odo = odo;
        live.elec = elec;
        live.soc = soc;
    }

    private void integrate(double speed, double dt, long now) {
        trip.speedKm += speed * dt / 3600.0;
        DistanceCalibration.update(trip);
        if (speed >= MOVING_KMH) trip.movingSec += dt; else trip.idleSec += dt;
        if (speed > trip.maxSpeedKmh) trip.maxSpeedKmh = speed;
        speedHist.addLast(new double[]{now, speed});
        while (speedHist.size() > 2 && now - speedHist.peekFirst()[0] > 2000) speedHist.pollFirst();
    }

    private void detectEvents(double speed, long now) {
        double[] ref = null;
        for (double[] s : speedHist) {
            if (now - s[0] >= 900) ref = s; else break;
        }
        if (ref == null) return;
        double dtS = (now - ref[0]) / 1000.0;
        if (dtS <= 0) return;
        double a = (speed - ref[1]) / 3.6 / dtS;
        if (a >= HARD_ACCEL_MS2 && ref[1] >= 1 && now - lastAccelEvt > EVENT_DEBOUNCE_MS) {
            trip.hardAccel++;
            lastAccelEvt = now;
            recordEvent(0, a);
        } else if (a <= HARD_BRAKE_MS2 && ref[1] >= 10 && now - lastBrakeEvt > EVENT_DEBOUNCE_MS) {
            trip.hardBrake++;
            lastBrakeEvt = now;
            recordEvent(1, a);
        }
    }

    /** Remembers where a hard acceleration (type 0) or braking (type 1) happened, for the trip map. */
    private void recordEvent(int type, double accel) {
        Location l = Prefs.recordRoute(this) ? gps.fresh(5000) : null;
        pendingEvents.add(new double[]{System.currentTimeMillis(), type,
                l != null ? l.getLatitude() : Double.NaN, l != null ? l.getLongitude() : Double.NaN,
                accel});
    }

    private void recordPoint(long wall, double carSpeed, boolean moving) {
        if (!Prefs.recordRoute(this)) return; // the user switched the route (GPS track) off
        Location l = gps.fresh(5000);
        double lat, lon, alt, gpsKmh, bearing;
        if (l != null) {
            lat = l.getLatitude();
            lon = l.getLongitude();
            alt = l.hasAltitude() ? l.getAltitude() : 0;
            gpsKmh = l.hasSpeed() ? l.getSpeed() * 3.6 : 0;
            bearing = l.hasBearing() ? l.getBearing() : 0;
            lastAlt = alt;
            lastBearing = bearing;
        } else if (!moving && !Double.isNaN(trip.endLat)) {
            // parked without a GPS fix (garage): the car has not moved, so the last position still holds
            lat = trip.endLat;
            lon = trip.endLon;
            alt = lastAlt;
            gpsKmh = 0;
            bearing = lastBearing;
        } else {
            return;
        }
        if (Double.isNaN(trip.startLat)) {
            trip.startLat = lat;
            trip.startLon = lon;
        }
        trip.endLat = lat;
        trip.endLon = lon;
        pending.add(new double[]{wall, lat, lon, alt, gpsKmh, carSpeed, bearing, trip.socEnd, trip.elecEnd});
    }

    /** Gives the sample to the driving/parked split and keeps its result in the trip (never lets it break recording). */
    private void feedSplit(long wall, double speed) {
        try {
            if (split == null) split = new DriveSplit();
            split.add(wall, speed, trip.elecEnd, trip.socEnd);
            split.applyTo(trip);
        } catch (Throwable x) {
            Diag.log("drive split failed", x);
        }
    }

    private void saveTrip(boolean final_) {
        if (trip == null) return;
        try {
            lastSaveMs = SystemClock.elapsedRealtime();
            db.upsert(trip);
            if (!pending.isEmpty()) {
                db.addPoints(trip.id, new ArrayList<>(pending));
                pending.clear();
            }
            if (!pendingEvents.isEmpty()) {
                db.addEvents(trip.id, new ArrayList<>(pendingEvents));
                pendingEvents.clear();
            }
        } catch (Throwable t) {
            Diag.log("save failed", t);
        }
    }

    private void endTrip(String reason) {
        endTrip(reason, 0);
    }

    /** endWall > 0 backdates the end of the trip to that time (wall clock, ms). */
    private void endTrip(String reason, long endWall) {
        if (trip == null) return;
        Vehicle v = provider.get();
        if (v != null) refreshEnd(v);
        long wall = endWall > trip.startMs ? endWall : System.currentTimeMillis();
        trip.ended = true;
        trip.endMs = wall;
        trip.lastUpdateMs = wall;
        ignitionWasKnown = true;
        try {
            if (split != null) {
                split.finish();
                split.applyTo(trip);
            }
        } catch (Throwable x) {
            Diag.log("drive split failed", x);
        }
        saveTrip(true);
        double observed = JourneyTracker.observedScale(trip);
        if (!Double.isNaN(observed) && trip.gpsFallbackKm < 0.01) {
            double next = 0.7 * Prefs.speedScale(this) + 0.3 * observed;
            Prefs.setSpeedScale(this, next);
            Diag.log(String.format(java.util.Locale.US, "speed scale: trip %.3f -> stored %.3f", observed, next));
        }
        Diag.log(String.format(java.util.Locale.US,
                "trip ended (%s): %.2f km (speed integral %.2f, car counter %s), %d s, max %.0f km/h", reason,
                trip.distanceKm, trip.speedKm,
                Double.isNaN(trip.journeyAcc) ? "n/a" : String.format(java.util.Locale.US, "%.1f", trip.journeyAcc),
                trip.durationSec(), trip.maxSpeedKmh));
        if (Math.max(trip.distanceKm, Double.isNaN(trip.rawDistanceKm) ? 0 : trip.rawDistanceKm) < MIN_KEEP_KM) {
            db.delete(trip.id);
            Diag.log("trip discarded (too short)");
        } else if (Prefs.autoBackup(this)) {
            Backup.write(this, trip);
        }
        trip = null;
        motorEnergy.reset();
        split = null;
        current = null;
        baselineLeft = 0;
        live.tripActive = false;
        live.tripKm = 0;
        live.tripSec = 0;
    }

    /** After a service restart or reboot: continue a recent open trip, or close a stale one. */
    private void resumeOrCloseOpenTrip() {
        Trip open = db.lastOpen();
        if (open == null) return;
        long wall = System.currentTimeMillis();
        if (wall - open.lastUpdateMs <= RESUME_WINDOW_MS) {
            trip = open;
            motorEnergy.reset();
            current = open;
            baselineLeft = 0;
            try {
                split = DriveSplit.replay(db.points(open.id));   // carry on from what the stored samples say
                split.applyTo(trip);
            } catch (Throwable x) {
                split = new DriveSplit();
            }
            if (Double.isNaN(trip.speedKm) || trip.speedKm == 0) trip.speedKm = Double.isNaN(trip.rawDistanceKm) ? trip.distanceKm : trip.rawDistanceKm;
            long now = SystemClock.elapsedRealtime();
            lastOnMs = now;
            lastMoveMs = now;
            lastDataMs = now;
            lastSaveMs = now;
            lastSlowPollMs = now;
            Diag.log("resumed open trip " + open.id);
        } else {
            open.ended = true;
            open.endMs = open.lastUpdateMs;
            if (Math.max(open.distanceKm, Double.isNaN(open.rawDistanceKm) ? 0 : open.rawDistanceKm) < MIN_KEEP_KM) db.delete(open.id); else db.upsert(open);
            Diag.log("closed stale trip " + open.id);
        }
    }

    // ---- helpers ---------------------------------------------------------------------------
    private static double median(List<Double> in) {
        List<Double> v = new ArrayList<>();
        for (Double d : in) if (d != null && !Double.isNaN(d)) v.add(d);
        if (v.isEmpty()) return Double.NaN;
        Collections.sort(v);
        return v.get((v.size() - 1) / 2);
    }

    private void maybeNotify(long now, String text) {
        if (now - lastNotifMs < 30_000) return;
        lastNotifMs = now;
        try {
            nm.notify(NOTIF_ID, buildNotification(text));
        } catch (Throwable ignored) {
            // cosmetic only
        }
    }

    private Notification buildNotification(String text) {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, CHANNEL)
                .setContentTitle("EV TripLog")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }
}

