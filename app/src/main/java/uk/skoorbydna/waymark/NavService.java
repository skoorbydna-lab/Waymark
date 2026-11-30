package uk.skoorbydna.waymark;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.location.Location;
import android.os.Build;
import android.os.IBinder;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.speech.tts.TextToSpeech;

import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;

import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.location.LocationCallback;
import com.google.android.gms.location.LocationRequest;
import com.google.android.gms.location.LocationResult;
import com.google.android.gms.location.LocationServices;
import com.google.android.gms.location.Priority;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import uk.skoorbydna.waymark.core.Navigator;
import uk.skoorbydna.waymark.core.Route;
import uk.skoorbydna.waymark.core.Stats;
import uk.skoorbydna.waymark.core.Units;

/** Follows the route in the background, with voice and vibration alerts. */
public class NavService extends Service implements TextToSpeech.OnInitListener {

    interface Listener { void onNavUpdate(); }

    static volatile String running;
    static volatile Navigator nav;
    static volatile Listener listener;
    static volatile Stats stats = new Stats();
    /** True while the route screen is on show: GPS then runs every second for smooth movement and rotation. */
    static volatile boolean uiVisible;
    private static volatile NavService instance;

    /** Re-applies the GPS rate (called when the route screen appears or goes away). */
    static void refreshRate() {
        NavService s = instance;
        if (s != null && s.flp != null && nav != null) s.request(s.rate(nav.state()));
    }

    private long rate(Navigator.State s) {
        return uiVisible ? 1000 : Math.min(s.intervalMs, 5000);
    }

    private static final String CH = "nav";
    private static final int NOTE_ID = 7;

    private FusedLocationProviderClient flp;
    private LocationCallback cb;
    private long interval = -1;
    private TextToSpeech tts;
    private boolean ttsReady, voice;
    private String lastNote = "";

    static void start(Context c, String id, String mode, boolean voice) {
        Intent i = new Intent(c, NavService.class).putExtra("id", id).putExtra("mode", mode).putExtra("voice", voice);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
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
            r = RouteStore.load(this, id);
        } catch (Exception e) {
            stopSelf();
            return START_NOT_STICKY;
        }
        Navigator.Mode mode = Navigator.parseMode(intent.getStringExtra("mode"));
        voice = intent.getBooleanExtra("voice", true);
        nav = new Navigator(r, mode, false, true);
        stats = new Stats();
        running = id;

        NotificationManager nm = getSystemService(NotificationManager.class);
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CH) == null) {
            nm.createNotificationChannel(new NotificationChannel(CH, "Navigation", NotificationManager.IMPORTANCE_LOW));
        }
        ServiceCompat.startForeground(this, NOTE_ID, note("Waiting for GPS…"),
                Build.VERSION.SDK_INT >= 29 ? ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION : 0);

        if (voice && tts == null) tts = new TextToSpeech(this, this);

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
        request(rate(nav.state()));
        notifyListener();
        return START_NOT_STICKY;
    }

    private void request(long ms) {
        if (ms == interval || flp == null) return;
        interval = ms;
        LocationRequest req = new LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, ms).build();
        try {
            flp.requestLocationUpdates(req, cb, Looper.getMainLooper());
        } catch (SecurityException e) {
            shutdown();
        }
    }

    private void onFix(Location l) {
        Navigator n = nav;
        if (n == null) return;
        stats.add(l.getLatitude(), l.getLongitude(), l.getTime(),
                l.hasSpeed() ? l.getSpeed() : Float.NaN, l.hasBearing() ? l.getBearing() : Float.NaN,
                l.hasAccuracy() ? l.getAccuracy() : Float.NaN);
        List<Navigator.Event> evs = new ArrayList<>();
        Navigator.State s = n.update(l.getLatitude(), l.getLongitude(),
                l.hasAccuracy() ? l.getAccuracy() : Float.NaN, l.getTime(), evs);
        for (Navigator.Event e : evs) alert(e);
        updateNote(s);
        notifyListener();
        if (s.arrived) {
            if (flp != null) flp.removeLocationUpdates(cb);
            flp = null;
            return;
        }
        // The phone app keeps a steady rate; the watch app is the battery-optimised one.
        request(rate(s));
    }

    private void alert(Navigator.Event e) {
        Vibrator v = getSystemService(Vibrator.class);
        if (v != null && v.hasVibrator()) v.vibrate(VibrationEffect.createWaveform(Navigator.vibrationFor(e), -1));
        String text;
        switch (e.type) {
            case Navigator.EV_TURN:
                text = e.turn.describe() + (e.distance >= 10 ? " in " + Units.spoken(e.distance) : " now");
                break;
            case Navigator.EV_OFF_ROUTE:
                text = "Off route. The path is " + Units.spoken(e.distance) + " away.";
                break;
            case Navigator.EV_BACK_ON_ROUTE:
                text = "Back on route.";
                break;
            default:
                text = "You have arrived.";
        }
        if (voice && ttsReady) tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "wm");
    }

    static String summary(Navigator.State s) {
        if (!s.hasFix) return "Waiting for GPS…";
        if (s.arrived) return "Arrived";
        if (s.offRoute) return "Off route – " + Route.formatDistance(s.crossTrack) + " from the path";
        String left = Route.formatDistance(s.remaining) + " to go";
        if (s.nextTurn != null) return s.nextTurn.describe() + " in " + Route.formatDistance(Math.max(0, s.toNextTurn)) + " · " + left;
        return left;
    }

    private void updateNote(Navigator.State s) {
        String t = summary(s);
        if (t.equals(lastNote)) return;
        lastNote = t;
        getSystemService(NotificationManager.class).notify(NOTE_ID, note(t));
    }

    private Notification note(String text) {
        Intent open = new Intent(this, RouteActivity.class).putExtra("id", running);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent stop = new Intent(this, NavService.class).setAction("stop");
        PendingIntent ps = PendingIntent.getService(this, 1, stop, PendingIntent.FLAG_IMMUTABLE);
        return new NotificationCompat.Builder(this, CH)
                .setSmallIcon(R.drawable.ic_walk)
                .setContentTitle(nav != null ? nav.route.name : "Waymark")
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(pi)
                .addAction(0, "Stop", ps)
                .build();
    }

    private void notifyListener() {
        Listener l = listener;
        if (l != null) l.onNavUpdate();
    }

    private void shutdown() {
        if (flp != null && cb != null) flp.removeLocationUpdates(cb);
        flp = null;
        running = null;
        nav = null;
        notifyListener();
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override
    public void onInit(int status) {
        if (status == TextToSpeech.SUCCESS && tts != null) {
            tts.setLanguage(Locale.UK);
            ttsReady = true;
        }
    }

    @Override
    public void onDestroy() {
        if (instance == this) instance = null;
        if (flp != null && cb != null) flp.removeLocationUpdates(cb);
        if (tts != null) tts.shutdown();
        running = null;
        nav = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
