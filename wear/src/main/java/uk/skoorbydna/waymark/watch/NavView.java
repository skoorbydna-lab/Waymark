package uk.skoorbydna.waymark.watch;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.view.View;

import uk.skoorbydna.waymark.core.Navigator;
import uk.skoorbydna.waymark.core.Route;
import uk.skoorbydna.waymark.core.Stats;
import uk.skoorbydna.waymark.core.Units;
import uk.skoorbydna.waymark.core.Turn;

/**
 * Draws the route as simple lines on black (no map tiles: nothing to download, very little to draw,
 * and black pixels cost nothing on the OLED screen). Track-up, redrawn only when a new fix arrives.
 */
public class NavView extends View {

    private static final int[] RADII = {150, 300, 600, 1200};
    private int zoom = 1;

    private final Paint ahead = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint done = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint turnDot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint me = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint toRoute = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bigText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint smallText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final Path tri = new Path();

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

    private int page; // 0 route, 1 stats, 2 height profile

    public void cycleZoom() {
        zoom = (zoom + 1) % RADII.length;
        invalidate();
    }

    /** Crown: +1 zooms in, -1 zooms out. */
    public void zoomBy(int dir) {
        zoom = Math.max(0, Math.min(RADII.length - 1, zoom - dir));
        invalidate();
    }

    public boolean showingStats() { return page == 1; }

    /** Tap: route → stats → height profile → route. */
    public void toggleStats() {
        page = (page + 1) % 3;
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

    /** Big-number page: time, distance, speed/pace, to go, arrival time. */
    private void drawStats(Canvas c, Navigator n, Navigator.State s, int w, int h) {
        Stats st = NavService.stats;
        long now = System.currentTimeMillis();
        label.setColor(0xFF8E9A93);
        label.setTextAlign(Paint.Align.CENTER);
        label.setTextSize(w * 0.045f);
        label.setLetterSpacing(0.1f);
        value.setColor(Color.WHITE);
        value.setTextAlign(Paint.Align.CENTER);
        value.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        boolean run = n.mode() == Navigator.Mode.RUN;
        String[][] rows = {
                {"TIME", Units.duration(st.elapsed(now))},
                {"DISTANCE", Route.formatDistance(st.distance)},
                {run ? "PACE" : "SPEED", run ? Units.pace(st.speed) : Units.speed(st.speed)},
                {"TO GO", Route.formatDistance(s.remaining)},
                {"ARRIVE", new java.text.SimpleDateFormat("HH:mm", java.util.Locale.UK)
                        .format(new java.util.Date(now + st.etaMs(s.remaining, n.typicalSpeed())))},
        };
        float top = h * 0.17f, step = h * 0.142f;
        for (int i = 0; i < rows.length; i++) {
            float y = top + i * step;
            c.drawText(rows[i][0], w / 2f, y, label);
            value.setTextSize(w * (i == 0 ? 0.10f : 0.085f));
            value.setColor(i == 3 ? 0xFFFF9A3C : Color.WHITE);
            c.drawText(rows[i][1], w / 2f, y + w * 0.085f, value);
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        bigText.setTextSize(w * 0.11f);
        smallText.setTextSize(w * 0.065f);
        Navigator n = NavService.nav;
        if (n == null) {
            c.drawText("Not navigating", w / 2f, h / 2f, smallText);
            return;
        }
        Navigator.State s = n.state();
        Route r = n.route;
        if (page == 1) {
            drawStats(c, n, s, w, h);
            return;
        }
        if (page == 2) {
            drawProfile(c, s, r, w, h);
            return;
        }
        if (!s.hasFix) {
            c.drawText("Waiting for GPS…", w / 2f, h * 0.45f, bigText);
            c.drawText("Stand still in the open", w / 2f, h * 0.58f, smallText);
            c.drawText(r.name, w / 2f, h * 0.70f, smallText);
            return;
        }

        float cx = w / 2f, cy = h * 0.60f;
        double radius = RADII[zoom];
        double scale = (w * 0.45) / radius;
        Stats st0 = NavService.stats;
        double hdg = st0 != null && !Double.isNaN(st0.heading) ? st0.heading : s.heading;
        boolean rotate = getContext().getSharedPreferences("waymark", Context.MODE_PRIVATE).getBoolean("rotate", true);
        double hd = Double.isNaN(hdg) || !rotate ? 0 : Math.toRadians(hdg);
        double cos = Math.cos(hd), sin = Math.sin(hd);
        double lim = radius * 2.2;

        // Route: walked part grey, the rest orange. Only points near us are drawn.
        for (int pass = 0; pass < 2; pass++) {
            path.reset();
            boolean penDown = false;
            for (int i = 0; i < r.x.length; i++) {
                boolean isDone = r.cum[i] <= s.along;
                boolean include = pass == 0 ? r.cum[i] <= s.along || (i > 0 && r.cum[i - 1] <= s.along)
                        : !isDone || (i + 1 < r.x.length && r.cum[i + 1] > s.along);
                double dx = r.x[i] - s.x, dy = r.y[i] - s.y;
                if (!include || Math.abs(dx) > lim || Math.abs(dy) > lim) { penDown = false; continue; }
                float sx = (float) (cx + (dx * cos - dy * sin) * scale);
                float sy = (float) (cy - (dx * sin + dy * cos) * scale);
                if (penDown) path.lineTo(sx, sy); else { path.moveTo(sx, sy); penDown = true; }
            }
            c.drawPath(path, pass == 0 ? done : ahead);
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
