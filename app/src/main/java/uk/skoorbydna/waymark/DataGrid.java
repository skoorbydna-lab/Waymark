package uk.skoorbydna.waymark;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.widget.LinearLayout;
import android.widget.TextView;

import uk.skoorbydna.waymark.core.Fields;
import uk.skoorbydna.waymark.core.Navigator;
import uk.skoorbydna.waymark.core.Stats;

/** The phone's grid of live numbers (1–6 fields). Tap it to choose how many and which. */
final class DataGrid {
    private final Activity a;
    private final LinearLayout box;
    private final SharedPreferences prefs;
    private TextView[] values = new TextView[0];
    private String[] fields = new String[0];
    private String key = "";

    DataGrid(Activity a, LinearLayout box) {
        this.a = a;
        this.box = box;
        this.prefs = a.getSharedPreferences("waymark", Activity.MODE_PRIVATE);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setOnClickListener(v -> { if (fixed == null) edit(); });
    }

    private String[] fixed;

    /** Use these fields instead of the chosen ones (e.g. driving), or null to go back. */
    void setFixed(String[] f) {
        fixed = f;
        build();
    }

    void build() {
        int size = fixed != null ? fixed.length : prefs.getInt("phoneGrid", 6);
        String mode = prefs.getString("mode", "walk");
        String[] f = fixed != null ? fixed : Fields.parse(prefs.getString("phoneFields", ""), size, mode);
        String k = size + ":" + Fields.join(f);
        if (k.equals(key)) return;
        key = k;
        box.removeAllViews();
        int perRow = size <= 3 ? size : size == 4 ? 2 : 3;
        float sp = size == 1 ? 40 : size == 2 ? 32 : size == 3 ? 26 : size == 4 ? 28 : 22;
        fields = f;
        values = new TextView[f.length];
        LinearLayout row = null;
        for (int i = 0; i < f.length; i++) {
            if (i % perRow == 0) { row = new LinearLayout(a); box.addView(row); }
            values[i] = Ui.stat(row, Fields.label(f[i]));
            values[i].setTextSize(sp);
            if ("togo".equals(f[i]) || "nextturn".equals(f[i])) values[i].setTextColor(Ui.ACCENT);
            ((android.view.View) values[i].getParent()).setOnClickListener(v -> { if (fixed == null) edit(); });
        }
    }

    /** n may be null when recording without a route. */
    void update(Navigator n, Stats st) {
        if (st == null) return;
        long now = System.currentTimeMillis();
        for (int i = 0; i < values.length; i++) values[i].setText(Fields.value(fields[i], n, st, now));
    }

    /** Quick editor: number of fields, then each field. */
    void edit() {
        int size = prefs.getInt("phoneGrid", 6);
        String mode = prefs.getString("mode", "walk");
        String[] f = Fields.parse(prefs.getString("phoneFields", ""), size, mode);
        String[] items = new String[f.length + 1];
        items[0] = "Number of fields: " + size;
        for (int i = 0; i < f.length; i++) items[i + 1] = "Field " + (i + 1) + ":  " + Fields.name(f[i]);
        new AlertDialog.Builder(a)
                .setTitle("Data panel")
                .setItems(items, (d, w) -> {
                    if (w == 0) {
                        String[] opts = new String[Fields.SIZES.length];
                        int cur = 0;
                        for (int i = 0; i < opts.length; i++) {
                            opts[i] = Fields.SIZES[i] + (Fields.SIZES[i] == 1 ? " field" : " fields");
                            if (Fields.SIZES[i] == size) cur = i;
                        }
                        new AlertDialog.Builder(a).setTitle("Number of fields")
                                .setSingleChoiceItems(opts, cur, (d2, w2) -> {
                                    int sz = Fields.SIZES[w2];
                                    String[] nf = Fields.parse(prefs.getString("phoneFields", ""), sz, mode);
                                    prefs.edit().putInt("phoneGrid", sz).putString("phoneFields", Fields.join(nf)).apply();
                                    d2.dismiss();
                                    build();
                                    edit();
                                }).show();
                    } else {
                        int slot = w - 1;
                        int cur = 0;
                        for (int i = 0; i < Fields.IDS.length; i++) if (Fields.IDS[i].equals(f[slot])) cur = i;
                        new AlertDialog.Builder(a).setTitle("Field " + w)
                                .setSingleChoiceItems(Fields.NAMES, cur, (d2, w2) -> {
                                    f[slot] = Fields.IDS[w2];
                                    prefs.edit().putString("phoneFields", Fields.join(f)).apply();
                                    d2.dismiss();
                                    build();
                                    edit();
                                }).show();
                    }
                })
                .setNegativeButton("Done", null)
                .show();
    }
}
