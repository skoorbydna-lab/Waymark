package uk.skoorbydna.waymark;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Point;

import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.Overlay;

/** "You are here": an arrow pointing the way you're heading (a dot until a heading is known). */
final class MeArrow extends Overlay {
    private GeoPoint pos = new GeoPoint(0.0, 0.0);
    private double heading = Double.NaN;
    private final float d;
    private final int color;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), edge = new Paint(Paint.ANTI_ALIAS_FLAG),
            halo = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path arrow = new Path();
    private final Point pt = new Point();

    MeArrow(Context c, int color) {
        this.color = color;
        d = c.getResources().getDisplayMetrics().density;
        fill.setColor(color);
        edge.setColor(0xFFFFFFFF);
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeWidth(2.5f * d);
        edge.setStrokeJoin(Paint.Join.ROUND);
        halo.setColor((color & 0x00FFFFFF) | 0x33000000);
        // Navigation chevron pointing up (north), centred on 0,0.
        float s = 13 * d;
        arrow.moveTo(0, -s);
        arrow.lineTo(s * 0.8f, s * 0.85f);
        arrow.lineTo(0, s * 0.4f);
        arrow.lineTo(-s * 0.8f, s * 0.85f);
        arrow.close();
    }

    void setPosition(GeoPoint g) { pos = g; }

    /** Degrees clockwise from north; NaN shows a dot. */
    void setHeading(double h) { if (!Double.isNaN(h)) heading = h; }

    @Override
    public void draw(Canvas c, MapView map, boolean shadow) {
        if (shadow || !isEnabled()) return;
        map.getProjection().toPixels(pos, pt);
        c.drawCircle(pt.x, pt.y, 22 * d, halo);
        if (Double.isNaN(heading)) {
            c.drawCircle(pt.x, pt.y, 9 * d, fill);
            c.drawCircle(pt.x, pt.y, 9 * d, edge);
            return;
        }
        // The canvas is already turned with the map, so rotating by the compass heading points the right way.
        c.save();
        c.translate(pt.x, pt.y);
        c.rotate((float) heading);
        c.drawPath(arrow, fill);
        c.drawPath(arrow, edge);
        c.restore();
    }
}
