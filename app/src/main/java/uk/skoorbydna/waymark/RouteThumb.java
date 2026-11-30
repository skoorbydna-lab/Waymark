package uk.skoorbydna.waymark;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

import uk.skoorbydna.waymark.core.Route;

/** A small sketch of a route's shape for the routes list. */
class RouteThumb extends View {
    private final Route r;
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), dot = new Paint(Paint.ANTI_ALIAS_FLAG);

    RouteThumb(Context c, Route r) {
        super(c);
        this.r = r;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(Ui.dp(c, 2));
        line.setStrokeJoin(Paint.Join.ROUND);
        line.setColor(Ui.ACCENT);
        setBackground(Ui.rounded(c, Ui.SURFACE2, 12));
    }

    @Override
    protected void onDraw(Canvas c) {
        double minX = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, minY = Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        for (int i = 0; i < r.x.length; i++) {
            minX = Math.min(minX, r.x[i]); maxX = Math.max(maxX, r.x[i]);
            minY = Math.min(minY, r.y[i]); maxY = Math.max(maxY, r.y[i]);
        }
        float pad = getWidth() * 0.16f;
        double span = Math.max(1, Math.max(maxX - minX, maxY - minY));
        double k = (getWidth() - 2 * pad) / span;
        double ox = pad + ((getWidth() - 2 * pad) - (maxX - minX) * k) / 2;
        double oy = pad + ((getHeight() - 2 * pad) - (maxY - minY) * k) / 2;
        Path p = new Path();
        int step = Math.max(1, r.x.length / 300);
        for (int i = 0; i < r.x.length; i += step) {
            float x = (float) (ox + (r.x[i] - minX) * k), y = (float) (getHeight() - oy - (r.y[i] - minY) * k);
            if (i == 0) p.moveTo(x, y); else p.lineTo(x, y);
        }
        c.drawPath(p, line);
        dot.setColor(Ui.GREEN);
        c.drawCircle((float) (ox + (r.x[0] - minX) * k), (float) (getHeight() - oy - (r.y[0] - minY) * k), Ui.dp(getContext(), 3), dot);
    }
}
