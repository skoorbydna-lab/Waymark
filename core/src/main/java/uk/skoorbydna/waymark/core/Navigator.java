package uk.skoorbydna.waymark.core;

import java.util.List;

/**
 * Follows the user's position along a route. Pure Java so the phone and the
 * watch share exactly the same logic.
 */
public final class Navigator {

    public enum Mode { WALK, RUN, BIKE }

    public static final int EV_TURN = 1, EV_OFF_ROUTE = 2, EV_BACK_ON_ROUTE = 3, EV_ARRIVED = 4;

    public static final class Event {
        public final int type;
        public final Turn turn;
        public final double distance;
        Event(int type, Turn turn, double distance) { this.type = type; this.turn = turn; this.distance = distance; }
    }

    /** Snapshot of navigation state after a fix. */
    public static final class State {
        public boolean hasFix, offRoute, arrived;
        public double along, remaining, crossTrack;
        public Turn nextTurn;
        public double toNextTurn;
        public double x, y;            // current position on the local grid
        public double heading = Double.NaN;
        public double nearX, nearY;    // nearest point on the route
        public long intervalMs;        // suggested time until the next GPS fix
    }

    // Vibration patterns (off, on, off, on … in ms). Left = 2 buzzes, right = 3, turn around = 4.
    public static final long[] VIB_LEFT = {0, 150, 150, 150};
    public static final long[] VIB_RIGHT = {0, 150, 150, 150, 150, 150};
    public static final long[] VIB_UTURN = {0, 150, 150, 150, 150, 150, 150, 150};
    public static final long[] VIB_OFF_ROUTE = {0, 700, 250, 700};
    public static final long[] VIB_BACK_ON = {0, 90};
    public static final long[] VIB_ARRIVED = {0, 200, 120, 200, 120, 600};

    public static long[] vibrationFor(Event e) {
        switch (e.type) {
            case EV_TURN: return e.turn.isUTurn() ? VIB_UTURN : e.turn.isLeft() ? VIB_LEFT : VIB_RIGHT;
            case EV_OFF_ROUTE: return VIB_OFF_ROUTE;
            case EV_BACK_ON_ROUTE: return VIB_BACK_ON;
            default: return VIB_ARRIVED;
        }
    }

    public final Route route;
    private final Mode mode;
    private int level; // GPS level: 0 max battery, 1 balanced, 2 best accuracy
    private final boolean turnAlerts;
    private final boolean[] turnDone;
    private final State s = new State();

    private boolean started;
    private int suspectCount;
    private boolean suspect;
    private long lastOffAlert;
    private int offAlerts;
    private double lastHx = Double.NaN, lastHy = Double.NaN;

    public Navigator(Route route, Mode mode, boolean batterySaver, boolean turnAlerts) {
        this.route = route;
        this.mode = mode;
        this.level = batterySaver ? 0 : 1;
        this.turnAlerts = turnAlerts;
        this.turnDone = new boolean[route.turns.size()];
        s.remaining = route.length;
        s.intervalMs = minInterval();
        s.nextTurn = route.turns.isEmpty() ? null : route.turns.get(0);
        s.toNextTurn = s.nextTurn == null ? Double.NaN : s.nextTurn.at;
    }

    public State state() { return s; }

    /** Battery saver can be switched mid-walk; the GPS rate is worked out again straight away. */
    public void setSaver(boolean on) { setLevel(on ? 0 : 1); }

    /** 0 = max battery, 1 = balanced, 2 = best accuracy. Takes effect straight away. */
    public void setLevel(int lv) {
        level = Math.max(0, Math.min(2, lv));
        s.intervalMs = suggestInterval();
    }

    /** Longest gap between GPS fixes on straight stretches, per level: [max battery, balanced, best]. */
    public static long maxIntervalFor(Mode m, int lv) {
        long[] v = m == Mode.BIKE ? new long[]{10000, 5000, 2000}
                : m == Mode.RUN ? new long[]{15000, 8000, 3000} : new long[]{30000, 15000, 5000};
        return v[Math.max(0, Math.min(2, lv))];
    }

    /** GPS gap when recording without a route, per level. */
    public static long recordIntervalFor(Mode m, int lv) {
        long[] v = m == Mode.BIKE ? new long[]{4000, 2000, 1000}
                : m == Mode.RUN ? new long[]{5000, 3000, 1000} : new long[]{10000, 5000, 2000};
        return v[Math.max(0, Math.min(2, lv))];
    }

    /** "walk" / "run" / "bike" → Mode. */
    public static Mode parseMode(String m) {
        if ("run".equals(m)) return Mode.RUN;
        if ("bike".equals(m)) return Mode.BIKE;
        return Mode.WALK;
    }

    public static String nextMode(String m) {
        return "walk".equals(m) ? "run" : "run".equals(m) ? "bike" : "walk";
    }

    public static String modeLabel(String m) {
        return "run".equals(m) ? "Run" : "bike".equals(m) ? "Bike" : "Walk";
    }

    public double warnDistance() { return mode == Mode.BIKE ? 100 : mode == Mode.RUN ? 60 : 35; }

    private long minInterval() { return mode == Mode.WALK ? 3000 : 2000; }

    private long maxInterval() {
        return Math.max(minInterval(), maxIntervalFor(mode, level));
    }

    public Mode mode() { return mode; }

    public double typicalSpeed() { return mode == Mode.BIKE ? 6.5 : mode == Mode.RUN ? 3.2 : 1.5; }

    /** Feed one GPS fix. Events (turns, off route …) are appended to {@code events}. */
    public State update(double lat, double lon, float accuracy, long timeMs, List<Event> events) {
        double px = route.projX(lat, lon), py = route.projY(lat, lon);
        s.x = px; s.y = py;
        s.hasFix = true;

        // Heading from movement (no compass: saves battery).
        if (Double.isNaN(lastHx)) { lastHx = px; lastHy = py; }
        else if (Math.hypot(px - lastHx, py - lastHy) >= 8) {
            s.heading = Route.bearing(lastHx, lastHy, px, py);
            lastHx = px; lastHy = py;
        }

        double acc = Float.isNaN(accuracy) || accuracy <= 0 ? 10 : accuracy;
        double threshold = Math.max(35, Math.min(80, acc * 1.5));

        double[] hit;
        if (!started) {
            hit = nearest(px, py, 0, route.cum.length - 1);
            // Loops: if we're near both ends, prefer the start.
            double[] firstHalf = nearest(px, py, 0, route.segmentAt(route.length / 2) + 1);
            if (firstHalf[0] < hit[0] + 15) hit = firstHalf;
            started = true;
        } else {
            int a = route.segmentAt(s.along - 150), b = route.segmentAt(s.along + 600) + 1;
            hit = nearest(px, py, a, b);
            if (hit[0] > threshold) {
                double[] global = nearest(px, py, 0, route.cum.length - 1);
                if (global[0] <= threshold * 0.7) hit = global;      // rejoined elsewhere (shortcut / loop)
                else if (global[0] < hit[0]) { s.nearX = global[2]; s.nearY = global[3]; }
            }
        }

        double dist = hit[0];
        s.crossTrack = dist;
        if (dist <= threshold || !s.offRoute) { s.nearX = hit[2]; s.nearY = hit[3]; }

        boolean wasOff = s.offRoute;
        if (s.offRoute) {
            if (dist <= threshold * 0.7) {
                s.offRoute = false;
                suspectCount = 0;
                events.add(new Event(EV_BACK_ON_ROUTE, null, dist));
            }
        } else if (dist > threshold) {
            suspectCount++;
            if (suspectCount >= 2) {
                s.offRoute = true;
                offAlerts = 0;
                lastOffAlert = 0;
            }
        } else {
            suspectCount = 0;
        }
        suspect = !s.offRoute && suspectCount > 0;

        if (!s.offRoute) {
            s.along = hit[1];
            s.remaining = Math.max(0, route.length - s.along);
        }

        if (s.offRoute) {
            // Remind up to 3 times, a minute apart.
            if (offAlerts < 3 && (lastOffAlert == 0 || timeMs - lastOffAlert >= 60000)) {
                events.add(new Event(EV_OFF_ROUTE, null, dist));
                offAlerts++;
                lastOffAlert = timeMs;
            }
        }

        // Next turn.
        s.nextTurn = null;
        for (int i = 0; i < turnDone.length; i++) {
            Turn t = route.turns.get(i);
            if (t.at < s.along - 15) { turnDone[i] = true; continue; }
            if (s.nextTurn == null && t.at >= s.along - 15) {
                s.nextTurn = t;
                s.toNextTurn = t.at - s.along;
                if (turnAlerts && !turnDone[i] && !s.offRoute && !wasOff && s.toNextTurn <= warnDistance() && s.toNextTurn > -5) {
                    turnDone[i] = true;
                    events.add(new Event(EV_TURN, t, Math.max(0, s.toNextTurn)));
                }
                if (s.toNextTurn < 0) { s.nextTurn = null; continue; }
                break;
            }
        }
        if (s.nextTurn == null) s.toNextTurn = Double.NaN;

        if (!s.arrived && !s.offRoute && s.remaining < 25 && s.along > route.length * 0.5) {
            s.arrived = true;
            events.add(new Event(EV_ARRIVED, null, 0));
        }

        s.intervalMs = suggestInterval();
        return s;
    }

    private long suggestInterval() {
        long min = minInterval(), max = maxInterval();
        if (s.offRoute || suspect || !s.hasFix) return min;
        double toEvent = s.remaining - 25;
        if (turnAlerts && s.nextTurn != null) {
            double t = s.toNextTurn - warnDistance();
            if (t <= 0) return min;                // approaching / at a turn: watch closely
            toEvent = Math.min(toEvent, t);
        }
        if (toEvent <= 0) return min;
        // Aim to get a fix by the time we've covered half the distance to the next event.
        long ms = (long) (toEvent / typicalSpeed() * 500);
        long[] steps = {2000, 3000, 5000, 8000, 10000, 15000, 20000, 30000};
        long best = min;
        for (long st : steps) if (st <= ms && st >= min && st <= max) best = st;
        return best;
    }

    /** Returns {distance, along, nearX, nearY} for the nearest point on segments [from, to). */
    private double[] nearest(double px, double py, int from, int to) {
        double[] x = route.x, y = route.y, cum = route.cum;
        to = Math.min(to, cum.length - 1);
        from = Math.max(0, from);
        double best = Double.MAX_VALUE, bestAlong = 0, bx = x[0], by = y[0];
        for (int i = from; i < to; i++) {
            double ax = x[i], ay = y[i], dx = x[i + 1] - ax, dy = y[i + 1] - ay;
            double l2 = dx * dx + dy * dy;
            double t = l2 == 0 ? 0 : ((px - ax) * dx + (py - ay) * dy) / l2;
            if (t < 0) t = 0; else if (t > 1) t = 1;
            double qx = ax + t * dx, qy = ay + t * dy;
            double d2 = (px - qx) * (px - qx) + (py - qy) * (py - qy);
            if (d2 < best) {
                best = d2;
                bestAlong = cum[i] + t * (cum[i + 1] - cum[i]);
                bx = qx; by = qy;
            }
        }
        return new double[]{Math.sqrt(best), bestAlong, bx, by};
    }
}
