package uk.skoorbydna.waymark.core;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** The data fields you can choose to show while navigating, on the phone and the watch. */
public final class Fields {
    public static final String[] IDS = {"time", "moving", "distance", "speed", "avgspeed", "pace", "avgpace",
            "togo", "arrive", "timeleft", "climbleft", "climbdone", "height", "nextturn", "clock", "progress"};
    public static final String[] NAMES = {"Time", "Moving time", "Distance", "Speed", "Average speed", "Pace",
            "Average pace", "Distance to go", "Arrival time", "Time to go", "Climb left", "Climb done",
            "Height", "Next turn", "Clock", "Progress"};
    private static final String[] LABELS = {"TIME", "MOVING", "DISTANCE", "SPEED", "AVG SPEED", "PACE", "AVG PACE",
            "TO GO", "ARRIVE", "TIME LEFT", "CLIMB LEFT", "CLIMBED", "HEIGHT", "NEXT TURN", "CLOCK", "PROGRESS"};

    /** Grid sizes on offer. */
    public static final int[] SIZES = {1, 2, 3, 4, 6};

    private Fields() { }

    static int index(String id) {
        for (int i = 0; i < IDS.length; i++) if (IDS[i].equals(id)) return i;
        return 0;
    }

    public static String name(String id) { return NAMES[index(id)]; }

    public static String label(String id) { return LABELS[index(id)]; }

    /** Sensible fields for a grid size and activity. */
    public static String defaults(int size, String mode) {
        String sp = "run".equals(mode) ? "pace" : "speed";
        switch (size) {
            case 1: return "togo";
            case 2: return "togo,time";
            case 3: return "time,distance," + sp;
            case 4: return "time,distance," + sp + ",togo";
            default: return "time,distance," + sp + ",togo,arrive,climbleft";
        }
    }

    /** Reads a stored comma list, padding or trimming it to the grid size. */
    public static String[] parse(String csv, int size, String mode) {
        String[] got = csv == null || csv.isEmpty() ? new String[0] : csv.split(",");
        String[] def = defaults(size, mode).split(",");
        String[] out = new String[size];
        for (int i = 0; i < size; i++) out[i] = i < got.length && index(got[i]) >= 0 && !got[i].isEmpty() ? got[i] : (i < def.length ? def[i] : "time");
        return out;
    }

    public static String join(String[] f) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < f.length; i++) { if (i > 0) b.append(','); b.append(f[i]); }
        return b.toString();
    }

    /** n may be null when recording without a route: route-based fields then show "–". */
    public static String value(String id, Navigator n, Stats st, long now) {
        switch (id) {
            case "time": return Units.duration(st.elapsed(now));
            case "moving": return Units.duration(st.movingMs);
            case "distance": return Units.distance(st.distance);
            case "speed": return Units.speed(st.speed);
            case "avgspeed": return Units.speed(st.avgSpeed());
            case "pace": return Units.pace(st.speed);
            case "avgpace": return Units.pace(st.avgSpeed());
            case "clock": return new SimpleDateFormat("HH:mm", Locale.UK).format(new Date(now));
            case "height": if (n == null) return Double.isNaN(st.altitude) ? "–" : Units.height(st.altitude);
            default: break;
        }
        if (n == null) return "–";
        Navigator.State s = n.state();
        Route r = n.route;
        switch (id) {
            case "time": return Units.duration(st.elapsed(now));
            case "moving": return Units.duration(st.movingMs);
            case "distance": return Units.distance(st.distance);
            case "speed": return Units.speed(st.speed);
            case "avgspeed": return Units.speed(st.avgSpeed());
            case "pace": return Units.pace(st.speed);
            case "avgpace": return Units.pace(st.avgSpeed());
            case "togo": return Units.distance(s.remaining);
            case "arrive": return new SimpleDateFormat("HH:mm", Locale.UK).format(new Date(now + st.etaMs(s.remaining, n.typicalSpeed())));
            case "timeleft": return Units.duration(st.etaMs(s.remaining, n.typicalSpeed()));
            case "climbleft": return Units.height(r.climbLeft(s.along));
            case "climbdone": return Units.height(r.climbTo[r.segmentAt(s.along)]);
            case "height": {
                float e = r.ele[r.segmentAt(s.along)];
                if (Float.isNaN(e)) return Double.isNaN(st.altitude) ? "–" : Units.height(st.altitude);
                return Units.height(e);
            }
            case "nextturn":
                if (s.nextTurn == null) return "–";
                return s.nextTurn.arrow() + " " + Units.distance(Math.max(0, s.toNextTurn));
            case "clock": return new SimpleDateFormat("HH:mm", Locale.UK).format(new Date(now));
            case "progress": return Math.round(100 * s.along / Math.max(1, r.length)) + "%";
            default: return "–";
        }
    }
}
