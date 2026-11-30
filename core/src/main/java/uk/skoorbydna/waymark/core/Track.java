package uk.skoorbydna.waymark.core;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/** The path you've actually travelled, recorded from GPS fixes. Can be written out as GPX. */
public final class Track {
    private double[] lat = new double[256], lon = new double[256], x = new double[256], y = new double[256];
    private float[] ele = new float[256];
    private long[] time = new long[256];
    private int n;
    private double lat0 = Double.NaN, lon0, kx, ky = 111320.0;

    public synchronized void add(double la, double lo, float alt, long t) {
        if (Double.isNaN(lat0)) {
            lat0 = la;
            lon0 = lo;
            kx = 111320.0 * Math.cos(Math.toRadians(la));
        }
        if (n == lat.length) grow();
        lat[n] = la; lon[n] = lo; ele[n] = alt; time[n] = t;
        x[n] = (lo - lon0) * kx;
        y[n] = (la - lat0) * ky;
        n++;
    }

    private void grow() {
        int m = lat.length * 2;
        lat = java.util.Arrays.copyOf(lat, m); lon = java.util.Arrays.copyOf(lon, m);
        x = java.util.Arrays.copyOf(x, m); y = java.util.Arrays.copyOf(y, m);
        ele = java.util.Arrays.copyOf(ele, m); time = java.util.Arrays.copyOf(time, m);
    }

    public synchronized int size() { return n; }
    public synchronized double x(int i) { return x[i]; }
    public synchronized double y(int i) { return y[i]; }
    public synchronized double lat(int i) { return lat[i]; }
    public synchronized double lon(int i) { return lon[i]; }

    /** Local grid position (metres) of a lat/lon, relative to the first recorded point. */
    public synchronized double[] project(double la, double lo) {
        if (Double.isNaN(lat0)) return new double[]{0, 0};
        return new double[]{(lo - lon0) * kx, (la - lat0) * ky};
    }

    public synchronized String toGpx(String name, String type) {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.UK);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        StringBuilder b = new StringBuilder(64 + n * 110);
        b.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
                .append("<gpx version=\"1.1\" creator=\"Waymark\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
                .append("<trk><name>").append(esc(name)).append("</name><type>").append(esc(type)).append("</type><trkseg>\n");
        for (int i = 0; i < n; i++) {
            b.append(String.format(Locale.UK, "<trkpt lat=\"%.7f\" lon=\"%.7f\">", lat[i], lon[i]));
            if (!Float.isNaN(ele[i])) b.append(String.format(Locale.UK, "<ele>%.1f</ele>", ele[i]));
            b.append("<time>").append(f.format(new Date(time[i]))).append("</time></trkpt>\n");
        }
        b.append("</trkseg></trk>\n</gpx>\n");
        return b.toString();
    }

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
