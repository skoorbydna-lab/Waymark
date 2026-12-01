package uk.skoorbydna.waymark.watch;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.os.Bundle;
import android.os.Looper;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.location.LocationCallback;
import com.google.android.gms.location.LocationRequest;
import com.google.android.gms.location.LocationResult;
import com.google.android.gms.location.LocationServices;
import com.google.android.gms.location.Priority;

import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.Marker;
import org.osmdroid.views.overlay.Polyline;

import java.util.ArrayList;
import java.util.List;

import uk.skoorbydna.waymark.core.Navigator;
import uk.skoorbydna.waymark.core.Route;

/**
 * A plain map on the watch. Tiles come over the watch's own connection (phone, Wi-Fi or eSIM) and are
 * cached. GPS runs only while this screen is open, so it costs nothing once you leave it.
 */
public class MapActivity extends androidx.activity.ComponentActivity {

    // Wrist down: an all-black screen (pixels off) and no GPS, instead of a dimmed copy of the map.
    private boolean ambient;
    private android.view.View rootView, blackView;
    private final androidx.wear.ambient.AmbientLifecycleObserver.AmbientLifecycleCallback ambientCb =
            new androidx.wear.ambient.AmbientLifecycleObserver.AmbientLifecycleCallback() {
                @Override
                public void onEnterAmbient(androidx.wear.ambient.AmbientLifecycleObserver.AmbientDetails details) {
                    ambient = true;
                    if (flp != null) flp.removeLocationUpdates(cb);
                    map.onPause();
                    if (getSharedPreferences("waymark", MODE_PRIVATE).getBoolean("wristOff", true)) {
                        if (blackView == null) {
                            blackView = new android.view.View(MapActivity.this);
                            blackView.setBackgroundColor(Color.BLACK);
                        }
                        setContentView(blackView);
                    }
                }

                @Override
                public void onUpdateAmbient() { }

                @Override
                public void onExitAmbient() {
                    ambient = false;
                    if (rootView != null && rootView.getParent() == null) {
                        if (blackView != null && blackView.getParent() != null) setContentView(rootView);
                    }
                    map.onResume();
                    MapStyles.apply(MapActivity.this, map);
                    if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) startGps();
                }
            };

    private MapView map;
    private Marker me;
    private TextView recentre;
    private boolean follow = true;
    private GeoPoint lastFix;
    private float rotary;
    private boolean rotate;
    private FusedLocationProviderClient flp;

    private final LocationCallback cb = new LocationCallback() {
        @Override
        public void onLocationResult(LocationResult res) {
            Location l = res.getLastLocation();
            if (l == null) return;
            boolean first = lastFix == null;
            lastFix = new GeoPoint(l.getLatitude(), l.getLongitude());
            me.setPosition(lastFix);
            me.setEnabled(true);
            if (first) map.getController().setZoom(16.0);
            // Heading up: turn the map to face the direction of travel (from GPS, no compass needed).
            if (rotate && follow && l.hasBearing() && l.hasSpeed() && l.getSpeed() > 0.8f) {
                float target = -l.getBearing();
                float diff = Math.abs(((target - map.getMapOrientation()) % 360 + 540) % 360 - 180);
                if (diff > 8) map.setMapOrientation(target);
            }
            if (follow) map.getController().setCenter(lastFix);
            map.invalidate();
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        MapSetup.init(this);
        rotate = getSharedPreferences("waymark", MODE_PRIVATE).getBoolean("rotate", true);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        map = new MapView(this);
        MapStyles.apply(this, map);
        map.setMultiTouchControls(true);
        map.setTilesScaledToDpi(true);
        map.setMaxZoomLevel(21.0);
        map.getZoomController().setVisibility(org.osmdroid.views.CustomZoomButtonsController.Visibility.NEVER);
        map.getController().setZoom(6.0);
        map.getController().setCenter(new GeoPoint(53.3, -1.8));
        root.addView(map, new FrameLayout.LayoutParams(-1, -1));

        // Show the route being followed, if any.
        Navigator n = NavService.nav;
        if (n != null) {
            Route r = n.route;
            List<GeoPoint> pts = new ArrayList<>();
            for (int i = 0; i < r.lat.length; i++) pts.add(new GeoPoint(r.lat[i], r.lon[i]));
            Polyline line = new Polyline(map);
            line.setPoints(pts);
            Paint p = line.getOutlinePaint();
            p.setColor(0xDDE65100);
            p.setStrokeWidth(dp(4));
            line.setInfoWindow(null);
            map.getOverlays().add(line);
        }

        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(0xFF1565C0);
        d.setStroke(dp(2), Color.WHITE);
        d.setSize(dp(14), dp(14));
        me = new Marker(map);
        me.setIcon(d);
        me.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER);
        me.setInfoWindow(null);
        me.setOnMarkerClickListener((mk, mv) -> true);
        me.setPosition(new GeoPoint(0.0, 0.0));
        me.setEnabled(false);
        map.getOverlays().add(me);

        // Dragging the map stops following; the button brings it back.
        map.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_MOVE && follow) { follow = false; recentre.setAlpha(1f); }
            return false;
        });

        recentre = new TextView(this);
        recentre.setText("◎");
        recentre.setTextSize(22);
        recentre.setTextColor(Color.WHITE);
        recentre.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(0xCC000000);
        recentre.setBackground(bg);
        recentre.setAlpha(0.5f);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(40), dp(40), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = dp(10);
        root.addView(recentre, lp);
        recentre.setOnClickListener(v -> {
            follow = true;
            recentre.setAlpha(0.5f);
            if (!rotate) map.setMapOrientation(0);
            if (lastFix != null) map.getController().animateTo(lastFix);
        });

        // Back to the routes / navigation screen.
        TextView back = new TextView(this);
        back.setText("\u2630");
        back.setTextSize(18);
        back.setTextColor(Color.WHITE);
        back.setGravity(Gravity.CENTER);
        GradientDrawable bg2 = new GradientDrawable();
        bg2.setShape(GradientDrawable.OVAL);
        bg2.setColor(0xCC000000);
        back.setBackground(bg2);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER_VERTICAL | Gravity.START);
        blp.leftMargin = dp(6);
        root.addView(back, blp);
        back.setOnClickListener(v -> finish());

        TextView attrib = new TextView(this);
        attrib.setText(MapStyles.attribution(this));
        attrib.setTextSize(8);
        attrib.setTextColor(0xFF222222);
        FrameLayout.LayoutParams alp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        alp.topMargin = dp(6);
        root.addView(attrib, alp);

        setContentView(root);
        rootView = root;
        getLifecycle().addObserver(androidx.wear.ambient.AmbientLifecycleObserverKt.AmbientLifecycleObserver(this, ambientCb));
    }

    /** The crown zooms the map. */
    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent e) {
        if (e.getAction() == MotionEvent.ACTION_SCROLL && e.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER)) {
            rotary += -e.getAxisValue(MotionEvent.AXIS_SCROLL);
            if (Math.abs(rotary) >= 1f) {
                if (rotary > 0) map.getController().zoomIn(); else map.getController().zoomOut();
                rotary = 0;
            }
            return true;
        }
        return super.dispatchGenericMotionEvent(e);
    }

    @Override
    protected void onResume() {
        super.onResume();
        map.onResume();
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, 1);
            return;
        }
        startGps();
    }

    private void startGps() {
        if (ambient) return;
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
        // Leaving the map (or the screen going off) stops its GPS straight away.
        if (flp != null) flp.removeLocationUpdates(cb);
        map.onPause();
        super.onPause();
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    @Override
    protected void onDestroy() {
        for (org.osmdroid.views.overlay.Overlay o : map.getOverlays())
            if (o instanceof OsExplorerOverlay) ((OsExplorerOverlay) o).shutdown();
        super.onDestroy();
    }
}
