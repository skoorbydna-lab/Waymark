package uk.skoorbydna.waymark;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

import uk.skoorbydna.waymark.core.Route;

public class MainActivity extends Activity {

    private static final int PICK_GPX = 1;
    private LinearLayout list;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        int pad = dp(16);
        ScrollView sv = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);
        sv.addView(root);

        LinearLayout top = new LinearLayout(this);
        Button mapBtn = new Button(this);
        mapBtn.setText("Map");
        mapBtn.setOnClickListener(v -> startActivity(new Intent(this, MapActivity.class)));
        Button planBtn = new Button(this);
        planBtn.setText("Plan a route");
        planBtn.setOnClickListener(v -> startActivity(new Intent(this, MapActivity.class).putExtra("plan", true)));
        top.addView(mapBtn, new LinearLayout.LayoutParams(0, -2, 1));
        top.addView(planBtn, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(top);

        Button imp = new Button(this);
        imp.setText("Import GPX file");
        imp.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(i, PICK_GPX);
        });
        root.addView(imp);

        TextView tip = new TextView(this);
        tip.setText("Tip: in Outdooractive open a route, choose Share › GPX file (or download the GPX), then open it with Waymark. Or tap Plan a route and tap points on the map – the route follows paths.\nLong-press a route to delete it.");
        tip.setTextSize(13);
        tip.setTextColor(Color.GRAY);
        tip.setPadding(0, dp(8), 0, dp(16));
        root.addView(tip);

        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        root.addView(list);

        setContentView(sv);
        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    @SuppressWarnings("deprecation")
    private void handleIntent(Intent in) {
        if (in == null) return;
        Uri uri = null;
        if (Intent.ACTION_VIEW.equals(in.getAction())) uri = in.getData();
        else if (Intent.ACTION_SEND.equals(in.getAction())) uri = in.getParcelableExtra(Intent.EXTRA_STREAM);
        if (uri != null) {
            in.setAction(null);
            importUri(uri);
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == PICK_GPX && res == RESULT_OK && data != null && data.getData() != null) importUri(data.getData());
    }

    private void importUri(Uri uri) {
        Toast.makeText(this, "Importing…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                String id = RouteStore.importGpx(this, uri);
                runOnUiThread(() -> {
                    refresh();
                    startActivity(new Intent(this, RouteActivity.class).putExtra("id", id));
                });
            } catch (Exception e) {
                runOnUiThread(() -> new AlertDialog.Builder(this)
                        .setTitle("Couldn't import")
                        .setMessage(e.getMessage() == null ? e.toString() : e.getMessage())
                        .setPositiveButton("OK", null).show());
            }
        }).start();
    }

    private void refresh() {
        list.removeAllViews();
        final String running = NavService.running;
        if (running != null) {
            Button back = new Button(this);
            back.setText("● Navigating – tap to return");
            back.setOnClickListener(v -> startActivity(new Intent(this, RouteActivity.class).putExtra("id", running)));
            list.addView(back);
        }
        List<String> ids = RouteStore.ids(this);
        if (ids.isEmpty()) {
            TextView t = new TextView(this);
            t.setText("No routes yet.");
            t.setPadding(0, dp(24), 0, 0);
            t.setGravity(Gravity.CENTER);
            list.addView(t);
            return;
        }
        for (String id : ids) {
            Route r;
            try { r = RouteStore.load(this, id); } catch (Exception e) { continue; }
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(dp(12), dp(12), dp(12), dp(12));
            row.setBackgroundColor(0xFFF1F4EE);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = dp(8);
            TextView n = new TextView(this);
            n.setText(r.name);
            n.setTextSize(17);
            n.setTypeface(Typeface.DEFAULT_BOLD);
            n.setTextColor(0xFF1B2A1B);
            TextView d = new TextView(this);
            d.setText(Route.formatDistance(r.length) + "  ·  ↑ " + Math.round(r.ascent) + " m");
            d.setTextColor(0xFF555555);
            row.addView(n);
            row.addView(d);
            row.setOnClickListener(v -> startActivity(new Intent(this, RouteActivity.class).putExtra("id", id)));
            row.setOnLongClickListener(v -> {
                new AlertDialog.Builder(this)
                        .setTitle("Delete " + r.name + "?")
                        .setMessage("It's removed from the phone and the watch.")
                        .setPositiveButton("Delete", (dlg, w) -> { RouteStore.delete(this, id); refresh(); })
                        .setNegativeButton("Cancel", null).show();
                return true;
            });
            list.addView(row, lp);
        }
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    static View spacer(Activity a, int h) {
        View v = new View(a);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, h));
        return v;
    }
}
