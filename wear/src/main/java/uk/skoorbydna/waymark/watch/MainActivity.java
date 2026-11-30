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

public class MainActivity extends Activity implements NavService.Listener {

    private static volatile MainActivity current;

    private SharedPreferences prefs;
    private ScrollView listScreen;
    private LinearLayout list;
    private NavView navView;
    private String pendingId;
    private float lastTouchY;
    private static String lastCrash;

    /** The crown zooms the navigation view. */
    @Override
    public boolean dispatchGenericMotionEvent(android.view.MotionEvent e) {
        if (navView != null && navView.getParent() != null && e.getAction() == android.view.MotionEvent.ACTION_SCROLL
                && e.isFromSource(android.view.InputDevice.SOURCE_ROTARY_ENCODER)) {
            rotary += -e.getAxisValue(android.view.MotionEvent.AXIS_SCROLL);
            if (Math.abs(rotary) >= 1f) {
                navView.zoomBy(rotary > 0 ? 1 : -1);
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
            if (navView.showingStats() && navView.getParent() != null) navView.invalidate();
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

        int side = (int) (getResources().getDisplayMetrics().widthPixels * 0.12);
        listScreen = new ScrollView(this);
        listScreen.setBackgroundColor(Color.BLACK);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(side, dp(28), side, dp(40));
        listScreen.addView(list);

        navView = new NavView(this);
        // Tap the bottom of the screen for the map, anywhere else to change zoom.
        navView.setOnTouchListener((v, e) -> { lastTouchY = e.getY(); return false; });
        navView.setOnClickListener(v -> {
            if (lastTouchY > v.getHeight() * 0.78f) startActivity(new android.content.Intent(this, MapActivity.class));
            else navView.toggleStats();
        });
        navView.setOnLongClickListener(v -> {
            new AlertDialog.Builder(this)
                    .setMessage("Stop navigation?")
                    .setPositiveButton("Stop", (d, w) -> NavService.stop(this))
                    .setNegativeButton("Cancel", null)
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
        onNavUpdate();
        if (NavService.running == null) {
            // Pick up any routes sent while the app was closed.
            new Thread(() -> { if (RouteFiles.syncAll(this)) routesChanged(); }).start();
        }
    }

    @Override
    protected void onPause() {
        ticker.removeCallbacks(tick);
        if (NavService.listener == this) NavService.listener = null;
        if (current == this) current = null;
        super.onPause();
    }

    @Override
    public void onNavUpdate() {
        runOnUiThread(() -> {
            if (NavService.nav != null) {
                if (navView.getParent() == null) setContentView(navView);
                navView.invalidate();
            } else if (listScreen.getParent() == null || list.getChildCount() == 0) {
                showList();
            }
        });
    }

    private void showList() {
        if (NavService.nav != null) return;
        list.removeAllViews();

        TextView title = text("Waymark", 18, 0xFFFF9A3C);
        title.setGravity(Gravity.CENTER);
        list.addView(title);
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

        Button mapBtn = button("\u25CE  Map", 0xFFFF9A3C);
        mapBtn.setTextColor(0xFF1A1206);
        mapBtn.setOnClickListener(v -> startActivity(new android.content.Intent(this, MapActivity.class)));
        list.addView(mapBtn);

        List<String> ids = RouteFiles.ids(this);
        if (ids.isEmpty()) {
            TextView t = text("No routes yet.\nOn your phone, open a route and tap “Send to watch”.", 13, 0xFFBBBBBB);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, dp(10), 0, dp(10));
            list.addView(t);
        }
        for (String id : ids) {
            Route r;
            try { r = RouteFiles.load(this, id); } catch (Exception e) { continue; }
            Button b = button(r.name + "\n" + Route.formatDistance(r.length) + " · ↑" + Units.height(r.ascent), 0xFF26302A);
            b.setOnClickListener(v -> begin(id));
            list.addView(b);
        }

        Button mode = button("", 0xFF1A211D);
        Button saver = button("", 0xFF1A211D);
        Button turns = button("", 0xFF1A211D);
        Button units = button("", 0xFF1A211D);
        Runnable label = () -> {
            mode.setText("Activity: " + Navigator.modeLabel(prefs.getString("mode", "walk")));
            units.setText("Units: " + (prefs.getBoolean("imperial", false) ? "Miles" : "Km"));
            saver.setText("Battery saver: " + (prefs.getBoolean("saver", true) ? "On" : "Off"));
            turns.setText("Turn buzzes: " + (prefs.getBoolean("turns", true) ? "On" : "Off"));
        };
        mode.setOnClickListener(v -> {
            prefs.edit().putString("mode", Navigator.nextMode(prefs.getString("mode", "walk"))).apply();
            label.run();
        });
        saver.setOnClickListener(v -> { prefs.edit().putBoolean("saver", !prefs.getBoolean("saver", true)).apply(); label.run(); });
        turns.setOnClickListener(v -> { prefs.edit().putBoolean("turns", !prefs.getBoolean("turns", true)).apply(); label.run(); });
        units.setOnClickListener(v -> {
            prefs.edit().putBoolean("imperial", !prefs.getBoolean("imperial", false)).apply();
            Units.imperial = prefs.getBoolean("imperial", false);
            showList();
        });
        label.run();
        list.addView(mode);
        list.addView(units);
        list.addView(saver);
        list.addView(turns);

        TextView help = text("Buzzes: 2 = left, 3 = right, 4 = turn around, long = off route, 1 = back on route.\nWhile navigating: crown zooms, tap for stats then height profile, tap the bottom for the map, long-press to stop.", 11, 0xFF999999);
        help.setGravity(Gravity.CENTER);
        help.setPadding(0, dp(8), 0, 0);
        list.addView(help);

        if (listScreen.getParent() == null) setContentView(listScreen);
        listScreen.requestFocus(); // lets the crown scroll the list
    }

    private void begin(String id) {
        if (!granted(Manifest.permission.ACCESS_FINE_LOCATION)) {
            pendingId = id;
            List<String> ps = new ArrayList<>();
            ps.add(Manifest.permission.ACCESS_FINE_LOCATION);
            ps.add(Manifest.permission.ACCESS_COARSE_LOCATION);
            if (Build.VERSION.SDK_INT >= 33) ps.add(Manifest.permission.POST_NOTIFICATIONS);
            requestPermissions(ps.toArray(new String[0]), 1);
            return;
        }
        NavService.start(this, id);
        listScreen.postDelayed(this::onNavUpdate, 300);
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        if (granted(Manifest.permission.ACCESS_FINE_LOCATION) && pendingId != null) begin(pendingId);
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
