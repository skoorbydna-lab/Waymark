package uk.skoorbydna.waymark.watch;

import com.google.android.gms.wearable.DataEvent;
import android.content.Context;

import com.google.android.gms.wearable.DataEventBuffer;
import com.google.android.gms.wearable.DataMap;
import com.google.android.gms.wearable.DataMapItem;
import com.google.android.gms.wearable.WearableListenerService;

import uk.skoorbydna.waymark.core.Units;

/** Receives routes sent from the phone (runs on a background thread). */
public class RouteListener extends WearableListenerService {

    @Override
    public void onDataChanged(DataEventBuffer events) {
        boolean changed = false;
        for (DataEvent e : events) {
            String path = e.getDataItem().getUri().getPath();
            if ("/settings".equals(path) && e.getType() == DataEvent.TYPE_CHANGED) {
                applySettings(this, DataMapItem.fromDataItem(e.getDataItem()).getDataMap());
                changed = true;
                continue;
            }
            if (path == null || !path.startsWith("/route/")) continue;
            if (e.getType() == DataEvent.TYPE_CHANGED) {
                // Sent (again) from the phone: bring it back even if it was removed on the watch.
                RouteFiles.unremove(this, RouteFiles.idFromPath(path));
                try { RouteFiles.save(this, e.getDataItem()); changed = true; } catch (Exception ignored) { }
            } else if (e.getType() == DataEvent.TYPE_DELETED) {
                String id = RouteFiles.idFromPath(path);
                if (!id.equals(NavService.running)) { RouteFiles.remove(this, id); changed = true; }
            }
        }
        if (changed) MainActivity.routesChanged();
    }

    /** Units, activity and map style chosen in the phone's Settings page. */
    static void applySettings(Context c, DataMap m) {
        c.getSharedPreferences("waymark", MODE_PRIVATE).edit()
                .putBoolean("imperial", m.getBoolean("imperial", false))
                .putString("mode", m.getString("mode", "walk"))
                .putInt("style", m.getInt("style", 0))
                .putBoolean("rotate", m.getBoolean("rotate", true))
                .putBoolean("autoPause", m.getBoolean("autoPause", false))
                .putInt("watchGrid", m.getInt("watchGrid", 4))
                .putString("watchFields", m.getString("watchFields", ""))
                .putBoolean("night", m.getBoolean("night", false))
                .putString("osKey", m.getString("osKey", ""))
                .putString("tfKey", m.getString("tfKey", ""))
                .apply();
        Units.imperial = m.getBoolean("imperial", false);
    }
}
