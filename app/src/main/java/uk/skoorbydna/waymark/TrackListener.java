package uk.skoorbydna.waymark;

import android.net.Uri;

import com.google.android.gms.tasks.Tasks;
import com.google.android.gms.wearable.Asset;
import com.google.android.gms.wearable.DataEvent;
import com.google.android.gms.wearable.DataEventBuffer;
import com.google.android.gms.wearable.DataMap;
import com.google.android.gms.wearable.DataMapItem;
import com.google.android.gms.wearable.Wearable;
import com.google.android.gms.wearable.WearableListenerService;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

import uk.skoorbydna.waymark.core.Route;

/** Receives tracks recorded on the watch and adds them to the routes list (the GPX is kept too). */
public class TrackListener extends WearableListenerService {

    @Override
    public void onDataChanged(DataEventBuffer events) {
        for (DataEvent e : events) {
            if (e.getType() != DataEvent.TYPE_CHANGED) continue;
            Uri uri = e.getDataItem().getUri();
            String path = uri.getPath();
            if (path == null || !path.startsWith("/track/")) continue;
            try {
                DataMap m = DataMapItem.fromDataItem(e.getDataItem()).getDataMap();
                Asset a = m.getAsset("gpx");
                if (a == null) continue;
                byte[] gpx;
                try (InputStream in = Tasks.await(Wearable.getDataClient(this).getFdForAsset(a)).getInputStream()) {
                    gpx = RouteStore.readAll(in);
                }
                File dir = new File(getFilesDir(), "tracks");
                dir.mkdirs();
                String id = path.substring(path.lastIndexOf('/') + 1).replaceAll("[^A-Za-z0-9_-]", "");
                try (FileOutputStream o = new FileOutputStream(new File(dir, id + ".gpx"))) { o.write(gpx); }
                Route r = Route.parseGpx(new ByteArrayInputStream(gpx), m.getString("name", "Recorded"));
                RouteStore.save(this, r);
                // Tidy up: the track is stored on the phone now.
                Wearable.getDataClient(this).deleteDataItems(uri);
            } catch (Exception ignored) { }
        }
    }
}
