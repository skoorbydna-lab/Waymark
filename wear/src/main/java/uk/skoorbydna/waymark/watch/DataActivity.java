package uk.skoorbydna.waymark.watch;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import uk.skoorbydna.waymark.core.Fields;

/** Choose how many numbers the watch data screen shows, and which. */
public class DataActivity extends Activity {

    private SharedPreferences prefs;
    private LinearLayout list;
    private ScrollView sv;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("waymark", MODE_PRIVATE);
        int side = (int) (getResources().getDisplayMetrics().widthPixels * 0.12);
        sv = new ScrollView(this);
        sv.setBackgroundColor(Color.BLACK);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(side, dp(28), side, dp(40));
        sv.addView(list);
        setContentView(sv);
        build();
    }

    private void build() {
        list.removeAllViews();
        TextView t = new TextView(this);
        t.setText("Data screen");
        t.setTextSize(17);
        t.setTextColor(0xFFFF9A3C);
        t.setGravity(Gravity.CENTER);
        list.addView(t);

        int size = prefs.getInt("watchGrid", 4);
        String mode = prefs.getString("mode", "walk");
        String[] f = Fields.parse(prefs.getString("watchFields", ""), size, mode);

        TextView h = new TextView(this);
        h.setText("How many");
        h.setTextSize(12);
        h.setTextColor(0xFF9AA8A0);
        h.setGravity(Gravity.CENTER);
        h.setPadding(0, dp(6), 0, dp(2));
        list.addView(h);
        LinearLayout sizes = new LinearLayout(this);
        for (int sz : Fields.SIZES) {
            Button sb = button(String.valueOf(sz), sz == size ? 0xFFFF9A3C : 0xFF26302A);
            sb.setTextColor(sz == size ? 0xFF1A1206 : Color.WHITE);
            sb.setOnClickListener(v -> {
                String[] cur = Fields.parse(prefs.getString("watchFields", ""), sz, mode);
                prefs.edit().putInt("watchGrid", sz).putString("watchFields", Fields.join(cur)).apply();
                build();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(40), 1);
            lp.setMargins(dp(2), 0, dp(2), 0);
            sizes.addView(sb, lp);
        }
        list.addView(sizes);

        for (int i = 0; i < f.length; i++) {
            final int slot = i;
            Button fb = button((i + 1) + ".  " + Fields.name(f[i]), 0xFF1A211D);
            fb.setOnClickListener(v -> new AlertDialog.Builder(this)
                    .setTitle("Field " + (slot + 1))
                    .setItems(Fields.NAMES, (d, w) -> {
                        f[slot] = Fields.IDS[w];
                        prefs.edit().putString("watchFields", Fields.join(f)).apply();
                        build();
                    })
                    .show());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = dp(6);
            list.addView(fb, lp);
        }
        TextView note = new TextView(this);
        note.setText("Also changeable in the phone's Settings.");
        note.setTextSize(11);
        note.setTextColor(0xFF9AA8A0);
        note.setGravity(Gravity.CENTER);
        note.setPadding(0, dp(8), 0, 0);
        list.addView(note);
        sv.requestFocus();
    }

    private Button button(String s, int bg) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(13);
        b.setTextColor(Color.WHITE);
        GradientDrawable d = new GradientDrawable();
        d.setColor(bg);
        d.setCornerRadius(dp(20));
        b.setBackground(d);
        b.setPadding(dp(8), dp(6), dp(8), dp(6));
        return b;
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
