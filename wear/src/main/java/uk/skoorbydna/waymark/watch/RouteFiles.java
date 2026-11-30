package uk.skoorbydna.waymark.watch;

import android.content.Context;
import android.net.Uri;

import com.google.android.gms.tasks.Tasks;
import com.google.android.gms.wearable.Asset;
import com.google.android.gms.wearable.DataClient;
import com.google.android.gms.wearable.DataItem;
import com.google.android.gms.wearable.DataItemBuffer;
import com.google.android.gms.wearable.DataMap;
import com.google.android.gms.wearable.DataMapItem;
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

/** Routes stored on the watch itself, so it works with the phone left at home. */
final class RouteFiles {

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
        try (FileInputStream in = new FileInputStream(new File(dir(c), id + ".wpm"))) {
            return Route.fromBytes(readAll(in));
        }
    }

    static String idFromPath(String path) {
        return path.substring(path.lastIndexOf('/') + 1).replaceAll("[^A-Za-z0-9_-]", "");
    }

    /** Copies a route data item to a local file. Must run off the main thread. */
    static void save(Context c, DataItem item) throws Exception {
        String id = idFromPath(item.getUri().getPath());
        if (id.isEmpty()) return;
        DataMap map = DataMapItem.fromDataItem(item).getDataMap();
        Asset a = map.getAsset("route");
        if (a == null) return;
        DataClient dc = Wearable.getDataClient(c);
        byte[] bytes;
        try (InputStream in = Tasks.await(dc.getFdForAsset(a)).getInputStream()) {
            bytes = readAll(in);
        }
        Route.fromBytes(bytes); // validate
        File tmp = new File(dir(c), id + ".tmp");
        try (FileOutputStream o = new FileOutputStream(tmp)) { o.write(bytes); }
        tmp.renameTo(new File(dir(c), id + ".wpm"));
    }

    /** Removed on the watch by you: remembered so it isn't pulled back from the phone (unless re-sent). */
    static void removeByUser(Context c, String id) {
        remove(c, id);
        android.content.SharedPreferences p = c.getSharedPreferences("waymark", Context.MODE_PRIVATE);
        java.util.Set<String> gone = new java.util.HashSet<>(p.getStringSet("removed", new java.util.HashSet<>()));
        gone.add(id);
        p.edit().putStringSet("removed", gone).apply();
    }

    static boolean wasRemoved(Context c, String id) {
        return c.getSharedPreferences("waymark", Context.MODE_PRIVATE)
                .getStringSet("removed", new java.util.HashSet<>()).contains(id);
    }

    static void unremove(Context c, String id) {
        android.content.SharedPreferences p = c.getSharedPreferences("waymark", Context.MODE_PRIVATE);
        java.util.Set<String> gone = new java.util.HashSet<>(p.getStringSet("removed", new java.util.HashSet<>()));
        if (gone.remove(id)) p.edit().putStringSet("removed", gone).apply();
    }

    static void remove(Context c, String id) {
        new File(dir(c), id + ".wpm").delete();
    }

    /** Pulls any routes the phone has sent that aren't stored yet. Off main thread. */
    static boolean syncAll(Context c) {
        boolean changed = false;
        try {
            DataItemBuffer buf = Tasks.await(Wearable.getDataClient(c)
                    .getDataItems(new Uri.Builder().scheme("wear").path("/route/").build(), DataClient.FILTER_PREFIX));
            try {
                for (DataItem item : buf) {
                    String id = idFromPath(item.getUri().getPath());
                    if (!new File(dir(c), id + ".wpm").exists() && !wasRemoved(c, id)) {
                        try { save(c, item); changed = true; } catch (Exception ignored) { }
                    }
                }
            } finally {
                buf.release();
            }
        } catch (Exception ignored) {
            // No connection to the phone: keep what we have.
        }
        return changed;
    }

    static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        return bo.toByteArray();
    }
}
