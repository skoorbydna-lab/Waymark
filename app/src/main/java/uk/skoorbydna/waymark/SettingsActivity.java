package uk.skoorbydna.waymark;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.google.android.gms.wearable.PutDataMapRequest;
import com.google.android.gms.wearable.Wearable;

import uk.skoorbydna.waymark.core.Navigator;
import uk.skoorbydna.waymark.core.Units;

public class SettingsActivity extends Activity {

    private SharedPreferences prefs;
    private Button units, mode, voice, style, trails;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("Settings");
        prefs = getSharedPreferences("waymark", MODE_PRIVATE);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        ScrollView sv = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16), dp(12), dp(16), dp(16));
        sv.addView(col);
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(NavBar.bar(this, NavBar.SETTINGS));

        units = item(col, "Units", "Distances and heights. Also sent to the watch.");
        mode = item(col, "Activity", "Sets turn-warning distance and GPS rate. Also sent to the watch.");
        voice = item(col, "Voice directions (phone)", "Spoken turns and off-route warnings.");
        style = item(col, "Map style", "Topo = OpenTopoMap (contours, paths). Street = OpenStreetMap. Cycle = CyclOSM (cycle lanes, surfaces). Also used by the watch map. OS and Thunderforest styles appear once their keys are saved below.");
        trails = item(col, "Marked trails overlay", "Shows waymarked walking routes (or cycle routes when the activity is Bike) on top of the map.");

        units.setOnClickListener(v -> {
            prefs.edit().putBoolean("imperial", !prefs.getBoolean("imperial", false)).apply();
            Units.imperial = prefs.getBoolean("imperial", false);
            pushToWatch(this);
            labels();
        });
        mode.setOnClickListener(v -> {
            prefs.edit().putString("mode", Navigator.nextMode(prefs.getString("mode", "walk"))).apply();
            pushToWatch(this);
            labels();
        });
        voice.setOnClickListener(v -> { prefs.edit().putBoolean("voice", !prefs.getBoolean("voice", true)).apply(); labels(); });
        style.setOnClickListener(v -> {
            prefs.edit().putInt("style", MapStyles.next(this, MapStyles.style(this))).apply();
            pushToWatch(this);
            labels();
        });
        trails.setOnClickListener(v -> { prefs.edit().putBoolean("trails", !prefs.getBoolean("trails", false)).apply(); labels(); });

        keyField(col, "OS Maps API key", "Unlocks the OS Outdoor map style (free key from osdatahub.os.uk).", "osKey");
        keyField(col, "Thunderforest API key", "Unlocks OpenCycleMap and Thunderforest Outdoors (free Hobby key from thunderforest.com).", "tfKey");

        TextView about = new TextView(this);
        about.setText("Maps: OpenStreetMap contributors, OpenTopoMap, CyclOSM, waymarkedtrails.org.\nRoute planning: BRouter (brouter.de).\nAll free, no account needed.");
        about.setTextSize(12);
        about.setTextColor(Color.GRAY);
        about.setPadding(0, dp(20), 0, 0);
        col.addView(about);

        setContentView(root);
        labels();
    }

    private Button item(LinearLayout col, String title, String help) {
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(16);
        t.setTextColor(0xFF1B2A1B);
        t.setPadding(0, dp(14), 0, 0);
        TextView h = new TextView(this);
        h.setText(help);
        h.setTextSize(12);
        h.setTextColor(Color.GRAY);
        Button b = new Button(this);
        b.setAllCaps(false);
        col.addView(t);
        col.addView(h);
        col.addView(b);
        return b;
    }

    /** A box for an API key. Keys stay on this phone (and the watch), not in the app's code. */
    private void keyField(LinearLayout col, String title, String help, String pref) {
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(16);
        t.setTextColor(0xFF1B2A1B);
        t.setPadding(0, dp(14), 0, 0);
        TextView h = new TextView(this);
        h.setText(help);
        h.setTextSize(12);
        h.setTextColor(Color.GRAY);
        LinearLayout row = new LinearLayout(this);
        android.widget.EditText e = new android.widget.EditText(this);
        e.setSingleLine(true);
        e.setHint("Paste key here");
        e.setText(prefs.getString(pref, ""));
        Button save = new Button(this);
        save.setText("Save");
        save.setAllCaps(false);
        save.setOnClickListener(v -> {
            prefs.edit().putString(pref, e.getText().toString().trim()).apply();
            pushToWatch(this);
            labels();
            Toast.makeText(this, e.getText().toString().trim().isEmpty() ? "Key removed" : "Saved – pick the new style under Map style", Toast.LENGTH_SHORT).show();
        });
        row.addView(e, new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(save);
        col.addView(t);
        col.addView(h);
        col.addView(row);
    }

    private void labels() {
        units.setText(prefs.getBoolean("imperial", false) ? "Imperial (miles, yards, feet)" : "Metric (km, metres)");
        mode.setText(Navigator.modeLabel(prefs.getString("mode", "walk")));
        voice.setText(prefs.getBoolean("voice", true) ? "On" : "Off");
        style.setText(MapStyles.NAMES[MapStyles.style(this)]);
        trails.setText(prefs.getBoolean("trails", false) ? "On" : "Off");
    }

    /** Sends units and activity to the watch (delivered whenever it next connects). */
    static void pushToWatch(Context c) {
        SharedPreferences p = c.getSharedPreferences("waymark", MODE_PRIVATE);
        PutDataMapRequest req = PutDataMapRequest.create("/settings");
        req.getDataMap().putBoolean("imperial", p.getBoolean("imperial", false));
        req.getDataMap().putString("mode", p.getString("mode", "walk"));
        req.getDataMap().putInt("style", p.getInt("style", 0));
        req.getDataMap().putString("osKey", p.getString("osKey", ""));
        req.getDataMap().putString("tfKey", p.getString("tfKey", ""));
        req.getDataMap().putLong("t", System.currentTimeMillis());
        Wearable.getDataClient(c).putDataItem(req.asPutDataRequest().setUrgent())
                .addOnFailureListener(e -> Toast.makeText(c, "Couldn't reach the watch", Toast.LENGTH_SHORT).show());
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
