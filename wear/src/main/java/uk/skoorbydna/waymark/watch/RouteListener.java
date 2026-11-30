package uk.skoorbydna.waymark.watch;

import com.google.android.gms.wearable.DataEvent;
import com.google.android.gms.wearable.DataEventBuffer;
import com.google.android.gms.wearable.WearableListenerService;

/** Receives routes sent from the phone (runs on a background thread). */
public class RouteListener extends WearableListenerService {

    @Override
    public void onDataChanged(DataEventBuffer events) {
        boolean changed = false;
        for (DataEvent e : events) {
            String path = e.getDataItem().getUri().getPath();
            if (path == null || !path.startsWith("/route/")) continue;
            if (e.getType() == DataEvent.TYPE_CHANGED) {
                try { RouteFiles.save(this, e.getDataItem()); changed = true; } catch (Exception ignored) { }
            } else if (e.getType() == DataEvent.TYPE_DELETED) {
                String id = RouteFiles.idFromPath(path);
                if (!id.equals(NavService.running)) { RouteFiles.remove(this, id); changed = true; }
            }
        }
        if (changed) MainActivity.routesChanged();
    }
}
