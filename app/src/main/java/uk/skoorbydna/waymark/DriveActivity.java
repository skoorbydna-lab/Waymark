package uk.skoorbydna.waymark;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.view.Gravity;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.google.android.gms.location.LocationServices;
import com.google.android.gms.location.Priority;

import java.util.List;

/** Drive: search for an address or postcode, and saved places to navigate to. */
public class DriveActivity extends Activity {

    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(Ui.capFont(base));
    }

    private LinearLayout results, saved;
    private EditText query;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.addView(Ui.header(this, "Drive", "Where to?"));

        ScrollView sv = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(14), dp(12), dp(14), dp(16));
        sv.addView(col);
        page.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
        page.addView(NavBar.bar(this, NavBar.DRIVE));

        // Search.
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        query = new EditText(this);
        query.setHint("Address, place or postcode");
        query.setSingleLine(true);
        query.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        query.setTextColor(Ui.TEXT);
        query.setHintTextColor(Ui.MUTED);
        query.setBackground(Ui.rounded(this, Ui.SURFACE2, 12));
        query.setPadding(dp(12), dp(12), dp(12), dp(12));
        Button go = Ui.button(this, "Search", Ui.PRIMARY);
        row.addView(query, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(-2, -2);
        glp.leftMargin = dp(8);
        row.addView(go, glp);
        col.addView(row);
        go.setOnClickListener(v -> search());
        query.setOnEditorActionListener((v, id, e) -> { search(); return true; });

        results = new LinearLayout(this);
        results.setOrientation(LinearLayout.VERTICAL);
        results.setPadding(0, dp(8), 0, 0);
        col.addView(results);

        // Saved places.
        TextView h = Ui.text(this, "SAVED PLACES", 12, Ui.MUTED, true);
        h.setLetterSpacing(0.12f);
        h.setPadding(dp(4), dp(18), 0, dp(6));
        col.addView(h);
        Button here = Ui.button(this, "★  Save where I am now", Ui.SECONDARY);
        here.setOnClickListener(v -> saveHere());
        col.addView(here);
        saved = new LinearLayout(this);
        saved.setOrientation(LinearLayout.VERTICAL);
        saved.setPadding(0, dp(8), 0, 0);
        col.addView(saved);
        TextView tip = Ui.text(this, "Tap a place to drive there. Long-press to rename or delete.\nOn the Map, long-press anywhere to drive there or save it.", 12, Ui.MUTED, false);
        tip.setPadding(dp(4), dp(10), dp(4), 0);
        col.addView(tip);

        setContentView(page);
    }

    @Override
    protected void onResume() {
        super.onResume();
        showSaved();
    }

    private void search() {
        String q = query.getText().toString().trim();
        if (q.isEmpty()) return;
        results.removeAllViews();
        results.addView(Ui.text(this, "Searching…", 14, Ui.MUTED, false));
        new Thread(() -> {
            try {
                List<Places.Place> found = Places.search(q);
                runOnUiThread(() -> showResults(found));
            } catch (Exception e) {
                runOnUiThread(() -> {
                    results.removeAllViews();
                    results.addView(Ui.text(this, "Couldn't search – check your connection.", 14, Ui.MUTED, false));
                });
            }
        }).start();
    }

    private void showResults(List<Places.Place> found) {
        results.removeAllViews();
        if (found.isEmpty()) {
            results.addView(Ui.text(this, "Nothing found. Try a postcode or a town name.", 14, Ui.MUTED, false));
            return;
        }
        for (Places.Place p : found) {
            LinearLayout card = Ui.card(this);
            TextView n = Ui.text(this, Places.shortName(p.name), 15, Ui.TEXT, true);
            TextView d = Ui.text(this, p.name, 12, Ui.MUTED, false);
            d.setMaxLines(2);
            card.addView(n);
            card.addView(d);
            LinearLayout btns = new LinearLayout(this);
            Button drive = Ui.rowButton(btns, "🚗 Drive", Ui.PRIMARY);
            Button save = Ui.rowButton(btns, "★ Save", Ui.SECONDARY);
            card.addView(btns);
            drive.setOnClickListener(v -> Places.go(this, Places.shortName(p.name), p.lat, p.lon, "drive"));
            save.setOnClickListener(v -> askName(Places.shortName(p.name), p.lat, p.lon));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = dp(8);
            results.addView(card, lp);
        }
    }

    private void showSaved() {
        saved.removeAllViews();
        List<Places.Place> list = Places.load(this);
        if (list.isEmpty()) {
            saved.addView(Ui.text(this, "No saved places yet – e.g. Home, Work, a favourite car park.", 14, Ui.MUTED, false));
            return;
        }
        for (int i = 0; i < list.size(); i++) {
            final int idx = i;
            Places.Place p = list.get(i);
            LinearLayout card = Ui.card(this);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setBackground(new android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(0x22FFFFFF), Ui.rounded(this, Ui.SURFACE, 16), null));
            TextView star = Ui.text(this, "★", 20, Ui.ACCENT, false);
            card.addView(star);
            LinearLayout txt = new LinearLayout(this);
            txt.setOrientation(LinearLayout.VERTICAL);
            txt.setPadding(dp(12), 0, 0, 0);
            txt.addView(Ui.text(this, p.name, 16, Ui.TEXT, true));
            txt.addView(Ui.text(this, Places.coords(p.lat, p.lon), 12, Ui.MUTED, false));
            card.addView(txt, new LinearLayout.LayoutParams(0, -2, 1));
            card.addView(Ui.text(this, "🚗", 20, Ui.TEXT, false));
            card.setOnClickListener(v -> Places.go(this, p.name, p.lat, p.lon, "drive"));
            card.setOnLongClickListener(v -> {
                String[] opts = {"Rename", "Walk there", "Cycle there", "Delete"};
                new AlertDialog.Builder(this).setTitle(p.name).setItems(opts, (d, w) -> {
                    if (w == 0) rename(idx);
                    else if (w == 1) Places.go(this, p.name, p.lat, p.lon, "walk");
                    else if (w == 2) Places.go(this, p.name, p.lat, p.lon, "bike");
                    else {
                        List<Places.Place> l = Places.load(this);
                        if (idx < l.size()) l.remove(idx);
                        Places.save(this, l);
                        showSaved();
                    }
                }).show();
                return true;
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = dp(8);
            saved.addView(card, lp);
        }
    }

    private void rename(int idx) {
        List<Places.Place> l = Places.load(this);
        if (idx >= l.size()) return;
        EditText e = new EditText(this);
        e.setText(l.get(idx).name);
        e.setSingleLine(true);
        new AlertDialog.Builder(this).setTitle("Rename").setView(e)
                .setPositiveButton("Save", (d, w) -> {
                    String n = e.getText().toString().trim();
                    if (!n.isEmpty()) { l.get(idx).name = n; Places.save(this, l); showSaved(); }
                })
                .setNegativeButton("Cancel", null).show();
    }

    private void askName(String suggested, double lat, double lon) {
        EditText e = new EditText(this);
        e.setText(suggested);
        e.setSingleLine(true);
        new AlertDialog.Builder(this).setTitle("Save place").setView(e)
                .setPositiveButton("Save", (d, w) -> {
                    String n = e.getText().toString().trim();
                    Places.add(this, n.isEmpty() ? suggested : n, lat, lon);
                    showSaved();
                    Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Cancel", null).show();
    }

    @SuppressWarnings("MissingPermission")
    private void saveHere() {
        if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION}, 8);
            return;
        }
        Toast.makeText(this, "Getting your location…", Toast.LENGTH_SHORT).show();
        try {
            LocationServices.getFusedLocationProviderClient(this).getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
                    .addOnSuccessListener(loc -> {
                        if (loc == null) { Toast.makeText(this, "Couldn't get your location", Toast.LENGTH_LONG).show(); return; }
                        askName("Home", loc.getLatitude(), loc.getLongitude());
                    });
        } catch (SecurityException ignored) { }
    }

    private int dp(int v) { return Ui.dp(this, v); }
}
