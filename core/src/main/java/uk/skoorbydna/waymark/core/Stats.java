package uk.skoorbydna.waymark.core;

/** Time, distance and speed for the current outing, worked out from the GPS fixes the navigator already gets. */
public final class Stats {
    public double distance;        // metres actually travelled
    public long movingMs;          // time spent moving
    public double speed;           // current speed, m/s
    public double heading = Double.NaN; // direction of travel from GPS, degrees
    public double altitude = Double.NaN; // latest GPS height, metres
    private long startMs = -1, lastMs;
    private double lastLat, lastLon;

    // Pausing: the Time field leaves out paused periods.
    public boolean paused;              // paused with the Pause button
    public boolean autoPaused;          // stopped moving for a while (if auto-pause is on)
    public boolean autoPause;           // setting
    private long pausedMs, pauseStart = -1, lastMoving = -1;
    private boolean reanchor;

    /** Pause / resume from the button. While paused, fixes are ignored. */
    public void setPaused(boolean p, long now) {
        if (p == paused) return;
        paused = p;
        if (p) {
            if (pauseStart < 0) pauseStart = now;
        } else {
            if (pauseStart >= 0) { pausedMs += Math.max(0, now - pauseStart); pauseStart = -1; }
            autoPaused = false;
            reanchor = true; // don't count the jump from where you paused
            lastMoving = now;
        }
    }

    public boolean isPaused() { return paused || autoPaused; }

    /** gpsSpeed / gpsBearing may be NaN when the fix has none. */
    public void add(double lat, double lon, long timeMs, float gpsSpeed, float gpsBearing, float accuracy) {
        if (paused) return;
        if (startMs < 0 || reanchor) {
            if (startMs < 0) startMs = timeMs;
            lastMs = timeMs;
            lastMoving = timeMs;
            lastLat = lat;
            lastLon = lon;
            reanchor = false;
            return;
        }
        double dt = (timeMs - lastMs) / 1000.0;
        if (dt <= 0) return;
        double d = haversine(lastLat, lastLon, lat, lon);
        double noise = Math.max(4, Float.isNaN(accuracy) ? 8 : accuracy * 0.6);
        if (d < noise && (Float.isNaN(gpsSpeed) || gpsSpeed < 0.5)) {
            // Standing still (or GPS jitter): don't count it, and keep the old anchor point.
            speed = Float.isNaN(gpsSpeed) ? 0 : gpsSpeed;
            if (dt > 60) lastMs = timeMs;
            // Auto-pause after 10 s without moving (backdated to when you stopped).
            if (autoPause && !autoPaused && lastMoving >= 0 && timeMs - lastMoving >= 10000) {
                autoPaused = true;
                pauseStart = lastMoving;
            }
            return;
        }
        if (autoPaused) {
            autoPaused = false;
            if (pauseStart >= 0) { pausedMs += Math.max(0, timeMs - pauseStart); pauseStart = -1; }
        }
        lastMoving = timeMs;
        double v = d / dt;
        if (v > 0.4) movingMs += (long) (dt * 1000);
        distance += d;
        speed = Float.isNaN(gpsSpeed) ? v : gpsSpeed;
        if (!Float.isNaN(gpsBearing) && speed > 0.8) heading = gpsBearing;
        lastLat = lat;
        lastLon = lon;
        lastMs = timeMs;
    }

    public boolean started() { return startMs >= 0; }

    /** Time since the start, leaving out paused periods. */
    public long elapsed(long now) {
        if (startMs < 0) return 0;
        long p = pausedMs + (pauseStart >= 0 ? Math.max(0, now - pauseStart) : 0);
        return Math.max(0, now - startMs - p);
    }

    /** Average moving speed, m/s. */
    public double avgSpeed() { return movingMs < 30000 ? speed : distance / (movingMs / 1000.0); }

    /** Estimated time to cover the remaining distance, from the average moving speed (or a typical one). */
    public long etaMs(double remaining, double typicalSpeed) {
        double v = avgSpeed();
        if (Double.isNaN(v) || v < 0.5) v = typicalSpeed;
        return (long) (remaining / v * 1000);
    }

    public static double haversine(double la1, double lo1, double la2, double lo2) {
        double r = 6371000, dLa = Math.toRadians(la2 - la1), dLo = Math.toRadians(lo2 - lo1);
        double h = Math.sin(dLa / 2) * Math.sin(dLa / 2)
                + Math.cos(Math.toRadians(la1)) * Math.cos(Math.toRadians(la2)) * Math.sin(dLo / 2) * Math.sin(dLo / 2);
        return 2 * r * Math.asin(Math.sqrt(h));
    }
}
