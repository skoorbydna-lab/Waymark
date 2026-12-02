package uk.skoorbydna.waymark;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.widget.Toast;

import com.google.android.gms.location.LocationServices;
import com.google.android.gms.location.Priority;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import uk.skoorbydna.waymark.core.Navigator;
import uk.skoorbydna.waymark.core.Route;
import uk.skoorbydna.waymark.core.Router;

/** Saved places to navigate to, and starting directions from where you are. */
final class Places {

    static final class Place {
        String name;
        final double lat, lon;
        Place(String name, double lat, double lon) { this.name = name; this.lat = lat; this.lon = lon; }
    }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("waymark", Context.MODE_PRIVATE); }

    static List<Place> load(Context c) {
        List<Place> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs(c).getString("places", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                out.add(new Place(o.getString("name"), o.getDouble("lat"), o.getDouble("lon")));
            }
        } catch (Exception ignored) { }
        return out;
    }

    static void save(Context c, List<Place> list) {
        JSONArray a = new JSONArray();
        try {
            for (Place p : list) a.put(new JSONObject().put("name", p.name).put("lat", p.lat).put("lon", p.lon));
        } catch (Exception ignored) { }
        prefs(c).edit().putString("places", a.toString()).apply();
    }

    static void add(Context c, String name, double lat, double lon) {
        List<Place> l = load(c);
        l.add(0, new Place(name, lat, lon));
        save(c, l);
    }

    /**
     * Directions from the current position to a place, then start following them.
     * mode: "drive", "walk" or "bike".
     */
    @SuppressWarnings("MissingPermission")
    static void go(Activity a, String name, double lat, double lon, String mode) {
        if (NavService.active) {
            Toast.makeText(a, "Stop the current route or recording first", Toast.LENGTH_SHORT).show();
            return;
        }
        if (a.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            a.requestPermissions(new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION,
                    android.Manifest.permission.ACCESS_COARSE_LOCATION}, 9);
            Toast.makeText(a, "Allow location, then try again", Toast.LENGTH_SHORT).show();
            return;
        }
        Toast.makeText(a, "Finding a route…", Toast.LENGTH_SHORT).show();
        try {
            LocationServices.getFusedLocationProviderClient(a)
                    .getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
                    .addOnSuccessListener(loc -> {
                        if (loc == null) {
                            Toast.makeText(a, "Couldn't get your location – try again outside", Toast.LENGTH_LONG).show();
                            return;
                        }
                        routeFrom(a, name, loc.getLatitude(), loc.getLongitude(), lat, lon, mode);
                    })
                    .addOnFailureListener(e -> Toast.makeText(a, "Couldn't get your location", Toast.LENGTH_LONG).show());
        } catch (SecurityException e) {
            Toast.makeText(a, "Location permission is needed", Toast.LENGTH_LONG).show();
        }
    }

    static void routeFrom(Activity a, String name, double fromLat, double fromLon, double lat, double lon, String mode) {
        new Thread(() -> {
            try {
                String label = "drive".equals(mode) ? "Drive to " : Navigator.modeLabel(mode) + " to ";
                Route r = Router.to(label + name, fromLat, fromLon, lat, lon, Navigator.parseMode(mode));
                String id = "drive".equals(mode) ? RouteStore.saveDrive(a, r) : RouteStore.save(a, r);
                a.runOnUiThread(() -> {
                    NavService.start(a, id, mode, prefs(a).getBoolean("voice", true));
                    a.startActivity(new Intent(a, RouteActivity.class).putExtra("id", id).putExtra("mode", mode));
                });
            } catch (Exception e) {
                a.runOnUiThread(() -> Toast.makeText(a, "Couldn't find a route: "
                        + (e.getMessage() == null ? "no connection" : e.getMessage()), Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    /** Free address / postcode search (OpenStreetMap Nominatim). Returns up to 6 places. Background thread. */
    static List<Place> search(String q) throws Exception {
        String url = "https://nominatim.openstreetmap.org/search?format=json&limit=6&countrycodes=gb&q="
                + java.net.URLEncoder.encode(q, "UTF-8");
        java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(20000);
        c.setRequestProperty("User-Agent", "Waymark/1.0 (personal navigation app)");
        c.setRequestProperty("Accept-Language", "en-GB");
        String body;
        try (java.io.InputStream in = c.getInputStream()) {
            body = new String(RouteStore.readAll(in), "UTF-8");
        } finally {
            c.disconnect();
        }
        JSONArray a = new JSONArray(body);
        List<Place> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i);
            out.add(new Place(o.optString("display_name", "Place"), o.getDouble("lat"), o.getDouble("lon")));
        }
        return out;
    }

    static String shortName(String displayName) {
        String[] parts = displayName.split(",");
        if (parts.length >= 2) return (parts[0].trim() + ", " + parts[1].trim());
        return displayName.trim();
    }

    static String coords(double lat, double lon) { return String.format(Locale.UK, "%.5f, %.5f", lat, lon); }
}
