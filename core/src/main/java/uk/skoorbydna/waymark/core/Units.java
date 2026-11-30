package uk.skoorbydna.waymark.core;

import java.util.Locale;

/** Metric or imperial display. Set {@link #imperial} from the app's settings at start-up. */
public final class Units {
    public static volatile boolean imperial;

    private static final double MILE = 1609.344, YARD = 0.9144, FOOT = 0.3048;

    private Units() { }

    /** Any distance: "350 m" / "2.4 km", or "380 yd" / "1.5 mi". */
    public static String distance(double m) {
        if (!imperial) {
            if (m < 1000) return Math.round(m / 10.0) * 10 + " m";
            if (m < 10000) return String.format(Locale.UK, "%.1f km", m / 1000);
            return Math.round(m / 1000) + " km";
        }
        if (m < MILE / 4) return Math.round(m / YARD / 10.0) * 10 + " yd";
        if (m < 10 * MILE) return String.format(Locale.UK, "%.1f mi", m / MILE);
        return Math.round(m / MILE) + " mi";
    }

    /** Heights: "245 m" / "804 ft". */
    public static String height(double m) {
        return imperial ? Math.round(m / FOOT) + " ft" : Math.round(m) + " m";
    }

    /** For speech: "50 metres" / "55 yards" / "1.2 miles". */
    public static String spoken(double m) {
        if (!imperial) {
            if (m < 1000) return (Math.round(m / 5.0) * 5) + " metres";
            return String.format(Locale.UK, "%.1f kilometres", m / 1000);
        }
        if (m < MILE / 4) return (Math.round(m / YARD / 5.0) * 5) + " yards";
        return String.format(Locale.UK, "%.1f miles", m / MILE);
    }

    /** Speed: "12.4 km/h" / "7.7 mph". */
    public static String speed(double mps) {
        if (Double.isNaN(mps) || mps < 0) mps = 0;
        double v = imperial ? mps * 3600 / MILE : mps * 3.6;
        return String.format(Locale.UK, "%.1f %s", v, imperial ? "mph" : "km/h");
    }

    /** Pace: "5:32 /km" / "8:55 /mi". */
    public static String pace(double mps) {
        if (Double.isNaN(mps) || mps < 0.3) return imperial ? "–:–– /mi" : "–:–– /km";
        double secs = (imperial ? MILE : 1000) / mps;
        long s = Math.round(secs);
        return String.format(Locale.UK, "%d:%02d %s", s / 60, s % 60, imperial ? "/mi" : "/km");
    }

    /** Elapsed time: "47:05" or "1:47:05". */
    public static String duration(long ms) {
        long s = Math.max(0, ms / 1000);
        if (s >= 3600) return String.format(Locale.UK, "%d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60);
        return String.format(Locale.UK, "%d:%02d", s / 60, s % 60);
    }
}
