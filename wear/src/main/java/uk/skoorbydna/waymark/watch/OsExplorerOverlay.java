package uk.skoorbydna.waymark.watch;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Point;
import android.graphics.RectF;
import android.util.LruCache;

import org.osmdroid.util.BoundingBox;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.Projection;
import org.osmdroid.views.overlay.Overlay;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import uk.skoorbydna.waymark.core.OsGrid;

/**
 * The OS Explorer (1:25 000 "Leisure") map. OS only supplies it on the British National Grid, so each
 * square the app shows is rebuilt from the OS grid squares underneath it ("reprojected") and stored.
 * Drawn as a layer over the normal map, so outside Great Britain the normal map still shows.
 */
class OsExplorerOverlay extends Overlay {

    // OS Maps API, EPSG:27700 tile matrix (ZXY): origin and metres per pixel for zoom 0–9.
    private static final double ORIGIN_X = -238375.0, ORIGIN_Y = 1376256.0;
    private static final double[] RES = {896.0, 448.0, 224.0, 112.0, 56.0, 28.0, 14.0, 7.0, 3.5, 1.75};
    private static final int OUT = 256;   // size of each rebuilt square
    private static final int GRID = 16;   // reprojection control-point grid per square

    private final Context app;
    private final MapView map;
    private final String key;
    private final File dir;
    private final LruCache<String, Bitmap> mem = new LruCache<String, Bitmap>(12 * 1024 * 1024) {
        @Override
        protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };
    private final Set<String> pending = new HashSet<>();
    private final Set<String> missing = new HashSet<>(); // squares with nothing to show (e.g. the sea)
    // Squares are built newest-request-first, so what's on screen now isn't stuck behind old work.
    private final ExecutorService pool = new java.util.concurrent.ThreadPoolExecutor(2, 2, 30,
            java.util.concurrent.TimeUnit.SECONDS, new java.util.concurrent.LinkedBlockingDeque<Runnable>() {
        @Override public boolean offer(Runnable r) { return offerFirst(r); }
    });
    // OS squares are downloaded several at a time.
    private final ExecutorService fetchPool = Executors.newFixedThreadPool(4);
    // Recently used OS squares (decoded), shared between the squares built from them.
    private final LruCache<String, int[]> srcMem = new LruCache<String, int[]>(8 * 1024 * 1024) {
        @Override
        protected int sizeOf(String k, int[] v) { return v.length * 4; }
    };
    private final java.util.concurrent.ConcurrentHashMap<String, Object> srcLocks = new java.util.concurrent.ConcurrentHashMap<>();
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Point pt = new Point();

    // Which OS map to show, and only that one, at every zoom: OS zooms 7–9 are all the 1:25 000 Explorer map,
    // 5–6 the 1:50 000 Landranger map. (Before, zooming in and out switched between OS maps and the Topo map.)
    private final int minZoom, maxZoom;
    private final boolean auto; // OS tab: Landranger when zoomed out a bit, Explorer when zoomed in

    static OsExplorerOverlay explorer(Context c, MapView map, String key) { return new OsExplorerOverlay(c, map, key, 7, 9); }

    static OsExplorerOverlay landranger(Context c, MapView map, String key) { return new OsExplorerOverlay(c, map, key, 5, 6); }

    /** The OS tab: OS Outdoor underneath when zoomed right out, then Landranger 1:50 000, then Explorer 1:25 000. */
    static OsExplorerOverlay auto(Context c, MapView map, String key) {
        OsExplorerOverlay o = new OsExplorerOverlay(c, map, key, 5, 9, true);
        return o;
    }

    private OsExplorerOverlay(Context c, MapView map, String key, int minZoom, int maxZoom) {
        this(c, map, key, minZoom, maxZoom, false);
    }

    private OsExplorerOverlay(Context c, MapView map, String key, int minZoom, int maxZoom, boolean auto) {
        this.auto = auto;
        this.app = c.getApplicationContext();
        this.map = map;
        this.key = key;
        this.minZoom = minZoom;
        this.maxZoom = maxZoom;
        this.dir = new File(app.getFilesDir(), "osexplorer"); // OS squares are shared by both maps
    }

    void shutdown() { pool.shutdownNow(); fetchPool.shutdownNow(); }

    private static boolean told;

    /** Shows a problem with the OS account once, instead of leaving the map silently blank. */
    private void tellOnce(String msg) {
        if (told) return;
        told = true;
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() ->
                android.widget.Toast.makeText(app, msg, android.widget.Toast.LENGTH_LONG).show());
    }

    @Override
    public void draw(Canvas c, MapView mv, boolean shadow) {
        if (shadow) return;
        Projection pj = mv.getProjection();
        double zoom = mv.getZoomLevelDouble();
        float density = mv.getResources().getDisplayMetrics().density;
        // Pick a square size so each rebuilt square shows at 256–512 screen pixels.
        int z = (int) Math.ceil(zoom + Math.log(density) / Math.log(2) - 1);
        z = Math.max(5, Math.min(19, z));

        BoundingBox bb = pj.getBoundingBox();
        double dLat = (bb.getLatNorth() - bb.getLatSouth()) * 0.2, dLon = (bb.getLonEast() - bb.getLonWest()) * 0.2;
        double north = Math.min(61, bb.getLatNorth() + dLat), south = Math.max(49.5, bb.getLatSouth() - dLat);
        double west = Math.max(-9, bb.getLonWest() - dLon), east = Math.min(2.5, bb.getLonEast() + dLon);
        if (north <= south || east <= west) return; // nowhere near Great Britain

        int x0 = lonToX(west, z), x1 = lonToX(east, z), y0 = latToY(north, z), y1 = latToY(south, z);
        if ((long) (x1 - x0 + 1) * (y1 - y0 + 1) > 30) return; // zoomed too far out
        // Zoomed far out beyond this map's scale: leave the ordinary map showing.
        double mppHere = 156543.034 * Math.cos(Math.toRadians((north + south) / 2)) / (1 << z);
        int lo = minZoom, hi = maxZoom;
        if (auto) {
            if (mppHere > 30) return;                    // zoomed right out: the OS Outdoor map underneath
            if (mppHere > 8) { lo = 5; hi = 6; }         // Landranger 1:50 000
            else { lo = 7; hi = 9; }                     // Explorer 1:25 000
        } else if (mppHere > RES[minZoom] * 6) return;
        final String band = lo + "_" + hi + ":";

        // Draw everything, but queue missing squares centre-last (= built first, as the queue is newest-first).
        java.util.List<int[]> wanted = new java.util.ArrayList<>();
        double cxT = (x0 + x1) / 2.0, cyT = (y0 + y1) / 2.0;
        for (int x = x0; x <= x1; x++) {
            for (int y = y0; y <= y1; y++) {
                String k = band + z + "/" + x + "/" + y;
                if (missing.contains(k)) continue;
                Bitmap b = mem.get(k);
                if (b == null) {
                    wanted.add(new int[]{x, y});
                    // While it loads, stretch the matching quarter of the larger square, if we have it.
                    Bitmap parent = mem.get(band + (z - 1) + "/" + (x >> 1) + "/" + (y >> 1));
                    if (parent != null) {
                        int h = OUT / 2;
                        android.graphics.Rect src = new android.graphics.Rect((x & 1) * h, (y & 1) * h, (x & 1) * h + h, (y & 1) * h + h);
                        pj.toPixels(new GeoPoint(yToLat(y, z), xToLon(x, z)), pt);
                        float l = pt.x, t = pt.y;
                        pj.toPixels(new GeoPoint(yToLat(y + 1, z), xToLon(x + 1, z)), pt);
                        c.drawBitmap(parent, src, new RectF(l, t, pt.x, pt.y), paint);
                    }
                    continue;
                }
                pj.toPixels(new GeoPoint(yToLat(y, z), xToLon(x, z)), pt);
                float l = pt.x, t = pt.y;
                pj.toPixels(new GeoPoint(yToLat(y + 1, z), xToLon(x + 1, z)), pt);
                c.drawBitmap(b, null, new RectF(l, t, pt.x, pt.y), paint);
            }
        }
        java.util.Collections.sort(wanted, (a, b2) -> Double.compare(
                Math.hypot(b2[0] - cxT, b2[1] - cyT), Math.hypot(a[0] - cxT, a[1] - cyT)));
        for (int[] w : wanted) request(z, w[0], w[1], band + z + "/" + w[0] + "/" + w[1], lo, hi);
    }

    private void request(int z, int x, int y, String k, int lo, int hi) {
        synchronized (pending) {
            if (pending.contains(k)) return;
            pending.add(k);
        }
        pool.execute(() -> {
            try {
                Bitmap b = load(z, x, y, lo, hi);
                if (b == null) synchronized (missing) { missing.add(k); }
                else mem.put(k, b);
            } catch (Exception ignored) {
                // Network trouble: try again next time it's drawn.
            } finally {
                synchronized (pending) { pending.remove(k); }
                map.postInvalidate();
            }
        });
    }

    /** A rebuilt square: from the store, or made from OS grid squares. Null if it's all empty. */
    private Bitmap load(int z, int x, int y, int lo, int hi) throws Exception {
        File f = new File(dir, "m" + lo + "_" + hi + "/" + z + "/" + x + "/" + y + ".png");
        if (f.exists()) {
            if (f.length() == 0) return null; // known empty
            return BitmapFactory.decodeFile(f.getPath());
        }
        Bitmap out = build(z, x, y, lo, hi);
        f.getParentFile().mkdirs();
        if (out == null) {
            new FileOutputStream(f).close();
            return null;
        }
        try (FileOutputStream o = new FileOutputStream(f)) { out.compress(Bitmap.CompressFormat.PNG, 100, o); }
        return out;
    }

    private Bitmap build(int z, int x, int y, int lo, int hi) throws Exception {
        // OS zoom with pixels at least as fine as this square's.
        double latMid = yToLat(y + 0.5, z);
        double mpp = 156543.034 * Math.cos(Math.toRadians(latMid)) / (1 << z);
        int bz = lo; // first zoom of this OS map whose pixels are about as fine as this square's
        while (bz < hi && RES[bz] > mpp * 1.2) bz++;
        double res = RES[bz];

        // Where each control point of this square lands in OS grid pixels.
        int n = GRID + 1;
        double[] gx = new double[n * n], gy = new double[n * n];
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                double lat = yToLat(y + (double) j / GRID, z), lon = xToLon(x + (double) i / GRID, z);
                double[] en = OsGrid.toGrid(lat, lon);
                gx[j * n + i] = (en[0] - ORIGIN_X) / res;
                gy[j * n + i] = (ORIGIN_Y - en[1]) / res;
            }
        }
        // Outside the OS grid altogether?
        double minE = Double.MAX_VALUE, maxE = -Double.MAX_VALUE, minN = Double.MAX_VALUE, maxN = -Double.MAX_VALUE;
        for (int i = 0; i < gx.length; i++) {
            double e = gx[i] * res + ORIGIN_X, nn = ORIGIN_Y - gy[i] * res;
            minE = Math.min(minE, e); maxE = Math.max(maxE, e); minN = Math.min(minN, nn); maxN = Math.max(maxN, nn);
        }
        if (maxE < 0 || minE > 700000 || maxN < 0 || minN > 1300000) return null;

        // Fetch every OS square this one needs at the same time, rather than one after another.
        double gMinX = Double.MAX_VALUE, gMaxX = -Double.MAX_VALUE, gMinY = Double.MAX_VALUE, gMaxY = -Double.MAX_VALUE;
        for (int i = 0; i < gx.length; i++) {
            gMinX = Math.min(gMinX, gx[i]); gMaxX = Math.max(gMaxX, gx[i]);
            gMinY = Math.min(gMinY, gy[i]); gMaxY = Math.max(gMaxY, gy[i]);
        }
        java.util.List<java.util.concurrent.Future<int[]>> futures = new java.util.ArrayList<>();
        java.util.List<Long> futureKeys = new java.util.ArrayList<>();
        final int fbz = bz;
        for (int tX = (int) Math.floor(gMinX / 256); tX <= (int) Math.floor(gMaxX / 256); tX++) {
            for (int tY = (int) Math.floor(gMinY / 256); tY <= (int) Math.floor(gMaxY / 256); tY++) {
                final int fx = tX, fy = tY;
                futures.add(fetchPool.submit(() -> sourceTile(fbz, fx, fy)));
                futureKeys.add(((long) tX << 32) ^ (tY & 0xffffffffL));
            }
        }
        int[] px = new int[OUT * OUT];
        java.util.Map<Long, int[]> srcCache = new java.util.HashMap<>();
        for (int i = 0; i < futures.size(); i++) srcCache.put(futureKeys.get(i), futures.get(i).get());
        boolean any = false;
        for (int oy = 0; oy < OUT; oy++) {
            double fy = (oy + 0.5) / OUT * GRID;
            int jy = Math.min(GRID - 1, (int) fy);
            double ty = fy - jy;
            for (int ox = 0; ox < OUT; ox++) {
                double fx = (ox + 0.5) / OUT * GRID;
                int ix = Math.min(GRID - 1, (int) fx);
                double tx = fx - ix;
                int p00 = jy * n + ix, p10 = p00 + 1, p01 = p00 + n, p11 = p01 + 1;
                double sx = (gx[p00] * (1 - tx) + gx[p10] * tx) * (1 - ty) + (gx[p01] * (1 - tx) + gx[p11] * tx) * ty;
                double sy = (gy[p00] * (1 - tx) + gy[p10] * tx) * (1 - ty) + (gy[p01] * (1 - tx) + gy[p11] * tx) * ty;
                int tX = (int) Math.floor(sx / 256), tY = (int) Math.floor(sy / 256);
                long tk = ((long) tX << 32) ^ (tY & 0xffffffffL);
                int[] src = srcCache.get(tk);
                if (src == null && !srcCache.containsKey(tk)) {
                    src = sourceTile(bz, tX, tY);
                    srcCache.put(tk, src);
                }
                if (src == null) continue;
                int lx = (int) (sx - tX * 256.0), ly = (int) (sy - tY * 256.0);
                if (lx < 0 || ly < 0 || lx > 255 || ly > 255) continue;
                px[oy * OUT + ox] = src[ly * 256 + lx];
                any = true;
            }
        }
        if (!any) return null;
        Bitmap out = Bitmap.createBitmap(OUT, OUT, Bitmap.Config.ARGB_8888);
        out.setPixels(px, 0, OUT, 0, 0, OUT, OUT);
        return out;
    }

    /** Pixels of one OS grid square (downloaded once, then kept). Null if OS has nothing there. */
    private int[] sourceTile(int z, int x, int y) throws Exception {
        if (x < 0 || y < 0) return null;
        String sk = z + "/" + x + "/" + y;
        int[] hit = srcMem.get(sk);
        if (hit != null) return hit;
        Object lock = srcLocks.computeIfAbsent(sk, k -> new Object());
        synchronized (lock) {
            hit = srcMem.get(sk);
            if (hit != null) return hit;
            int[] got = sourceTileLoad(z, x, y);
            if (got != null) srcMem.put(sk, got);
            return got;
        }
    }

    private int[] sourceTileLoad(int z, int x, int y) throws Exception {
        File f = new File(dir, "b/" + z + "/" + x + "/" + y + ".png");
        byte[] data;
        if (f.exists()) {
            if (f.length() == 0) return null;
            data = readAll(new java.io.FileInputStream(f));
        } else {
            HttpURLConnection c = (HttpURLConnection) new URL("https://api.os.uk/maps/raster/v1/zxy/Leisure_27700/"
                    + z + "/" + x + "/" + y + ".png?key=" + key).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            c.setRequestProperty("User-Agent", "Waymark/1.0 (personal walking app)");
            int code = c.getResponseCode();
            f.getParentFile().mkdirs();
            if (code == 400 || code == 404) { // outside the map
                c.disconnect();
                new FileOutputStream(f).close();
                return null;
            }
            if (code == 401 || code == 403) {
                c.disconnect();
                tellOnce(code == 403
                        ? "OS Explorer needs the OS Premium plan (free allowance). Upgrade your account at osdatahub.os.uk – your key stays the same."
                        : "OS rejected the API key – check it in Settings.");
                throw new Exception("OS error " + code);
            }
            if (code != 200) { c.disconnect(); throw new Exception("OS error " + code); }
            try (InputStream in = c.getInputStream()) { data = readAll(in); } finally { c.disconnect(); }
            try (FileOutputStream o = new FileOutputStream(f)) { o.write(data); }
        }
        Bitmap b = BitmapFactory.decodeByteArray(data, 0, data.length);
        if (b == null) return null;
        int[] px = new int[256 * 256];
        if (b.getWidth() == 256 && b.getHeight() == 256) b.getPixels(px, 0, 256, 0, 0, 256, 256);
        else {
            Bitmap s = Bitmap.createScaledBitmap(b, 256, 256, true);
            s.getPixels(px, 0, 256, 0, 0, 256, 256);
        }
        return px;
    }

    private static byte[] readAll(InputStream in) throws java.io.IOException {
        try (InputStream i = in) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int r;
            while ((r = i.read(buf)) > 0) bo.write(buf, 0, r);
            return bo.toByteArray();
        }
    }

    // ---- Web Mercator square maths.
    private static int lonToX(double lon, int z) { return (int) Math.floor((lon + 180) / 360 * (1 << z)); }

    private static int latToY(double lat, int z) {
        double r = Math.toRadians(lat);
        return (int) Math.floor((1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2 * (1 << z));
    }

    private static double xToLon(double x, int z) { return x / (1 << z) * 360 - 180; }

    private static double yToLat(double y, int z) {
        double n = Math.PI - 2 * Math.PI * y / (1 << z);
        return Math.toDegrees(Math.atan(Math.sinh(n)));
    }
}
