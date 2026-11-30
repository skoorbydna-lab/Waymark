package uk.skoorbydna.waymark;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.view.View;

import uk.skoorbydna.waymark.core.Route;
import uk.skoorbydna.waymark.core.Units;

/** Height profile of a route, with your position marked when navigating. */
class ElevationView extends View {
    private final Route r;
    private double along = Double.NaN;
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG),
            done = new Paint(Paint.ANTI_ALIAS_FLAG), txt = new Paint(Paint.ANTI_ALIAS_FLAG),
            grid = new Paint(Paint.ANTI_ALIAS_FLAG), mark = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final boolean hasEle;
    private double minE = Double.MAX_VALUE, maxE = -Double.MAX_VALUE;

    ElevationView(Context c, Route r) {
        super(c);
        this.r = r;
        boolean any = false;
        for (float e : r.ele) if (!Float.isNaN(e)) { any = true; minE = Math.min(minE, e); maxE = Math.max(maxE, e); }
        hasEle = any;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(Ui.dp(c, 2));
        line.setColor(Ui.ACCENT);
        line.setStrokeJoin(Paint.Join.ROUND);
        done.setColor(0x770F1412);
        txt.setColor(Ui.MUTED);
        txt.setTextSize(Ui.dp(c, 11));
        grid.setColor(Ui.LINE);
        grid.setStrokeWidth(1);
        mark.setColor(Ui.BLUE);
        mark.setStrokeWidth(Ui.dp(c, 2));
        setBackground(Ui.rounded(c, Ui.SURFACE2, 12));
    }

    boolean hasElevation() { return hasEle; }

    void setPosition(double alongMetres) {
        along = alongMetres;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        float padL = Ui.dp(getContext(), 44), padR = Ui.dp(getContext(), 10), padT = Ui.dp(getContext(), 10),
                padB = Ui.dp(getContext(), 20);
        if (!hasEle) {
            txt.setTextAlign(Paint.Align.CENTER);
            c.drawText("No height data in this route", w / 2f, h / 2f, txt);
            return;
        }
        double range = Math.max(20, maxE - minE);
        double lo = minE - range * 0.08, hi = maxE + range * 0.08;
        float pw = w - padL - padR, ph = h - padT - padB;

        txt.setTextAlign(Paint.Align.RIGHT);
        for (int i = 0; i <= 2; i++) {
            double e = lo + (hi - lo) * i / 2;
            float y = (float) (padT + ph - (e - lo) / (hi - lo) * ph);
            c.drawLine(padL, y, w - padR, y, grid);
            c.drawText(Units.height(e), padL - Ui.dp(getContext(), 4), y + Ui.dp(getContext(), 4), txt);
        }
        txt.setTextAlign(Paint.Align.LEFT);
        c.drawText("0", padL, h - Ui.dp(getContext(), 5), txt);
        txt.setTextAlign(Paint.Align.RIGHT);
        c.drawText(Route.formatDistance(r.length), w - padR, h - Ui.dp(getContext(), 5), txt);

        Path p = new Path(), area = new Path();
        boolean started = false;
        float lastX = padL;
        int step = Math.max(1, r.cum.length / 600);
        for (int i = 0; i < r.cum.length; i += step) {
            if (Float.isNaN(r.ele[i])) continue;
            float x = (float) (padL + r.cum[i] / r.length * pw);
            float y = (float) (padT + ph - (r.ele[i] - lo) / (hi - lo) * ph);
            if (!started) { p.moveTo(x, y); area.moveTo(x, padT + ph); area.lineTo(x, y); started = true; }
            else { p.lineTo(x, y); area.lineTo(x, y); }
            lastX = x;
        }
        area.lineTo(lastX, padT + ph);
        area.close();
        fill.setShader(new LinearGradient(0, padT, 0, padT + ph, 0x88FF9A3C, 0x10FF9A3C, Shader.TileMode.CLAMP));
        c.drawPath(area, fill);
        c.drawPath(p, line);

        if (!Double.isNaN(along)) {
            float x = (float) (padL + Math.max(0, Math.min(r.length, along)) / r.length * pw);
            c.drawRect(padL, padT, x, padT + ph, done);
            c.drawLine(x, padT, x, padT + ph, mark);
            int i = r.segmentAt(along);
            if (!Float.isNaN(r.ele[i])) {
                float y = (float) (padT + ph - (r.ele[i] - lo) / (hi - lo) * ph);
                c.drawCircle(x, y, Ui.dp(getContext(), 5), mark);
            }
        }
    }
}
