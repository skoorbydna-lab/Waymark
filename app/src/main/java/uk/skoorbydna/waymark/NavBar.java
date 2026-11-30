package uk.skoorbydna.waymark;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.widget.Button;
import android.widget.LinearLayout;

/** The bar of page buttons shown at the bottom of every screen. */
final class NavBar {
    static final String ROUTES = "Routes", MAP = "Map", PLAN = "Plan", SETTINGS = "Settings";

    static LinearLayout bar(Activity a, String current) {
        LinearLayout row = new LinearLayout(a);
        row.setBackgroundColor(0xFF2E5E3A);
        for (String page : new String[]{ROUTES, MAP, PLAN, SETTINGS}) {
            Button b = new Button(a);
            b.setText(page);
            b.setAllCaps(false);
            b.setBackgroundColor(page.equals(current) ? 0xFF1E4228 : 0xFF2E5E3A);
            b.setTextColor(page.equals(current) ? 0xFFFFB74D : 0xFFFFFFFF);
            b.setTypeface(page.equals(current) ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            b.setOnClickListener(v -> go(a, page));
            row.addView(b, new LinearLayout.LayoutParams(0, -2, 1));
        }
        return row;
    }

    static void go(Activity a, String page) {
        Intent i;
        switch (page) {
            case MAP: i = new Intent(a, MapActivity.class).putExtra("plan", false); break;
            case PLAN: i = new Intent(a, MapActivity.class).putExtra("plan", true); break;
            case SETTINGS: i = new Intent(a, SettingsActivity.class); break;
            default: i = new Intent(a, MainActivity.class);
        }
        i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        a.startActivity(i);
        a.overridePendingTransition(0, 0);
    }
}
