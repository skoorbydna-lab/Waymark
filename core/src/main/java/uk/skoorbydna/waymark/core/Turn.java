package uk.skoorbydna.waymark.core;

/** A significant change of direction along the route. */
public final class Turn {
    public final double at;     // distance along the route, metres
    public final double angle;  // degrees, positive = right, negative = left
    public final int index;

    Turn(double at, double angle, int index) {
        this.at = at;
        this.angle = angle;
        this.index = index;
    }

    public boolean isLeft() { return angle < 0; }

    public boolean isUTurn() { return Math.abs(angle) >= 150; }

    /** e.g. "Turn left", "Bear right", "Sharp left", "Turn around". */
    public String describe() {
        double a = Math.abs(angle);
        String side = angle < 0 ? "left" : "right";
        if (a >= 150) return "Turn around";
        if (a >= 115) return "Sharp " + side;
        if (a >= 65) return "Turn " + side;
        return "Bear " + side;
    }

    /** Short arrow for small screens. */
    public String arrow() {
        if (isUTurn()) return "↺";            // ↺
        double a = Math.abs(angle);
        if (a < 65) return angle < 0 ? "↖" : "↗"; // ↖ ↗
        return angle < 0 ? "←" : "→";             // ← →
    }
}
