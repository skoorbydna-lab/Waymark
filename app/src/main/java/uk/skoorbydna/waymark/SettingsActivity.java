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
    private Button units, mode, voice, style, trails, rotate, night;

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
        col.setPadding(dp(14), 0, dp(14), dp(16));
        sv.addView(col);
        root.addView(Ui.header(this, "Settings", null));
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(NavBar.bar(this, NavBar.SETTINGS));

        units = item(col, "Units", "Metric: km, m. Imperial: miles, yards, feet. Also sent to the watch.");
        mode = item(col, "Activity", "Sets turn-warning distance and GPS rate. Also sent to the watch.");
        voice = item(col, "Voice directions (phone)", "Spoken turns and off-route warnings.");
        style = item(col, "Map style", "Topo = OpenTopoMap (contours, paths). Street = OpenStreetMap. Cycle = CyclOSM (cycle lanes, surfaces). Also used by the watch map. OS and Thunderforest styles appear once their keys are saved below.");
        rotate = item(col, "Map rotation", "Heading up turns the map to face the way you're going (phone and watch).");
        night = item(col, "Night map", "Darkens the map tiles to match the app (and saves watch battery on the map screen).");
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
        rotate.setOnClickListener(v -> {
            prefs.edit().putBoolean("rotate", !prefs.getBoolean("rotate", true)).apply();
            pushToWatch(this);
            labels();
        });
        night.setOnClickListener(v -> {
            prefs.edit().putBoolean("night", !prefs.getBoolean("night", false)).apply();
            pushToWatch(this);
            labels();
        });

        keyField(col, "OS Maps API key", "Unlocks the OS Outdoor map style (free key from osdatahub.os.uk).", "osKey");
        keyField(col, "Thunderforest API key", "Unlocks OpenCycleMap and Thunderforest Outdoors (free Hobby key from thunderforest.com).", "tfKey");

        TextView about = Ui.text(this, "", 12, Ui.MUTED, false);
        about.setText("Maps: OpenStreetMap contributors, OpenTopoMap, CyclOSM, waymarkedtrails.org.\nRoute planning: BRouter (brouter.de).\nAll free, no account needed.");
        about.setPadding(0, dp(20), 0, 0);
        col.addView(about);

        setContentView(root);
        labels();
    }

    private Button item(LinearLayout col, String title, String help) {
        LinearLayout card = Ui.card(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(android.view.Gravity.CENTER_VERTICAL);
        LinearLayout txt = new LinearLayout(this);
        txt.setOrientation(LinearLayout.VERTICAL);
        txt.addView(Ui.text(this, title, 15, Ui.TEXT, true));
        TextView h = Ui.text(this, help, 12, Ui.MUTED, false);
        h.setPadding(0, dp(2), dp(10), 0);
        txt.addView(h);
        card.addView(txt, new LinearLayout.LayoutParams(0, -2, 1));
        Button b = Ui.button(this, "", Ui.SECONDARY);
        b.setTextColor(Ui.ACCENT);
        card.addView(b, new LinearLayout.LayoutParams(dp(120), -2));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(8);
        col.addView(card, lp);
        return b;
    }

    /** A box for an API key. Keys stay on this phone (and the watch), not in the app's code. */
    private void keyField(LinearLayout col, String title, String help, String pref) {
        LinearLayout card = Ui.card(this);
        card.addView(Ui.text(this, title, 15, Ui.TEXT, true));
        TextView h = Ui.text(this, help, 12, Ui.MUTED, false);
        h.setPadding(0, dp(2), 0, dp(6));
        card.addView(h);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        android.widget.EditText e = new android.widget.EditText(this);
        e.setSingleLine(true);
        e.setHint("Paste key here");
        e.setTextColor(Ui.TEXT);
        e.setHintTextColor(Ui.MUTED);
        e.setTextSize(14);
        e.setBackground(Ui.rounded(this, Ui.SURFACE2, 10));
        e.setPadding(dp(10), dp(10), dp(10), dp(10));
        e.setText(prefs.getString(pref, ""));
        Button save = Ui.button(this, "Save", Ui.PRIMARY);
        save.setOnClickListener(v -> {
            prefs.edit().putString(pref, e.getText().toString().trim()).apply();
            pushToWatch(this);
            labels();
            Toast.makeText(this, e.getText().toString().trim().isEmpty() ? "Key removed" : "Saved – pick the new style under Map style", Toast.LENGTH_SHORT).show();
        });
        row.addView(e, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-2, -2);
        sl.leftMargin = dp(8);
        row.addView(save, sl);
        card.addView(row);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(8);
        col.addView(card, lp);
    }

    private void labels() {
        units.setText(prefs.getBoolean("imperial", false) ? "Imperial" : "Metric");
        mode.setText(Navigator.modeLabel(prefs.getString("mode", "walk")));
        voice.setText(prefs.getBoolean("voice", true) ? "On" : "Off");
        style.setText(MapStyles.NAMES[MapStyles.style(this)]);
        trails.setText(prefs.getBoolean("trails", false) ? "On" : "Off");
        rotate.setText(prefs.getBoolean("rotate", true) ? "Heading up" : "North up");
        night.setText(prefs.getBoolean("night", false) ? "On" : "Off");
    }

    /** Sends units and activity to the watch (delivered whenever it next connects). */
    static void pushToWatch(Context c) {
        SharedPreferences p = c.getSharedPreferences("waymark", MODE_PRIVATE);
        PutDataMapRequest req = PutDataMapRequest.create("/settings");
        req.getDataMap().putBoolean("imperial", p.getBoolean("imperial", false));
        req.getDataMap().putString("mode", p.getString("mode", "walk"));
        req.getDataMap().putInt("style", p.getInt("style", 0));
        req.getDataMap().putBoolean("rotate", p.getBoolean("rotate", true));
        req.getDataMap().putBoolean("night", p.getBoolean("night", false));
        req.getDataMap().putString("osKey", p.getString("osKey", ""));
        req.getDataMap().putString("tfKey", p.getString("tfKey", ""));
        req.getDataMap().putLong("t", System.currentTimeMillis());
        Wearable.getDataClient(c).putDataItem(req.asPutDataRequest().setUrgent())
                .addOnFailureListener(e -> Toast.makeText(c, "Couldn't reach the watch", Toast.LENGTH_SHORT).show());
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
