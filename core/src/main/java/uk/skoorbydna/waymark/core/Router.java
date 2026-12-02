package uk.skoorbydna.waymark.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Asks the free BRouter service (brouter.de) for a path, and builds rerouted routes.
 * Plain Java so the phone and the watch share it.
 */
public final class Router {
    private Router() { }

    /** The BRouter profile to use for an activity. */
    public static String profileFor(Navigator.Mode m) {
        switch (m) {
            case DRIVE: return "car-fast";
            case BIKE: return "trekking";
            default: return "hiking-mountain";
        }
    }

    /** Points {lat, lon, ele} from A to B along paths/roads. */
    public static List<double[]> route(double lat1, double lon1, double lat2, double lon2, String profile) throws IOException {
        String url = String.format(Locale.UK, "https://brouter.de/brouter?lonlats=%.6f,%.6f%%7C%.6f,%.6f&profile=%s&alternativeidx=0&format=geojson",
                lon1, lat1, lon2, lat2, profile);
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(40000);
        c.setRequestProperty("User-Agent", "Waymark/1.0 (personal walking app)");
        int code = c.getResponseCode();
        if (code != 200) {
            c.disconnect();
            throw new IOException("No route found (" + code + ")");
        }
        String body;
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            body = bo.toString("UTF-8");
        } finally {
            c.disconnect();
        }
        return parse(body);
    }

    private static final Pattern PT = Pattern.compile("\\[\\s*(-?\\d+(?:\\.\\d+)?)\\s*,\\s*(-?\\d+(?:\\.\\d+)?)(?:\\s*,\\s*(-?\\d+(?:\\.\\d+)?))?\\s*\\]");

    /** Reads the coordinates out of BRouter's GeoJSON. */
    static List<double[]> parse(String geojson) throws IOException {
        int i = geojson.indexOf("\"coordinates\"");
        if (i < 0) throw new IOException("No route found");
        int start = geojson.indexOf('[', i);
        // The coordinates array ends at the matching closing bracket.
        int depth = 0, end = -1;
        for (int k = start; k < geojson.length(); k++) {
            char ch = geojson.charAt(k);
            if (ch == '[') depth++;
            else if (ch == ']' && --depth == 0) { end = k; break; }
        }
        if (end < 0) throw new IOException("Bad route data");
        Matcher m = PT.matcher(geojson.substring(start + 1, end));
        List<double[]> out = new ArrayList<>();
        while (m.find()) {
            double lon = Double.parseDouble(m.group(1)), lat = Double.parseDouble(m.group(2));
            double ele = m.group(3) != null ? Double.parseDouble(m.group(3)) : Double.NaN;
            out.add(new double[]{lat, lon, ele});
        }
        if (out.size() < 2) throw new IOException("No route found");
        return out;
    }

    /** A route from here to a destination, ready to follow. */
    public static Route to(String name, double lat, double lon, double destLat, double destLon, Navigator.Mode m) throws IOException {
        List<double[]> p = route(lat, lon, destLat, destLon, profileFor(m));
        return fromPoints(name, p);
    }

    /**
     * Reroute: a fresh path from where you are back onto the route a little way ahead
     * (or straight to the end when driving), then the rest of the original route.
     */
    public static Route reroute(Route r, double along, double lat, double lon, Navigator.Mode m) throws IOException {
        double ahead = m == Navigator.Mode.DRIVE ? Double.MAX_VALUE
                : m == Navigator.Mode.BIKE ? 600 : 250;
        double target = Math.min(r.length, along + ahead);
        if (r.length - target < 50) target = r.length;
        double[] xy = r.pointAt(target);
        double[] ll = r.toLatLon(xy[0], xy[1]);
        List<double[]> p = route(lat, lon, ll[0], ll[1], profileFor(m));
        // Then the original route from the rejoin point to the end.
        for (int i = r.segmentAt(target) + 1; i < r.lat.length; i++) {
            if (r.cum[i] <= target) continue;
            p.add(new double[]{r.lat[i], r.lon[i], r.ele[i]});
        }
        return fromPoints(r.name, p);
    }

    private static Route fromPoints(String name, List<double[]> p) {
        int n = p.size();
        double[] la = new double[n], lo = new double[n];
        float[] el = new float[n];
        for (int i = 0; i < n; i++) {
            la[i] = p.get(i)[0];
            lo[i] = p.get(i)[1];
            el[i] = (float) p.get(i)[2];
        }
        return Route.fromPoints(name, la, lo, el);
    }
}
