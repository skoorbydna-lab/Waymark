package uk.skoorbydna.waymark;

import android.content.Context;
import android.net.Uri;

import com.google.android.gms.wearable.Asset;
import com.google.android.gms.wearable.PutDataMapRequest;
import com.google.android.gms.wearable.PutDataRequest;
import com.google.android.gms.wearable.Wearable;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import uk.skoorbydna.waymark.core.Route;

/** Saves routes on the phone and syncs them to the watch. */
final class RouteStore {

    static File dir(Context c) {
        File d = new File(c.getFilesDir(), "routes");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    static List<String> ids(Context c) {
        File[] fs = dir(c).listFiles();
        List<String> out = new ArrayList<>();
        if (fs == null) return out;
        Arrays.sort(fs, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        for (File f : fs) if (f.getName().endsWith(".wpm") && !f.getName().startsWith("_")) out.add(f.getName().substring(0, f.getName().length() - 4));
        return out;
    }

    static Route load(Context c, String id) throws IOException {
        File f = new File(dir(c), id + ".wpm");
        try (FileInputStream in = new FileInputStream(f)) {
            return Route.fromBytes(readAll(in));
        }
    }

    static String importGpx(Context c, Uri uri) throws Exception {
        String fallback = "Route";
        String last = null;
        try (android.database.Cursor cur = c.getContentResolver().query(uri,
                new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cur != null && cur.moveToFirst()) last = cur.getString(0);
        } catch (Exception ignored) { }
        if (last == null) last = uri.getLastPathSegment();
        if (last != null) {
            fallback = last.substring(last.lastIndexOf('/') + 1).replaceAll("(?i)\\.gpx$", "");
        }
        Route r;
        try (InputStream in = c.getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException("Couldn't open the file");
            r = Route.parseGpx(in, fallback);
        }
        return save(c, r);
    }

    static String save(Context c, Route r) throws IOException {
        String id = "r" + Long.toString(System.currentTimeMillis(), 36);
        try (FileOutputStream o = new FileOutputStream(new File(dir(c), id + ".wpm"))) {
            o.write(r.toBytes());
        }
        return id;
    }

    /** Directions for a drive: kept only while driving, never listed or recorded. */
    static final String DRIVE_ID = "_drive";

    static String saveDrive(Context c, Route r) throws IOException {
        try (FileOutputStream o = new FileOutputStream(new File(dir(c), DRIVE_ID + ".wpm"))) {
            o.write(r.toBytes());
        }
        return DRIVE_ID;
    }

    // ---- Recorded tracks are kept apart from planned/imported routes, with their original GPX (with times).

    private static android.content.SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("waymark", Context.MODE_PRIVATE);
    }

    static java.util.Set<String> recordedIds(Context c) {
        migrate(c);
        return new java.util.HashSet<>(prefs(c).getStringSet("recordedIds", new java.util.HashSet<>()));
    }

    static boolean isRecorded(Context c, String id) { return recordedIds(c).contains(id); }

    static File gpxFile(Context c, String id) {
        File f = new File(new File(c.getFilesDir(), "tracks"), id + ".gpx");
        return f.exists() ? f : null;
    }

    /** Saves a recorded track: as a followable route, plus its GPX (with times), marked as recorded. */
    static synchronized String saveRecorded(Context c, Route r, byte[] gpx) throws IOException {
        String id = save(c, r);
        File dir = new File(c.getFilesDir(), "tracks");
        dir.mkdirs();
        try (FileOutputStream o = new FileOutputStream(new File(dir, id + ".gpx"))) { o.write(gpx); }
        java.util.Set<String> set = recordedIds(c);
        set.add(id);
        prefs(c).edit().putStringSet("recordedIds", set).apply();
        return id;
    }

    /** Older versions didn't mark recordings: spot them by their "… 30 Nov 19:45" style names. */
    private static void migrate(Context c) {
        android.content.SharedPreferences p = prefs(c);
        if (p.getBoolean("recMigrated", false)) return;
        java.util.Set<String> set = new java.util.HashSet<>(p.getStringSet("recordedIds", new java.util.HashSet<>()));
        java.util.regex.Pattern pat = java.util.regex.Pattern.compile(".* \\d{1,2} [A-Z][a-z]{2} \\d{2}:\\d{2}$");
        for (String id : ids(c)) {
            try { if (pat.matcher(load(c, id).name).matches()) set.add(id); } catch (Exception ignored) { }
        }
        p.edit().putStringSet("recordedIds", set).putBoolean("recMigrated", true).apply();
    }

    /** A GPX file to share: the original recording if there is one, otherwise made from the route. */
    static File shareableGpx(Context c, String id) throws IOException {
        File g = gpxFile(c, id);
        if (g != null) return g;
        Route r = load(c, id);
        uk.skoorbydna.waymark.core.Track t = new uk.skoorbydna.waymark.core.Track();
        for (int i = 0; i < r.lat.length; i++) t.add(r.lat[i], r.lon[i], r.ele[i], 0);
        String xml = t.toGpx(r.name, "").replaceAll("<time>[^<]*</time>", "").replace("<type></type>", "");
        File dir = new File(c.getCacheDir(), "share");
        dir.mkdirs();
        File f = new File(dir, r.name.replaceAll("[^A-Za-z0-9 _-]", "").trim().replace(' ', '_') + ".gpx");
        if (f.getName().equals(".gpx")) f = new File(dir, "route.gpx");
        try (FileOutputStream o = new FileOutputStream(f)) { o.write(xml.getBytes("UTF-8")); }
        return f;
    }

    static void delete(Context c, String id) {
        new File(dir(c), id + ".wpm").delete();
        File g = gpxFile(c, id);
        if (g != null) g.delete();
        java.util.Set<String> set = recordedIds(c);
        if (set.remove(id)) prefs(c).edit().putStringSet("recordedIds", set).apply();
        Uri u = new Uri.Builder().scheme("wear").path("/route/" + id).build();
        Wearable.getDataClient(c).deleteDataItems(u);
    }

    interface Done { void done(boolean ok, String message); }

    /** Sends the route to the watch. Data items are queued and delivered when the watch connects. */
    static void sendToWatch(Context c, String id, Route r, Done cb) {
        PutDataMapRequest req = PutDataMapRequest.create("/route/" + id);
        req.getDataMap().putString("name", r.name);
        req.getDataMap().putDouble("length", r.length);
        req.getDataMap().putLong("sent", System.currentTimeMillis());
        req.getDataMap().putAsset("route", Asset.createFromBytes(r.toBytes()));
        PutDataRequest put = req.asPutDataRequest().setUrgent();
        Wearable.getDataClient(c).putDataItem(put)
                .addOnSuccessListener(item -> Wearable.getNodeClient(c).getConnectedNodes()
                        .addOnSuccessListener(nodes -> cb.done(true, nodes.isEmpty()
                                ? "Queued – it will reach the watch when it connects"
                                : "Sent to watch"))
                        .addOnFailureListener(e -> cb.done(true, "Queued for the watch")))
                .addOnFailureListener(e -> cb.done(false, "Couldn't send: " + e.getMessage()));
    }

    static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        return bo.toByteArray();
    }
}
