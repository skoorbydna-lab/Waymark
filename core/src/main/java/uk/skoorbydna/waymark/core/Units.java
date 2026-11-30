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
}
