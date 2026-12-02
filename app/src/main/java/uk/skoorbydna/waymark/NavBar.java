package uk.skoorbydna.waymark;

import android.app.Activity;
import android.content.Intent;
import android.widget.TextView;
import android.widget.LinearLayout;

/** The bar of page buttons shown at the bottom of every screen. */
final class NavBar {
    static final String ROUTES = "Routes", MAP = "Map", PLAN = "Plan", DRIVE = "Drive", SETTINGS = "Settings";

    static LinearLayout bar(Activity a, String current) {
        LinearLayout row = new LinearLayout(a);
        row.setBackgroundColor(Ui.SURFACE);
        String[] icons = {"\u2630", "\u25CE", "\u270E", "\u27A4"}; // ☰ ◎ ✎ ➤
        String[] pages = {ROUTES, MAP, PLAN, DRIVE};
        for (int i = 0; i < pages.length; i++) {
            String page = pages[i];
            boolean on = page.equals(current);
            LinearLayout tab = new LinearLayout(a);
            tab.setOrientation(LinearLayout.VERTICAL);
            tab.setGravity(android.view.Gravity.CENTER);
            tab.setPadding(0, Ui.dp(a, 8), 0, Ui.dp(a, 8));
            TextView ic = Ui.text(a, icons[i], 18, on ? Ui.ACCENT : Ui.MUTED, false);
            ic.setGravity(android.view.Gravity.CENTER);
            TextView lb = Ui.text(a, page, 11, on ? Ui.ACCENT : Ui.MUTED, on);
            lb.setGravity(android.view.Gravity.CENTER);
            tab.addView(ic);
            tab.addView(lb);
            tab.setBackground(new android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(0x22FFFFFF), null, null));
            tab.setOnClickListener(v -> go(a, page));
            row.addView(tab, new LinearLayout.LayoutParams(0, -2, 1));
        }
        return row;
    }

    static void go(Activity a, String page) {
        Intent i;
        switch (page) {
            case MAP: i = new Intent(a, MapActivity.class).putExtra("plan", false); break;
            case PLAN: i = new Intent(a, MapActivity.class).putExtra("plan", true); break;
            case SETTINGS: i = new Intent(a, SettingsActivity.class); break;
            case DRIVE: i = new Intent(a, DriveActivity.class); break;
            default: i = new Intent(a, MainActivity.class);
        }
        i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        a.startActivity(i);
        a.overridePendingTransition(0, 0);
    }
}
