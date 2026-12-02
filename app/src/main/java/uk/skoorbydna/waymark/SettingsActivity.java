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

    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(Ui.capFont(base));
    }


    private SharedPreferences prefs;
    private Button units, mode, voice, style, driveStyle, trails, rotate, night, autoPause;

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
        autoPause = item(col, "Auto-pause", "Stops the Time clock when you stop moving for 10 s, and restarts it when you move. Also sent to the watch.");
        voice = item(col, "Voice directions (phone)", "Spoken turns and off-route warnings.");
        style = item(col, "Map", "OS: OS Outdoor when zoomed out, then Landranger 1:50 000, then Explorer 1:25 000 as you zoom in (needs an OS key). Topo: free OpenTopoMap. Thunderforest: Outdoors or Cycle (needs a key). On OS you can choose Auto or fix it to Outdoor, Landranger or Explorer. The watch uses the same map.");
        driveStyle = item(col, "Map for driving", "Driving keeps its own map choice, e.g. OS Outdoor for clear roads. You can also change it with the \uD83D\uDDFA button while driving.");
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
        driveStyle.setOnClickListener(v -> MapStyles.pick(this, true, this::labels));
        style.setOnClickListener(v -> {
            MapStyles.pick(this, () -> { pushToWatch(this); labels(); });
            pushToWatch(this);
            labels();
        });
        trails.setOnClickListener(v -> { prefs.edit().putBoolean("trails", !prefs.getBoolean("trails", false)).apply(); labels(); });
        autoPause.setOnClickListener(v -> {
            prefs.edit().putBoolean("autoPause", !prefs.getBoolean("autoPause", false)).apply();
            pushToWatch(this);
            labels();
        });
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

        dataSection(col, "Phone data panel", "Fields under the map while navigating.", "phoneGrid", "phoneFields", 6, false);
        dataSection(col, "Watch data screen", "The stats page on the watch (tap the route view to get there).", "watchGrid", "watchFields", 4, true);

        keyField(col, "OS Maps API key", "Unlocks the OS and OS Explorer (1:25 000, with footpaths) map styles. Free key from osdatahub.os.uk; Explorer needs the Premium plan (free allowance).", "osKey");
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

    /** Grid size plus a button per slot to choose which field goes there. */
    private void dataSection(LinearLayout col, String title, String help, String gridKey, String fieldsKey,
                             int defSize, boolean watch) {
        LinearLayout card = Ui.card(this);
        card.addView(Ui.text(this, title, 15, Ui.TEXT, true));
        TextView h = Ui.text(this, help, 12, Ui.MUTED, false);
        h.setPadding(0, dp(2), 0, dp(6));
        card.addView(h);
        LinearLayout sizes = new LinearLayout(this);
        card.addView(sizes);
        LinearLayout slots = new LinearLayout(this);
        slots.setOrientation(LinearLayout.VERTICAL);
        card.addView(slots);
        Runnable[] build = new Runnable[1];
        build[0] = () -> {
            int size = prefs.getInt(gridKey, defSize);
            String mode = prefs.getString("mode", "walk");
            String[] f = uk.skoorbydna.waymark.core.Fields.parse(prefs.getString(fieldsKey, ""), size, mode);
            sizes.removeAllViews();
            for (int sz : uk.skoorbydna.waymark.core.Fields.SIZES) {
                Button b = Ui.rowButton(sizes, String.valueOf(sz), sz == size ? Ui.PRIMARY : Ui.SECONDARY);
                b.setOnClickListener(v -> {
                    String[] cur = uk.skoorbydna.waymark.core.Fields.parse(prefs.getString(fieldsKey, ""), sz, mode);
                    prefs.edit().putInt(gridKey, sz).putString(fieldsKey, uk.skoorbydna.waymark.core.Fields.join(cur)).apply();
                    if (watch) pushToWatch(this);
                    build[0].run();
                });
            }
            slots.removeAllViews();
            for (int i = 0; i < f.length; i++) {
                final int slot = i;
                LinearLayout row = new LinearLayout(this);
                row.setGravity(android.view.Gravity.CENTER_VERTICAL);
                TextView n = Ui.text(this, "Field " + (i + 1), 13, Ui.MUTED, false);
                row.addView(n, new LinearLayout.LayoutParams(dp(70), -2));
                Button b = Ui.rowButton(row, uk.skoorbydna.waymark.core.Fields.name(f[i]), Ui.SECONDARY);
                b.setTextColor(Ui.ACCENT);
                b.setOnClickListener(v -> {
                    String[] ids = uk.skoorbydna.waymark.core.Fields.IDS;
                    int cur = 0;
                    for (int k = 0; k < ids.length; k++) if (ids[k].equals(f[slot])) cur = k;
                    new android.app.AlertDialog.Builder(this)
                            .setTitle("Field " + (slot + 1))
                            .setSingleChoiceItems(uk.skoorbydna.waymark.core.Fields.NAMES, cur, (d, w) -> {
                                f[slot] = ids[w];
                                prefs.edit().putString(fieldsKey, uk.skoorbydna.waymark.core.Fields.join(f)).apply();
                                if (watch) pushToWatch(this);
                                d.dismiss();
                                build[0].run();
                            })
                            .show();
                });
                slots.addView(row);
            }
        };
        build[0].run();
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(8);
        col.addView(card, lp);
    }

    private void labels() {
        units.setText(prefs.getBoolean("imperial", false) ? "Imperial" : "Metric");
        mode.setText(Navigator.modeLabel(prefs.getString("mode", "walk")));
        voice.setText(prefs.getBoolean("voice", true) ? "On" : "Off");
        style.setText(MapStyles.label(this));
        driveStyle.setText(MapStyles.label(this, true));
        trails.setText(prefs.getBoolean("trails", false) ? "On" : "Off");
        rotate.setText(prefs.getBoolean("rotate", true) ? "Heading up" : "North up");
        autoPause.setText(prefs.getBoolean("autoPause", false) ? "On" : "Off");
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
        req.getDataMap().putBoolean("autoPause", p.getBoolean("autoPause", false));
        req.getDataMap().putInt("watchGrid", p.getInt("watchGrid", 4));
        req.getDataMap().putString("watchFields", p.getString("watchFields", ""));
        req.getDataMap().putBoolean("night", p.getBoolean("night", false));
        req.getDataMap().putString("osKey", p.getString("osKey", ""));
        req.getDataMap().putString("tfKey", p.getString("tfKey", ""));
        req.getDataMap().putLong("t", System.currentTimeMillis());
        Wearable.getDataClient(c).putDataItem(req.asPutDataRequest().setUrgent())
                .addOnFailureListener(e -> Toast.makeText(c, "Couldn't reach the watch", Toast.LENGTH_SHORT).show());
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
