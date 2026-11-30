package uk.skoorbydna.waymark.watch;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.view.View;

import uk.skoorbydna.waymark.core.Fields;
import uk.skoorbydna.waymark.core.Navigator;
import uk.skoorbydna.waymark.core.Route;
import uk.skoorbydna.waymark.core.Stats;
import uk.skoorbydna.waymark.core.Track;
import uk.skoorbydna.waymark.core.Units;
import uk.skoorbydna.waymark.core.Turn;

/**
 * Draws the route as simple lines on black (no map tiles: nothing to download, very little to draw,
 * and black pixels cost nothing on the OLED screen). Track-up, redrawn only when a new fix arrives.
 */
public class NavView extends View {

    private static final int[] RADII = {40, 75, 150, 300, 600, 1200, 2500};
    private int zoom = 3;
    private boolean mapMode;
    private final Paint band = new Paint();

    /** With a map drawn underneath: transparent background, darker bands behind the text. */
    public void setMapMode(boolean on) {
        mapMode = on;
        setBackgroundColor(on ? Color.TRANSPARENT : Color.BLACK);
        invalidate();
    }

    /** Metres from the centre to the edge of the route circle at the current zoom. */
    public double radiusMetres() { return RADII[zoom]; }

    /** Where the user's arrow sits, as a fraction of the height. */
    public float centreY() { return mapMode ? 0.5f : 0.6f; }

    /** Direction the view is turned to (degrees), or 0 for north up. */
    public double viewHeading() {
        Navigator n = NavService.nav;
        Stats st0 = NavService.stats;
        double hdg = st0 != null && !Double.isNaN(st0.heading) ? st0.heading : n != null ? n.state().heading : Double.NaN;
        boolean rotate = getContext().getSharedPreferences("waymark", Context.MODE_PRIVATE).getBoolean("rotate", true);
        return Double.isNaN(hdg) || !rotate ? 0 : hdg;
    }

    private final Paint ahead = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint done = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint turnDot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint me = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint toRoute = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bigText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint smallText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final Path tri = new Path();
    private final Path path2 = new Path();
    private final Paint casing = new Paint(Paint.ANTI_ALIAS_FLAG);

    /** Adds one route segment to the path if any of it can be on screen. */
    private static void segment(Path p, double ax, double ay, double bx, double by, Navigator.State s,
                                float cx, float cy, double cos, double sin, double scale, double lim) {
        double dax = ax - s.x, day = ay - s.y, dbx = bx - s.x, dby = by - s.y;
        if (Math.max(dax, dbx) < -lim || Math.min(dax, dbx) > lim || Math.max(day, dby) < -lim || Math.min(day, dby) > lim) return;
        p.moveTo((float) (cx + (dax * cos - day * sin) * scale), (float) (cy - (dax * sin + day * cos) * scale));
        p.lineTo((float) (cx + (dbx * cos - dby * sin) * scale), (float) (cy - (dbx * sin + dby * cos) * scale));
    }

    public NavView(Context c) {
        super(c);
        float d = getResources().getDisplayMetrics().density;
        ahead.setColor(0xFFFF9A3C);
        ahead.setStyle(Paint.Style.STROKE);
        ahead.setStrokeWidth(5 * d);
        ahead.setStrokeCap(Paint.Cap.ROUND);
        ahead.setStrokeJoin(Paint.Join.ROUND);
        done.set(ahead);
        done.setColor(0xFF4A4A4A);
        done.setStrokeWidth(3 * d);
        turnDot.setColor(Color.WHITE);
        me.setColor(0xFF4FA3FF);
        toRoute.setColor(0xFFFF5252);
        toRoute.setStrokeWidth(3 * d);
        toRoute.setPathEffect(new android.graphics.DashPathEffect(new float[]{8 * d, 6 * d}, 0));
        bigText.setColor(Color.WHITE);
        bigText.setTextAlign(Paint.Align.CENTER);
        bigText.setTypeface(Typeface.DEFAULT_BOLD);
        smallText.setColor(0xFFBBBBBB);
        smallText.setTextAlign(Paint.Align.CENTER);
        setBackgroundColor(Color.BLACK);
    }

    // Pages (tap to move on): 0 route/map with info, 1 route/map clean (no bars), 2 data, 3 height profile.
    private int page;

    public void cycleZoom() {
        zoom = (zoom + 1) % RADII.length;
        invalidate();
    }

    /** Crown: +1 zooms in, -1 zooms out. */
    public void zoomBy(int dir) {
        zoom = Math.max(0, Math.min(RADII.length - 1, zoom - dir));
        invalidate();
    }

    public boolean showingStats() { return page == 2; }

    public boolean showingRoute() { return page <= 1; }

    /** Tap: route → stats → height profile → route. */
    public void toggleStats() {
        page = (page + 1) % (NavService.nav == null ? 3 : 4); // no height page when just recording
        invalidate();
    }

    private final Paint profLine = new Paint(Paint.ANTI_ALIAS_FLAG), profFill = new Paint(Paint.ANTI_ALIAS_FLAG),
            profMark = new Paint(Paint.ANTI_ALIAS_FLAG);

    private void drawProfile(Canvas c, Navigator.State s, Route r, int w, int h) {
        double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
        for (float e : r.ele) if (!Float.isNaN(e)) { lo = Math.min(lo, e); hi = Math.max(hi, e); }
        smallText.setTextSize(w * 0.065f);
        if (lo > hi) {
            c.drawText("No height data", w / 2f, h / 2f, smallText);
            return;
        }
        double range = Math.max(20, hi - lo);
        lo -= range * 0.1; hi += range * 0.1;
        float x0 = w * 0.12f, x1 = w * 0.88f, y0 = h * 0.36f, y1 = h * 0.70f;
        Path p = new Path();
        boolean first = true;
        int step = Math.max(1, r.cum.length / 200);
        float lastX = x0;
        for (int i = 0; i < r.cum.length; i += step) {
            if (Float.isNaN(r.ele[i])) continue;
            float x = (float) (x0 + r.cum[i] / r.length * (x1 - x0));
            float y = (float) (y1 - (r.ele[i] - lo) / (hi - lo) * (y1 - y0));
            if (first) { p.moveTo(x, y1); p.lineTo(x, y); first = false; } else p.lineTo(x, y);
            lastX = x;
        }
        Path area = new Path(p);
        area.lineTo(lastX, y1);
        area.close();
        profFill.setColor(0x55FF9A3C);
        c.drawPath(area, profFill);
        profLine.setColor(0xFFFF9A3C);
        profLine.setStyle(Paint.Style.STROKE);
        profLine.setStrokeWidth(w * 0.008f);
        c.drawPath(p, profLine);
        float mx = (float) (x0 + Math.max(0, Math.min(r.length, s.along)) / r.length * (x1 - x0));
        profMark.setColor(0xFF4FA3FF);
        profMark.setStrokeWidth(w * 0.008f);
        c.drawLine(mx, y0, mx, y1, profMark);
        int i = r.segmentAt(s.along);
        if (!Float.isNaN(r.ele[i])) {
            c.drawCircle(mx, (float) (y1 - (r.ele[i] - lo) / (hi - lo) * (y1 - y0)), w * 0.022f, profMark);
        }
        bigText.setColor(Color.WHITE);
        bigText.setTextSize(w * 0.085f);
        c.drawText("\u2191 " + Units.height(r.climbLeft(s.along)) + " left", w / 2f, h * 0.24f, bigText);
        smallText.setTextSize(w * 0.055f);
        c.drawText(Float.isNaN(r.ele[i]) ? "" : "Now " + Units.height(r.ele[i]), w / 2f, h * 0.31f, smallText);
        c.drawText(Units.height(lo + range * 0.1) + " – " + Units.height(hi - range * 0.1), w / 2f, h * 0.79f, smallText);
        c.drawText(Route.formatDistance(s.remaining) + " to go", w / 2f, h * 0.86f, smallText);
    }

    private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint value = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Paint grid = new Paint(Paint.ANTI_ALIAS_FLAG);

    /** Data page: a grid of 1–6 fields chosen in the phone's Settings. Numbers are as big as the cell allows. */
    private void drawStats(Canvas c, Navigator n, Navigator.State s, int w, int h) {
        Stats st = NavService.stats;
        long now = System.currentTimeMillis();
        android.content.SharedPreferences p = getContext().getSharedPreferences("waymark", Context.MODE_PRIVATE);
        int size = p.getInt("watchGrid", 4);
        String[] f = Fields.parse(p.getString("watchFields", ""), size, p.getString("mode", "walk"));
        label.setColor(0xFF8E9A93);
        label.setTextAlign(Paint.Align.CENTER);
        label.setLetterSpacing(0.08f);
        value.setTextAlign(Paint.Align.CENTER);
        value.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        grid.setColor(0xFF2A332E);
        grid.setStrokeWidth(Math.max(1, w * 0.004f));

        // Cells as {left, top, right, bottom} in fractions of the (round) screen, kept inside the circle.
        float[][] cells;
        switch (size) {
            case 1: cells = new float[][]{{.1f, .25f, .9f, .75f}}; break;
            case 2: cells = new float[][]{{.12f, .14f, .88f, .5f}, {.12f, .5f, .88f, .86f}}; break;
            case 3: cells = new float[][]{{.15f, .1f, .85f, .38f}, {.06f, .38f, .94f, .64f}, {.15f, .64f, .85f, .9f}}; break;
            case 4: cells = new float[][]{{.1f, .18f, .5f, .5f}, {.5f, .18f, .9f, .5f}, {.1f, .5f, .5f, .82f}, {.5f, .5f, .9f, .82f}}; break;
            default: cells = new float[][]{{.17f, .12f, .5f, .37f}, {.5f, .12f, .83f, .37f}, {.05f, .37f, .5f, .63f},
                    {.5f, .37f, .95f, .63f}, {.17f, .63f, .5f, .88f}, {.5f, .63f, .83f, .88f}};
        }
        for (int i = 0; i < cells.length && i < f.length; i++) {
            float l = cells[i][0] * w, t = cells[i][1] * h, r = cells[i][2] * w, b = cells[i][3] * h;
            float cw = r - l, ch = b - t;
            label.setTextSize(Math.min(ch * 0.17f, w * 0.05f));
            String v = Fields.value(f[i], n, st, now);
            // Fit the number to the cell: start big and shrink until it fits the width.
            float size0 = ch * 0.55f;
            value.setTextSize(size0);
            float tw = value.measureText(v);
            if (tw > cw * 0.94f) value.setTextSize(size0 * cw * 0.94f / tw);
            value.setColor("togo".equals(f[i]) || "nextturn".equals(f[i]) ? 0xFFFF9A3C : Color.WHITE);
            float mid = (l + r) / 2;
            c.drawText(Fields.label(f[i]), mid, t + ch * 0.3f, label);
            c.drawText(v, mid, t + ch * 0.3f + value.getTextSize() * 0.95f, value);
        }
        // Thin dividers.
        if (size == 2) c.drawLine(.12f * w, .5f * h, .88f * w, .5f * h, grid);
        if (size == 3) { c.drawLine(.08f * w, .38f * h, .92f * w, .38f * h, grid); c.drawLine(.08f * w, .64f * h, .92f * w, .64f * h, grid); }
        if (size == 4) { c.drawLine(.08f * w, .5f * h, .92f * w, .5f * h, grid); c.drawLine(.5f * w, .18f * h, .5f * w, .82f * h, grid); }
        if (size == 6) {
            c.drawLine(.1f * w, .37f * h, .9f * w, .37f * h, grid);
            c.drawLine(.1f * w, .63f * h, .9f * w, .63f * h, grid);
            c.drawLine(.5f * w, .12f * h, .5f * w, .88f * h, grid);
        }
    }


    private final Path trackPath = new Path();
    private final Paint actual = new Paint(Paint.ANTI_ALIAS_FLAG);
    {
        actual.setColor(0xFFFF3DCB);
        actual.setStyle(Paint.Style.STROKE);
        actual.setStrokeWidth(2.2f * getResources().getDisplayMetrics().density);
        actual.setStrokeJoin(Paint.Join.ROUND);
        actual.setStrokeCap(Paint.Cap.ROUND);
    }

    /** Recording without a route: the path walked so far, and where you are. */
    private void drawRecording(Canvas c, int w, int h) {
        if (mapMode && page >= 2) c.drawColor(Color.BLACK);
        if (page == 2) {
            drawStats(c, null, null, w, h);
            return;
        }
        Track t = NavService.track;
        Stats st = NavService.stats;
        if (!NavService.hasFix || t == null || t.size() == 0) {
            bigText.setColor(Color.WHITE);
            c.drawText("Waiting for GPS…", w / 2f, h * 0.45f, bigText);
            c.drawText("Recording starts with the first fix", w / 2f, h * 0.58f, smallText);
            return;
        }
        float cx = w / 2f, cy = h * centreY();
        double scale = (w * 0.45) / RADII[zoom];
        double hd = Math.toRadians(viewHeading());
        double cos = Math.cos(hd), sin = Math.sin(hd);
        double[] me0 = t.project(NavService.lastLat, NavService.lastLon);
        trackPath.reset();
        int n = t.size();
        for (int i = 0; i < n; i++) {
            double dx = t.x(i) - me0[0], dy = t.y(i) - me0[1];
            float sx = (float) (cx + (dx * cos - dy * sin) * scale), sy = (float) (cy - (dx * sin + dy * cos) * scale);
            if (i == 0) trackPath.moveTo(sx, sy); else trackPath.lineTo(sx, sy);
        }
        if (mapMode) {
            casing.set(ahead);
            casing.setColor(0xCC000000);
            casing.setStrokeWidth(ahead.getStrokeWidth() * 1.8f);
            c.drawPath(trackPath, casing);
        }
        c.drawPath(trackPath, actual);
        float a = w * 0.045f;
        tri.reset();
        tri.moveTo(cx, cy - a * 1.4f);
        tri.lineTo(cx + a, cy + a);
        tri.lineTo(cx, cy + a * 0.4f);
        tri.lineTo(cx - a, cy + a);
        tri.close();
        c.drawPath(tri, me);
        if (page == 1) return; // clean map
        if (mapMode) {
            band.setColor(0xB0000000);
            c.drawRect(0, 0, w, h * 0.31f, band);
            c.drawRect(0, h * 0.8f, w, h, band);
        }
        bigText.setColor(st.isPaused() ? 0xFFFFC94D : Color.WHITE);
        c.drawText(st.isPaused() ? "Paused" : Route.formatDistance(st.distance), cx, h * 0.20f, bigText);
        c.drawText((st.isPaused() ? "\u23F8 " : "\u25CF REC  ") + Units.duration(st.elapsed(System.currentTimeMillis())), cx, h * 0.28f, smallText);
        smallText.setTextSize(w * 0.05f);
        c.drawText("\u25BE map · GPS " + NavService.currentInterval / 1000 + "s", cx, h * 0.93f, smallText);
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        bigText.setTextSize(w * 0.11f);
        smallText.setTextSize(w * 0.065f);
        Navigator n = NavService.nav;
        if (!NavService.active) {
            c.drawText("Not navigating", w / 2f, h / 2f, smallText);
            return;
        }
        if (n == null) {
            drawRecording(c, w, h);
            return;
        }
        Navigator.State s = n.state();
        Route r = n.route;
        if (mapMode && page >= 2) c.drawColor(Color.BLACK); // data pages stay plain
        if (page == 2) {
            drawStats(c, n, s, w, h);
            return;
        }
        if (page == 3) {
            drawProfile(c, s, r, w, h);
            return;
        }
        if (!s.hasFix) {
            c.drawText("Waiting for GPS…", w / 2f, h * 0.45f, bigText);
            c.drawText("Stand still in the open", w / 2f, h * 0.58f, smallText);
            c.drawText(r.name, w / 2f, h * 0.70f, smallText);
            return;
        }

        float cx = w / 2f, cy = h * centreY();
        double radius = RADII[zoom];
        double scale = (w * 0.45) / radius;
        double hd = Math.toRadians(viewHeading());
        double cos = Math.cos(hd), sin = Math.sin(hd);
        double lim = radius * 2.2;

        // Route: walked part grey, the rest orange. Only points near us are drawn.
        // Drawn segment by segment, so long straight legs that cross the screen (with both ends
        // off-screen) still show.
        path.reset();
        path2.reset();
        int si = r.segmentAt(s.along);
        double[] here = r.pointAt(s.along);
        for (int i = 0; i + 1 < r.x.length; i++) {
            if (i < si) segment(path, r.x[i], r.y[i], r.x[i + 1], r.y[i + 1], s, cx, cy, cos, sin, scale, lim);
            else if (i > si) segment(path2, r.x[i], r.y[i], r.x[i + 1], r.y[i + 1], s, cx, cy, cos, sin, scale, lim);
            else {
                segment(path, r.x[i], r.y[i], here[0], here[1], s, cx, cy, cos, sin, scale, lim);
                segment(path2, here[0], here[1], r.x[i + 1], r.y[i + 1], s, cx, cy, cos, sin, scale, lim);
            }
        }
        if (mapMode) {
            // A dark edge under the orange line so it stands out on the map.
            casing.set(ahead);
            casing.setColor(0xCC000000);
            casing.setStrokeWidth(ahead.getStrokeWidth() * 1.8f);
            c.drawPath(path, casing);
            c.drawPath(path2, casing);
        }
        // The whole route stays orange; the path you've actually taken goes on top as a thin magenta line.
        c.drawPath(path, ahead);
        c.drawPath(path2, ahead);
        Track tk = NavService.track;
        if (tk != null && tk.size() > 1) {
            trackPath.reset();
            int tn = tk.size();
            for (int i = 0; i < tn; i++) {
                double dx = r.projX(tk.lat(i), tk.lon(i)) - s.x, dy = r.projY(tk.lat(i), tk.lon(i)) - s.y;
                float sx = (float) (cx + (dx * cos - dy * sin) * scale), sy = (float) (cy - (dx * sin + dy * cos) * scale);
                if (i == 0) trackPath.moveTo(sx, sy); else trackPath.lineTo(sx, sy);
            }
            c.drawPath(trackPath, actual);
        }

        // Upcoming turns.
        float dotR = getResources().getDisplayMetrics().density * 4;
        for (Turn t : r.turns) {
            if (t.at < s.along) continue;
            double dx = r.x[t.index] - s.x, dy = r.y[t.index] - s.y;
            if (Math.abs(dx) > lim || Math.abs(dy) > lim) continue;
            c.drawCircle((float) (cx + (dx * cos - dy * sin) * scale), (float) (cy - (dx * sin + dy * cos) * scale), dotR, turnDot);
        }

        // Dashed line back to the route when off it.
        if (s.offRoute) {
            double dx = s.nearX - s.x, dy = s.nearY - s.y;
            double dist = Math.hypot(dx, dy);
            double k = dist * scale > w * 0.4 ? (w * 0.4) / (dist * scale) : 1;
            c.drawLine(cx, cy, (float) (cx + (dx * cos - dy * sin) * scale * k),
                    (float) (cy - (dx * sin + dy * cos) * scale * k), toRoute);
        }

        // Me: an arrow pointing up (direction of travel).
        float a = w * 0.045f;
        tri.reset();
        tri.moveTo(cx, cy - a * 1.4f);
        tri.lineTo(cx + a, cy + a);
        tri.lineTo(cx, cy + a * 0.4f);
        tri.lineTo(cx - a, cy + a);
        tri.close();
        c.drawPath(tri, me);

        if (page == 1) return; // clean map: no bars or text
        if (mapMode) {
            band.setColor(0xB0000000);
            c.drawRect(0, 0, w, h * 0.31f, band);
            c.drawRect(0, h * 0.8f, w, h, band);
        }
        if (NavService.stats != null && NavService.stats.isPaused()) {
            bigText.setColor(0xFFFFC94D);
            c.drawText("Paused", cx, h * 0.20f, bigText);
            c.drawText(NavService.stats.paused ? "long-press › Resume" : "auto-paused", cx, h * 0.28f, smallText);
            c.drawText(Route.formatDistance(s.remaining) + " to go", cx, h * 0.86f, smallText);
            return;
        }
        // Text.
        String top, sub;
        if (s.arrived) {
            top = "Arrived";
            sub = Route.formatDistance(r.length);
            bigText.setColor(0xFF81C784);
        } else if (s.offRoute) {
            top = "Off route";
            sub = Route.formatDistance(s.crossTrack) + " away";
            bigText.setColor(0xFFFF5252);
        } else if (s.nextTurn != null) {
            top = s.nextTurn.arrow() + " " + Route.formatDistance(Math.max(0, s.toNextTurn));
            sub = s.nextTurn.describe();
            bigText.setColor(Color.WHITE);
        } else {
            top = "↑ " + Route.formatDistance(s.remaining);
            sub = "to the finish";
            bigText.setColor(Color.WHITE);
        }
        c.drawText(top, cx, h * 0.20f, bigText);
        c.drawText(sub, cx, h * 0.28f, smallText);
        c.drawText(Route.formatDistance(s.remaining) + " to go", cx, h * 0.86f, smallText);
        smallText.setTextSize(w * 0.05f);
        c.drawText("\u25BE map · GPS " + NavService.currentInterval / 1000 + "s", cx, h * 0.93f, smallText);
    }
}
