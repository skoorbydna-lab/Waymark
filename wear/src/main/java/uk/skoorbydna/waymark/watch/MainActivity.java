package uk.skoorbydna.waymark.watch;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

import uk.skoorbydna.waymark.core.Navigator;
import uk.skoorbydna.waymark.core.Route;
import uk.skoorbydna.waymark.core.Units;

public class MainActivity extends androidx.activity.ComponentActivity implements NavService.Listener {

    // ---- Wrist down (ambient). The app handles this itself so the watch doesn't jump back to the
    // watch face mid-walk. "Off" shows an all-black screen (OLED pixels off = screen effectively off).
    private boolean ambient;
    private android.view.View blackScreen;
    private final androidx.wear.ambient.AmbientLifecycleObserver.AmbientLifecycleCallback ambientCb =
            new androidx.wear.ambient.AmbientLifecycleObserver.AmbientLifecycleCallback() {
                @Override
                public void onEnterAmbient(androidx.wear.ambient.AmbientLifecycleObserver.AmbientDetails details) {
                    ambient = true;
                    ticker.removeCallbacks(tick);
                    dropNavMap();
                    if (prefs.getBoolean("wristOff", true)) {
                        if (blackScreen == null) {
                            blackScreen = new android.view.View(MainActivity.this);
                            blackScreen.setBackgroundColor(Color.BLACK);
                        }
                        setContentView(blackScreen);
                    } else if (navScreen.getParent() != null) {
                        navView.invalidate();
                    }
                }

                @Override
                public void onUpdateAmbient() {
                    if (!prefs.getBoolean("wristOff", true) && navScreen.getParent() != null) navView.invalidate();
                }

                @Override
                public void onExitAmbient() {
                    ambient = false;
                    ticker.post(tick);
                    if (NavService.active && !inMenu) {
                        setContentView(navScreen);
                        onNavUpdate();
                    } else {
                        setContentView(listScreen);
                        showList();
                    }
                }
            };

    private static volatile MainActivity current;

    private SharedPreferences prefs;
    private ScrollView listScreen;
    private LinearLayout list;
    private NavView navView;
    private android.widget.FrameLayout navScreen;
    private org.osmdroid.views.MapView navMap;
    private String pendingId;
    private float lastTouchY;
    /** Showing the menu while an activity carries on in the background. */
    private static boolean inMenu;
    private static String lastCrash;

    /** The crown zooms the navigation view. */
    @Override
    public boolean dispatchGenericMotionEvent(android.view.MotionEvent e) {
        if (navView != null && navScreen.getParent() != null && e.getAction() == android.view.MotionEvent.ACTION_SCROLL
                && e.isFromSource(android.view.InputDevice.SOURCE_ROTARY_ENCODER)) {
            rotary += -e.getAxisValue(android.view.MotionEvent.AXIS_SCROLL);
            if (Math.abs(rotary) >= 1f) {
                navView.zoomBy(rotary > 0 ? 1 : -1);
                syncNavMap();
                rotary = 0;
            }
            return true;
        }
        return super.dispatchGenericMotionEvent(e);
    }

    private float rotary;
    // Keeps the clock on the stats page ticking while the screen is on (nothing runs once it's off).
    private final android.os.Handler ticker = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!ambient && (navView.showingStats() || NavService.nav == null) && navScreen.getParent() != null) navView.invalidate();
            ticker.postDelayed(this, 1000);
        }
    };

    static void routesChanged() {
        MainActivity a = current;
        if (a != null) a.runOnUiThread(a::showList);
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("waymark", MODE_PRIVATE);
        getLifecycle().addObserver(androidx.wear.ambient.AmbientLifecycleObserverKt.AmbientLifecycleObserver(this, ambientCb));

        int side = (int) (getResources().getDisplayMetrics().widthPixels * 0.12);
        listScreen = new ScrollView(this);
        listScreen.setBackgroundColor(Color.BLACK);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(side, dp(28), side, dp(40));
        listScreen.addView(list);

        navView = new NavView(this);
        navScreen = new android.widget.FrameLayout(this);
        navScreen.setBackgroundColor(Color.BLACK);
        navScreen.addView(navView, new android.widget.FrameLayout.LayoutParams(-1, -1));
        // Tap the bottom of the screen for the map, anywhere else to change zoom.
        navView.setOnTouchListener((v, e) -> { lastTouchY = e.getY(); return false; });
        navView.setOnClickListener(v -> {
            if (lastTouchY > v.getHeight() * 0.78f) startActivity(new android.content.Intent(this, MapActivity.class));
            else { navView.toggleStats(); syncNavMap(); }
        });
        // Long-press: activity menu.
        navView.setOnLongClickListener(v -> {
            boolean paused = NavService.stats != null && NavService.stats.paused;
            String[] items = {paused ? "\u25B6  Resume" : "\u23F8  Pause", "\u2630  Menu", "\u25A6  Data screen",
                    "\u25CE  Map", "\u21BB  Reroute", "\u21B7  Skip ahead (turned back)", "\u25A0  Stop & save", "Cancel"};
            new AlertDialog.Builder(this)
                    .setItems(items, (d, w) -> {
                        if (w == 0) { NavService.setPaused(this, !paused); navView.invalidate(); }
                        else if (w == 1) { inMenu = true; showList(); }
                        else if (w == 2) startActivity(new android.content.Intent(this, DataActivity.class));
                        else if (w == 3) startActivity(new android.content.Intent(this, MapActivity.class));
                        else if (w == 4) {
                            if (NavService.nav == null) Toast.makeText(this, "Only when following a route", Toast.LENGTH_SHORT).show();
                            else {
                                Toast.makeText(this, "Finding a new route…", Toast.LENGTH_SHORT).show();
                                NavService.reroute(this, (ok, msg) -> Toast.makeText(this, msg, Toast.LENGTH_LONG).show());
                            }
                        }
                        else if (w == 5) {
                            if (NavService.nav == null) Toast.makeText(this, "Only when following a route", Toast.LENGTH_SHORT).show();
                            else if (!NavService.skipAhead()) Toast.makeText(this, "No later part of the route near here", Toast.LENGTH_LONG).show();
                            else navView.invalidate();
                        }
                        else if (w == 6) NavService.stop(this);
                    })
                    .show();
            return true;
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        current = this;
        NavService.listener = this;
        ticker.post(tick);
        // The map under the route is rebuilt fresh each time the screen wakes (see onPause).
        onNavUpdate();
        if (NavService.running == null) {
            // Pick up any routes sent while the app was closed.
            new Thread(() -> { if (RouteFiles.syncAll(this)) routesChanged(); }).start();
        }
    }

    @Override
    protected void onPause() {
        ticker.removeCallbacks(tick);
        // When the watch dims (screensaver) or you leave the app, throw the map away completely. Keeping a
        // paused map and resuming it left it blank after the screen woke; a fresh one draws reliably
        // (tiles come straight back from the watch's own cache).
        dropNavMap();
        if (NavService.listener == this) NavService.listener = null;
        if (current == this) current = null;
        super.onPause();
    }

    @Override
    public void onNavUpdate() {
        runOnUiThread(() -> {
            if (ambient && prefs.getBoolean("wristOff", true)) return; // screen is black: nothing to draw
            if (NavService.active && !inMenu) {
                if (navScreen.getParent() == null) setContentView(navScreen);
                setupNavMap();
                syncNavMap();
                navView.invalidate();
            } else if (listScreen.getParent() == null || list.getChildCount() == 0 || (!NavService.active && inMenu)) {
                if (!NavService.active) inMenu = false;
                showList();
            }
        });
    }

    /** Adds or removes the map under the route view, following the "Map under route" setting. */
    private void setupNavMap() {
        boolean want = prefs.getBoolean("mapUnder", true);
        if (want && navMap == null) {
            MapSetup.init(this);
            navMap = new org.osmdroid.views.MapView(this);
            navMap.setTilesScaledToDpi(true);
            navMap.setMaxZoomLevel(21.0);
            navMap.setMultiTouchControls(false);
            navMap.getZoomController().setVisibility(org.osmdroid.views.CustomZoomButtonsController.Visibility.NEVER);
            navMap.setOnTouchListener((v, e) -> true); // touches go to the route view on top
            MapStyles.apply(this, navMap);
            navScreen.addView(navMap, 0, new android.widget.FrameLayout.LayoutParams(-1, -1));
            navMap.onResume();
        } else if (!want && navMap != null) {
            navMap.onPause();
            navScreen.removeView(navMap);
            navMap.onDetach();
            navMap = null;
        }
        navView.setMapMode(navMap != null);
    }

    /** Also rebuild when the screen wakes without the app being paused (watch-dependent). */
    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && NavService.active && !inMenu && !ambient) {
            dropNavMap();
            onNavUpdate();
        }
    }

    private void dropNavMap() {
        if (navMap == null) return;
        for (org.osmdroid.views.overlay.Overlay o : navMap.getOverlays())
            if (o instanceof OsExplorerOverlay) ((OsExplorerOverlay) o).shutdown();
        navMap.onPause();
        navScreen.removeView(navMap);
        navMap.onDetach();
        navMap = null;
        navView.setMapMode(false);
    }

    /** Moves, turns and zooms the map so it lines up exactly with the route drawn on top. */
    private void syncNavMap() {
        if (navMap == null || !NavService.active) return;
        boolean fix = NavService.hasFix;
        navMap.setVisibility(navView.showingRoute() && fix ? android.view.View.VISIBLE : android.view.View.INVISIBLE);
        if (!fix) return;
        double[] ll = {NavService.lastLat, NavService.lastLon};
        int w = navScreen.getWidth() > 0 ? navScreen.getWidth() : getResources().getDisplayMetrics().widthPixels;
        // NavView: radius metres = 0.45 * width pixels. Map: metres per pixel = 40075016·cos(lat) / (tile px · 2^zoom).
        double mpp = navView.radiusMetres() / (w * 0.45);
        double tilePx = org.osmdroid.util.TileSystem.getTileSize();
        double z = Math.log(40075016.686 * Math.cos(Math.toRadians(ll[0])) / (tilePx * mpp)) / Math.log(2);
        navMap.getController().setZoom(Math.max(3, Math.min(21, z)));
        navMap.setMapOrientation((float) -navView.viewHeading());
        navMap.getController().setCenter(new org.osmdroid.util.GeoPoint(ll[0], ll[1]));
        navMap.invalidate();
    }

    /** Which menu tab is showing: 0 routes, 1 settings, 2 battery. */
    private static int tab;

    private void showList() {
        if (NavService.active && !inMenu) return;
        list.removeAllViews();

        TextView title = text("Waymark", 17, 0xFFFF9A3C);
        title.setGravity(Gravity.CENTER);
        list.addView(title);
        if (NavService.active) {
            Button back = button("\u25CF  Back to " + (NavService.nav != null ? "route" : "recording"), 0xFFFF9A3C);
            back.setTextColor(0xFF1A1206);
            back.setOnClickListener(v -> { inMenu = false; onNavUpdate(); });
            list.addView(back);
        }
        if (lastCrash == null) lastCrash = WaymarkApp.takeCrash(this);
        if (lastCrash != null) {
            // Show the first lines of the last crash so it can be read out / photographed.
            String[] lines = lastCrash.split("\n");
            StringBuilder sb = new StringBuilder("Crashed last time:\n");
            for (int i = 0; i < Math.min(6, lines.length); i++) sb.append(lines[i].trim()).append('\n');
            TextView ct = text(sb.toString(), 10, 0xFFFF8A80);
            ct.setOnClickListener(v -> { lastCrash = null; showList(); });
            list.addView(ct);
        }

        // Tabs.
        LinearLayout tabs = new LinearLayout(this);
        String[] names = {"Routes", "Settings", "Battery"};
        for (int i = 0; i < names.length; i++) {
            final int t = i;
            Button tb = button(names[i], i == tab ? 0xFFFF9A3C : 0xFF1A211D);
            tb.setTextColor(i == tab ? 0xFF1A1206 : 0xFFBBBBBB);
            tb.setTextSize(11);
            tb.setPadding(dp(2), dp(4), dp(2), dp(4));
            tb.setOnClickListener(v -> { tab = t; showList(); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(34), 1);
            lp.setMargins(dp(2), dp(6), dp(2), dp(2));
            tabs.addView(tb, lp);
        }
        list.addView(tabs);

        if (tab == 0) routesTab();
        else if (tab == 1) settingsTab();
        else batteryTab();

        if (listScreen.getParent() == null) setContentView(listScreen);
        listScreen.scrollTo(0, 0);
        listScreen.requestFocus(); // lets the crown scroll the list
    }

    private void routesTab() {
        if (!NavService.active) {
            Button rec = button("\u25CF  Record (no route)", 0xFFB3261E);
            rec.setOnClickListener(v -> begin(null));
            list.addView(rec);
        }
        Button mapBtn = button("\u25CE  Map", 0xFF26302A);
        mapBtn.setOnClickListener(v -> startActivity(new android.content.Intent(this, MapActivity.class)));
        list.addView(mapBtn);

        List<String> ids = RouteFiles.ids(this);
        if (ids.isEmpty()) {
            TextView t = text("No routes yet.\nOn your phone, open a route and tap \u201cWatch\u201d.", 13, 0xFFBBBBBB);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, dp(10), 0, dp(10));
            list.addView(t);
        }
        for (String id : ids) {
            Route r;
            try { r = RouteFiles.load(this, id); } catch (Exception e) { continue; }
            Button b = button(r.name + "\n" + Route.formatDistance(r.length) + " · \u2191" + Units.height(r.ascent), 0xFF1A211D);
            b.setOnClickListener(v -> {
                if (NavService.active) Toast.makeText(this, "Stop the current activity first", Toast.LENGTH_SHORT).show();
                else begin(id);
            });
            // Long-press to remove the route from the watch.
            final String rname = r.name;
            b.setOnLongClickListener(v -> {
                if (id.equals(NavService.running)) {
                    Toast.makeText(this, "Stop following it first", Toast.LENGTH_SHORT).show();
                    return true;
                }
                new AlertDialog.Builder(this)
                        .setMessage("Remove " + rname + " from the watch?")
                        .setPositiveButton("Remove", (d, w) -> { RouteFiles.removeByUser(this, id); showList(); })
                        .setNegativeButton("Cancel", null)
                        .show();
                return true;
            });
            list.addView(b);
        }
        if (!ids.isEmpty()) {
            TextView help = text("Long-press a route to remove it.", 11, 0xFF999999);
            help.setGravity(Gravity.CENTER);
            help.setPadding(0, dp(8), 0, 0);
            list.addView(help);
        }
    }

    private void settingsTab() {
        Button mode = button("", 0xFF1A211D);
        Button units = button("", 0xFF1A211D);
        Button data = button("\u25A6  Data screen", 0xFF1A211D);
        Button mapStyle = button("", 0xFF1A211D);
        Button mapUnder = button("", 0xFF1A211D);
        Button wrist = button("", 0xFF1A211D);
        Button autoP = button("", 0xFF1A211D);
        Button turns = button("", 0xFF1A211D);
        Runnable label = () -> {
            mode.setText("Activity: " + Navigator.modeLabel(prefs.getString("mode", "walk")));
            units.setText("Units: " + (prefs.getBoolean("imperial", false) ? "Miles" : "Km"));
            mapUnder.setText("Map under route: " + (prefs.getBoolean("mapUnder", true) ? "On" : "Off"));
            mapStyle.setText("Map: " + MapStyles.label(this));
            wrist.setText("Wrist down: " + (prefs.getBoolean("wristOff", true) ? "Screen off" : "Dimmed"));
            autoP.setText("Auto-pause: " + (prefs.getBoolean("autoPause", false) ? "On" : "Off"));
            turns.setText("Turn buzzes: " + (prefs.getBoolean("turns", true) ? "On" : "Off"));
        };
        mode.setOnClickListener(v -> {
            prefs.edit().putString("mode", Navigator.nextMode(prefs.getString("mode", "walk"))).apply();
            label.run();
        });
        units.setOnClickListener(v -> {
            prefs.edit().putBoolean("imperial", !prefs.getBoolean("imperial", false)).apply();
            Units.imperial = prefs.getBoolean("imperial", false);
            showList();
        });
        data.setOnClickListener(v -> startActivity(new android.content.Intent(this, DataActivity.class)));
        mapUnder.setOnClickListener(v -> { prefs.edit().putBoolean("mapUnder", !prefs.getBoolean("mapUnder", true)).apply(); label.run(); });
        wrist.setOnClickListener(v -> { prefs.edit().putBoolean("wristOff", !prefs.getBoolean("wristOff", true)).apply(); label.run(); });
        autoP.setOnClickListener(v -> { prefs.edit().putBoolean("autoPause", !prefs.getBoolean("autoPause", false)).apply(); label.run(); });
        turns.setOnClickListener(v -> { prefs.edit().putBoolean("turns", !prefs.getBoolean("turns", true)).apply(); label.run(); });
        label.run();
        list.addView(mode);
        list.addView(units);
        mapStyle.setOnClickListener(v -> MapStyles.pick(this, label));
        list.addView(data);
        list.addView(mapStyle);
        list.addView(mapUnder);
        list.addView(wrist);
        list.addView(autoP);
        list.addView(turns);

        TextView help = text("Buzzes: 2 = left, 3 = right, 4 = turn around, long = off route, 1 = back on route.\n"
                + "During an activity: crown zooms, tap steps through clean map › data › height, tap the bottom for the map, "
                + "long-press for the menu (pause, data screen, stop).", 11, 0xFF999999);
        help.setGravity(Gravity.CENTER);
        help.setPadding(0, dp(8), 0, 0);
        list.addView(help);
    }

    private void batteryTab() {
        int level = NavService.gpsLevel(this);
        Navigator.Mode m = Navigator.parseMode(prefs.getString("mode", "walk"));
        String[] names = {"Max battery", "Balanced", "Best accuracy"};
        String[] notes = {"Fewest GPS checks. Fine for walking.", "More frequent checks, smoother tracks.",
                "Near-continuous GPS. Best tracks, shortest battery."};
        TextView intro = text("How often the GPS checks where you are (for " + Navigator.modeLabel(prefs.getString("mode", "walk")).toLowerCase(java.util.Locale.UK) + "):", 12, 0xFFBBBBBB);
        intro.setGravity(Gravity.CENTER);
        intro.setPadding(0, dp(6), 0, dp(2));
        list.addView(intro);
        for (int i = 0; i < 3; i++) {
            final int lv = i;
            long route = Navigator.maxIntervalFor(m, i) / 1000, rec = Navigator.recordIntervalFor(m, i) / 1000;
            Button b = button((i == level ? "\u25C9  " : "\u25CB  ") + names[i] + "\nRoute: up to " + route + " s · Record: " + rec + " s\n" + notes[i],
                    i == level ? 0xFF3A2A12 : 0xFF1A211D);
            if (i == level) b.setTextColor(0xFFFFC27A);
            b.setTextSize(12);
            b.setOnClickListener(v -> {
                prefs.edit().putInt("gpsLevel", lv).apply();
                NavService.saverChanged(this);
                showList();
            });
            list.addView(b);
        }
        TextView help = text("Near turns, the finish, or if you might be off route, the GPS always speeds up to every 2–3 s. "
                + "The current rate shows at the bottom of the route screen (e.g. \u201cGPS 30s\u201d).", 11, 0xFF999999);
        help.setGravity(Gravity.CENTER);
        help.setPadding(0, dp(8), 0, 0);
        list.addView(help);
    }

    private void begin(String id) {
        if (!granted(Manifest.permission.ACCESS_FINE_LOCATION)) {
            pendingId = id == null ? "" : id;
            List<String> ps = new ArrayList<>();
            ps.add(Manifest.permission.ACCESS_FINE_LOCATION);
            ps.add(Manifest.permission.ACCESS_COARSE_LOCATION);
            if (Build.VERSION.SDK_INT >= 33) ps.add(Manifest.permission.POST_NOTIFICATIONS);
            requestPermissions(ps.toArray(new String[0]), 1);
            return;
        }
        inMenu = false;
        NavService.start(this, id);
        listScreen.postDelayed(this::onNavUpdate, 300);
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        if (granted(Manifest.permission.ACCESS_FINE_LOCATION) && pendingId != null) begin(pendingId.isEmpty() ? null : pendingId);
        else Toast.makeText(this, "Location is needed", Toast.LENGTH_LONG).show();
        pendingId = null;
    }

    private boolean granted(String p) {
        return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
    }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        return t;
    }

    private Button button(String s, int bg) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(13);
        b.setTextColor(Color.WHITE);
        android.graphics.drawable.GradientDrawable d = new android.graphics.drawable.GradientDrawable();
        d.setColor(bg);
        d.setCornerRadius(dp(22));
        b.setBackground(d);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(6);
        b.setLayoutParams(lp);
        b.setPadding(dp(10), dp(8), dp(10), dp(8));
        return b;
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
