package uk.skoorbydna.waymark.watch;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.location.Location;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;

import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;
import androidx.wear.ongoing.OngoingActivity;
import androidx.wear.ongoing.Status;

import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.location.LocationCallback;
import com.google.android.gms.location.LocationRequest;
import com.google.android.gms.location.LocationResult;
import com.google.android.gms.location.LocationServices;
import com.google.android.gms.location.Priority;

import java.util.ArrayList;
import java.util.List;

import uk.skoorbydna.waymark.core.Navigator;
import uk.skoorbydna.waymark.core.Route;
import uk.skoorbydna.waymark.core.Stats;
import uk.skoorbydna.waymark.core.Track;

/**
 * Battery-light navigation on the watch:
 *  - GPS fixes only as often as needed (3–30 s walking, 2–15 s running), faster near turns or when off route
 *  - no map tiles, no network, no compass, no heart rate
 *  - no wake locks and the screen is never forced on: alerts are vibrations
 */
public class NavService extends Service {

    interface Listener { void onNavUpdate(); }

    static volatile String running;
    static volatile Navigator nav;
    static volatile Listener listener;
    static volatile long currentInterval;
    static volatile Stats stats = new Stats();
    /** True while navigating a route or recording without one. */
    static volatile boolean active, hasFix;
    static volatile Track track = new Track();
    static volatile double lastLat, lastLon;
    static volatile String title = "";
    private static volatile String modeName = "walk";

    private static final String CH = "nav";
    private static final int NOTE_ID = 7;

    private FusedLocationProviderClient flp;
    private LocationCallback cb;
    private long interval = -1;
    private OngoingActivity ongoing;
    private String lastStatus = "";
    private final Handler handler = new Handler(Looper.getMainLooper());

    /** id = a route to follow, or null to just record. */
    static void start(Context c, String id) {
        Intent i = new Intent(c, NavService.class);
        if (id != null) i.putExtra("id", id);
        c.startForegroundService(i);
    }

    /** Reroute (menu): a new path from here back onto the route a little way ahead. Needs a connection. */
    static void reroute(Context c, java.util.function.BiConsumer<Boolean, String> cb) {
        Navigator n = nav;
        if (n == null || !hasFix) { cb.accept(false, "Need a GPS fix first"); return; }
        final double along = n.state().along, la = lastLat, lo = lastLon;
        android.os.Handler main = new android.os.Handler(Looper.getMainLooper());
        new Thread(() -> {
            try {
                Route nr = uk.skoorbydna.waymark.core.Router.reroute(n.route, along, la, lo, n.mode());
                nav = n.withRoute(nr);
                main.post(() -> {
                    Vibrator v = c.getSystemService(Vibrator.class);
                    if (v != null && v.hasVibrator()) v.vibrate(VibrationEffect.createWaveform(new long[]{0, 90, 120, 90}, -1));
                    Listener l = listener;
                    if (l != null) l.onNavUpdate();
                    cb.accept(true, "Rerouted");
                });
            } catch (Exception e) {
                main.post(() -> cb.accept(false, "Couldn't reroute: " + (e.getMessage() == null ? "no connection" : e.getMessage())));
            }
        }).start();
    }

    /** You've turned back early: jump to the nearest later part of the route near you. */
    static boolean skipAhead() {
        Navigator n = nav;
        if (n == null || !n.skipAhead()) return false;
        Listener l = listener;
        if (l != null) l.onNavUpdate();
        return true;
    }

    static void stop(Context c) {
        c.startService(new Intent(c, NavService.class).setAction("stop"));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || "stop".equals(intent.getAction())) {
            shutdown();
            return START_NOT_STICKY;
        }
        String id = intent.getStringExtra("id");
        Route r = null;
        if (id != null) {
            try {
                r = RouteFiles.load(this, id);
            } catch (Exception e) {
                id = null; // route missing: record instead
            }
        }
        SharedPreferences p = getSharedPreferences("waymark", MODE_PRIVATE);
        modeName = p.getString("mode", "walk");
        level = gpsLevel(this);
        Navigator.Mode mode = Navigator.parseMode(modeName);
        nav = r == null ? null : new Navigator(r, mode, true, p.getBoolean("turns", true));
        if (nav != null) nav.setLevel(level);
        running = id;
        stats = new Stats();
        stats.autoPause = p.getBoolean("autoPause", false);
        track = new Track();
        hasFix = false;
        active = true;
        title = r != null ? r.name : Navigator.modeLabel(modeName) + " (recording)";

        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm.getNotificationChannel(CH) == null) {
            nm.createNotificationChannel(new NotificationChannel(CH, "Navigation", NotificationManager.IMPORTANCE_LOW));
        }
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        NotificationCompat.Builder nb = new NotificationCompat.Builder(this, CH)
                .setSmallIcon(R.drawable.ic_walk)
                .setContentTitle(title)
                .setContentText(r != null ? "Navigating" : "Recording")
                .setCategory("navigation")
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(open);

        // Shows a tappable icon on the watch face so you can get back to the route.
        ongoing = new OngoingActivity.Builder(this, NOTE_ID, nb)
                .setStaticIcon(R.drawable.ic_walk)
                .setTouchIntent(open)
                .setStatus(status("GPS…"))
                .build();
        ongoing.apply(this);
        ServiceCompat.startForeground(this, NOTE_ID, nb.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);

        flp = LocationServices.getFusedLocationProviderClient(this);
        if (cb == null) {
            cb = new LocationCallback() {
                @Override
                public void onLocationResult(LocationResult res) {
                    for (Location l : res.getLocations()) onFix(l);
                }
            };
        }
        interval = -1;
        instance = this;
        request(nav != null ? nav.state().intervalMs : recordInterval());
        notifyListener();
        return START_NOT_STICKY;
    }

    private static Status status(String text) {
        return new Status.Builder().addTemplate("#t#").addPart("t", new Status.TextPart(text)).build();
    }

    private void request(long ms) {
        if (ms == interval || flp == null) return;
        interval = ms;
        currentInterval = ms;
        // Re-requesting with the same callback replaces the old request.
        LocationRequest req = new LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, ms)
                .setMinUpdateIntervalMillis(Math.min(ms, 2000))
                .build();
        try {
            flp.requestLocationUpdates(req, cb, Looper.getMainLooper());
        } catch (SecurityException e) {
            shutdown();
        }
    }

    private int level;
    private static volatile NavService instance;

    /** GPS level: 0 max battery, 1 balanced, 2 best accuracy (older "saver" on/off setting carried over). */
    static int gpsLevel(Context c) {
        SharedPreferences p = c.getSharedPreferences("waymark", MODE_PRIVATE);
        if (p.contains("gpsLevel")) return p.getInt("gpsLevel", 0);
        return p.getBoolean("saver", true) ? 0 : 1;
    }

    /** GPS level changed in the menu: applies to the activity in progress straight away. */
    static void saverChanged(Context c) {
        NavService s = instance;
        if (s == null || !active) return;
        s.level = gpsLevel(c);
        Navigator n = nav;
        if (n != null) {
            n.setLevel(s.level);
            s.request(n.state().intervalMs);
        } else {
            s.request(s.recordInterval());
        }
        Listener l = listener;
        if (l != null) l.onNavUpdate();
    }

    /** Pause button: time stops and nothing is recorded; navigation alerts carry on. */
    static void setPaused(Context c, boolean pause) {
        Stats st = stats;
        if (st == null || !active) return;
        st.setPaused(pause, System.currentTimeMillis());
        Vibrator v = c.getSystemService(Vibrator.class);
        if (v != null && v.hasVibrator()) v.vibrate(VibrationEffect.createWaveform(pause ? new long[]{0, 60, 80, 60} : new long[]{0, 200}, -1));
        Listener l = listener;
        if (l != null) l.onNavUpdate();
    }

    /** GPS rate when recording without a route: steady, a bit faster for running and cycling. */
    private long recordInterval() {
        return Navigator.recordIntervalFor(Navigator.parseMode(modeName), level);
    }

    private void onFix(Location l) {
        if (!active) return;
        // Ignore wild fixes (e.g. first fix before GPS has settled).
        if (l.hasAccuracy() && l.getAccuracy() > 100) return;
        stats.add(l.getLatitude(), l.getLongitude(), l.getTime(),
                l.hasSpeed() ? l.getSpeed() : Float.NaN, l.hasBearing() ? l.getBearing() : Float.NaN,
                l.hasAccuracy() ? l.getAccuracy() : Float.NaN);
        if (l.hasAltitude()) stats.altitude = l.getAltitude();
        if (!stats.paused) track.add(l.getLatitude(), l.getLongitude(), l.hasAltitude() ? (float) l.getAltitude() : Float.NaN, l.getTime());
        lastLat = l.getLatitude();
        lastLon = l.getLongitude();
        hasFix = true;
        Navigator n = nav;
        if (n == null) {
            String st = Route.formatDistance(Math.round(stats.distance / 100.0) * 100.0);
            if (!st.equals(lastStatus) && ongoing != null) {
                lastStatus = st;
                ongoing.update(this, status(st));
            }
            notifyListener();
            request(recordInterval());
            return;
        }
        List<Navigator.Event> evs = new ArrayList<>();
        Navigator.State s = n.update(l.getLatitude(), l.getLongitude(),
                l.hasAccuracy() ? l.getAccuracy() : Float.NaN, l.getTime(), evs);
        if (!evs.isEmpty()) {
            Vibrator v = getSystemService(Vibrator.class);
            if (v != null && v.hasVibrator()) {
                v.vibrate(VibrationEffect.createWaveform(Navigator.vibrationFor(evs.get(evs.size() - 1)), -1));
            }
        }
        String st = s.arrived ? "Arrived" : s.offRoute ? "Off route"
                : Route.formatDistance(Math.round(s.remaining / 100.0) * 100.0);
        if (!st.equals(lastStatus) && ongoing != null) {
            lastStatus = st;
            ongoing.update(this, status(st));
        }
        notifyListener();
        if (s.arrived) {
            // Stop GPS straight away; leave the "arrived" screen up briefly.
            if (flp != null) flp.removeLocationUpdates(cb);
            flp = null;
            handler.postDelayed(this::shutdown, 60000);
            return;
        }
        request(s.intervalMs);
    }

    private void notifyListener() {
        Listener l = listener;
        if (l != null) l.onNavUpdate();
    }

    private void shutdown() {
        handler.removeCallbacksAndMessages(null);
        if (flp != null && cb != null) flp.removeLocationUpdates(cb);
        flp = null;
        if (active) saveTrack();
        active = false;
        running = null;
        nav = null;
        notifyListener();
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    /** Keeps the recorded track on the watch and sends it to the phone, where it appears in the routes list. */
    private void saveTrack() {
        final Track t = track;
        final Stats st = stats;
        if (t == null || t.size() < 2 || st.distance < 30) return;
        String when = new java.text.SimpleDateFormat("d MMM HH:mm", java.util.Locale.UK).format(new java.util.Date());
        final String name = (nav != null ? nav.route.name + " – " : Navigator.modeLabel(modeName) + " ") + when;
        final String type = "bike".equals(modeName) ? "cycling" : "run".equals(modeName) ? "running" : "walking";
        final android.content.Context app = getApplicationContext();
        new Thread(() -> {
            try {
                byte[] gpx = t.toGpx(name, type).getBytes("UTF-8");
                String id = "t" + Long.toString(System.currentTimeMillis(), 36);
                java.io.File dir = new java.io.File(app.getFilesDir(), "tracks");
                dir.mkdirs();
                try (java.io.FileOutputStream o = new java.io.FileOutputStream(new java.io.File(dir, id + ".gpx"))) { o.write(gpx); }
                com.google.android.gms.wearable.PutDataMapRequest req = com.google.android.gms.wearable.PutDataMapRequest.create("/track/" + id);
                req.getDataMap().putString("name", name);
                req.getDataMap().putAsset("gpx", com.google.android.gms.wearable.Asset.createFromBytes(gpx));
                com.google.android.gms.wearable.Wearable.getDataClient(app).putDataItem(req.asPutDataRequest().setUrgent());
            } catch (Exception ignored) { }
        }).start();
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (flp != null && cb != null) flp.removeLocationUpdates(cb);
        if (active) saveTrack();
        active = false;
        running = null;
        nav = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
