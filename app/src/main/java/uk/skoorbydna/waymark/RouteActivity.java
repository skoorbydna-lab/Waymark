package uk.skoorbydna.waymark;

import android.Manifest;
import android.app.Activity;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.osmdroid.util.BoundingBox;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.Marker;
import org.osmdroid.views.overlay.Polyline;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import uk.skoorbydna.waymark.core.Navigator;
import uk.skoorbydna.waymark.core.Route;
import uk.skoorbydna.waymark.core.Stats;
import uk.skoorbydna.waymark.core.Turn;
import uk.skoorbydna.waymark.core.Units;

/** A route: overview before you start, then turn-by-turn with live stats. */
public class RouteActivity extends Activity implements NavService.Listener {

    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(Ui.capFont(base));
    }


    private String id;
    private Route route;
    private Polyline casing, line;
    private Button watchBtn;
    private TextView speedBadge;
    private boolean drivingShown;
    private LinearLayout titleRow;
    private MapView map;
    private MeArrow me;
    private Button muteBtn;
    private boolean wasNavigating;
    private TextView attrib;
    private BoundingBox box;
    private SharedPreferences prefs;
    private boolean follow = true;

    // Instruction card (top of map).
    private LinearLayout card;
    private TextView arrow, cardMain, cardSub;

    // Bottom sheet.
    private TextView title, subtitle;
    private LinearLayout overview, live;
    private TextView oDist, oUp, oDown;

    private Button startBtn, modeBtn, followBtn, profileBtn;
    private ElevationView profile;
    private Marker probe;
    private Polyline actual;
    private final List<GeoPoint> actualPts = new ArrayList<>();
    private int actualShown;
    private View infoPanel, navBarView;
    private Button hideBtn;
    private Button zoomIn, zoomOut, autoBtn, mapBtn;
    private boolean autoZoom = true;
    private boolean drivingMap; // which map choice is showing (driving has its own)

    private boolean drivingNow() {
        return navigating() && NavService.nav != null && NavService.nav.mode() == Navigator.Mode.DRIVE;
    }

    private void applyMap() {
        drivingMap = drivingNow();
        MapStyles.apply(this, map, drivingMap);
        attrib.setText(MapStyles.attribution(this, drivingMap));
    }

    private Button mapButton(String label, float size) {
        Button b = Ui.button(this, label, Ui.SECONDARY);
        b.setTextSize(size);
        b.setPadding(0, 0, 0, 0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setBackground(roundBg());
        return b;
    }

    /** Driving: zoom out as speed rises, zoom in for a junction that's coming up. */
    private void autoZoom(Navigator.State s) {
        Stats st = NavService.stats;
        double v = st == null ? 0 : st.speed; // m/s
        double z = v < 9 ? 17 : v < 14 ? 16.5 : v < 20 ? 16 : v < 27 ? 15.5 : 15;
        if (s.nextTurn != null && s.toNextTurn < Math.max(200, v * 15)) z = Math.max(z, v < 20 ? 17.5 : 17);
        if (Math.abs(map.getZoomLevelDouble() - z) >= 0.4) map.getController().zoomTo(z, 900L);
    }

    private void showMute() {
        muteBtn.setText(NavService.muted ? "\uD83D\uDD07" : "\uD83D\uDD0A");
        GradientDrawable g = roundBg();
        if (NavService.muted) g.setColor(Ui.RED);
        muteBtn.setBackground(g);
    }

    /** Heading up while navigating: put me two-thirds of the way down, to show more of what's ahead. */
    private void offsetForHeadingUp(boolean on) {
        int want = on && compass.autoRotate() ? map.getHeight() / 6 : 0;
        if (map.getMapCenterOffsetY() != want) map.setMapCenterOffset(0, want);
    }

    private void showAuto() {
        autoBtn.setTextColor(autoZoom ? Ui.ON_ACCENT : Ui.TEXT);
        GradientDrawable g = roundBg();
        if (autoZoom) g.setColor(Ui.ACCENT);
        autoBtn.setBackground(g);
    }
    private CompassButton compass;

    private final android.os.Handler ticker = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            updateStats();
            ticker.postDelayed(this, 1000);
        }
    };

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
        MapSetup.init(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);

        // ---- Map with the instruction card floating on top.
        FrameLayout frame = new FrameLayout(this);
        map = new MapView(this);
        map.setMultiTouchControls(true);
        map.setTilesScaledToDpi(true);
        map.getZoomController().setVisibility(org.osmdroid.views.CustomZoomButtonsController.Visibility.NEVER);
        frame.addView(map, new FrameLayout.LayoutParams(-1, -1));

        List<GeoPoint> pts = new ArrayList<>();
        for (int i = 0; i < route.lat.length; i++) pts.add(new GeoPoint(route.lat[i], route.lon[i]));
        casing = new Polyline(map);
        casing.setPoints(pts);
        casing.getOutlinePaint().setColor(0x99FFFFFF); // soft white edge
        casing.getOutlinePaint().setStrokeWidth(dp(8));
        casing.getOutlinePaint().setStrokeCap(Paint.Cap.ROUND);
        casing.setInfoWindow(null);
        map.getOverlays().add(casing);
        line = new Polyline(map);
        line.setPoints(pts);
        line.getOutlinePaint().setColor(0xB30A84FF);   // blue, slightly see-through
        line.getOutlinePaint().setStrokeWidth(dp(5));
        line.getOutlinePaint().setStrokeCap(Paint.Cap.ROUND);
        line.setInfoWindow(null);
        map.getOverlays().add(line);
        map.getOverlays().add(dot(pts.get(0), Ui.GREEN, 8));
        map.getOverlays().add(dot(pts.get(pts.size() - 1), Ui.RED, 8));
        // The path you've actually taken: a thin magenta line over the (always orange) route.
        actual = new Polyline(map);
        actual.getOutlinePaint().setColor(0xFFFF3DCB);
        actual.getOutlinePaint().setStrokeWidth(dp(3));
        actual.getOutlinePaint().setStrokeCap(Paint.Cap.ROUND);
        actual.setInfoWindow(null);
        map.getOverlays().add(actual);
        me = new MeArrow(this, Ui.BLUE);
        me.setEnabled(false);
        map.getOverlays().add(me);
        probe = dot(pts.get(0), 0xFFFFFFFF, 7);
        probe.setEnabled(false);
        map.getOverlays().add(probe);
        box = BoundingBox.fromGeoPoints(pts);
        map.addOnFirstLayoutListener((v, l, t, r, bt) -> map.zoomToBoundingBox(box, false, dp(48)));

        card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(Ui.rounded(this, 0xF01A211D, 18));
        card.setPadding(dp(14), dp(12), dp(16), dp(12));
        card.setElevation(dp(6));
        arrow = Ui.text(this, "↑", 38, Ui.ACCENT, true);
        arrow.setGravity(Gravity.CENTER);
        card.addView(arrow, new LinearLayout.LayoutParams(dp(56), -2));
        LinearLayout ct = new LinearLayout(this);
        ct.setOrientation(LinearLayout.VERTICAL);
        cardMain = Ui.text(this, "", 26, Ui.TEXT, true);
        cardSub = Ui.text(this, "", 14, Ui.MUTED, false);
        ct.addView(cardMain);
        ct.addView(cardSub);
        card.addView(ct, new LinearLayout.LayoutParams(0, -2, 1));
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
        clp.setMargins(dp(12), dp(12), dp(12), 0);
        frame.addView(card, clp);

        attrib = Ui.text(this, "", 10, Ui.MUTED, false);
        attrib.setBackgroundColor(0xAA0F1412);
        attrib.setPadding(dp(4), dp(1), dp(4), dp(1));
        frame.addView(attrib, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END));

        // Round "recentre" button on the map.
        followBtn = Ui.button(this, "◎", Ui.SECONDARY);
        followBtn.setTextSize(20);
        followBtn.setBackground(roundBg());
        FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.BOTTOM | Gravity.START);
        flp.setMargins(dp(12), 0, 0, dp(12));
        frame.addView(followBtn, flp);

        // Easy zoom (+ / −), auto zoom (driving) and map choice, down the right-hand side.
        LinearLayout zcol = new LinearLayout(this);
        zcol.setOrientation(LinearLayout.VERTICAL);
        zoomIn = mapButton("+", 24);
        zoomOut = mapButton("\u2212", 24);
        autoBtn = mapButton("A", 17);
        mapBtn = mapButton("\uD83D\uDDFA", 18);
        muteBtn = mapButton("", 18);
        for (Button zb : new Button[]{muteBtn, zoomIn, zoomOut, autoBtn, mapBtn}) {
            LinearLayout.LayoutParams zl = new LinearLayout.LayoutParams(dp(52), dp(52));
            zl.bottomMargin = dp(10);
            zcol.addView(zb, zl);
        }
        FrameLayout.LayoutParams zlp = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL | Gravity.END);
        zlp.setMargins(0, dp(40), dp(12), 0);
        frame.addView(zcol, zlp);
        autoBtn.setVisibility(View.GONE);
        NavService.muted = prefs.getBoolean("muted", false);
        showMute();
        muteBtn.setOnClickListener(v -> {
            NavService.setMuted(this, !NavService.muted);
            showMute();
            Toast.makeText(this, NavService.muted ? "Directions muted" : "Directions on", Toast.LENGTH_SHORT).show();
        });
        autoZoom = prefs.getBoolean("autoZoom", true);
        showAuto();
        zoomIn.setOnClickListener(v -> {
            if (autoZoom && drivingNow()) { autoZoom = false; showAuto(); Toast.makeText(this, "Auto zoom off – tap A to turn it back on", Toast.LENGTH_SHORT).show(); }
            map.getController().zoomIn(250L);
        });
        zoomOut.setOnClickListener(v -> {
            if (autoZoom && drivingNow()) { autoZoom = false; showAuto(); Toast.makeText(this, "Auto zoom off – tap A to turn it back on", Toast.LENGTH_SHORT).show(); }
            map.getController().zoomOut(250L);
        });
        autoBtn.setOnClickListener(v -> {
            autoZoom = !autoZoom;
            prefs.edit().putBoolean("autoZoom", autoZoom).apply();
            showAuto();
            Toast.makeText(this, autoZoom ? "Auto zoom on – zooms out at speed, in for junctions" : "Auto zoom off", Toast.LENGTH_SHORT).show();
            if (autoZoom) { follow = true; onNavUpdate(); }
        });
        mapBtn.setOnClickListener(v -> {
            boolean d = drivingNow();
            MapStyles.pick(this, d, () -> {
                applyMap();
                Toast.makeText(this, (d ? "Driving map: " : "Map: ") + MapStyles.label(this, d), Toast.LENGTH_SHORT).show();
                if (!d) SettingsActivity.pushToWatch(this);
            });
        });

        // Hide / show everything except the map.
        hideBtn = Ui.button(this, "\u2922", Ui.SECONDARY);
        hideBtn.setTextSize(20);
        hideBtn.setBackground(roundBg());
        FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.BOTTOM | Gravity.END);
        hlp.setMargins(0, 0, dp(12), dp(24));
        frame.addView(hideBtn, hlp);

        compass = new CompassButton(this, map, new CompassButton.Host() {
            public boolean headingUp() { return prefs.getBoolean("rotate", true); }
            public void setHeadingUp(boolean on) {
                prefs.edit().putBoolean("rotate", on).apply();
                SettingsActivity.pushToWatch(RouteActivity.this);
                onNavUpdate();
            }
        });
        FrameLayout.LayoutParams cplp = new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.BOTTOM | Gravity.END);
        cplp.setMargins(0, 0, dp(12), dp(84));
        frame.addView(compass, cplp);
        // Tap the turn card to hide it too (tap ◎ or ⤢ to bring it back).
        card.setOnClickListener(v -> { cardHidden = true; card.setVisibility(View.GONE); });
        // Long-press the card: turned back early? Skip ahead to the way back.
        card.setOnLongClickListener(v -> {
            new android.app.AlertDialog.Builder(this)
                    .setTitle("Skip ahead?")
                    .setMessage("Turned back early? This moves you to the nearest later part of the route where you are now (e.g. the way back on an out-and-back). It also happens on its own once you've walked back a little way.")
                    .setPositiveButton("Skip ahead", (d, w) -> {
                        if (!NavService.skipAhead())
                            Toast.makeText(this, "No later part of the route is near here", Toast.LENGTH_LONG).show();
                    })
                    .setNegativeButton("Cancel", null).show();
            return true;
        });
        boolean land = getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        if (land) root.setOrientation(LinearLayout.HORIZONTAL);
        speedBadge = Ui.text(this, "", 26, Ui.TEXT, true);
        speedBadge.setGravity(Gravity.CENTER);
        android.graphics.drawable.GradientDrawable sb = new android.graphics.drawable.GradientDrawable();
        sb.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        sb.setColor(0xF01A211D);
        sb.setStroke(dp(3), Ui.ACCENT);
        speedBadge.setBackground(sb);
        speedBadge.setVisibility(View.GONE);
        FrameLayout.LayoutParams sblp = new FrameLayout.LayoutParams(dp(84), dp(84), Gravity.BOTTOM | Gravity.START);
        sblp.setMargins(dp(12), 0, 0, dp(72));
        frame.addView(speedBadge, sblp);
        root.addView(frame, land ? new LinearLayout.LayoutParams(0, -1, 1.4f) : new LinearLayout.LayoutParams(-1, 0, 1));

        // ---- Bottom sheet (a side panel in landscape).
        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setBackgroundColor(Ui.SURFACE);
        sheet.setPadding(dp(12), dp(12), dp(12), dp(8));
        title = Ui.text(this, route.name, 18, Ui.TEXT, true);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setPadding(dp(4), 0, dp(4), 0);
        subtitle = Ui.text(this, "", 13, Ui.MUTED, false);
        subtitle.setPadding(dp(4), 0, dp(4), dp(6));
        titleRow = new LinearLayout(this);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        Button wx = Ui.button(this, "\u2601 Weather", Ui.GHOST);
        wx.setTextSize(13);
        wx.setOnClickListener(v -> RouteForecast.ask(this, route, map,
                RouteStore.DRIVE_ID.equals(id) ? "drive" : prefs.getString("mode", "walk")));
        titleRow.addView(wx);
        Button share = Ui.button(this, "\u21EA Share", Ui.GHOST);
        share.setTextSize(13);
        share.setOnClickListener(v -> new android.app.AlertDialog.Builder(this)
                .setTitle("Share " + route.name)
                .setItems(new String[]{"\u231A  Send to Garmin Connect (as a course)", "\u21EA  Share GPX (Strava, email, Drive…)"},
                        (d, w) -> { if (w == 0) sendToGarmin(); else shareGpx(); })
                .show());
        titleRow.addView(share);
        sheet.addView(titleRow);
        sheet.addView(subtitle);

        profile = new ElevationView(this, route);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-1, dp(120));
        plp.setMargins(dp(3), 0, dp(3), dp(6));
        sheet.addView(profile, plp);

        overview = new LinearLayout(this);
        oDist = Ui.stat(overview, "Distance");
        oUp = Ui.stat(overview, "Climb");
        oDown = Ui.stat(overview, "Descent");
        sheet.addView(overview);
        recBox = new LinearLayout(this);
        recBox.setOrientation(LinearLayout.VERTICAL);
        recBox.setVisibility(View.GONE);
        sheet.addView(recBox);
        if (RouteStore.isRecorded(this, id)) loadActivityStats();

        live = new LinearLayout(this);
        live.setOrientation(LinearLayout.VERTICAL);
        buildLive();
        sheet.addView(live);

        LinearLayout buttons = new LinearLayout(this);
        buttons.setPadding(0, dp(6), 0, 0);
        startBtn = Ui.rowButton(buttons, "Start", Ui.PRIMARY);
        modeBtn = Ui.rowButton(buttons, "", Ui.SECONDARY);
        profileBtn = Ui.rowButton(buttons, "Profile", Ui.SECONDARY);
        watchBtn = Ui.rowButton(buttons, "⌚ Watch", Ui.SECONDARY);
        sheet.addView(buttons);
        if (land) {
            LinearLayout side = new LinearLayout(this);
            side.setOrientation(LinearLayout.VERTICAL);
            side.setBackgroundColor(Ui.SURFACE);
            android.widget.ScrollView sv = new android.widget.ScrollView(this);
            sv.addView(sheet);
            side.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
            navBarView = NavBar.bar(this, "");
            side.addView(navBarView);
            root.addView(side, new LinearLayout.LayoutParams(0, -1, 1f));
            infoPanel = side;
            setContentView(root);
        } else {
            root.addView(sheet);
            LinearLayout page = new LinearLayout(this);
            page.setOrientation(LinearLayout.VERTICAL);
            page.addView(root, new LinearLayout.LayoutParams(-1, 0, 1));
            navBarView = NavBar.bar(this, "");
            page.addView(navBarView);
            infoPanel = sheet;
            setContentView(page);
        }
        profileBtn.setOnClickListener(v -> {
            prefs.edit().putBoolean("showProfile", !prefs.getBoolean("showProfile", false)).apply();
            showProfile();
        });
        showProfile();
        hideBtn.setOnClickListener(v -> {
            prefs.edit().putBoolean("mapOnly", !prefs.getBoolean("mapOnly", false)).apply();
            cardHidden = false;
            applyMapOnly();
            onNavUpdate();
        });
        applyMapOnly();
        profile.setProbeListener(d -> {
            if (Double.isNaN(d)) { probe.setEnabled(false); map.invalidate(); return; }
            double[] xy = route.pointAt(d);
            GeoPoint g = toGeo(xy[0], xy[1]);
            probe.setPosition(g);
            probe.setEnabled(true);
            if (!map.getBoundingBox().contains(g)) { follow = false; map.getController().animateTo(g); }
            map.invalidate();
        });

        startBtn.setOnClickListener(v -> {
            if (id.equals(NavService.running)) {
                NavService.stop(this);
                map.setMapOrientation(0);
            } else {
                if (!hasLocation()) { askPermissions(); return; }
                // Routes made with "Drive here" are followed in driving mode.
                String mode = route.name.startsWith("Drive to ") ? "drive" : prefs.getString("mode", "walk");
                NavService.start(this, id, mode, prefs.getBoolean("voice", true));
                follow = true;
                map.getController().setZoom(17.0);
            }
            v.postDelayed(this::onNavUpdate, 300);
        });
        watchBtn.setOnClickListener(v -> {
            if (navigating()) {
                // Reroute: a fresh path from where you are back onto the route (or to the destination when driving).
                Toast.makeText(this, "Finding a new route…", Toast.LENGTH_SHORT).show();
                NavService.reroute(this, (ok, msg) -> Toast.makeText(this, msg, Toast.LENGTH_LONG).show());
                return;
            }
            RouteStore.sendToWatch(this, id, route, (ok, msg) -> Toast.makeText(this, msg, Toast.LENGTH_LONG).show());
        });
        modeBtn.setOnClickListener(v -> {
            if (navigating()) {
                Stats pst = NavService.stats;
                NavService.setPaused(this, pst == null || !pst.paused);
                return;
            }
            prefs.edit().putString("mode", Navigator.nextMode(prefs.getString("mode", "walk"))).apply();
            SettingsActivity.pushToWatch(this);
            labels();
            onNavUpdate();
        });
        followBtn.setOnClickListener(v -> {
            if (navigating()) {
                follow = true;
                cardHidden = false;
                onNavUpdate();
            } else {
                map.setMapOrientation(0);
                map.zoomToBoundingBox(box, true, dp(48));
            }
        });
        // Dragging the map stops following until you tap ◎.
        map.setOnTouchListener((v, e) -> {
            if (e.getAction() == android.view.MotionEvent.ACTION_MOVE) follow = false;
            return false;
        });
        labels();
        onNavUpdate();
    }

    private boolean cardHidden;

    /** Map-only view: hides the stats panel and page bar (the turn card stays unless tapped away). */
    private void applyMapOnly() {
        boolean only = prefs.getBoolean("mapOnly", false);
        infoPanel.setVisibility(only ? View.GONE : View.VISIBLE);
        navBarView.setVisibility(only ? View.GONE : View.VISIBLE);
        hideBtn.setText(only ? "\u2921" : "\u2922");
    }

    private LinearLayout recBox;
    private uk.skoorbydna.waymark.core.ActivityStats act;

    private double splitLength() { return Units.imperial ? 1609.344 : 1000; }

    /** Recorded activity: work out time, pace, max speed and splits from its GPX. */
    private void loadActivityStats() {
        java.io.File f = RouteStore.gpxFile(this, id);
        if (f == null) return;
        final double sl = splitLength();
        new Thread(() -> {
            try {
                String gpx;
                try (java.io.InputStream in = new java.io.FileInputStream(f)) { gpx = new String(RouteStore.readAll(in), "UTF-8"); }
                uk.skoorbydna.waymark.core.ActivityStats a = uk.skoorbydna.waymark.core.ActivityStats.fromGpx(gpx, sl);
                if (a == null) return;
                runOnUiThread(() -> { act = a; showActivitySummary(); onNavUpdate(); });
            } catch (Exception ignored) { }
        }).start();
    }

    private String avgText(uk.skoorbydna.waymark.core.ActivityStats a, double mps) {
        return a.cycling() ? Units.speed(mps) : Units.pace(mps);
    }

    private void showActivitySummary() {
        recBox.removeAllViews();
        LinearLayout row = new LinearLayout(this);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
        rlp.topMargin = dp(6);
        Ui.stat(row, "Moving").setText(Units.duration(act.movingMs));
        Ui.stat(row, act.cycling() ? "Avg speed" : "Avg pace").setText(avgText(act, act.movingSpeed()));
        Ui.stat(row, "Max speed").setText(Units.speed(act.maxSpeed));
        recBox.addView(row, rlp);
        Button more = Ui.button(this, "\uD83D\uDCCA  All stats & splits", Ui.GHOST);
        more.setTextSize(14);
        more.setOnClickListener(v -> showActivityDetails());
        recBox.addView(more, new LinearLayout.LayoutParams(-1, -2));
    }

    private void showActivityDetails() {
        uk.skoorbydna.waymark.core.ActivityStats a = act;
        if (a == null) return;
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16), dp(8), dp(16), dp(16));
        sv.addView(col);
        String when = new java.text.SimpleDateFormat("EEE d MMM yyyy, HH:mm", Locale.UK).format(new java.util.Date(a.start));
        col.addView(Ui.text(this, when, 14, Ui.MUTED, false));
        String[][] cells = {
                {"Distance", Units.distance(a.distance)},
                {"Moving time", Units.duration(a.movingMs)},
                {"Elapsed time", Units.duration(a.elapsedMs)},
                {"Avg pace", Units.pace(a.movingSpeed())},
                {"Avg speed", Units.speed(a.movingSpeed())},
                {"Max speed", Units.speed(a.maxSpeed)},
                {"Climb", Units.height(a.climb)},
                {"Descent", Units.height(a.descent)},
                {"Stopped", Units.duration(Math.max(0, a.elapsedMs - a.movingMs))},
                {"Highest", Double.isNaN(a.maxEle) ? "–" : Units.height(a.maxEle)},
                {"Lowest", Double.isNaN(a.minEle) ? "–" : Units.height(a.minEle)},
                {"Overall avg", avgText(a, a.elapsedSpeed())},
        };
        for (int r = 0; r < cells.length; r += 3) {
            LinearLayout row = new LinearLayout(this);
            for (int c = r; c < r + 3; c++) Ui.stat(row, cells[c][0]).setText(cells[c][1]);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = dp(8);
            col.addView(row, lp);
        }
        if (!a.splits.isEmpty()) {
            TextView h = Ui.text(this, "SPLITS (" + (Units.imperial ? "MILES" : "KM") + ")", 12, Ui.MUTED, true);
            h.setLetterSpacing(0.1f);
            h.setPadding(0, dp(16), 0, dp(4));
            col.addView(h);
            double best = 0;
            for (uk.skoorbydna.waymark.core.ActivityStats.Split sp : a.splits) best = Math.max(best, sp.speed());
            double sl = splitLength();
            for (int i = 0; i < a.splits.size(); i++) {
                uk.skoorbydna.waymark.core.ActivityStats.Split sp = a.splits.get(i);
                LinearLayout row = new LinearLayout(this);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(0, dp(5), 0, dp(5));
                boolean part = sp.distance < sl * 0.98;
                TextView num = Ui.text(this, part ? String.format(Locale.UK, "%.2f", sp.distance / sl) : String.valueOf(i + 1), 14, Ui.MUTED, true);
                row.addView(num, new LinearLayout.LayoutParams(dp(40), -2));
                TextView val = Ui.text(this, avgText(a, sp.speed()), 15, Ui.TEXT, true);
                row.addView(val, new LinearLayout.LayoutParams(dp(104), -2));
                // Bar: longer = faster; the fastest split is orange.
                FrameLayout barBox = new FrameLayout(this);
                View bar = new View(this);
                bar.setBackground(Ui.rounded(this, sp.speed() >= best - 1e-9 ? Ui.ACCENT : Ui.BLUE, 4));
                barBox.addView(bar, new FrameLayout.LayoutParams(-1, dp(10), Gravity.CENTER_VERTICAL));
                float frac = best > 0 ? (float) Math.max(0.08, sp.speed() / best) : 0;
                LinearLayout barWrap = new LinearLayout(this);
                barWrap.addView(barBox, new LinearLayout.LayoutParams(0, dp(12), frac));
                barWrap.addView(new View(this), new LinearLayout.LayoutParams(0, dp(12), 1 - frac));
                row.addView(barWrap, new LinearLayout.LayoutParams(0, -2, 1));
                TextView el = Ui.text(this, "\u2191" + Math.round(Units.imperial ? sp.climb * 3.28084 : sp.climb)
                        + " \u2193" + Math.round(Units.imperial ? sp.descent * 3.28084 : sp.descent), 12, Ui.MUTED, false);
                el.setGravity(Gravity.END);
                row.addView(el, new LinearLayout.LayoutParams(dp(84), -2));
                col.addView(row);
            }
            TextView note = Ui.text(this, (a.cycling() ? "Speed" : "Pace") + " uses moving time. Climb per split in "
                    + (Units.imperial ? "feet" : "metres") + ".", 12, Ui.MUTED, false);
            note.setPadding(0, dp(8), 0, 0);
            col.addView(note);
        }
        new android.app.AlertDialog.Builder(this).setTitle(route.name).setView(sv)
                .setPositiveButton("Close", null).show();
    }

    /** Opens the GPX in the Garmin Connect app, which adds it as a course (then send it to your Garmin from there). */
    private void sendToGarmin() {
        android.net.Uri uri;
        try {
            java.io.File f = RouteStore.shareableGpx(this, id);
            uri = androidx.core.content.FileProvider.getUriForFile(this, getPackageName() + ".files", f);
        } catch (Exception e) {
            Toast.makeText(this, "Couldn't make the GPX: " + e.getMessage(), Toast.LENGTH_LONG).show();
            return;
        }
        String garmin = "com.garmin.android.apps.connectmobile";
        for (String type : new String[]{"application/gpx+xml", "application/octet-stream", "*/*"}) {
            try {
                android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_VIEW)
                        .setDataAndType(uri, type)
                        .setPackage(garmin)
                        .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(i);
                Toast.makeText(this, "In Garmin Connect: save the course, then send it to your device", Toast.LENGTH_LONG).show();
                return;
            } catch (android.content.ActivityNotFoundException ignored) { }
        }
        try {
            android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_SEND)
                    .setType("application/gpx+xml")
                    .setPackage(garmin)
                    .putExtra(android.content.Intent.EXTRA_STREAM, uri)
                    .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(i);
        } catch (android.content.ActivityNotFoundException e) {
            Toast.makeText(this, "Garmin Connect isn't installed – install it, or use Share GPX", Toast.LENGTH_LONG).show();
        }
    }

    /** Share the GPX (the original recording with times, if this is a recorded track) – e.g. to upload to Strava. */
    private void shareGpx() {
        try {
            java.io.File f = RouteStore.shareableGpx(this, id);
            android.net.Uri uri = androidx.core.content.FileProvider.getUriForFile(this, getPackageName() + ".files", f);
            android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_SEND)
                    .setType("application/gpx+xml")
                    .putExtra(android.content.Intent.EXTRA_STREAM, uri)
                    .putExtra(android.content.Intent.EXTRA_SUBJECT, route.name)
                    .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(android.content.Intent.createChooser(i, "Share " + route.name));
        } catch (Exception e) {
            Toast.makeText(this, "Couldn't share: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void showProfile() {
        boolean on = prefs.getBoolean("showProfile", false);
        profile.setVisibility(on ? View.VISIBLE : View.GONE);
        profileBtn.setTextColor(on ? Ui.ACCENT : Ui.TEXT);
    }

    private GradientDrawable roundBg() {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(0xF01A211D);
        return d;
    }

    private void labels() {
        modeBtn.setText(Navigator.modeLabel(prefs.getString("mode", "walk")));
        attrib.setText(MapStyles.attribution(this, drivingMap));
    }

    private Marker dot(GeoPoint gp, int color, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        d.setStroke(dp(3), Color.WHITE);
        d.setSize(dp(radiusDp * 2), dp(radiusDp * 2));
        Marker m = new Marker(map);
        m.setPosition(gp);
        m.setIcon(d);
        m.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER);
        m.setInfoWindow(null);
        m.setOnMarkerClickListener((mk, mv) -> true);
        return m;
    }

    private boolean navigating() {
        return NavService.nav != null && id.equals(NavService.running);
    }

    @Override
    public void onNavUpdate() {
        runOnUiThread(() -> {
            if (title == null) return;
            boolean on = navigating();
            startBtn.setText(on ? "Stop" : "Start");
            watchBtn.setText(on ? "\u21BB Reroute" : "\u231A Watch");
            // After a reroute the service follows a new route: draw that one.
            if (on && NavService.nav.route != route) {
                route = NavService.nav.route;
                java.util.List<GeoPoint> np = new java.util.ArrayList<>();
                for (int i = 0; i < route.lat.length; i++) np.add(new GeoPoint(route.lat[i], route.lon[i]));
                casing.setPoints(np);
                line.setPoints(np);
            }
            boolean driving = on && NavService.nav.mode() == Navigator.Mode.DRIVE;
            muteBtn.setVisibility(on ? View.VISIBLE : View.GONE);
            offsetForHeadingUp(on);
            // A drive isn't kept: once it stops, close it.
            if (on) wasNavigating = true;
            else if (wasNavigating && RouteStore.DRIVE_ID.equals(id)) { finish(); return; }
            speedBadge.setVisibility(driving ? View.VISIBLE : View.GONE);
            // Driving: keep it simple – speedo, arrival time and distance to go only.
            if (grid != null && driving != drivingShown) {
                drivingShown = driving;
                grid.setFixed(driving ? new String[]{"arrive", "togo"} : null);
                profile.setVisibility(driving ? View.GONE : (prefs.getBoolean("showProfile", false) ? View.VISIBLE : View.GONE));
                profileBtn.setVisibility(driving ? View.GONE : View.VISIBLE);
                modeBtn.setVisibility(driving ? View.GONE : View.VISIBLE);
                // Driving: no route name / activity line above the numbers.
                titleRow.setVisibility(driving ? View.GONE : View.VISIBLE);
                subtitle.setVisibility(driving ? View.GONE : View.VISIBLE);
                autoBtn.setVisibility(driving ? View.VISIBLE : View.GONE);
            }
            if (driving != drivingMap) applyMap();
            if (driving && NavService.stats != null) {
                double v = NavService.stats.speed * (Units.imperial ? 2.236936 : 3.6);
                android.text.SpannableString ss = new android.text.SpannableString(Math.round(v) + "\n" + (Units.imperial ? "mph" : "km/h"));
                int cut = ss.toString().indexOf('\n');
                ss.setSpan(new android.text.style.RelativeSizeSpan(0.45f), cut, ss.length(), 0);
                speedBadge.setText(ss);
            }
            startBtn.setBackground(Ui.button(this, "", on ? Ui.DANGER : Ui.PRIMARY).getBackground());
            Stats pst = NavService.stats;
            modeBtn.setText(on ? (pst != null && pst.paused ? "\u25B6 Resume" : "\u23F8 Pause") : Navigator.modeLabel(prefs.getString("mode", "walk")));
            overview.setVisibility(on ? View.GONE : View.VISIBLE);
            recBox.setVisibility(on || act == null ? View.GONE : View.VISIBLE);
            live.setVisibility(on ? View.VISIBLE : View.GONE);
            if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

            if (!on) {
                card.setVisibility(View.GONE);
                subtitle.setText(route.turns.size() + " turns · " + Navigator.modeLabel(prefs.getString("mode", "walk")));
                oDist.setText(Route.formatDistance(route.length));
                oUp.setText(Units.height(route.ascent));
                oDown.setText(Units.height(route.descent));
                me.setEnabled(false);
                profile.setPosition(Double.NaN);
                map.invalidate();
                return;
            }
            Navigator.State s = NavService.nav.state();
            card.setVisibility(cardHidden ? View.GONE : View.VISIBLE);
            subtitle.setText(Navigator.modeLabel(NavService.nav.mode().name().toLowerCase(Locale.UK)) + " · navigating");
            if (!s.hasFix) {
                arrow.setText("◌");
                arrow.setTextColor(Ui.MUTED);
                cardMain.setText("Finding GPS…");
                cardSub.setText("Stand in the open for a moment");
                updateStats();
                return;
            }
            if (NavService.stats != null && NavService.stats.isPaused()) {
                arrow.setText("\u23F8");
                arrow.setTextColor(0xFFFFC94D);
                cardMain.setText("Paused");
                cardSub.setText(NavService.stats.paused ? "Tap Resume to carry on" : "Auto-paused – starts again when you move");
            } else if (s.arrived) {
                arrow.setText("⚑");
                arrow.setTextColor(Ui.GREEN);
                cardMain.setText("Arrived");
                cardSub.setText(route.name);
            } else if (s.offRoute) {
                arrow.setText("⚠");
                arrow.setTextColor(Ui.RED);
                cardMain.setText("Off route");
                cardSub.setText("The path is " + Route.formatDistance(s.crossTrack) + " away");
            } else if (s.nextTurn != null) {
                Turn t = s.nextTurn;
                arrow.setText(t.arrow());
                arrow.setTextColor(Ui.ACCENT);
                cardMain.setText(Route.formatDistance(Math.max(0, s.toNextTurn)));
                cardSub.setText(t.describe());
            } else {
                arrow.setText("↑");
                arrow.setTextColor(Ui.ACCENT);
                cardMain.setText(Route.formatDistance(s.remaining));
                cardSub.setText("to the finish");
            }
            profile.setPosition(s.along);
            uk.skoorbydna.waymark.core.Track tk = NavService.track;
            if (tk != null) {
                int tn = tk.size();
                if (tn < actualShown) { actualPts.clear(); actualShown = 0; }
                for (int i = actualShown; i < tn; i++) actualPts.add(new GeoPoint(tk.lat(i), tk.lon(i)));
                actualShown = tn;
                actual.setPoints(actualPts);
            }
            GeoPoint gp = toGeo(s.x, s.y);
            Stats hs = NavService.stats;
            me.setHeading(hs != null && !Double.isNaN(hs.heading) ? hs.heading : s.heading);
            me.setPosition(gp);
            me.setEnabled(true);
            if (follow) {
                map.getController().animateTo(gp);
                if (driving && autoZoom) autoZoom(s);
                Stats st = NavService.stats;
                double hd = st != null && !Double.isNaN(st.heading) ? st.heading : s.heading;
                if (compass.autoRotate() && !Double.isNaN(hd)) {
                    float target = (float) -hd;
                    float diff = Math.abs(((target - map.getMapOrientation()) % 360 + 540) % 360 - 180);
                    if (diff > 8) map.setMapOrientation(target);
                }
            }
            map.invalidate();
            compass.invalidate();
            updateStats();
        });
    }

    private DataGrid grid;

    private void buildLive() {
        if (grid == null) grid = new DataGrid(this, live);
        grid.build();
    }

    private void updateStats() {
        if (!navigating() || grid == null) return;
        grid.update(NavService.nav, NavService.stats);
    }

    private GeoPoint toGeo(double x, double y) {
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
        if (map != null) {
            map.onResume();
            applyMap(); // settings may have changed
            labels();
            buildLive();
            ticker.post(tick);
        }
        NavService.listener = this;
        NavService.uiVisible = true;
        NavService.refreshRate();
        onNavUpdate();
    }

    @Override
    protected void onPause() {
        ticker.removeCallbacks(tick);
        NavService.uiVisible = false;
        NavService.refreshRate();
        if (NavService.listener == this) NavService.listener = null;
        if (map != null) map.onPause();
        super.onPause();
    }

    private int dp(int v) { return Ui.dp(this, v); }
}
