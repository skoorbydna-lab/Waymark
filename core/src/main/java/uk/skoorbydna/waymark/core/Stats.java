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

    /** gpsSpeed / gpsBearing may be NaN when the fix has none. */
    public void add(double lat, double lon, long timeMs, float gpsSpeed, float gpsBearing, float accuracy) {
        if (startMs < 0) {
            startMs = lastMs = timeMs;
            lastLat = lat;
            lastLon = lon;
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
            return;
        }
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

    public long elapsed(long now) { return startMs < 0 ? 0 : Math.max(0, now - startMs); }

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
