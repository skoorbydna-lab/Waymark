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
import uk.skoorbydna.waymark.core.Units;

public class MainActivity extends Activity {

    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(Ui.capFont(base));
    }


    private static final int PICK_GPX = 1;
    private LinearLayout list;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        int pad = dp(14);
        ScrollView sv = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, dp(12), pad, pad);
        sv.addView(root);

        LinearLayout actions = new LinearLayout(this);
        Button imp = Ui.rowButton(actions, "Import GPX", Ui.SECONDARY);
        Button plan = Ui.rowButton(actions, "Plan a route", Ui.PRIMARY);
        Button rec = Ui.rowButton(actions, "\u25CF Record", Ui.DANGER);
        rec.setOnClickListener(v -> startActivity(new Intent(this, MapActivity.class).putExtra("plan", false).putExtra("record", true)));
        imp.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(i, PICK_GPX);
        });
        plan.setOnClickListener(v -> NavBar.go(this, NavBar.PLAN));
        root.addView(actions);

        TextView tip = Ui.text(this, "From Outdooractive: open a route › Share › GPX file, then choose Waymark. Long-press a route to delete it.", 12, Ui.MUTED, false);
        tip.setPadding(dp(4), dp(6), dp(4), dp(14));
        root.addView(tip);

        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        root.addView(list);

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.addView(Ui.brandHeader(this, "Walk · Run · Ride"));
        page.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
        page.addView(NavBar.bar(this, NavBar.ROUTES));
        setContentView(page);
        handleIntent(getIntent());

        String crash = WaymarkApp.takeCrash(this);
        if (crash != null) {
            new AlertDialog.Builder(this)
                    .setTitle("Waymark crashed last time")
                    .setMessage("Copy the details and paste them to Claude so it can be fixed.")
                    .setPositiveButton("Copy details", (d, w) -> {
                        android.content.ClipboardManager cm = getSystemService(android.content.ClipboardManager.class);
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("Waymark crash", crash));
                        Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show();
                    })
                    .setNegativeButton("Close", null)
                    .show();
        }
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
        if (NavService.active) {
            Button back = Ui.button(this, running != null ? "\u25CF  Navigating – tap to return" : "\u25CF  Recording – tap to return", Ui.PRIMARY);
            back.setOnClickListener(v -> {
                if (running != null) startActivity(new Intent(this, RouteActivity.class).putExtra("id", running));
                else NavBar.go(this, NavBar.MAP);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = dp(10);
            list.addView(back, lp);
        }
        // Tabs: planned / imported routes, and recorded tracks.
        LinearLayout tabs = new LinearLayout(this);
        java.util.Set<String> rec = RouteStore.recordedIds(this);
        List<String> all = RouteStore.ids(this);
        int nRec = 0;
        for (String i : all) if (rec.contains(i)) nRec++;
        Button t0 = Ui.rowButton(tabs, "Routes (" + (all.size() - nRec) + ")", listTab == 0 ? Ui.PRIMARY : Ui.SECONDARY);
        Button t1 = Ui.rowButton(tabs, "Recorded (" + nRec + ")", listTab == 1 ? Ui.PRIMARY : Ui.SECONDARY);
        t0.setOnClickListener(v -> { listTab = 0; refresh(); });
        t1.setOnClickListener(v -> { listTab = 1; refresh(); });
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-1, -2);
        tlp.bottomMargin = dp(8);
        list.addView(tabs, tlp);
        List<String> ids = new java.util.ArrayList<>();
        for (String i : all) if (rec.contains(i) == (listTab == 1)) ids.add(i);
        if (ids.isEmpty()) {
            TextView t = Ui.text(this, listTab == 1 ? "No recordings yet.\nTap \u25CF Record, or follow a route – tracks are saved here when you stop."
                    : "No routes yet.\nImport a GPX file or plan one on the map.", 15, Ui.MUTED, false);
            t.setPadding(0, dp(40), 0, 0);
            t.setGravity(Gravity.CENTER);
            list.addView(t);
            return;
        }
        for (String id : ids) {
            Route r;
            try { r = RouteStore.load(this, id); } catch (Exception e) { continue; }
            LinearLayout row = Ui.card(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackground(new android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(0x22FFFFFF), Ui.rounded(this, Ui.SURFACE, 16), null));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = dp(8);

            RouteThumb thumb = new RouteThumb(this, r);
            row.addView(thumb, new LinearLayout.LayoutParams(dp(56), dp(56)));
            LinearLayout txt = new LinearLayout(this);
            txt.setOrientation(LinearLayout.VERTICAL);
            txt.setPadding(dp(14), 0, 0, 0);
            TextView n = Ui.text(this, r.name, 16, Ui.TEXT, true);
            n.setSingleLine(true);
            n.setEllipsize(android.text.TextUtils.TruncateAt.END);
            TextView d = Ui.text(this, Route.formatDistance(r.length) + "   \u2191 " + Units.height(r.ascent)
                    + "   \u2193 " + Units.height(r.descent), 13, Ui.MUTED, false);
            txt.addView(n);
            txt.addView(d);
            row.addView(txt, new LinearLayout.LayoutParams(0, -2, 1));
            TextView chev = Ui.text(this, "\u203A", 26, Ui.MUTED, false);
            row.addView(chev);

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

    private static int listTab;

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    static View spacer(Activity a, int h) {
        View v = new View(a);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, h));
        return v;
    }
}
