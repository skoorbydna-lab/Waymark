package uk.skoorbydna.waymark;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;

import org.osmdroid.tileprovider.MapTileProviderBasic;
import org.osmdroid.tileprovider.tilesource.ITileSource;
import org.osmdroid.tileprovider.tilesource.TileSourceFactory;
import org.osmdroid.tileprovider.tilesource.XYTileSource;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.Overlay;
import org.osmdroid.views.overlay.TilesOverlay;

import java.util.ArrayList;
import java.util.List;

/** The free map styles (no account or key needed) and the marked-trails overlay. */
final class MapStyles {
    static final String[] NAMES = {"Topo", "Street", "Cycle"};

    static final XYTileSource CYCLOSM = new XYTileSource("CyclOSM", 0, 20, 256, ".png", new String[]{
            "https://a.tile-cyclosm.openstreetmap.fr/cyclosm/",
            "https://b.tile-cyclosm.openstreetmap.fr/cyclosm/",
            "https://c.tile-cyclosm.openstreetmap.fr/cyclosm/"}, "© CyclOSM · OpenStreetMap contributors");
    static final XYTileSource HIKING = new XYTileSource("WMT-hiking", 0, 18, 256, ".png",
            new String[]{"https://tile.waymarkedtrails.org/hiking/"}, "© waymarkedtrails.org");
    static final XYTileSource CYCLING = new XYTileSource("WMT-cycling", 0, 18, 256, ".png",
            new String[]{"https://tile.waymarkedtrails.org/cycling/"}, "© waymarkedtrails.org");

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("waymark", Context.MODE_PRIVATE); }

    static int style(Context c) { return prefs(c).getInt("style", 0); }

    static ITileSource source(int s) {
        if (s == 1) return TileSourceFactory.MAPNIK;
        if (s == 2) return CYCLOSM;
        return TileSourceFactory.OpenTopo;
    }

    static String attribution(Context c) {
        int s = style(c);
        String a = s == 1 ? "© OpenStreetMap contributors" : s == 2 ? "© CyclOSM · OSM contributors"
                : "© OpenStreetMap contributors · OpenTopoMap (CC-BY-SA)";
        if (prefs(c).getBoolean("trails", false)) a += " · waymarkedtrails.org";
        return a;
    }

    /** Applies the chosen style and, if switched on, the marked hiking/cycling routes overlay. */
    static void apply(Context c, MapView map) {
        map.setTileSource(source(style(c)));
        List<Overlay> old = new ArrayList<>();
        for (Overlay o : map.getOverlays()) if (o instanceof TilesOverlay) old.add(o);
        map.getOverlays().removeAll(old);
        if (prefs(c).getBoolean("trails", false)) {
            boolean bike = "bike".equals(prefs(c).getString("mode", "walk"));
            TilesOverlay t = new TilesOverlay(new MapTileProviderBasic(c.getApplicationContext(), bike ? CYCLING : HIKING), c);
            t.setLoadingBackgroundColor(Color.TRANSPARENT);
            t.setLoadingLineColor(Color.TRANSPARENT);
            map.getOverlays().add(0, t);
        }
        map.invalidate();
    }
}
