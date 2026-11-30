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
        for (File f : fs) if (f.getName().endsWith(".wpm")) out.add(f.getName().substring(0, f.getName().length() - 4));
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

    static void delete(Context c, String id) {
        new File(dir(c), id + ".wpm").delete();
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
