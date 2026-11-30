package uk.skoorbydna.waymark.watch;

import android.app.Application;

import uk.skoorbydna.waymark.core.Units;

public class WaymarkApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        Units.imperial = getSharedPreferences("waymark", MODE_PRIVATE).getBoolean("imperial", false);
    }
}
