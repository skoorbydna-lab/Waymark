package uk.skoorbydna.waymark;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.BitmapDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.Marker;
import org.osmdroid.views.overlay.Overlay;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

import uk.skoorbydna.waymark.core.Route;
import uk.skoorbydna.waymark.core.Units;

/**
 * Weather along a route (Open-Meteo, the same free forecast as Ride Weather): for a chosen start time and
 * average speed, the forecast at each point for the time you'll be there, with head / tail wind.
 */
final class RouteForecast {

    static final class Point {
        double along, lat, lon, bearing;
        long eta;
        double temp, feels, rainProb, rain, wind, gust, windFrom;
        int code;
        double head() { return wind * Math.cos(Math.toRadians(windFrom - bearing)); }
        double side() { return wind * Math.sin(Math.toRadians(windFrom - bearing)); }
    }

    private static SharedPreferences prefs(Activity a) { return a.getSharedPreferences("waymark", Activity.MODE_PRIVATE); }

    private static String speedUnit() { return Units.imperial ? "mph" : "km/h"; }

    private static double defaultSpeed(String mode) {
        double kmh = "bike".equals(mode) ? 20 : "run".equals(mode) ? 10 : 4.5;
        return Units.imperial ? Math.round(kmh / 1.609344 * 2) / 2.0 : kmh;
    }

    /** Step 1: when you start and how fast you'll go. */
    static void ask(Activity a, Route r, MapView map, String mode) {
        if (r == null || r.length < 50) { Toast.makeText(a, "Plan a route first", Toast.LENGTH_SHORT).show(); return; }
        final Calendar start = Calendar.getInstance();
        start.add(Calendar.MINUTE, 15);
        start.set(Calendar.SECOND, 0);
        int dp8 = Ui.dp(a, 8);

        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Ui.dp(a, 20), dp8, Ui.dp(a, 20), 0);

        col.addView(Ui.text(a, "Start", 13, Ui.MUTED, true));
        LinearLayout when = new LinearLayout(a);
        Button day = Ui.rowButton(when, "", Ui.SECONDARY);
        Button time = Ui.rowButton(when, "", Ui.SECONDARY);
        col.addView(when);
        Runnable show = () -> {
            day.setText(dayLabel(start));
            time.setText(new SimpleDateFormat("HH:mm", Locale.UK).format(start.getTime()));
        };
        show.run();
        day.setOnClickListener(v -> {
            DatePickerDialog dp = new DatePickerDialog(a, (view, y, m, d) -> { start.set(y, m, d); show.run(); },
                    start.get(Calendar.YEAR), start.get(Calendar.MONTH), start.get(Calendar.DAY_OF_MONTH));
            dp.getDatePicker().setMinDate(System.currentTimeMillis() - 60000);
            dp.getDatePicker().setMaxDate(System.currentTimeMillis() + 13L * 86400000L);
            dp.show();
        });
        time.setOnClickListener(v -> new TimePickerDialog(a, (view, h, m) -> {
            start.set(Calendar.HOUR_OF_DAY, h);
            start.set(Calendar.MINUTE, m);
            show.run();
        }, start.get(Calendar.HOUR_OF_DAY), start.get(Calendar.MINUTE), true).show());

        TextView sl = Ui.text(a, "Average speed (" + speedUnit() + ", while moving)", 13, Ui.MUTED, true);
        sl.setPadding(0, Ui.dp(a, 14), 0, 0);
        col.addView(sl);
        EditText speed = new EditText(a);
        speed.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        double saved = Double.longBitsToDouble(prefs(a).getLong("fcSpeed_" + mode + (Units.imperial ? "_mi" : "_km"),
                Double.doubleToLongBits(defaultSpeed(mode))));
        speed.setText(saved == Math.floor(saved) ? String.valueOf((long) saved) : String.valueOf(saved));
        col.addView(speed);

        new AlertDialog.Builder(a)
                .setTitle("Weather on this route")
                .setView(col)
                .setPositiveButton("Get forecast", (d, w) -> {
                    double v;
                    try { v = Double.parseDouble(speed.getText().toString().trim()); } catch (Exception e) { v = defaultSpeed(mode); }
                    if (v <= 0.5) v = defaultSpeed(mode);
                    prefs(a).edit().putLong("fcSpeed_" + mode + (Units.imperial ? "_mi" : "_km"), Double.doubleToLongBits(v)).apply();
                    double mps = Units.imperial ? v * 1609.344 / 3600 : v / 3.6;
                    fetch(a, r, map, start.getTimeInMillis(), mps);
                })
                .setNeutralButton(map != null && hasMarkers(map) ? "Clear map" : null, (d, w) -> clear(map))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private static String dayLabel(Calendar c) {
        Calendar now = Calendar.getInstance();
        int diff = c.get(Calendar.DAY_OF_YEAR) - now.get(Calendar.DAY_OF_YEAR)
                + (c.get(Calendar.YEAR) - now.get(Calendar.YEAR)) * 365;
        if (diff == 0) return "Today";
        if (diff == 1) return "Tomorrow";
        return new SimpleDateFormat("EEE d MMM", Locale.UK).format(c.getTime());
    }

    /** Points spread along the route, each with the time you'd get there. */
    static List<Point> samples(Route r, long start, double mps) {
        int n = (int) Math.min(16, Math.max(3, Math.ceil(r.length / 5000.0) + 1));
        List<Point> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Point p = new Point();
            p.along = r.length * i / (n - 1);
            double[] xy = r.pointAt(p.along);
            double[] ll = r.toLatLon(xy[0], xy[1]);
            p.lat = ll[0];
            p.lon = ll[1];
            double[] a = r.pointAt(Math.max(0, p.along - 250)), b = r.pointAt(Math.min(r.length, p.along + 250));
            double br = Math.toDegrees(Math.atan2(b[0] - a[0], b[1] - a[1]));
            p.bearing = br < 0 ? br + 360 : br;
            p.eta = start + Math.round(p.along / mps * 1000);
            out.add(p);
        }
        return out;
    }

    private static void fetch(Activity a, Route r, MapView map, long start, double mps) {
        List<Point> pts = samples(r, start, mps);
        long end = pts.get(pts.size() - 1).eta;
        if (start > System.currentTimeMillis() + 15L * 86400000L) { Toast.makeText(a, "Forecasts only go about two weeks ahead", Toast.LENGTH_LONG).show(); return; }
        Toast.makeText(a, "Getting the forecast…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                StringBuilder la = new StringBuilder(), lo = new StringBuilder();
                for (Point p : pts) {
                    if (la.length() > 0) { la.append(','); lo.append(','); }
                    la.append(String.format(Locale.UK, "%.4f", p.lat));
                    lo.append(String.format(Locale.UK, "%.4f", p.lon));
                }
                SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:00", Locale.UK);
                f.setTimeZone(TimeZone.getTimeZone("UTC"));
                String url = "https://api.open-meteo.com/v1/forecast?latitude=" + la + "&longitude=" + lo
                        + "&hourly=temperature_2m,apparent_temperature,precipitation_probability,precipitation,weather_code,"
                        + "wind_speed_10m,wind_direction_10m,wind_gusts_10m"
                        + "&wind_speed_unit=" + (Units.imperial ? "mph" : "kmh")
                        + "&timezone=GMT&timeformat=unixtime"
                        + "&start_hour=" + f.format(new Date(start - 3600000L)) + "&end_hour=" + f.format(new Date(end + 3600000L));
                String body = get(url);
                JSONArray arr = body.trim().startsWith("[") ? new JSONArray(body) : new JSONArray().put(new JSONObject(body));
                for (int i = 0; i < pts.size() && i < arr.length(); i++) fill(pts.get(i), arr.getJSONObject(i).getJSONObject("hourly"));
                a.runOnUiThread(() -> { if (!a.isFinishing()) show(a, r, map, pts, mps); });
            } catch (Exception e) {
                a.runOnUiThread(() -> Toast.makeText(a, "Couldn't get the forecast: "
                        + (e.getMessage() == null ? "no connection" : e.getMessage()), Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    private static String get(String url) throws Exception {
        java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(20000);
        try {
            int code = c.getResponseCode();
            java.io.InputStream in = code < 400 ? c.getInputStream() : c.getErrorStream();
            String s = new String(RouteStore.readAll(in), "UTF-8");
            if (code >= 400) {
                try { throw new Exception(new JSONObject(s).optString("reason", "error " + code)); }
                catch (org.json.JSONException je) { throw new Exception("error " + code); }
            }
            return s;
        } finally {
            c.disconnect();
        }
    }

    /** Values at the time you'll be there (between the two nearest hours). */
    private static void fill(Point p, JSONObject h) throws Exception {
        JSONArray t = h.getJSONArray("time");
        double ts = p.eta / 1000.0;
        int i = 0;
        while (i < t.length() - 2 && t.getLong(i + 1) <= ts) i++;
        double t0 = t.getLong(i), t1 = t.getLong(Math.min(i + 1, t.length() - 1));
        double k = t1 > t0 ? Math.max(0, Math.min(1, (ts - t0) / (t1 - t0))) : 0;
        p.temp = lerp(h, "temperature_2m", i, k);
        p.feels = lerp(h, "apparent_temperature", i, k);
        p.rainProb = lerp(h, "precipitation_probability", i, k);
        p.rain = lerp(h, "precipitation", i, k);
        p.wind = lerp(h, "wind_speed_10m", i, k);
        p.gust = lerp(h, "wind_gusts_10m", i, k);
        int near = k < 0.5 ? i : Math.min(i + 1, t.length() - 1);
        p.windFrom = h.getJSONArray("wind_direction_10m").optDouble(near, 0);
        p.code = h.getJSONArray("weather_code").optInt(near, 0);
    }

    private static double lerp(JSONObject h, String key, int i, double k) throws Exception {
        JSONArray v = h.getJSONArray(key);
        double a = v.optDouble(i, Double.NaN), b = v.optDouble(Math.min(i + 1, v.length() - 1), a);
        if (Double.isNaN(a)) return b;
        if (Double.isNaN(b)) return a;
        return a + (b - a) * k;
    }

    static String icon(int code) {
        if (code == 0) return "☀️";
        if (code <= 2) return "🌤️";
        if (code == 3) return "☁️";
        if (code == 45 || code == 48) return "🌫️";
        if (code >= 51 && code <= 57) return "🌦️";
        if (code >= 61 && code <= 67 || code >= 80 && code <= 82) return "🌧️";
        if (code >= 71 && code <= 77 || code == 85 || code == 86) return "🌨️";
        if (code >= 95) return "⛈️";
        return "☁️";
    }

    /** Arrow showing which way the wind blows (towards). */
    static String windArrow(double from) {
        String[] arrows = {"↓", "↙", "←", "↖", "↑", "↗", "→", "↘"};
        return arrows[(int) Math.round(((from % 360) + 360) % 360 / 45.0) % 8];
    }

    private static String windWord(Point p) {
        double h = p.head(), s = Math.abs(p.side());
        if (p.wind < 3) return "calm";
        if (Math.abs(h) >= s) return (h > 0 ? "headwind " : "tailwind ") + Math.round(Math.abs(h));
        return "crosswind " + Math.round(s);
    }

    private static int windColour(Point p) {
        if (p.wind < 3) return Ui.MUTED;
        double h = p.head(), s = Math.abs(p.side());
        if (Math.abs(h) < s) return 0xFFFFC94D;
        return h > 0 ? Ui.RED : Ui.GREEN;
    }

    // ---- Results

    private static void show(Activity a, Route r, MapView map, List<Point> pts, double mps) {
        if (map != null) addMarkers(a, map, pts);
        SimpleDateFormat hm = new SimpleDateFormat("HH:mm", Locale.UK);
        ScrollView sv = new ScrollView(a);
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Ui.dp(a, 16), Ui.dp(a, 6), Ui.dp(a, 16), Ui.dp(a, 12));
        sv.addView(col);

        // Summary.
        double tMin = 99, tMax = -99, rainMax = 0, rainTot = 0, gustMax = 0, headSum = 0;
        for (int i = 0; i < pts.size(); i++) {
            Point p = pts.get(i);
            tMin = Math.min(tMin, p.temp);
            tMax = Math.max(tMax, p.temp);
            rainMax = Math.max(rainMax, p.rainProb);
            rainTot += p.rain;
            gustMax = Math.max(gustMax, p.gust);
            headSum += p.head();
        }
        double headAvg = headSum / pts.size();
        Point first = pts.get(0), last = pts.get(pts.size() - 1);
        String finish = new SimpleDateFormat("EEE HH:mm", Locale.UK).format(new Date(last.eta));
        col.addView(Ui.text(a, new SimpleDateFormat("EEE d MMM HH:mm", Locale.UK).format(new Date(first.eta))
                + " → " + finish + "  ·  " + Units.duration(last.eta - first.eta) + " moving", 13, Ui.MUTED, false));
        LinearLayout row1 = new LinearLayout(a);
        Ui.stat(row1, "Temp").setText(Math.round(tMin) == Math.round(tMax) ? Math.round(tMin) + "°" : Math.round(tMin) + "–" + Math.round(tMax) + "°");
        Ui.stat(row1, "Rain chance").setText(Math.round(rainMax) + "%");
        Ui.stat(row1, "Gusts").setText(Math.round(gustMax) + " " + speedUnit());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Ui.dp(a, 8);
        col.addView(row1, lp);
        String verdict = Math.abs(headAvg) < 2 ? "Wind mostly across or light overall"
                : headAvg > 0 ? "Mostly into the wind (avg headwind " + Math.round(headAvg) + " " + speedUnit() + ")"
                : "Mostly wind behind you (avg tailwind " + Math.round(-headAvg) + " " + speedUnit() + ")";
        if (rainTot >= 0.5 * pts.size()) verdict += " · wet: about " + Math.round(rainTot / pts.size()) + " mm/h";
        TextView vt = Ui.text(a, verdict, 14, headAvg > 2 ? Ui.RED : headAvg < -2 ? Ui.GREEN : Ui.TEXT, true);
        vt.setPadding(0, Ui.dp(a, 10), 0, Ui.dp(a, 6));
        col.addView(vt);

        // Along the route.
        for (Point p : pts) {
            LinearLayout row = new LinearLayout(a);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, Ui.dp(a, 6), 0, Ui.dp(a, 6));
            LinearLayout left = new LinearLayout(a);
            left.setOrientation(LinearLayout.VERTICAL);
            left.addView(Ui.text(a, hm.format(new Date(p.eta)), 15, Ui.TEXT, true));
            left.addView(Ui.text(a, Route.formatDistance(p.along), 12, Ui.MUTED, false));
            row.addView(left, new LinearLayout.LayoutParams(Ui.dp(a, 64), -2));
            TextView ic = Ui.text(a, icon(p.code), 22, Ui.TEXT, false);
            row.addView(ic, new LinearLayout.LayoutParams(Ui.dp(a, 38), -2));
            LinearLayout mid = new LinearLayout(a);
            mid.setOrientation(LinearLayout.VERTICAL);
            mid.addView(Ui.text(a, Math.round(p.temp) + "°  (feels " + Math.round(p.feels) + "°)", 14, Ui.TEXT, true));
            mid.addView(Ui.text(a, "💧 " + Math.round(p.rainProb) + "%"
                    + (p.rain >= 0.1 ? String.format(Locale.UK, " · %.1f mm", p.rain) : ""), 12, Ui.BLUE, false));
            row.addView(mid, new LinearLayout.LayoutParams(0, -2, 1));
            LinearLayout right = new LinearLayout(a);
            right.setOrientation(LinearLayout.VERTICAL);
            right.setGravity(Gravity.END);
            right.addView(Ui.text(a, windArrow(p.windFrom) + " " + Math.round(p.wind) + " (" + Math.round(p.gust) + ") " + speedUnit(), 14, Ui.TEXT, true));
            right.addView(Ui.text(a, windWord(p), 12, windColour(p), true));
            row.addView(right);
            col.addView(row);
        }
        TextView note = Ui.text(a, "Times assume a steady " + (Units.imperial ? String.format(Locale.UK, "%.1f mph", mps * 2.236936)
                : String.format(Locale.UK, "%.1f km/h", mps * 3.6)) + " with no stops. Wind is (gusts). "
                + "Forecast: Open-Meteo, as in Ride Weather." + (map != null ? " The same points are on the map." : ""), 12, Ui.MUTED, false);
        note.setPadding(0, Ui.dp(a, 8), 0, 0);
        col.addView(note);

        new AlertDialog.Builder(a).setTitle("Weather on the way")
                .setView(sv)
                .setPositiveButton("Close", null)
                .setNeutralButton("Change time", (d, w) -> ask(a, r, map, prefs(a).getString("mode", "walk")))
                .show();
    }

    // ---- Map badges

    private static final class FcMarker extends Marker { FcMarker(MapView m) { super(m); } }

    static boolean hasMarkers(MapView map) {
        for (Overlay o : map.getOverlays()) if (o instanceof FcMarker) return true;
        return false;
    }

    static void clear(MapView map) {
        if (map == null) return;
        List<Overlay> old = new ArrayList<>();
        for (Overlay o : map.getOverlays()) if (o instanceof FcMarker) old.add(o);
        map.getOverlays().removeAll(old);
        map.invalidate();
    }

    private static void addMarkers(Activity a, MapView map, List<Point> pts) {
        clear(map);
        SimpleDateFormat hm = new SimpleDateFormat("HH:mm", Locale.UK);
        for (Point p : pts) {
            FcMarker m = new FcMarker(map);
            m.setPosition(new GeoPoint(p.lat, p.lon));
            m.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM);
            m.setIcon(badge(a, p));
            m.setTitle(hm.format(new Date(p.eta)) + " · " + Math.round(p.temp) + "° · rain " + Math.round(p.rainProb)
                    + "% · wind " + Math.round(p.wind) + " (" + Math.round(p.gust) + ") " + speedUnit() + " · " + windWord(p));
            m.setInfoWindow(null);
            m.setOnMarkerClickListener((mk, mv) -> { Toast.makeText(a, mk.getTitle(), Toast.LENGTH_LONG).show(); return true; });
            map.getOverlays().add(m);
        }
        map.invalidate();
    }

    /** Small label: weather, temperature, wind arrow and speed (coloured head / tail / cross). */
    private static BitmapDrawable badge(Activity a, Point p) {
        float d = a.getResources().getDisplayMetrics().density;
        Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
        tp.setTextSize(13 * d);
        tp.setFakeBoldText(true);
        String s1 = icon(p.code) + " " + Math.round(p.temp) + "°";
        String s2 = windArrow(p.windFrom) + Math.round(p.wind);
        float w1 = tp.measureText(s1), w2 = tp.measureText(s2);
        float pad = 6 * d, gap = 6 * d, h = 24 * d, tip = 6 * d;
        int w = (int) (w1 + gap + w2 + pad * 2);
        Bitmap b = Bitmap.createBitmap(w, (int) (h + tip), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        bg.setColor(0xEE1A211D);
        c.drawRoundRect(new RectF(0, 0, w, h), 8 * d, 8 * d, bg);
        android.graphics.Path t = new android.graphics.Path();
        t.moveTo(w / 2f - tip, h);
        t.lineTo(w / 2f + tip, h);
        t.lineTo(w / 2f, h + tip);
        t.close();
        c.drawPath(t, bg);
        float base = h / 2f - (tp.descent() + tp.ascent()) / 2f;
        tp.setColor(Ui.TEXT);
        c.drawText(s1, pad, base, tp);
        tp.setColor(windColour(p) == Ui.MUTED ? Ui.TEXT : windColour(p));
        c.drawText(s2, pad + w1 + gap, base, tp);
        return new BitmapDrawable(a.getResources(), b);
    }
}
