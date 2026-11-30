package uk.skoorbydna.waymark;

import android.Manifest;
import android.app.Activity;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.osmdroid.config.Configuration;
import org.osmdroid.config.IConfigurationProvider;
import org.osmdroid.tileprovider.tilesource.TileSourceFactory;
import org.osmdroid.util.BoundingBox;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.Marker;
import org.osmdroid.views.overlay.Polyline;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import uk.skoorbydna.waymark.core.Navigator;
import uk.skoorbydna.waymark.core.Route;
import uk.skoorbydna.waymark.core.Turn;

public class RouteActivity extends Activity implements NavService.Listener {

    private String id;
    private Route route;
    private MapView map;
    private Marker me;
    private TextView big, small;
    private Button startBtn, modeBtn, voiceBtn, followBtn, styleBtn;
    private boolean follow = true, topo = true;
    private SharedPreferences prefs;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("waymark", MODE_PRIVATE);
        id = getIntent().getStringExtra("id");
        try {
            route = RouteStore.load(this, id);
        } catch (Exception e) {
            Toast.makeText(this, "Couldn't open route", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        setTitle(route.name);

        // Map tiles are cached on the phone (up to ~600 MB), so areas you've viewed work offline.
        IConfigurationProvider cfg = Configuration.getInstance();
        cfg.load(this, prefs);
        cfg.setUserAgentValue(getPackageName());
        File base = new File(getFilesDir(), "osmdroid");
        cfg.setOsmdroidBasePath(base);
        cfg.setOsmdroidTileCache(new File(base, "tiles"));
        cfg.setTileFileSystemCacheMaxBytes(600L * 1024 * 1024);
        cfg.setTileFileSystemCacheTrimBytes(500L * 1024 * 1024);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        FrameLayout mapFrame = new FrameLayout(this);
        map = new MapView(this);
        topo = prefs.getBoolean("topo", true);
        map.setTileSource(topo ? TileSourceFactory.OpenTopo : TileSourceFactory.MAPNIK);
        map.setMultiTouchControls(true);
        map.setTilesScaledToDpi(true);
        mapFrame.addView(map, new FrameLayout.LayoutParams(-1, -1));

        TextView attrib = new TextView(this);
        attrib.setText("© OpenStreetMap contributors · OpenTopoMap (CC-BY-SA)");
        attrib.setTextSize(10);
        attrib.setTextColor(0xFF333333);
        attrib.setBackgroundColor(0xAAFFFFFF);
        attrib.setPadding(dp(4), dp(1), dp(4), dp(1));
        FrameLayout.LayoutParams alp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
        mapFrame.addView(attrib, alp);
        root.addView(mapFrame, new LinearLayout.LayoutParams(-1, 0, 1));

        // Route line.
        List<GeoPoint> pts = new ArrayList<>();
        for (int i = 0; i < route.lat.length; i++) pts.add(new GeoPoint(route.lat[i], route.lon[i]));
        Polyline line = new Polyline(map);
        line.setPoints(pts);
        Paint p = line.getOutlinePaint();
        p.setColor(0xDDE65100);
        p.setStrokeWidth(dp(5));
        p.setStrokeCap(Paint.Cap.ROUND);
        line.setInfoWindow(null);
        map.getOverlays().add(line);

        Marker start = dot(new GeoPoint(route.lat[0], route.lon[0]), 0xFF2E7D32, 10);
        Marker end = dot(new GeoPoint(route.lat[route.lat.length - 1], route.lon[route.lon.length - 1]), 0xFFC62828, 10);
        map.getOverlays().add(start);
        map.getOverlays().add(end);
        me = dot(new GeoPoint(route.lat[0], route.lon[0]), 0xFF1565C0, 9);
        me.setEnabled(false);
        map.getOverlays().add(me);

        final BoundingBox box = BoundingBox.fromGeoPoints(pts);
        map.addOnFirstLayoutListener((v, l, t, r, bt) -> map.zoomToBoundingBox(box, false, dp(40)));

        // Status panel.
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(12), dp(8), dp(12), dp(8));
        big = new TextView(this);
        big.setTextSize(22);
        big.setTypeface(Typeface.DEFAULT_BOLD);
        big.setTextColor(0xFF1B2A1B);
        small = new TextView(this);
        small.setTextSize(14);
        small.setTextColor(0xFF555555);
        panel.addView(big);
        panel.addView(small);

        LinearLayout row1 = new LinearLayout(this);
        startBtn = btn(row1, "Start");
        Button watchBtn = btn(row1, "Send to watch");
        LinearLayout row2 = new LinearLayout(this);
        modeBtn = btn(row2, "");
        voiceBtn = btn(row2, "");
        followBtn = btn(row2, "");
        styleBtn = btn(row2, "");
        panel.addView(row1);
        panel.addView(row2);
        root.addView(panel);
        setContentView(root);

        startBtn.setOnClickListener(v -> {
            if (id.equals(NavService.running)) {
                NavService.stop(this);
            } else {
                if (!hasLocation()) { askPermissions(); return; }
                NavService.start(this, id, prefs.getString("mode", "walk"), prefs.getBoolean("voice", true));
                follow = true;
            }
            v.postDelayed(this::onNavUpdate, 300);
        });
        watchBtn.setOnClickListener(v -> RouteStore.sendToWatch(this, id, route,
                (ok, msg) -> Toast.makeText(this, msg, Toast.LENGTH_LONG).show()));
        modeBtn.setOnClickListener(v -> {
            prefs.edit().putString("mode", "run".equals(prefs.getString("mode", "walk")) ? "walk" : "run").apply();
            labels();
        });
        voiceBtn.setOnClickListener(v -> { prefs.edit().putBoolean("voice", !prefs.getBoolean("voice", true)).apply(); labels(); });
        followBtn.setOnClickListener(v -> { follow = !follow; labels(); onNavUpdate(); });
        styleBtn.setOnClickListener(v -> {
            topo = !topo;
            prefs.edit().putBoolean("topo", topo).apply();
            map.setTileSource(topo ? TileSourceFactory.OpenTopo : TileSourceFactory.MAPNIK);
            labels();
        });
        labels();
        onNavUpdate();
    }

    private void labels() {
        modeBtn.setText("run".equals(prefs.getString("mode", "walk")) ? "Run" : "Walk");
        voiceBtn.setText(prefs.getBoolean("voice", true) ? "Voice on" : "Voice off");
        followBtn.setText(follow ? "Follow" : "Free");
        styleBtn.setText(topo ? "Topo" : "Street");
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
    public void onNavUpdate() {
        runOnUiThread(() -> {
            if (big == null) return;
            Navigator n = NavService.nav;
            boolean mine = n != null && id.equals(NavService.running);
            startBtn.setText(mine ? "Stop" : "Start");
            if (mine) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            if (!mine) {
                big.setText(route.name);
                small.setText(Route.formatDistance(route.length) + " · ↑ " + Math.round(route.ascent) + " m · ↓ "
                        + Math.round(route.descent) + " m · " + route.turns.size() + " turns");
                me.setEnabled(false);
                map.invalidate();
                return;
            }
            Navigator.State s = n.state();
            if (!s.hasFix) {
                big.setText("Waiting for GPS…");
                small.setText(Route.formatDistance(route.length) + " route");
                return;
            }
            if (s.arrived) {
                big.setText("You've arrived");
            } else if (s.offRoute) {
                big.setText("Off route · " + Route.formatDistance(s.crossTrack));
            } else if (s.nextTurn != null) {
                Turn t = s.nextTurn;
                big.setText(t.arrow() + "  " + t.describe() + " in " + Route.formatDistance(Math.max(0, s.toNextTurn)));
            } else {
                big.setText("↑  Follow the route");
            }
            small.setText(Route.formatDistance(s.remaining) + " to go · " + Route.formatDistance(s.along) + " done");
            GeoPoint gp = toGeo(s.x, s.y);
            me.setPosition(gp);
            me.setEnabled(true);
            if (follow) map.getController().animateTo(gp);
            map.invalidate();
        });
    }

    private GeoPoint toGeo(double x, double y) {
        // Inverse of Route's local projection.
        double lat0 = route.lat[0], lon0 = route.lon[0];
        double ky = 111320.0, kx = 111320.0 * Math.cos(Math.toRadians(lat0));
        return new GeoPoint(lat0 + y / ky, lon0 + x / kx);
    }

    private boolean hasLocation() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private void askPermissions() {
        List<String> ps = new ArrayList<>();
        ps.add(Manifest.permission.ACCESS_FINE_LOCATION);
        ps.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        if (Build.VERSION.SDK_INT >= 33) ps.add(Manifest.permission.POST_NOTIFICATIONS);
        requestPermissions(ps.toArray(new String[0]), 1);
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        if (hasLocation()) startBtn.performClick();
        else Toast.makeText(this, "Location permission is needed to navigate", Toast.LENGTH_LONG).show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (map != null) map.onResume();
        NavService.listener = this;
        onNavUpdate();
    }

    @Override
    protected void onPause() {
        if (NavService.listener == this) NavService.listener = null;
        if (map != null) map.onPause();
        super.onPause();
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
