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
import uk.skoorbydna.waymark.core.Track;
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
    /** True while following a route or recording without one. */
    static volatile boolean active, hasFix;
    static volatile Track track = new Track();
    static volatile double lastLat, lastLon;
    private String modeName = "walk";

    /** Re-applies the GPS rate (called when the route screen appears or goes away). */
    static void refreshRate() {
        NavService s = instance;
        if (s != null && s.flp != null && active) s.request(s.rate(nav != null ? nav.state() : null));
    }

    private long rate(Navigator.State s) {
        if (uiVisible || "drive".equals(modeName)) return 1000;
        if (s == null) return "bike".equals(modeName) ? 2000 : 3000; // recording without a route
        return Math.min(s.intervalMs, 5000);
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
                r = RouteStore.load(this, id);
            } catch (Exception e) {
                id = null; // route gone: just record
            }
        }
        modeName = intent.getStringExtra("mode") == null ? "walk" : intent.getStringExtra("mode");
        Navigator.Mode mode = Navigator.parseMode(modeName);
        voice = intent.getBooleanExtra("voice", true);
        muted = getSharedPreferences("waymark", MODE_PRIVATE).getBoolean("muted", false);
        nav = r == null ? null : new Navigator(r, mode, false, true);
        stats = new Stats();
        stats.autoPause = getSharedPreferences("waymark", MODE_PRIVATE).getBoolean("autoPause", false);
        track = new Track();
        hasFix = false;
        active = true;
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
        request(rate(nav != null ? nav.state() : null));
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
        if (!active) return;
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
            String t = "Recording · " + Route.formatDistance(stats.distance) + " · "
                    + Units.duration(stats.elapsed(System.currentTimeMillis()));
            if (!t.equals(lastNote)) {
                lastNote = t;
                getSystemService(NotificationManager.class).notify(NOTE_ID, note(t));
            }
            notifyListener();
            request(rate(null));
            return;
        }
        List<Navigator.Event> evs = new ArrayList<>();
        Navigator.State s = n.update(l.getLatitude(), l.getLongitude(),
                l.hasAccuracy() ? l.getAccuracy() : Float.NaN, l.getTime(), evs);
        if (l.hasSpeed()) n.setSpeed(l.getSpeed());
        for (Navigator.Event e : evs) alert(e);
        // Driving: a second, double beep just before the turn.
        if ("drive".equals(modeName) && s.nextTurn != null && !s.offRoute && s.toNextTurn < 60 && s.toNextTurn > 0
                && s.nextTurn.index != nowBeeped) {
            nowBeeped = s.nextTurn.index;
            beep(true);
        }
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

    private int nowBeeped = -1;
    private android.media.ToneGenerator tone;

    /** Driving: one beep as a turn approaches, a double beep at the turn. */
    private void beep(boolean twice) {
        if (muted) return;
        try {
            if (tone == null) tone = new android.media.ToneGenerator(android.media.AudioManager.STREAM_MUSIC, 90);
            tone.startTone(twice ? android.media.ToneGenerator.TONE_PROP_BEEP2 : android.media.ToneGenerator.TONE_PROP_BEEP, 250);
        } catch (Exception ignored) { }
    }

    interface Done { void done(boolean ok, String msg); }

    /** Reroute (button): a new path from here back onto the route ahead, or to the destination when driving. */
    static void reroute(Context c, Done cb) {
        Navigator n = nav;
        NavService svc = instance;
        if (n == null || svc == null || !hasFix) { cb.done(false, "Need a GPS fix first"); return; }
        final double along = n.state().along, la = lastLat, lo = lastLon;
        new Thread(() -> {
            try {
                uk.skoorbydna.waymark.core.Route nr = uk.skoorbydna.waymark.core.Router.reroute(n.route, along, la, lo, n.mode());
                nav = n.withRoute(nr);
                svc.nowBeeped = -1;
                new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                    if (svc.voice && svc.ttsReady && !muted) svc.tts.speak("Rerouted.", TextToSpeech.QUEUE_FLUSH, null, "wm");
                    Listener l = listener;
                    if (l != null) l.onNavUpdate();
                    cb.done(true, "Rerouted");
                });
            } catch (Exception e) {
                new android.os.Handler(android.os.Looper.getMainLooper()).post(() ->
                        cb.done(false, "Couldn't reroute: " + (e.getMessage() == null ? "no connection" : e.getMessage())));
            }
        }).start();
    }

    private void alert(Navigator.Event e) {
        if ("drive".equals(modeName) && e.type == Navigator.EV_TURN) beep(false);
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
            case Navigator.EV_SKIPPED:
                text = "Turned back. Following the later part of the route.";
                break;
            default:
                text = "You have arrived.";
        }
        if (voice && ttsReady && !muted) tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "wm");
    }

    /** Mute button: no spoken directions or beeps (the phone still buzzes). */
    static boolean muted;

    static void setMuted(Context c, boolean m) {
        muted = m;
        c.getSharedPreferences("waymark", MODE_PRIVATE).edit().putBoolean("muted", m).apply();
        NavService svc = instance;
        if (m && svc != null && svc.tts != null) svc.tts.stop();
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
        Intent open = running != null ? new Intent(this, RouteActivity.class).putExtra("id", running)
                : new Intent(this, MapActivity.class).putExtra("plan", false);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent stop = new Intent(this, NavService.class).setAction("stop");
        PendingIntent ps = PendingIntent.getService(this, 1, stop, PendingIntent.FLAG_IMMUTABLE);
        return new NotificationCompat.Builder(this, CH)
                .setSmallIcon(R.drawable.ic_walk)
                .setContentTitle(nav != null ? nav.route.name : Navigator.modeLabel(modeName) + " – recording")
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
        if (active) saveTrack();
        active = false;
        running = null;
        nav = null;
        notifyListener();
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    /** Saves the recorded track as GPX and adds it to the routes list. */
    private void saveTrack() {
        final Track t = track;
        final Stats st = stats;
        if (t == null || t.size() < 2 || st.distance < 30) return;
        if ("drive".equals(modeName)) return; // drives aren't recorded
        String when = new java.text.SimpleDateFormat("d MMM HH:mm", Locale.UK).format(new java.util.Date());
        final String name = (nav != null ? nav.route.name + " – " : Navigator.modeLabel(modeName) + " ") + when;
        final String type = "bike".equals(modeName) ? "cycling" : "run".equals(modeName) ? "running" : "walking";
        final Context app = getApplicationContext();
        new Thread(() -> {
            try {
                byte[] gpx = t.toGpx(name, type).getBytes("UTF-8");
                RouteStore.saveRecorded(app, Route.parseGpx(new java.io.ByteArrayInputStream(gpx), name), gpx);
            } catch (Exception ignored) { }
        }).start();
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
        if (tone != null) tone.release();
        if (active) saveTrack();
        active = false;
        running = null;
        nav = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
