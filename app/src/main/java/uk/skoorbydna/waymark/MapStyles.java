package uk.skoorbydna.waymark;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;

import org.osmdroid.tileprovider.MapTileProviderBasic;
import org.osmdroid.tileprovider.tilesource.ITileSource;
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase;
import org.osmdroid.tileprovider.tilesource.TileSourceFactory;
import org.osmdroid.tileprovider.tilesource.XYTileSource;
import org.osmdroid.util.MapTileIndex;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.Overlay;
import org.osmdroid.views.overlay.TilesOverlay;

import java.util.ArrayList;
import java.util.List;

/** The free map styles (no account or key needed) and the marked-trails overlay. */
final class MapStyles {
    static final String[] NAMES = {"Topo", "Street", "Cycle", "OS", "OpenCycle", "Outdoors", "OS Explorer", "OS Landranger"};

    static final XYTileSource CYCLOSM = new XYTileSource("CyclOSM", 0, 20, 256, ".png", new String[]{
            "https://a.tile-cyclosm.openstreetmap.fr/cyclosm/",
            "https://b.tile-cyclosm.openstreetmap.fr/cyclosm/",
            "https://c.tile-cyclosm.openstreetmap.fr/cyclosm/"}, "© CyclOSM · OpenStreetMap contributors");
    static final XYTileSource HIKING = new XYTileSource("WMT-hiking", 0, 18, 256, ".png",
            new String[]{"https://tile.waymarkedtrails.org/hiking/"}, "© waymarkedtrails.org");
    static final XYTileSource CYCLING = new XYTileSource("WMT-cycling", 0, 18, 256, ".png",
            new String[]{"https://tile.waymarkedtrails.org/cycling/"}, "© waymarkedtrails.org");

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("waymark", Context.MODE_PRIVATE); }

    static String osKey(Context c) { return prefs(c).getString("osKey", "").trim(); }

    static String tfKey(Context c) { return prefs(c).getString("tfKey", "").trim(); }

    /** Styles 3–5 need a free API key (entered in Settings, never stored in the code). */
    static boolean available(Context c, int s) {
        if (s <= 2) return true;
        if (s == 3 || s == 6 || s == 7) return !osKey(c).isEmpty();
        return s < NAMES.length && !tfKey(c).isEmpty();
    }

    static int style(Context c) {
        int s = prefs(c).getInt("style", 0);
        return s >= 0 && s < NAMES.length && available(c, s) ? s : 0;
    }

    static int next(Context c, int cur) {
        for (int i = 1; i <= NAMES.length; i++) {
            int s = (cur + i) % NAMES.length;
            if (available(c, s)) return s;
        }
        return 0;
    }

    /** A tile source whose URLs end with an API key. */
    private static OnlineTileSourceBase keyed(String name, int min, int max, String base, final String query) {
        return new OnlineTileSourceBase(name, min, max, 256, ".png", new String[]{base}, "") {
            @Override
            public String getTileURLString(long idx) {
                return getBaseUrl() + MapTileIndex.getZoom(idx) + "/" + MapTileIndex.getX(idx) + "/"
                        + MapTileIndex.getY(idx) + ".png" + query;
            }
        };
    }

    static ITileSource source(Context c, int s) {
        switch (s) {
            case 1: return TileSourceFactory.MAPNIK;
            case 2: return CYCLOSM;
            case 3: return keyed("OS-Outdoor", 7, 20, "https://api.os.uk/maps/raster/v1/zxy/Outdoor_3857/", "?key=" + osKey(c));
            case 4: return keyed("TF-cycle", 0, 22, "https://tile.thunderforest.com/cycle/", "?apikey=" + tfKey(c));
            case 5: return keyed("TF-outdoors", 0, 22, "https://tile.thunderforest.com/outdoors/", "?apikey=" + tfKey(c));
            default: return TileSourceFactory.OpenTopo;
        }
    }

    static String attribution(Context c) {
        int s = style(c);
        String a = s == 1 ? "© OpenStreetMap contributors" : s == 2 ? "© CyclOSM · OSM contributors"
                : s == 3 || s == 6 || s == 7 ? "Contains OS data © Crown copyright and database rights"
                : s >= 4 ? "Maps © Thunderforest · Data © OpenStreetMap contributors"
                : "© OpenStreetMap contributors · OpenTopoMap (CC-BY-SA)";
        if (prefs(c).getBoolean("trails", false)) a += " · waymarkedtrails.org";
        return a;
    }

    /** Applies the chosen style and, if switched on, the marked hiking/cycling routes overlay. */
    static void apply(Context c, MapView map) {
        map.setTileSource(source(c, style(c)));
        List<Overlay> old = new ArrayList<>();
        for (Overlay o : map.getOverlays()) {
            if (o instanceof TilesOverlay) old.add(o);
            if (o instanceof OsExplorerOverlay) { ((OsExplorerOverlay) o).shutdown(); old.add(o); }
        }
        map.getOverlays().removeAll(old);
        if (prefs(c).getBoolean("trails", false)) {
            boolean bike = "bike".equals(prefs(c).getString("mode", "walk"));
            TilesOverlay t = new TilesOverlay(new MapTileProviderBasic(c.getApplicationContext(), bike ? CYCLING : HIKING), c);
            t.setLoadingBackgroundColor(Color.TRANSPARENT);
            t.setLoadingLineColor(Color.TRANSPARENT);
            map.getOverlays().add(0, t);
        }
        // OS Explorer: rebuilt from OS's British-grid squares and laid over the Topo map.
        if (style(c) == 6) map.getOverlays().add(0, OsExplorerOverlay.explorer(c, map, osKey(c)));
        // OS Landranger: the same, but stopping at the 1:50 000 map (zoom 6) however far you zoom in.
        if (style(c) == 7) map.getOverlays().add(0, OsExplorerOverlay.landranger(c, map, osKey(c)));
        map.getOverlayManager().getTilesOverlay().setColorFilter(
                prefs(c).getBoolean("night", false) ? NIGHT : null);
        map.getOverlayManager().getTilesOverlay().setLoadingBackgroundColor(0xFF0F1412);
        map.getOverlayManager().getTilesOverlay().setLoadingLineColor(0xFF1A211D);
        map.invalidate();
    }

    /** Inverts the light map and lifts it a little: dark land, light lines. */
    static final android.graphics.ColorMatrixColorFilter NIGHT = new android.graphics.ColorMatrixColorFilter(new float[]{
            -0.85f, 0, 0, 0, 235,
            0, -0.85f, 0, 0, 240,
            0, 0, -0.85f, 0, 238,
            0, 0, 0, 1, 0});
}
