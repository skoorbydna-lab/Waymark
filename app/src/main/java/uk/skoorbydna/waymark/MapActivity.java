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
import org.osmdroid.util.BoundingBox;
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
public class MapActivity extends Activity implements NavService.Listener {

    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(Ui.capFont(base));
    }


    private SharedPreferences prefs;
    private MapView map;
    private MeArrow me;
    private Polyline line;
    private TextView info;
    private LinearLayout browseRow, planRow1, planRow2;
    private Button snapBtn, styleBtn;
    private LinearLayout selRow;
    private TextView attrib;
    private boolean planning, busy, centred;
    // The plan is kept in static fields so it survives turning the phone between portrait and landscape.
    private static int selected = -1;
    private static final java.util.ArrayDeque<Object[]> history = new java.util.ArrayDeque<>();

    // Route-planning profiles on the free BRouter service; later names are fallbacks.
    static final String[] PROFILE_NAMES = {"Walk / hike", "Bike: roads", "Bike: quiet roads", "Bike: gravel", "Straight lines"};
    private static final String[][] PROFILES = {{"hiking-mountain"}, {"@roads-only", "fastbike"},
            {"fastbike-lowtraffic", "fastbike"}, {"gravel", "trekking"}, {}};
    private GeoPoint lastFix;

    // Planner state: waypoints, and the snapped leg leading to each one (leg 0 is empty).
    private static final List<GeoPoint> points = new ArrayList<>();
    private static final List<List<double[]>> legs = new ArrayList<>();
    private final List<Marker> pointMarkers = new ArrayList<>();
    private final ExecutorService router = Executors.newSingleThreadExecutor();

    private FusedLocationProviderClient flp;
    private final LocationCallback cb = new LocationCallback() {
        @Override
        public void onLocationResult(LocationResult res) {
            Location l = res.getLastLocation();
            if (l == null || recording()) return;
            lastFix = new GeoPoint(l.getLatitude(), l.getLongitude());
            me.setPosition(lastFix);
            me.setEnabled(true);
            if (l.hasBearing() && l.hasSpeed() && l.getSpeed() > 0.8f) me.setHeading(l.getBearing());
            offsetForHeadingUp();
            if (!planning && compass.autoRotate() && l.hasBearing() && l.hasSpeed() && l.getSpeed() > 0.8f) {
                float target = -l.getBearing();
                float diff = Math.abs(((target - map.getMapOrientation()) % 360 + 540) % 360 - 180);
                if (diff > 8) { map.setMapOrientation(target); compass.invalidate(); }
            }
            if (!centred) {
                centred = true;
                map.getController().setZoom(15.0);
                map.getController().setCenter(lastFix);
            } else if (follow && !planning) {
                map.getController().animateTo(lastFix);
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
        map.setMultiTouchControls(true);
        map.getZoomController().setVisibility(org.osmdroid.views.CustomZoomButtonsController.Visibility.NEVER);
        map.setTilesScaledToDpi(true);
        map.getController().setZoom(6.0);
        map.getController().setCenter(new GeoPoint(53.3, -1.8)); // until GPS arrives
        frame.addView(map, new FrameLayout.LayoutParams(-1, -1));
        attrib = new TextView(this);
        attrib.setTextSize(10);
        attrib.setTextColor(Ui.MUTED);
        attrib.setBackgroundColor(0xAA0F1412);
        attrib.setPadding(dp(4), dp(1), dp(4), dp(1));
        frame.addView(attrib, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END));
        compass = new CompassButton(this, map, new CompassButton.Host() {
            public boolean headingUp() { return prefs.getBoolean("rotate", true); }
            public void setHeadingUp(boolean on) {
                prefs.edit().putBoolean("rotate", on).apply();
                SettingsActivity.pushToWatch(MapActivity.this);
            }
        });
        FrameLayout.LayoutParams cplp = new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP | Gravity.END);
        cplp.setMargins(0, dp(12), dp(12), 0);
        frame.addView(compass, cplp);

        // Full-screen map (hides the panel and page bar). Shown when not planning.
        fullBtn = Ui.button(this, "\u2922", Ui.SECONDARY);
        fullBtn.setTextSize(20);
        android.graphics.drawable.GradientDrawable fb = new android.graphics.drawable.GradientDrawable();
        fb.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        fb.setColor(0xF01A211D);
        fullBtn.setBackground(fb);
        FrameLayout.LayoutParams fblp = new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP | Gravity.END);
        fblp.setMargins(0, dp(68), dp(12), 0);
        frame.addView(fullBtn, fblp);
        // Stay centred on me: on (orange) keeps the map following you; dragging the map turns it off.
        followToggle = new android.widget.TextView(this);
        followToggle.setText("\u25CE");
        followToggle.setTextSize(22);
        followToggle.setGravity(Gravity.CENTER);
        android.graphics.drawable.GradientDrawable fg = new android.graphics.drawable.GradientDrawable();
        fg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        fg.setColor(0xF01A211D);
        followToggle.setBackground(fg);
        FrameLayout.LayoutParams ftlp = new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP | Gravity.END);
        ftlp.setMargins(0, dp(124), dp(12), 0);
        frame.addView(followToggle, ftlp);
        followToggle.setOnClickListener(v -> {
            follow = !follow;
            if (follow && lastFix != null) map.getController().animateTo(lastFix);
            Toast.makeText(this, follow ? "Staying centred on you" : "Map stays where you put it", Toast.LENGTH_SHORT).show();
            showFollow();
        });
        fullBtn.setOnClickListener(v -> {
            prefs.edit().putBoolean("mapFull", !prefs.getBoolean("mapFull", false)).apply();
            applyFull();
        });
        boolean land = getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(land ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        body.addView(frame, land ? new LinearLayout.LayoutParams(0, -1, 1.5f) : new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));

        // Planned route: bright blue with a soft white edge, both slightly see-through.
        lineEdge = new Polyline(map);
        lineEdge.getOutlinePaint().setColor(0x99FFFFFF);
        lineEdge.getOutlinePaint().setStrokeWidth(dp(8));
        lineEdge.getOutlinePaint().setStrokeCap(Paint.Cap.ROUND);
        lineEdge.getOutlinePaint().setStrokeJoin(Paint.Join.ROUND);
        lineEdge.setInfoWindow(null);
        map.getOverlays().add(lineEdge);
        line = new Polyline(map);
        Paint p = line.getOutlinePaint();
        p.setColor(0xB30A84FF); // blue, slightly see-through so the map shows through
        p.setStrokeWidth(dp(5));
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        line.setInfoWindow(null);
        // Tap the planned line to add a point there, then tap where it should go.
        line.setOnClickListener((poly, mv, gp) -> {
            if (!planning || busy || legs.size() < 2) return false;
            insertOnLine(gp);
            return true;
        });
        map.getOverlays().add(line);
        trackLine = new Polyline(map);
        trackLine.getOutlinePaint().setColor(0xFFFF3DCB);
        trackLine.getOutlinePaint().setStrokeWidth(dp(5));
        trackLine.getOutlinePaint().setStrokeCap(Paint.Cap.ROUND);
        trackLine.setInfoWindow(null);
        map.getOverlays().add(trackLine);
        map.setOnTouchListener((v, e) -> {
            if (e.getAction() == android.view.MotionEvent.ACTION_MOVE && follow) { follow = false; showFollow(); }
            return false;
        });

        me = new MeArrow(this, 0xFF1565C0);
        me.setEnabled(false);
        map.getOverlays().add(me);

        map.getOverlays().add(0, new MapEventsOverlay(new MapEventsReceiver() {
            @Override
            public boolean singleTapConfirmedHelper(GeoPoint gp) {
                if (!planning) return false;
                if (selected >= 0) movePoint(selected, gp); else addPoint(gp);
                return true;
            }

            @Override
            public boolean longPressHelper(GeoPoint gp) {
                if (planning || recording()) return false;
                goHere(gp);
                return true;
            }
        }));

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(8), dp(8), dp(8), dp(6));
        panel.setBackgroundColor(Ui.SURFACE);
        info = new TextView(this);
        info.setTextSize(16);
        info.setTypeface(Typeface.DEFAULT_BOLD);
        info.setTextColor(Ui.TEXT);
        info.setPadding(dp(4), 0, dp(4), dp(4));
        panel.addView(info);

        browseRow = new LinearLayout(this);
        Button plan = btn(browseRow, "Plan here");
        Button recBtn = Ui.rowButton(browseRow, "\u25CF Record", Ui.DANGER);
        Button centre = btn(browseRow, "Centre");
        styleBtn = btn(browseRow, "");
        planRow1 = new LinearLayout(this);
        Button undo = btn(planRow1, "Undo");
        Button home = btn(planRow1, "Back to start");
        snapBtn = btn(planRow1, "");
        planRow2 = new LinearLayout(this);
        Button clear = btn(planRow2, "Clear");
        Button weather = btn(planRow2, "\u2601 Weather");
        Button save = btn(planRow2, "Save route");
        Button done = btn(planRow2, "Close");
        recPanel = new LinearLayout(this);
        recPanel.setOrientation(LinearLayout.VERTICAL);
        recGridBox = new LinearLayout(this);
        recPanel.addView(recGridBox);
        LinearLayout recRow = new LinearLayout(this);
        Button stopRec = Ui.rowButton(recRow, "\u25A0 Stop", Ui.DANGER);
        pauseRec = Ui.rowButton(recRow, "\u23F8 Pause", Ui.SECONDARY);
        pauseRec.setOnClickListener(v -> {
            uk.skoorbydna.waymark.core.Stats pst = NavService.stats;
            NavService.setPaused(this, pst == null || !pst.paused);
        });
        Button dataBtn = Ui.rowButton(recRow, "\u25A6 Data", Ui.SECONDARY);
        Button centre2 = Ui.rowButton(recRow, "Centre", Ui.SECONDARY);
        recPanel.addView(recRow);
        recGrid = new DataGrid(this, recGridBox);
        recGrid.build();
        stopRec.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("Stop recording?")
                .setMessage("The track is saved to your routes list.")
                .setPositiveButton("Stop & save", (d, w) -> {
                    NavService.stop(this);
                    v.postDelayed(this::onNavUpdate, 400);
                    Toast.makeText(this, "Saved to Routes", Toast.LENGTH_LONG).show();
                })
                .setNegativeButton("Keep going", null).show());
        dataBtn.setOnClickListener(v -> recGrid.edit());
        centre2.setOnClickListener(v -> { follow = true; showFollow(); onNavUpdate(); });
        recBtn.setOnClickListener(v -> startRecording());
        selRow = new LinearLayout(this);
        Button del = btn(selRow, "Delete point");
        Button desel = btn(selRow, "Cancel");
        panel.addView(browseRow);
        panel.addView(recPanel);
        panel.addView(selRow);
        panel.addView(planRow1);
        panel.addView(planRow2);
        if (land) {
            android.widget.ScrollView psv = new android.widget.ScrollView(this);
            psv.setBackgroundColor(Ui.SURFACE);
            psv.addView(panel);
            body.addView(psv, new LinearLayout.LayoutParams(0, -1, 1f));
            panelHolder = psv;
        } else {
            body.addView(panel);
            panelHolder = panel;
        }
        root.addView(NavBar.bar(this, getIntent().getBooleanExtra("plan", false) ? NavBar.PLAN : NavBar.MAP));
        setContentView(root);
        navBarIndex = root.getChildCount() - 1;
        navBarView = root.getChildAt(navBarIndex);
        del.setOnClickListener(v -> deletePoint(selected));
        desel.setOnClickListener(v -> { selected = -1; redraw(); });

        plan.setOnClickListener(v -> NavBar.go(this, NavBar.PLAN));
        done.setOnClickListener(v -> {
            if (points.size() > 1) {
                new AlertDialog.Builder(this).setMessage("Discard this route?")
                        .setPositiveButton("Discard", (d, w) -> { clearPlan(); NavBar.go(this, NavBar.MAP); })
                        .setNegativeButton("Keep planning", null).show();
            } else { clearPlan(); NavBar.go(this, NavBar.MAP); }
        });
        centre.setOnClickListener(v -> {
            follow = true;
            showFollow();
            if (!prefs.getBoolean("rotate", true)) map.setMapOrientation(0);
            if (lastFix != null) map.getController().animateTo(lastFix);
            else Toast.makeText(this, "Waiting for GPS…", Toast.LENGTH_SHORT).show();
        });
        styleBtn.setOnClickListener(v -> {
            MapStyles.pick(this, () -> { MapStyles.apply(this, map); attrib.setText(MapStyles.attribution(this)); refresh(); SettingsActivity.pushToWatch(this); });
            MapStyles.apply(this, map);
            attrib.setText(MapStyles.attribution(this));
            refresh();
        });
        snapBtn.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("Follow")
                .setSingleChoiceItems(PROFILE_NAMES, prefs.getInt("profile", defaultProfile()), (d, w) -> {
                    prefs.edit().putInt("profile", w).apply();
                    d.dismiss();
                    refresh();
                })
                .show());
        undo.setOnClickListener(v -> undo());
        weather.setOnClickListener(v -> {
            Route pr = planRoute();
            int pf = prefs.getInt("profile", defaultProfile());
            String pm = pf >= 1 && pf <= 3 ? "bike" : prefs.getString("mode", "walk");
            RouteForecast.ask(this, pr, map, pm);
        });
        clear.setOnClickListener(v -> clearPlan());
        home.setOnClickListener(v -> { if (points.size() > 1) addPoint(points.get(0)); });
        save.setOnClickListener(v -> askName());

        if (getIntent().getBooleanExtra("plan", false)) planning = true;
        refresh();
        showFollow();
        if (!points.isEmpty()) {
            redraw(); // a plan carried over from before the screen turned
            map.addOnFirstLayoutListener((v, l, t, r, bt) -> {
                if (!points.isEmpty()) map.zoomToBoundingBox(BoundingBox.fromGeoPoints(points), false, dp(40));
            });
            centred = true;
        }
    }

    private int navBarIndex;
    private CompassButton compass;
    private Polyline lineEdge;
    private android.widget.TextView followToggle;

    private void showFollow() {
        if (followToggle != null) followToggle.setTextColor(follow ? Ui.ACCENT : Ui.MUTED);
    }
    private LinearLayout recPanel, recGridBox;
    private DataGrid recGrid;
    private Button pauseRec, fullBtn;
    private android.view.View panelHolder, navBarView;
    private Polyline trackLine;
    private int trackShown;
    private boolean follow = true;
    private final android.os.Handler ticker = new android.os.Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (recording()) recGrid.update(null, NavService.stats);
            ticker.postDelayed(this, 1000);
        }
    };

    /** Full-screen map: hides the panel and page bar (never while planning, which needs the buttons). */
    private void applyFull() {
        if (panelHolder == null || fullBtn == null) return;
        boolean full = prefs.getBoolean("mapFull", false) && !planning;
        panelHolder.setVisibility(full ? android.view.View.GONE : android.view.View.VISIBLE);
        if (navBarView != null) navBarView.setVisibility(full ? android.view.View.GONE : android.view.View.VISIBLE);
        fullBtn.setText(full ? "\u2921" : "\u2922");
        fullBtn.setVisibility(planning ? android.view.View.GONE : android.view.View.VISIBLE);
    }

    /** Long-press the map: get directions there by road (drive), path (walk) or cycle route, and start following. */
    private void goHere(GeoPoint dest) {
        String[] opts = {"\uD83D\uDE97  Drive here", "\uD83D\uDEB6  Walk here", "\uD83D\uDEB2  Cycle here", "\u2605  Save this place"};
        String[] modes = {"drive", "walk", "bike", "save"};
        final GeoPoint from = lastFix;
        new AlertDialog.Builder(this)
                .setTitle("Directions to here")
                .setItems(opts, (d, w) -> {
                    String mode = modes[w];
                    if ("save".equals(mode)) {
                        android.widget.EditText e = new android.widget.EditText(this);
                        e.setHint("Name, e.g. Home");
                        e.setSingleLine(true);
                        new AlertDialog.Builder(this).setTitle("Save place").setView(e)
                                .setPositiveButton("Save", (d2, w2) -> {
                                    String n = e.getText().toString().trim();
                                    Places.add(this, n.isEmpty() ? "Saved place" : n, dest.getLatitude(), dest.getLongitude());
                                    Toast.makeText(this, "Saved – find it in Drive", Toast.LENGTH_SHORT).show();
                                })
                                .setNegativeButton("Cancel", null).show();
                        return;
                    }
                    if (NavService.active) {
                        Toast.makeText(this, "Stop the current route or recording first", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (from == null) {
                        Toast.makeText(this, "Waiting for GPS – try again in a moment", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    Toast.makeText(this, "Finding a route…", Toast.LENGTH_SHORT).show();
                    new Thread(() -> {
                        try {
                            String when = new java.text.SimpleDateFormat("d MMM HH:mm", Locale.UK).format(new java.util.Date());
                            Route r = uk.skoorbydna.waymark.core.Router.to(
                                    uk.skoorbydna.waymark.core.Navigator.modeLabel(mode) + " to here – " + when,
                                    from.getLatitude(), from.getLongitude(), dest.getLatitude(), dest.getLongitude(),
                                    uk.skoorbydna.waymark.core.Navigator.parseMode(mode));
                            String id = "drive".equals(mode) ? RouteStore.saveDrive(this, r) : RouteStore.save(this, r);
                            runOnUiThread(() -> {
                                NavService.start(this, id, mode, prefs.getBoolean("voice", true));
                                startActivity(new Intent(this, RouteActivity.class).putExtra("id", id));
                            });
                        } catch (Exception e) {
                            runOnUiThread(() -> Toast.makeText(this, "Couldn't find a route: "
                                    + (e.getMessage() == null ? "no connection" : e.getMessage()), Toast.LENGTH_LONG).show());
                        }
                    }).start();
                })
                .show();
    }

    /** Heading up: put me two-thirds of the way down, to show more of what's ahead. */
    private void offsetForHeadingUp() {
        int want = compass.autoRotate() && !planning ? map.getHeight() / 6 : 0;
        if (map.getMapCenterOffsetY() != want) map.setMapCenterOffset(0, want);
    }

    private static boolean recording() { return NavService.active && NavService.running == null; }

    private void startRecording() {
        if (NavService.active) {
            Toast.makeText(this, NavService.running != null ? "Stop the route you're following first" : "Already recording", Toast.LENGTH_SHORT).show();
            return;
        }
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            wantRecord = true;
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION,
                    "android.permission.POST_NOTIFICATIONS"}, 3);
            return;
        }
        if (flp != null) flp.removeLocationUpdates(cb); // the recording service takes over the GPS
        NavService.start(this, null, prefs.getString("mode", "walk"), false);
        planning = false;
        follow = true;
        trackShown = 0;
        trackPts.clear();
        refresh();
        map.postDelayed(this::onNavUpdate, 400);
    }

    private boolean wantRecord;
    private final List<GeoPoint> trackPts = new ArrayList<>();

    @Override
    public void onNavUpdate() {
        runOnUiThread(() -> {
            if (info == null) return;
            refresh();
            if (!recording()) return;
            uk.skoorbydna.waymark.core.Track t = NavService.track;
            int n = t.size();
            if (n < trackShown) { trackPts.clear(); trackShown = 0; }
            for (int i = trackShown; i < n; i++) trackPts.add(new GeoPoint(t.lat(i), t.lon(i)));
            trackShown = n;
            trackLine.setPoints(trackPts);
            recGrid.update(null, NavService.stats);
            if (NavService.hasFix) {
                GeoPoint g = new GeoPoint(NavService.lastLat, NavService.lastLon);
                lastFix = g;
                me.setPosition(g);
                me.setEnabled(true);
                if (NavService.stats != null) me.setHeading(NavService.stats.heading);
                offsetForHeadingUp();
                if (!centred) { centred = true; map.getController().setZoom(16.0); }
                if (follow) map.getController().animateTo(g);
                uk.skoorbydna.waymark.core.Stats st = NavService.stats;
                if (follow && compass.autoRotate() && st != null && !Double.isNaN(st.heading)) {
                    float target = (float) -st.heading;
                    float diff = Math.abs(((target - map.getMapOrientation()) % 360 + 540) % 360 - 180);
                    if (diff > 8) { map.setMapOrientation(target); compass.invalidate(); }
                }
            }
            map.invalidate();
        });
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        planning = intent.getBooleanExtra("plan", planning);
        LinearLayout root = (LinearLayout) ((android.view.ViewGroup) findViewById(android.R.id.content)).getChildAt(0);
        root.removeViewAt(navBarIndex);
        navBarView = NavBar.bar(this, planning ? NavBar.PLAN : NavBar.MAP);
        root.addView(navBarView, navBarIndex);
        applyFull();
        refresh();
        if (intent.getBooleanExtra("record", false)) { intent.removeExtra("record"); startRecording(); }
    }

    private int defaultProfile() {
        return "bike".equals(prefs.getString("mode", "walk")) ? 1 : 0;
    }

    private void refresh() {
        boolean rec = recording();
        if (rec) planning = false;
        applyFull();
        recPanel.setVisibility(rec ? android.view.View.VISIBLE : android.view.View.GONE);
        browseRow.setVisibility(planning || rec ? android.view.View.GONE : android.view.View.VISIBLE);
        planRow1.setVisibility(planning ? android.view.View.VISIBLE : android.view.View.GONE);
        planRow2.setVisibility(planning ? android.view.View.VISIBLE : android.view.View.GONE);
        selRow.setVisibility(planning && selected >= 0 ? android.view.View.VISIBLE : android.view.View.GONE);
        snapBtn.setText(PROFILE_NAMES[prefs.getInt("profile", defaultProfile())]);
        styleBtn.setText(MapStyles.label(this));
        if (rec) {
            uk.skoorbydna.waymark.core.Stats pst = NavService.stats;
            pauseRec.setText(pst != null && pst.paused ? "\u25B6 Resume" : "\u23F8 Pause");
            if (pst != null && pst.isPaused()) {
                info.setText(pst.paused ? "\u23F8 Paused" : "\u23F8 Auto-paused");
                info.setTextColor(0xFFFFC94D);
                return;
            }
            info.setText(NavService.hasFix ? "\u25CF Recording – " + uk.skoorbydna.waymark.core.Navigator.modeLabel(prefs.getString("mode", "walk"))
                    : "\u25CF Recording – waiting for GPS…");
            info.setTextColor(Ui.RED);
            return;
        }
        info.setTextColor(Ui.TEXT);
        if (!planning) {
            info.setText(lastFix == null ? "Map – finding you…" : "Map");
            return;
        }
        if (busy) { info.setText("Finding a path…"); return; }
        if (selected >= 0) { info.setText("Point " + (selected + 1) + ": tap the map where it should go"); return; }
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
        info.setText(Route.formatDistance(dist) + (up > 0 ? " · ↑ " + uk.skoorbydna.waymark.core.Units.height(up) : "")
                + " · tap the line to add a point");
    }

    // ------------------------------------------------------------------ planning edits

    private void snapshot() {
        history.push(new Object[]{new ArrayList<>(points), new ArrayList<>(legs)});
        if (history.size() > 50) history.removeLast();
    }

    private static List<double[]> straight(GeoPoint a, GeoPoint b) {
        List<double[]> l = new ArrayList<>();
        l.add(new double[]{a.getLatitude(), a.getLongitude(), Double.NaN});
        l.add(new double[]{b.getLatitude(), b.getLongitude(), Double.NaN});
        return l;
    }

    /** Routes one leg with the chosen profile, falling back to a straight line. Background thread. */
    private List<double[]> routeLeg(GeoPoint a, GeoPoint b, int profile, boolean[] failed) {
        for (String p : PROFILES[profile]) {
            try {
                if (p.startsWith("@")) p = customProfile(p.substring(1));
                return brouter(a, b, p);
            } catch (Exception e) {
                if (p.startsWith("@")) customWarn = true;
            }
        }
        if (PROFILES[profile].length > 0) failed[0] = true;
        return straight(a, b);
    }

    private interface Edit { void apply(boolean failed); }

    /** Runs the routing work off the main thread, then applies the edit. */
    private void runEdit(Runnable work, Edit then, boolean[] failed) {
        busy = true;
        refresh();
        router.execute(() -> {
            work.run();
            runOnUiThread(() -> {
                busy = false;
                if (failed[0]) Toast.makeText(this, "No path found – used a straight line", Toast.LENGTH_SHORT).show();
                else if (customWarn) Toast.makeText(this, "Roads-only routing unavailable – used the standard road-bike route", Toast.LENGTH_LONG).show();
                customWarn = false;
                then.apply(failed[0]);
                redraw();
            });
        });
    }

    private static GeoPoint endOf(List<double[]> leg) {
        double[] e = leg.get(leg.size() - 1);
        return new GeoPoint(e[0], e[1]);
    }

    private void addPoint(GeoPoint gp) {
        if (busy) return;
        snapshot();
        if (points.isEmpty()) {
            points.add(gp);
            legs.add(new ArrayList<>());
            redraw();
            return;
        }
        GeoPoint from = points.get(points.size() - 1);
        int profile = prefs.getInt("profile", defaultProfile());
        boolean[] failed = {false};
        List<List<double[]>> out = new ArrayList<>();
        runEdit(() -> out.add(routeLeg(from, gp, profile, failed)), f -> {
            points.add(endOf(out.get(0)));
            legs.add(out.get(0));
        }, failed);
    }

    /** Moves point i to gp and re-routes the legs either side of it. */
    private void movePoint(int i, GeoPoint gp) {
        if (busy || i < 0 || i >= points.size()) return;
        snapshot();
        int profile = prefs.getInt("profile", defaultProfile());
        boolean[] failed = {false};
        GeoPoint before = i > 0 ? points.get(i - 1) : null;
        GeoPoint after = i + 1 < points.size() ? points.get(i + 1) : null;
        List<double[]>[] out = new List[2];
        runEdit(() -> {
            if (before != null) out[0] = routeLeg(before, gp, profile, failed);
            if (after != null) out[1] = routeLeg(gp, after, profile, failed);
        }, f -> {
            if (out[0] != null) { legs.set(i, out[0]); points.set(i, endOf(out[0])); }
            else points.set(i, gp);
            if (out[1] != null) legs.set(i + 1, out[1]);
            selected = -1;
        }, failed);
    }

    /** Splits the line where it was tapped, adding a new point there and selecting it. */
    private void insertOnLine(GeoPoint gp) {
        double cos = Math.cos(Math.toRadians(gp.getLatitude()));
        int bestLeg = -1, bestIdx = -1;
        double best = Double.MAX_VALUE;
        for (int k = 1; k < legs.size(); k++) {
            List<double[]> leg = legs.get(k);
            for (int j = 1; j < leg.size() - 1; j++) {
                double dy = leg.get(j)[0] - gp.getLatitude(), dx = (leg.get(j)[1] - gp.getLongitude()) * cos;
                double d = dx * dx + dy * dy;
                if (d < best) { best = d; bestLeg = k; bestIdx = j; }
            }
        }
        if (bestLeg < 0) {
            // A straight two-point leg: split it at the tapped spot.
            for (int k = 1; k < legs.size(); k++) {
                List<double[]> leg = legs.get(k);
                if (leg.size() == 2) {
                    double[] a = leg.get(0), b = leg.get(1);
                    double d = segDist(gp, a, b, cos);
                    if (d < best) { best = d; bestLeg = k; }
                }
            }
            if (bestLeg < 0) return;
            snapshot();
            List<double[]> leg = legs.get(bestLeg);
            double[] mid = {gp.getLatitude(), gp.getLongitude(), Double.NaN};
            List<double[]> a = new ArrayList<>(); a.add(leg.get(0)); a.add(mid);
            List<double[]> b = new ArrayList<>(); b.add(mid); b.add(leg.get(1));
            legs.set(bestLeg, a);
            legs.add(bestLeg + 1, b);
            points.add(bestLeg, gp);
        } else {
            snapshot();
            List<double[]> leg = legs.get(bestLeg);
            List<double[]> a = new ArrayList<>(leg.subList(0, bestIdx + 1));
            List<double[]> b = new ArrayList<>(leg.subList(bestIdx, leg.size()));
            legs.set(bestLeg, a);
            legs.add(bestLeg + 1, b);
            points.add(bestLeg, endOf(a));
        }
        selected = bestLeg;
        redraw();
    }

    private static double segDist(GeoPoint p, double[] a, double[] b, double cos) {
        double ax = a[1] * cos, ay = a[0], bx = b[1] * cos, by = b[0], px = p.getLongitude() * cos, py = p.getLatitude();
        double dx = bx - ax, dy = by - ay, l2 = dx * dx + dy * dy;
        double t = l2 == 0 ? 0 : Math.max(0, Math.min(1, ((px - ax) * dx + (py - ay) * dy) / l2));
        double qx = ax + t * dx - px, qy = ay + t * dy - py;
        return qx * qx + qy * qy;
    }

    private void deletePoint(int i) {
        if (busy || i < 0 || i >= points.size()) return;
        snapshot();
        selected = -1;
        if (i == points.size() - 1 || points.size() <= 2) {
            points.remove(i);
            legs.remove(i);
            if (!legs.isEmpty()) legs.set(0, new ArrayList<>());
            redraw();
            return;
        }
        if (i == 0) {
            points.remove(0);
            legs.remove(1);
            legs.set(0, new ArrayList<>());
            redraw();
            return;
        }
        int profile = prefs.getInt("profile", defaultProfile());
        boolean[] failed = {false};
        GeoPoint before = points.get(i - 1), after = points.get(i + 1);
        List<List<double[]>> out = new ArrayList<>();
        runEdit(() -> out.add(routeLeg(before, after, profile, failed)), f -> {
            points.remove(i);
            legs.remove(i);
            legs.set(i, out.get(0));
        }, failed);
    }

    private volatile boolean customWarn;
    private static final java.util.Map<String, String> customIds = new java.util.HashMap<>();

    /**
     * Uploads one of our own routing profiles (from assets/NAME.brf) to BRouter once per session and returns
     * the temporary profile id it gives back. Used for "Bike: roads", which keeps off cycle paths and tracks.
     */
    private String customProfile(String name) throws Exception {
        synchronized (customIds) {
            String id = customIds.get(name);
            if (id != null) return id;
        }
        byte[] body;
        try (InputStream in = getAssets().open(name + ".brf")) {
            body = RouteStore.readAll(in);
        }
        HttpURLConnection c = (HttpURLConnection) new URL("https://brouter.de/brouter/profile").openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setDoOutput(true);
        c.setRequestMethod("POST");
        c.setRequestProperty("Content-Type", "text/plain; charset=utf-8");
        c.setRequestProperty("User-Agent", "Waymark/1.0 (personal walking app)");
        c.getOutputStream().write(body);
        String resp;
        try (InputStream in = c.getInputStream()) {
            resp = new String(RouteStore.readAll(in), "UTF-8");
        } finally {
            c.disconnect();
        }
        JSONObject j = new JSONObject(resp);
        if (j.has("error") && !j.isNull("error")) throw new Exception(j.getString("error"));
        String id = j.getString("profileid");
        synchronized (customIds) { customIds.put(name, id); }
        return id;
    }

    /** Asks the free BRouter service for a path between two points. */
    private List<double[]> brouter(GeoPoint a, GeoPoint b, String profile) throws Exception {
        String lonlats = String.format(Locale.UK, "%.6f,%.6f%%7C%.6f,%.6f",
                a.getLongitude(), a.getLatitude(), b.getLongitude(), b.getLatitude());
        URL url = new URL("https://brouter.de/brouter?lonlats=" + lonlats
                + "&profile=" + profile + "&alternativeidx=0&format=geojson");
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

    @SuppressWarnings("unchecked")
    private void undo() {
        if (busy || history.isEmpty()) return;
        Object[] h = history.pop();
        points.clear();
        points.addAll((List<GeoPoint>) h[0]);
        legs.clear();
        legs.addAll((List<List<double[]>>) h[1]);
        selected = -1;
        redraw();
    }

    private void clearPlan() {
        if (busy) return;
        if (!points.isEmpty()) snapshot();
        points.clear();
        RouteForecast.clear(map);
        legs.clear();
        selected = -1;
        redraw();
    }

    private void redraw() {
        List<GeoPoint> pts = new ArrayList<>();
        for (List<double[]> leg : legs) for (double[] q : leg) pts.add(new GeoPoint(q[0], q[1]));
        line.setPoints(pts);
        lineEdge.setPoints(pts);
        for (Marker m : pointMarkers) map.getOverlays().remove(m);
        pointMarkers.clear();
        for (int i = 0; i < points.size(); i++) {
            final int idx = i;
            int color = i == selected ? 0xFFD50000 : i == 0 ? 0xFF2E7D32 : 0xFFFF9800;
            Marker m = dot(points.get(i), color, i == selected ? 11 : 8);
            m.setOnMarkerClickListener((mk, mv) -> {
                if (!planning || busy) return false;
                selected = selected == idx ? -1 : idx;
                redraw();
                return true;
            });
            map.getOverlays().add(m);
            pointMarkers.add(m);
        }
        map.invalidate();
        refresh();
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

    /** The route as planned so far (null if there isn't one yet). */
    private Route planRoute() {
        List<double[]> all = new ArrayList<>();
        for (List<double[]> leg : legs) all.addAll(leg);
        if (all.size() < 2) return null;
        int n = all.size();
        double[] la = new double[n], lo = new double[n];
        float[] el = new float[n];
        for (int i = 0; i < n; i++) { double[] q = all.get(i); la[i] = q[0]; lo[i] = q[1]; el[i] = (float) q[2]; }
        return Route.fromPoints("Planned route", la, lo, el);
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
        return Ui.rowButton(row, text, text.equals("Save route") ? Ui.PRIMARY : Ui.SECONDARY);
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
        MapStyles.apply(this, map);
        attrib.setText(MapStyles.attribution(this));
        if (styleBtn != null) refresh();
        NavService.listener = this;
        NavService.uiVisible = true;
        NavService.refreshRate();
        recGrid.build();
        ticker.post(tick);
        if (recording()) { onNavUpdate(); return; } // the recording service supplies the GPS
        if (getIntent().getBooleanExtra("record", false)) {
            getIntent().removeExtra("record");
            startRecording();
            return;
        }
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
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            if (wantRecord) { wantRecord = false; startRecording(); } else startGps();
        }
    }

    @Override
    protected void onPause() {
        ticker.removeCallbacks(tick);
        NavService.uiVisible = false;
        NavService.refreshRate();
        if (NavService.listener == this) NavService.listener = null;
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
