package uk.skoorbydna.waymark;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.gestures.RotationGestureOverlay;

/**
 * Round compass button. The needle shows where north is on screen.
 * Tap: switches between heading-up and north-up (and undoes any two-finger rotation).
 */
class CompassButton extends View {
    interface Host { boolean headingUp(); void setHeadingUp(boolean on); }

    private final MapView map;
    private final Host host;
    private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG), north = new Paint(Paint.ANTI_ALIAS_FLAG),
            south = new Paint(Paint.ANTI_ALIAS_FLAG), ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path needle = new Path();
    /** Set when you twist the map with two fingers; stops auto-rotation until the compass is tapped. */
    boolean manual;

    CompassButton(Context c, MapView map, Host host) {
        super(c);
        this.map = map;
        this.host = host;
        bg.setColor(0xF01A211D);
        north.setColor(Ui.RED);
        south.setColor(0xFFDDE4E0);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(Ui.dp(c, 2));
        setOnClickListener(v -> {
            if (manual || host.headingUp()) {
                manual = false;
                host.setHeadingUp(false);
                map.setMapOrientation(0);
            } else {
                host.setHeadingUp(true);
            }
            map.invalidate();
            invalidate();
            android.widget.Toast.makeText(c, host.headingUp() && !manual ? "Heading up – map turns with you" : "North up",
                    android.widget.Toast.LENGTH_SHORT).show();
        });
        setContentDescription("Compass: tap for north up or heading up");

        // Two-finger rotation.
        RotationGestureOverlay rot = new RotationGestureOverlay(map) {
            @Override
            public void onRotate(float deltaAngle) {
                manual = true;
                super.onRotate(deltaAngle);
                CompassButton.this.invalidate();
            }
        };
        rot.setEnabled(true);
        map.getOverlays().add(rot);
    }

    /** Whether the app may turn the map to the direction of travel right now. */
    boolean autoRotate() { return host.headingUp() && !manual; }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), cx = w / 2, cy = h / 2, r = Math.min(w, h) / 2;
        c.drawCircle(cx, cy, r, bg);
        ring.setColor(host.headingUp() && !manual ? Ui.ACCENT : 0x00000000);
        c.drawCircle(cx, cy, r - ring.getStrokeWidth(), ring);
        c.save();
        c.rotate(map.getMapOrientation(), cx, cy);
        float len = r * 0.62f, half = r * 0.2f;
        needle.reset();
        needle.moveTo(cx, cy - len); needle.lineTo(cx + half, cy); needle.lineTo(cx - half, cy); needle.close();
        c.drawPath(needle, north);
        needle.reset();
        needle.moveTo(cx, cy + len); needle.lineTo(cx + half, cy); needle.lineTo(cx - half, cy); needle.close();
        c.drawPath(needle, south);
        c.restore();
    }
}
