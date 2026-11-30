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

    private static final String CH = "nav";
    private static final int NOTE_ID = 7;

    private FusedLocationProviderClient flp;
    private LocationCallback cb;
    private long interval = -1;
    private OngoingActivity ongoing;
    private String lastStatus = "";
    private final Handler handler = new Handler(Looper.getMainLooper());

    static void start(Context c, String id) {
        c.startForegroundService(new Intent(c, NavService.class).putExtra("id", id));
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
        Route r;
        try {
            r = RouteFiles.load(this, id);
        } catch (Exception e) {
            stopSelf();
            return START_NOT_STICKY;
        }
        SharedPreferences p = getSharedPreferences("waymark", MODE_PRIVATE);
        Navigator.Mode mode = Navigator.parseMode(p.getString("mode", "walk"));
        nav = new Navigator(r, mode, p.getBoolean("saver", true), p.getBoolean("turns", true));
        running = id;
        stats = new Stats();

        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm.getNotificationChannel(CH) == null) {
            nm.createNotificationChannel(new NotificationChannel(CH, "Navigation", NotificationManager.IMPORTANCE_LOW));
        }
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        NotificationCompat.Builder nb = new NotificationCompat.Builder(this, CH)
                .setSmallIcon(R.drawable.ic_walk)
                .setContentTitle(r.name)
                .setContentText("Navigating")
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
        request(nav.state().intervalMs);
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

    private void onFix(Location l) {
        Navigator n = nav;
        if (n == null) return;
        // Ignore wild fixes (e.g. first fix before GPS has settled).
        if (l.hasAccuracy() && l.getAccuracy() > 100) return;
        stats.add(l.getLatitude(), l.getLongitude(), l.getTime(),
                l.hasSpeed() ? l.getSpeed() : Float.NaN, l.hasBearing() ? l.getBearing() : Float.NaN,
                l.hasAccuracy() ? l.getAccuracy() : Float.NaN);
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
        running = null;
        nav = null;
        notifyListener();
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (flp != null && cb != null) flp.removeLocationUpdates(cb);
        running = null;
        nav = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
