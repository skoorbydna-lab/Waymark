package uk.skoorbydna.waymark.core;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import javax.xml.parsers.DocumentBuilderFactory;

/** A route loaded from a GPX file, projected onto a flat local grid in metres. */
public final class Route {
    public final String name;
    public final double[] lat, lon;
    public final float[] ele;           // NaN where the GPX has no elevation
    public final double[] x, y;         // metres east / north of the first point
    public final double[] cum;          // distance along the route to each point
    public final double length, ascent, descent;
    public final double[] climbTo;      // ascent from the start up to each point
    public final List<Turn> turns;

    private final double lat0, lon0, kx, ky;

    public Route(String name, double[] lat, double[] lon, float[] ele) {
        if (lat.length < 2) throw new IllegalArgumentException("A route needs at least two points");
        this.name = name;
        this.lat = lat;
        this.lon = lon;
        this.ele = ele;
        int n = lat.length;
        lat0 = lat[0];
        lon0 = lon[0];
        ky = 111320.0;
        kx = 111320.0 * Math.cos(Math.toRadians(lat0));
        x = new double[n];
        y = new double[n];
        cum = new double[n];
        for (int i = 0; i < n; i++) {
            x[i] = (lon[i] - lon0) * kx;
            y[i] = (lat[i] - lat0) * ky;
            if (i > 0) cum[i] = cum[i - 1] + Math.hypot(x[i] - x[i - 1], y[i] - y[i - 1]);
        }
        length = cum[n - 1];

        // Ascent with a 4 m hysteresis so GPS/DEM noise doesn't inflate it.
        double up = 0, down = 0, ref = Double.NaN;
        climbTo = new double[n];
        for (int i = 0; i < n; i++) {
            float e = ele[i];
            if (!Float.isNaN(e)) {
                if (Double.isNaN(ref)) ref = e;
                else if (e - ref >= 4) { up += e - ref; ref = e; }
                else if (ref - e >= 4) { down += ref - e; ref = e; }
            }
            climbTo[i] = up;
        }
        ascent = up;
        descent = down;
        turns = findTurns();
    }

    /** Climbing still to do from distance d along the route. */
    public double climbLeft(double d) {
        return Math.max(0, ascent - climbTo[segmentAt(d)]);
    }

    /** Inverse of the local grid: {lat, lon} for a point x, y metres from the start. */
    public double[] toLatLon(double px, double py) {
        return new double[]{lat0 + py / ky, lon0 + px / kx};
    }

    public double projX(double la, double lo) { return (lo - lon0) * kx; }
    public double projY(double la, double lo) { return (la - lat0) * ky; }

    /** Index of the segment containing distance d along the route. */
    public int segmentAt(double d) {
        if (d <= 0) return 0;
        if (d >= length) return cum.length - 2;
        int lo = 0, hi = cum.length - 1;
        while (hi - lo > 1) {
            int mid = (lo + hi) >>> 1;
            if (cum[mid] <= d) lo = mid; else hi = mid;
        }
        return lo;
    }

    /** Point (x, y) at distance d along the route. */
    public double[] pointAt(double d) {
        int i = segmentAt(d);
        double seg = cum[i + 1] - cum[i];
        double t = seg <= 0 ? 0 : (Math.max(0, Math.min(length, d)) - cum[i]) / seg;
        t = Math.max(0, Math.min(1, t));
        return new double[]{x[i] + (x[i + 1] - x[i]) * t, y[i] + (y[i + 1] - y[i]) * t};
    }

    /** Compass bearing (degrees, clockwise from north) from point a to point b. */
    static double bearing(double ax, double ay, double bx, double by) {
        double b = Math.toDegrees(Math.atan2(bx - ax, by - ay));
        return b < 0 ? b + 360 : b;
    }

    static double angleDiff(double from, double to) {
        double d = (to - from) % 360;
        if (d > 180) d -= 360;
        if (d < -180) d += 360;
        return d;
    }

    private List<Turn> findTurns() {
        final double look = 20, minAngle = 45, merge = 30;
        List<Turn> cands = new ArrayList<>();
        for (int i = 1; i < cum.length - 1; i++) {
            double d = cum[i];
            if (d < 15 || d > length - 15) continue;
            double[] a = pointAt(d - look), b = pointAt(d + look);
            if (Math.hypot(a[0] - x[i], a[1] - y[i]) < 3 || Math.hypot(b[0] - x[i], b[1] - y[i]) < 3) continue;
            double in = bearing(a[0], a[1], x[i], y[i]);
            double out = bearing(x[i], y[i], b[0], b[1]);
            double delta = angleDiff(in, out);
            if (Math.abs(delta) >= minAngle) cands.add(new Turn(d, delta, i));
        }
        List<Turn> out = new ArrayList<>();
        for (Turn t : cands) {
            Turn last = out.isEmpty() ? null : out.get(out.size() - 1);
            if (last != null && t.at - last.at < merge) {
                if (Math.abs(t.angle) > Math.abs(last.angle)) out.set(out.size() - 1, t);
            } else {
                out.add(t);
            }
        }
        return out;
    }

    // ---------------------------------------------------------------- GPX

    public static Route parseGpx(InputStream in, String fallbackName) throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(false);
        try { f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true); } catch (Exception ignored) { }
        try { f.setExpandEntityReferences(false); } catch (Exception ignored) { }
        Document doc = f.newDocumentBuilder().parse(in);
        NodeList all = doc.getElementsByTagName("*");

        List<Element> trk = new ArrayList<>(), rte = new ArrayList<>();
        String trkName = null, rteName = null, metaName = null;
        for (int i = 0; i < all.getLength(); i++) {
            Element e = (Element) all.item(i);
            String tag = local(e.getNodeName());
            if (tag.equals("trkpt")) trk.add(e);
            else if (tag.equals("rtept")) rte.add(e);
            else if (tag.equals("name")) {
                Node p = e.getParentNode();
                String pt = p == null ? "" : local(p.getNodeName());
                String v = e.getTextContent() == null ? "" : e.getTextContent().trim();
                if (v.isEmpty()) continue;
                if (pt.equals("trk") && trkName == null) trkName = v;
                else if (pt.equals("rte") && rteName == null) rteName = v;
                else if (pt.equals("metadata") && metaName == null) metaName = v;
            }
        }
        List<Element> pts = trk.size() >= 2 ? trk : rte;
        if (pts.size() < 2) throw new IllegalArgumentException("No track or route found in this GPX file");
        String name = trk.size() >= 2 ? trkName : rteName;
        if (name == null) name = metaName;
        if (name == null) name = fallbackName;

        int n = pts.size();
        double[] la = new double[n], lo = new double[n];
        float[] el = new float[n];
        int k = 0;
        for (Element e : pts) {
            try {
                double a = Double.parseDouble(e.getAttribute("lat").trim());
                double b = Double.parseDouble(e.getAttribute("lon").trim());
                float h = Float.NaN;
                NodeList kids = e.getChildNodes();
                for (int j = 0; j < kids.getLength(); j++) {
                    Node c = kids.item(j);
                    if (c.getNodeType() == Node.ELEMENT_NODE && local(c.getNodeName()).equals("ele")) {
                        try { h = Float.parseFloat(c.getTextContent().trim()); } catch (Exception ignored) { }
                    }
                }
                la[k] = a; lo[k] = b; el[k] = h; k++;
            } catch (Exception ignored) { }
        }
        if (k < 2) throw new IllegalArgumentException("No usable points in this GPX file");
        return simplified(name, trim(la, k), trim(lo, k), trim(el, k), 2.0);
    }

    private static String local(String tag) {
        int c = tag.indexOf(':');
        return c >= 0 ? tag.substring(c + 1) : tag;
    }

    private static double[] trim(double[] a, int n) { double[] r = new double[n]; System.arraycopy(a, 0, r, 0, n); return r; }
    private static float[] trim(float[] a, int n) { float[] r = new float[n]; System.arraycopy(a, 0, r, 0, n); return r; }

    /** Builds a route from points (e.g. one drawn on the phone), tidied the same way as an imported GPX. */
    public static Route fromPoints(String name, double[] la, double[] lo, float[] el) {
        return simplified(name, la, lo, el, 2.0);
    }

    /** Drops duplicate points and simplifies (Douglas–Peucker) with the given tolerance in metres. */
    static Route simplified(String name, double[] la, double[] lo, float[] el, double tol) {
        Route raw = new Route(name, la, lo, el);
        int n = la.length;
        boolean[] keep = new boolean[n];
        keep[0] = keep[n - 1] = true;
        int[] stack = new int[2 * n + 4];
        int sp = 0;
        stack[sp++] = 0; stack[sp++] = n - 1;
        while (sp > 0) {
            int b = stack[--sp], a = stack[--sp];
            double best = -1; int bi = -1;
            for (int i = a + 1; i < b; i++) {
                double d = segDist(raw.x[i], raw.y[i], raw.x[a], raw.y[a], raw.x[b], raw.y[b]);
                if (d > best) { best = d; bi = i; }
            }
            if (bi >= 0 && best > tol) {
                keep[bi] = true;
                stack[sp++] = a; stack[sp++] = bi;
                stack[sp++] = bi; stack[sp++] = b;
            }
        }
        List<Integer> idx = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            if (!keep[i]) continue;
            if (!idx.isEmpty()) {
                int p = idx.get(idx.size() - 1);
                if (Math.hypot(raw.x[i] - raw.x[p], raw.y[i] - raw.y[p]) < 0.5 && i != n - 1) continue;
            }
            idx.add(i);
        }
        if (idx.size() < 2) { idx.clear(); idx.add(0); idx.add(n - 1); }
        double[] a2 = new double[idx.size()], b2 = new double[idx.size()];
        float[] e2 = new float[idx.size()];
        for (int i = 0; i < idx.size(); i++) { int j = idx.get(i); a2[i] = la[j]; b2[i] = lo[j]; e2[i] = el[j]; }
        return new Route(name, a2, b2, e2);
    }

    static double segDist(double px, double py, double ax, double ay, double bx, double by) {
        double dx = bx - ax, dy = by - ay, l2 = dx * dx + dy * dy;
        double t = l2 == 0 ? 0 : ((px - ax) * dx + (py - ay) * dy) / l2;
        t = Math.max(0, Math.min(1, t));
        return Math.hypot(px - (ax + t * dx), py - (ay + t * dy));
    }

    // ---------------------------------------------------------------- compact storage

    private static final int MAGIC = 0x57504D31; // "WPM1"

    public byte[] toBytes() {
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            DataOutputStream o = new DataOutputStream(bo);
            o.writeInt(MAGIC);
            o.writeUTF(name);
            o.writeInt(lat.length);
            for (int i = 0; i < lat.length; i++) {
                o.writeInt((int) Math.round(lat[i] * 1e6));
                o.writeInt((int) Math.round(lon[i] * 1e6));
                o.writeFloat(ele[i]);
            }
            o.flush();
            return bo.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    public static Route fromBytes(byte[] b) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(b));
        if (in.readInt() != MAGIC) throw new IOException("Not a Waymark route");
        String name = in.readUTF();
        int n = in.readInt();
        if (n < 2 || n > 2_000_000) throw new IOException("Bad route size");
        double[] la = new double[n], lo = new double[n];
        float[] el = new float[n];
        for (int i = 0; i < n; i++) {
            la[i] = in.readInt() / 1e6;
            lo[i] = in.readInt() / 1e6;
            el[i] = in.readFloat();
        }
        return new Route(name, la, lo, el);
    }

    public static String formatDistance(double m) {
        return Units.distance(m);
    }
}
