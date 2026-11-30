package uk.skoorbydna.waymark;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.os.Bundle;
import android.os.Looper;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.location.LocationCallback;
import com.google.android.gms.location.LocationRequest;
import com.google.android.gms.location.LocationResult;
import com.google.android.gms.location.LocationServices;
import com.google.android.gms.location.Priority;

import org.json.JSONArray;
import org.json.JSONObject;
import org.osmdroid.events.MapEventsReceiver;
import org.osmdroid.tileprovider.tilesource.TileSourceFactory;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.MapEventsOverlay;
import org.osmdroid.views.overlay.Marker;
import org.osmdroid.views.overlay.Polyline;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import uk.skoorbydna.waymark.core.Route;

/**
 * A plain map (no route) showing where you are, which can also plan a new route:
 * tap the map to add points, and each leg is snapped to footpaths and tracks.
 */
public class MapActivity extends Activity {

    private SharedPreferences prefs;
    private MapView map;
    private Marker me;
    private Polyline line;
    private TextView info;
    private LinearLayout browseRow, planRow1, planRow2;
    private Button snapBtn, styleBtn;
    private boolean planning, topo, busy, centred;
    private GeoPoint lastFix;

    // Planner state: waypoints, and the snapped leg leading to each one (leg 0 is empty).
    private final List<GeoPoint> points = new ArrayList<>();
    private final List<List<double[]>> legs = new ArrayList<>();
    private final List<Marker> pointMarkers = new ArrayList<>();
    private final ExecutorService router = Executors.newSingleThreadExecutor();

    private FusedLocationProviderClient flp;
    private final LocationCallback cb = new LocationCallback() {
        @Override
        public void onLocationResult(LocationResult res) {
            Location l = res.getLastLocation();
            if (l == null) return;
            lastFix = new GeoPoint(l.getLatitude(), l.getLongitude());
            me.setPosition(lastFix);
            me.setEnabled(true);
            if (!centred) {
                centred = true;
                map.getController().setZoom(15.0);
                map.getController().setCenter(lastFix);
            }
            map.invalidate();
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("waymark", MODE_PRIVATE);
        MapSetup.init(this);
        setTitle("Map");

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        FrameLayout frame = new FrameLayout(this);
        map = new MapView(this);
        topo = prefs.getBoolean("topo", true);
        map.setTileSource(topo ? TileSourceFactory.OpenTopo : TileSourceFactory.MAPNIK);
        map.setMultiTouchControls(true);
        map.setTilesScaledToDpi(true);
        map.getController().setZoom(6.0);
        map.getController().setCenter(new GeoPoint(53.3, -1.8)); // until GPS arrives
        frame.addView(map, new FrameLayout.LayoutParams(-1, -1));
        TextView attrib = new TextView(this);
        attrib.setText("© OpenStreetMap contributors · OpenTopoMap · routing BRouter");
        attrib.setTextSize(10);
        attrib.setTextColor(0xFF333333);
        attrib.setBackgroundColor(0xAAFFFFFF);
        attrib.setPadding(dp(4), dp(1), dp(4), dp(1));
        frame.addView(attrib, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END));
        root.addView(frame, new LinearLayout.LayoutParams(-1, 0, 1));

        line = new Polyline(map);
        Paint p = line.getOutlinePaint();
        p.setColor(0xDDE65100);
        p.setStrokeWidth(dp(5));
        p.setStrokeCap(Paint.Cap.ROUND);
        line.setInfoWindow(null);
        map.getOverlays().add(line);

        me = dot(new GeoPoint(0.0, 0.0), 0xFF1565C0, 9);
        me.setEnabled(false);
        map.getOverlays().add(me);

        map.getOverlays().add(0, new MapEventsOverlay(new MapEventsReceiver() {
            @Override
            public boolean singleTapConfirmedHelper(GeoPoint gp) {
                if (!planning) return false;
                addPoint(gp);
                return true;
            }

            @Override
            public boolean longPressHelper(GeoPoint gp) { return false; }
        }));

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(8), dp(6), dp(8), dp(6));
        info = new TextView(this);
        info.setTextSize(16);
        info.setTypeface(Typeface.DEFAULT_BOLD);
        info.setTextColor(0xFF1B2A1B);
        info.setPadding(dp(4), 0, dp(4), dp(4));
        panel.addView(info);

        browseRow = new LinearLayout(this);
        Button plan = btn(browseRow, "Plan a route");
        Button centre = btn(browseRow, "Centre on me");
        styleBtn = btn(browseRow, "");
        planRow1 = new LinearLayout(this);
        Button undo = btn(planRow1, "Undo");
        Button home = btn(planRow1, "Back to start");
        snapBtn = btn(planRow1, "");
        planRow2 = new LinearLayout(this);
        Button clear = btn(planRow2, "Clear");
        Button save = btn(planRow2, "Save route");
        Button done = btn(planRow2, "Close");
        panel.addView(browseRow);
        panel.addView(planRow1);
        panel.addView(planRow2);
        root.addView(panel);
        setContentView(root);

        plan.setOnClickListener(v -> { planning = true; refresh(); });
        done.setOnClickListener(v -> {
            if (points.size() > 1) {
                new AlertDialog.Builder(this).setMessage("Discard this route?")
                        .setPositiveButton("Discard", (d, w) -> { clearPlan(); planning = false; refresh(); })
                        .setNegativeButton("Keep planning", null).show();
            } else { clearPlan(); planning = false; refresh(); }
        });
        centre.setOnClickListener(v -> {
            if (lastFix != null) map.getController().animateTo(lastFix);
            else Toast.makeText(this, "Waiting for GPS…", Toast.LENGTH_SHORT).show();
        });
        styleBtn.setOnClickListener(v -> {
            topo = !topo;
            prefs.edit().putBoolean("topo", topo).apply();
            map.setTileSource(topo ? TileSourceFactory.OpenTopo : TileSourceFactory.MAPNIK);
            refresh();
        });
        snapBtn.setOnClickListener(v -> { prefs.edit().putBoolean("snap", !prefs.getBoolean("snap", true)).apply(); refresh(); });
        undo.setOnClickListener(v -> undo());
        clear.setOnClickListener(v -> clearPlan());
        home.setOnClickListener(v -> { if (points.size() > 1) addPoint(points.get(0)); });
        save.setOnClickListener(v -> askName());

        if (getIntent().getBooleanExtra("plan", false)) planning = true;
        refresh();
    }

    private void refresh() {
        browseRow.setVisibility(planning ? android.view.View.GONE : android.view.View.VISIBLE);
        planRow1.setVisibility(planning ? android.view.View.VISIBLE : android.view.View.GONE);
        planRow2.setVisibility(planning ? android.view.View.VISIBLE : android.view.View.GONE);
        snapBtn.setText(prefs.getBoolean("snap", true) ? "Snap: paths" : "Snap: off");
        styleBtn.setText(topo ? "Topo" : "Street");
        if (!planning) {
            info.setText(lastFix == null ? "Map – finding you…" : "Map");
            return;
        }
        if (busy) { info.setText("Finding a path…"); return; }
        if (points.isEmpty()) { info.setText("Tap the map to set the start"); return; }
        if (points.size() == 1) { info.setText("Tap to add the next point"); return; }
        double dist = 0, up = 0;
        double prevEle = Double.NaN;
        double[] prev = null;
        for (List<double[]> leg : legs) {
            for (double[] q : leg) {
                if (prev != null) dist += haversine(prev[0], prev[1], q[0], q[1]);
                if (!Double.isNaN(q[2])) {
                    if (!Double.isNaN(prevEle) && q[2] > prevEle) up += q[2] - prevEle;
                    prevEle = q[2];
                }
                prev = q;
            }
        }
        info.setText(Route.formatDistance(dist) + (up > 0 ? " · ↑ " + Math.round(up) + " m" : "") + " · " + points.size() + " points");
    }

    private void addPoint(GeoPoint gp) {
        if (busy) return;
        if (points.isEmpty()) {
            points.add(gp);
            legs.add(new ArrayList<>());
            addMarker(gp, 0xFF2E7D32);
            redraw();
            return;
        }
        GeoPoint from = points.get(points.size() - 1);
        boolean snap = prefs.getBoolean("snap", true);
        busy = true;
        refresh();
        router.execute(() -> {
            List<double[]> leg = null;
            String err = null;
            if (snap) {
                try { leg = brouter(from, gp); } catch (Exception e) { err = e.getMessage(); }
            }
            if (leg == null) {
                leg = new ArrayList<>();
                leg.add(new double[]{from.getLatitude(), from.getLongitude(), Double.NaN});
                leg.add(new double[]{gp.getLatitude(), gp.getLongitude(), Double.NaN});
            }
            final List<double[]> fLeg = leg;
            final String fErr = err;
            runOnUiThread(() -> {
                busy = false;
                if (fErr != null) Toast.makeText(this, "No path found – used a straight line", Toast.LENGTH_SHORT).show();
                double[] end = fLeg.get(fLeg.size() - 1);
                GeoPoint snapped = new GeoPoint(end[0], end[1]);
                points.add(snapped);
                legs.add(fLeg);
                addMarker(snapped, 0xFFFF9800);
                redraw();
            });
        });
    }

    /** Asks the free BRouter service for a walking path between two points. */
    private List<double[]> brouter(GeoPoint a, GeoPoint b) throws Exception {
        String lonlats = String.format(Locale.UK, "%.6f,%.6f%%7C%.6f,%.6f",
                a.getLongitude(), a.getLatitude(), b.getLongitude(), b.getLatitude());
        URL url = new URL("https://brouter.de/brouter?lonlats=" + lonlats
                + "&profile=hiking-mountain&alternativeidx=0&format=geojson");
        HttpURLConnection c = (HttpURLConnection) url.openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setRequestProperty("User-Agent", "Waymark/1.0 (personal walking app)");
        int code = c.getResponseCode();
        if (code != 200) throw new Exception("Routing error " + code);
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
        JSONArray coords = new JSONObject(body).getJSONArray("features").getJSONObject(0)
                .getJSONObject("geometry").getJSONArray("coordinates");
        List<double[]> out = new ArrayList<>();
        for (int i = 0; i < coords.length(); i++) {
            JSONArray q = coords.getJSONArray(i);
            out.add(new double[]{q.getDouble(1), q.getDouble(0), q.length() > 2 ? q.getDouble(2) : Double.NaN});
        }
        if (out.size() < 2) throw new Exception("No path");
        return out;
    }

    private void undo() {
        if (busy || points.isEmpty()) return;
        points.remove(points.size() - 1);
        legs.remove(legs.size() - 1);
        Marker m = pointMarkers.remove(pointMarkers.size() - 1);
        map.getOverlays().remove(m);
        redraw();
    }

    private void clearPlan() {
        if (busy) return;
        points.clear();
        legs.clear();
        for (Marker m : pointMarkers) map.getOverlays().remove(m);
        pointMarkers.clear();
        redraw();
    }

    private void redraw() {
        List<GeoPoint> pts = new ArrayList<>();
        for (List<double[]> leg : legs) for (double[] q : leg) pts.add(new GeoPoint(q[0], q[1]));
        line.setPoints(pts);
        map.invalidate();
        refresh();
    }

    private void addMarker(GeoPoint gp, int color) {
        Marker m = dot(gp, color, 7);
        map.getOverlays().add(m);
        pointMarkers.add(m);
    }

    private void askName() {
        if (points.size() < 2) {
            Toast.makeText(this, "Add at least two points first", Toast.LENGTH_SHORT).show();
            return;
        }
        EditText name = new EditText(this);
        name.setHint("Route name");
        name.setSingleLine(true);
        new AlertDialog.Builder(this)
                .setTitle("Save route")
                .setView(name)
                .setPositiveButton("Save", (d, w) -> {
                    String n = name.getText().toString().trim();
                    saveRoute(n.isEmpty() ? "My route" : n);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void saveRoute(String name) {
        List<double[]> all = new ArrayList<>();
        for (List<double[]> leg : legs) all.addAll(leg);
        int n = all.size();
        double[] la = new double[n], lo = new double[n];
        float[] el = new float[n];
        for (int i = 0; i < n; i++) {
            double[] q = all.get(i);
            la[i] = q[0];
            lo[i] = q[1];
            el[i] = (float) q[2];
        }
        try {
            String id = RouteStore.save(this, Route.fromPoints(name, la, lo, el));
            clearPlan();
            planning = false;
            refresh();
            startActivity(new Intent(this, RouteActivity.class).putExtra("id", id));
        } catch (Exception e) {
            Toast.makeText(this, "Couldn't save: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private static double haversine(double la1, double lo1, double la2, double lo2) {
        double r = 6371000, dLa = Math.toRadians(la2 - la1), dLo = Math.toRadians(lo2 - lo1);
        double h = Math.sin(dLa / 2) * Math.sin(dLa / 2)
                + Math.cos(Math.toRadians(la1)) * Math.cos(Math.toRadians(la2)) * Math.sin(dLo / 2) * Math.sin(dLo / 2);
        return 2 * r * Math.asin(Math.sqrt(h));
    }

    private Button btn(LinearLayout row, String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        row.addView(b, new LinearLayout.LayoutParams(0, -2, 1));
        return b;
    }

    private Marker dot(GeoPoint gp, int color, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        d.setStroke(dp(2), Color.WHITE);
        d.setSize(dp(radiusDp * 2), dp(radiusDp * 2));
        Marker m = new Marker(map);
        m.setPosition(gp);
        m.setIcon(d);
        m.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER);
        m.setInfoWindow(null);
        m.setOnMarkerClickListener((mk, mv) -> true);
        return m;
    }

    @Override
    protected void onResume() {
        super.onResume();
        map.onResume();
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, 2);
            return;
        }
        startGps();
    }

    private void startGps() {
        flp = LocationServices.getFusedLocationProviderClient(this);
        try {
            flp.requestLocationUpdates(new LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 3000).build(),
                    cb, Looper.getMainLooper());
        } catch (SecurityException ignored) { }
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) startGps();
    }

    @Override
    protected void onPause() {
        if (flp != null) flp.removeLocationUpdates(cb);
        map.onPause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        router.shutdownNow();
        super.onDestroy();
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
