package uk.skoorbydna.waymark;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Dark theme colours and the few building blocks every screen uses. */
final class Ui {
    static final int BG = 0xFF0F1412, SURFACE = 0xFF1A211D, SURFACE2 = 0xFF26302A, LINE = 0xFF33403A;
    static final int TEXT = 0xFFECF1EE, MUTED = 0xFF9AA8A0, ACCENT = 0xFFFF9A3C, ON_ACCENT = 0xFF1A1206;
    static final int GREEN = 0xFF4CC38A, RED = 0xFFFF5F57, BLUE = 0xFF4FA3FF;

    static final int PRIMARY = 0, SECONDARY = 1, DANGER = 2, GHOST = 3;

    /**
     * Caps the phone's text-size setting at 115% inside the app. With a large system font the buttons
     * otherwise wrap onto 2–3 lines and the layout breaks. Used by every screen's attachBaseContext.
     */
    static Context capFont(Context c) {
        android.content.res.Configuration cfg = new android.content.res.Configuration(c.getResources().getConfiguration());
        if (cfg.fontScale <= 1.15f) return c;
        cfg.fontScale = 1.15f;
        return c.createConfigurationContext(cfg);
    }

    static int dp(Context c, float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    static GradientDrawable rounded(Context c, int color, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(c, radiusDp));
        return d;
    }

    static Button button(Context c, String text, int style) {
        Button b = new Button(c);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(14);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setStateListAnimator(null);
        b.setMinHeight(dp(c, 44));
        b.setMinimumHeight(dp(c, 44));
        b.setPadding(dp(c, 8), 0, dp(c, 8), 0);
        b.setSingleLine(true);
        b.setEllipsize(android.text.TextUtils.TruncateAt.END);
        int bg = style == PRIMARY ? ACCENT : style == DANGER ? RED : style == GHOST ? 0x00000000 : SURFACE2;
        b.setTextColor(style == PRIMARY || style == DANGER ? ON_ACCENT : style == GHOST ? ACCENT : TEXT);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), rounded(c, bg, 12), rounded(c, 0xFFFFFFFF, 12)));
        return b;
    }

    /** Adds a button to a row, sharing the width equally. */
    static Button rowButton(LinearLayout row, String text, int style) {
        Context c = row.getContext();
        Button b = button(c, text, style);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
        int m = dp(c, 3);
        lp.setMargins(m, m, m, m);
        row.addView(b, lp);
        return b;
    }

    static TextView text(Context c, String s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return t;
    }

    static LinearLayout card(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackground(rounded(c, SURFACE, 16));
        int p = dp(c, 14);
        l.setPadding(p, p, p, p);
        return l;
    }

    /** Screen title bar. */
    static View header(Activity a, String title, String subtitle) {
        LinearLayout h = new LinearLayout(a);
        h.setOrientation(LinearLayout.VERTICAL);
        h.setBackgroundColor(BG);
        h.setPadding(dp(a, 18), dp(a, 14), dp(a, 18), dp(a, 10));
        TextView t = text(a, title, 22, TEXT, true);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        h.addView(t);
        if (subtitle != null) h.addView(text(a, subtitle, 13, MUTED, false));
        return h;
    }

    /** A stat tile: small label above a big value. Returns the value view. */
    static TextView stat(LinearLayout row, String label) {
        Context c = row.getContext();
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setBackground(rounded(c, SURFACE2, 12));
        box.setPadding(dp(c, 6), dp(c, 6), dp(c, 6), dp(c, 6));
        TextView l = text(c, label.toUpperCase(java.util.Locale.UK), 10, MUTED, true);
        l.setLetterSpacing(0.08f);
        TextView v = text(c, "–", 18, TEXT, true);
        v.setSingleLine(true);
        box.addView(l);
        box.addView(v);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
        int m = dp(c, 3);
        lp.setMargins(m, m, m, m);
        row.addView(box, lp);
        return v;
    }
}
