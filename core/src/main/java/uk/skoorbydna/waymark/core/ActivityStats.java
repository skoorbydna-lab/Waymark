package uk.skoorbydna.waymark.core;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Stats for a recorded activity, worked out from its GPX (points with times). */
public final class ActivityStats {
    public String type = "";             // walking / running / cycling (from the GPX), may be empty
    public long start, elapsedMs, movingMs;
    public double distance, maxSpeed, climb, descent;
    public double maxEle = Double.NaN, minEle = Double.NaN;
    public final List<Split> splits = new ArrayList<>();

    public static final class Split {
        public double distance;          // usually the split length; the last one is shorter
        public long ms;
        public double climb, descent;
        public double speed() { return ms > 0 ? distance / (ms / 1000.0) : 0; }
    }

    public double movingSpeed() { return movingMs > 0 ? distance / (movingMs / 1000.0) : 0; }
    public double elapsedSpeed() { return elapsedMs > 0 ? distance / (elapsedMs / 1000.0) : 0; }
    public boolean cycling() { return type.contains("cycl") || type.contains("bik"); }

    private static final Pattern PT = Pattern.compile("<trkpt\\s[^>]*?lat=\"([-0-9.eE]+)\"[^>]*?lon=\"([-0-9.eE]+)\"[^>]*?>(.*?)</trkpt>|<trkpt\\s[^>]*?lon=\"([-0-9.eE]+)\"[^>]*?lat=\"([-0-9.eE]+)\"[^>]*?>(.*?)</trkpt>", Pattern.DOTALL);
    private static final Pattern ELE = Pattern.compile("<ele>\\s*([-0-9.eE]+)\\s*</ele>");
    private static final Pattern TIME = Pattern.compile("<time>\\s*([^<]+?)\\s*</time>");
    private static final Pattern TYPE = Pattern.compile("<type>\\s*([^<]*?)\\s*</type>");

    static long parseTime(String s) {
        String t = s.trim().replace("Z", "+0000");
        t = t.replaceAll("([+-]\\d\\d):(\\d\\d)$", "$1$2");
        t = t.replaceAll("\\.\\d+", "");
        try {
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.UK);
            f.setTimeZone(TimeZone.getTimeZone("UTC"));
            return f.parse(t).getTime();
        } catch (Exception e) {
            return 0;
        }
    }

    /** splitLength in metres (1000 or 1609.344). Returns null if the GPX has no times. */
    public static ActivityStats fromGpx(String gpx, double splitLength) {
        List<double[]> pts = new ArrayList<>(); // lat, lon, ele, time
        Matcher m = PT.matcher(gpx);
        while (m.find()) {
            double la, lo;
            String inner;
            if (m.group(1) != null) { la = Double.parseDouble(m.group(1)); lo = Double.parseDouble(m.group(2)); inner = m.group(3); }
            else { lo = Double.parseDouble(m.group(4)); la = Double.parseDouble(m.group(5)); inner = m.group(6); }
            Matcher e = ELE.matcher(inner), t = TIME.matcher(inner);
            double ele = e.find() ? Double.parseDouble(e.group(1)) : Double.NaN;
            long time = t.find() ? parseTime(t.group(1)) : 0;
            if (time == 0) continue;
            pts.add(new double[]{la, lo, ele, time});
        }
        if (pts.size() < 2) return null;
        ActivityStats a = new ActivityStats();
        Matcher ty = TYPE.matcher(gpx);
        if (ty.find()) a.type = ty.group(1).toLowerCase(Locale.UK);
        a.start = (long) pts.get(0)[3];
        a.elapsedMs = (long) pts.get(pts.size() - 1)[3] - a.start;

        int n = pts.size();
        double[] cum = new double[n];
        double[] ele = smooth(pts);
        Split cur = new Split();
        double splitStart = 0;
        double lastEle = Double.NaN;
        for (int i = 0; i < n; i++) {
            double[] p = pts.get(i);
            if (!Double.isNaN(ele[i])) {
                if (Double.isNaN(a.maxEle) || ele[i] > a.maxEle) a.maxEle = ele[i];
                if (Double.isNaN(a.minEle) || ele[i] < a.minEle) a.minEle = ele[i];
            }
            if (i == 0) { lastEle = ele[0]; continue; }
            double[] q = pts.get(i - 1);
            double d = dist(q[0], q[1], p[0], p[1]);
            long dt = (long) (p[3] - q[3]);
            cum[i] = cum[i - 1] + d;
            // Moving: going at least 0.5 m/s, and not a long gap (a pause in recording).
            boolean moving = dt > 0 && dt <= 120000 && d / (dt / 1000.0) >= 0.5;
            if (moving) { a.movingMs += dt; cur.ms += dt; }
            double de = 0;
            if (!Double.isNaN(ele[i]) && !Double.isNaN(lastEle)) {
                de = ele[i] - lastEle;
                if (de > 0) { a.climb += de; cur.climb += de; } else { a.descent -= de; cur.descent -= de; }
            }
            if (!Double.isNaN(ele[i])) lastEle = ele[i];
            if (cum[i] - splitStart >= splitLength) {
                cur.distance = cum[i] - splitStart;
                a.splits.add(cur);
                cur = new Split();
                splitStart = cum[i];
            }
        }
        a.distance = cum[n - 1];
        if (cum[n - 1] - splitStart > splitLength * 0.05) {
            cur.distance = cum[n - 1] - splitStart;
            a.splits.add(cur);
        }
        // Max speed over ~10 s windows (single GPS jumps would give silly numbers).
        int j = 0;
        for (int i = 1; i < n; i++) {
            while (j < i && pts.get(i)[3] - pts.get(j)[3] > 10000) j++;
            int k = j > 0 ? j - 1 : 0;
            double dt = (pts.get(i)[3] - pts.get(k)[3]) / 1000.0;
            if (dt >= 8 && dt <= 30) a.maxSpeed = Math.max(a.maxSpeed, (cum[i] - cum[k]) / dt);
        }
        return a;
    }

    /** Elevation smoothed (and only counted in 2 m steps) so GPS noise doesn't add fake climb. */
    private static double[] smooth(List<double[]> pts) {
        int n = pts.size();
        double[] out = new double[n];
        for (int i = 0; i < n; i++) {
            double s = 0;
            int c = 0;
            for (int k = Math.max(0, i - 3); k <= Math.min(n - 1, i + 3); k++) {
                double e = pts.get(k)[2];
                if (!Double.isNaN(e)) { s += e; c++; }
            }
            out[i] = c == 0 ? Double.NaN : s / c;
        }
        double ref = Double.NaN;
        for (int i = 0; i < n; i++) {
            if (Double.isNaN(out[i])) continue;
            if (Double.isNaN(ref) || Math.abs(out[i] - ref) >= 2) ref = out[i];
            out[i] = ref;
        }
        return out;
    }

    static double dist(double la1, double lo1, double la2, double lo2) {
        double r = 6371000, p1 = Math.toRadians(la1), p2 = Math.toRadians(la2);
        double dp = p2 - p1, dl = Math.toRadians(lo2 - lo1);
        double h = Math.sin(dp / 2) * Math.sin(dp / 2) + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2);
        return 2 * r * Math.asin(Math.min(1, Math.sqrt(h)));
    }
}
