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
    // Internal style numbers (kept from older versions so saved settings still work). Offered now:
    // 8 = OS (Outdoor › Landranger › Explorer by zoom), 0 = Topo, 5 = Thunderforest Outdoors, 4 = Thunderforest Cycle.
    static final String[] NAMES = {"Topo", "Street", "Cycle", "OS", "TF Cycle", "TF Outdoors", "OS Explorer", "OS Landranger", "OS"};
    static final int OS = 8, TOPO = 0, TF_OUTDOORS = 5, TF_CYCLE = 4;
    static final int OS_OUTDOOR = 3, OS_EXPLORER = 6, OS_LANDRANGER = 7;

    static boolean isOs(int s) { return s == OS || s == OS_OUTDOOR || s == OS_EXPLORER || s == OS_LANDRANGER; }

    /** Driving keeps its own map choice ("driveStyle"); everything else uses "style". */
    static String key(boolean drive) { return drive ? "driveStyle" : "style"; }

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
        if (s == TOPO) return true;
        if (isOs(s)) return !osKey(c).isEmpty();
        if (s == TF_OUTDOORS || s == TF_CYCLE) return !tfKey(c).isEmpty();
        return false;
    }

    static int style(Context c) { return style(c, false); }

    static int style(Context c, boolean drive) {
        SharedPreferences p = prefs(c);
        int s = p.getInt("style", 0);
        if (drive) s = p.getInt("driveStyle", s);
        if (s == 1 || s == 2) s = TOPO;            // Street / CyclOSM retired
        return available(c, s) ? s : TOPO;
    }

    /** Short name for buttons. */
    static String label(Context c) { return label(c, false); }

    static String label(Context c, boolean drive) {
        switch (style(c, drive)) {
            case OS: return "OS auto";
            case OS_OUTDOOR: return "OS Outdoor";
            case OS_LANDRANGER: return "OS Landranger";
            case OS_EXPLORER: return "OS Explorer";
            case TF_OUTDOORS: return "TF Outdoors";
            case TF_CYCLE: return "TF Cycle";
            default: return "Topo";
        }
    }

    static void pick(android.app.Activity a, Runnable changed) { pick(a, false, changed); }

    /** Map choice: OS (then Auto / Outdoor / Landranger / Explorer), Topo, or Thunderforest (then Outdoors / Cycle). */
    static void pick(android.app.Activity a, boolean drive, Runnable changed) {
        final String pk = key(drive);
        java.util.List<String> names = new java.util.ArrayList<>();
        java.util.List<Integer> ids = new java.util.ArrayList<>();
        names.add("OS" + (available(a, OS) ? "  › Auto / Outdoor / Landranger / Explorer" : "  – add an OS key in Settings"));
        ids.add(OS);
        names.add("Topo");
        ids.add(TOPO);
        names.add("Thunderforest" + (available(a, TF_OUTDOORS) ? "  › Outdoors / Cycle" : "  – add a Thunderforest key in Settings"));
        ids.add(-1);
        int cur = style(a, drive);
        int sel = isOs(cur) ? 0 : cur == TOPO ? 1 : 2;
        new android.app.AlertDialog.Builder(a)
                .setTitle(drive ? "Map for driving" : "Map")
                .setSingleChoiceItems(names.toArray(new String[0]), sel, (d, w) -> {
                    int id = ids.get(w);
                    if (id == -1) {
                        if (!available(a, TF_OUTDOORS)) return;
                        d.dismiss();
                        String[] sub = {"Outdoors (walking)", "Cycle (OpenCycleMap)"};
                        new android.app.AlertDialog.Builder(a).setTitle("Thunderforest")
                                .setSingleChoiceItems(sub, cur == TF_CYCLE ? 1 : 0, (d2, w2) -> {
                                    prefs(a).edit().putInt(pk, w2 == 1 ? TF_CYCLE : TF_OUTDOORS).apply();
                                    d2.dismiss();
                                    changed.run();
                                }).show();
                        return;
                    }
                    if (!available(a, id)) return;
                    if (id == OS) {
                        d.dismiss();
                        String[] sub = {"Auto – changes with zoom", "Outdoor – roads, clear at all zooms",
                                "Landranger 1:50 000", "Explorer 1:25 000"};
                        int[] subIds = {OS, OS_OUTDOOR, OS_LANDRANGER, OS_EXPLORER};
                        int ss = cur == OS_OUTDOOR ? 1 : cur == OS_LANDRANGER ? 2 : cur == OS_EXPLORER ? 3 : 0;
                        new android.app.AlertDialog.Builder(a).setTitle("OS map")
                                .setSingleChoiceItems(sub, ss, (d2, w2) -> {
                                    prefs(a).edit().putInt(pk, subIds[w2]).apply();
                                    d2.dismiss();
                                    changed.run();
                                }).show();
                        return;
                    }
                    prefs(a).edit().putInt(pk, id).apply();
                    d.dismiss();
                    changed.run();
                })
                .show();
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
            case 8:
            case 6:
            case 7:
            case 3: return keyed("OS-Outdoor", 7, 20, "https://api.os.uk/maps/raster/v1/zxy/Outdoor_3857/", "?key=" + osKey(c));
            case 4: return keyed("TF-cycle", 0, 22, "https://tile.thunderforest.com/cycle/", "?apikey=" + tfKey(c));
            case 5: return keyed("TF-outdoors", 0, 22, "https://tile.thunderforest.com/outdoors/", "?apikey=" + tfKey(c));
            default: return TileSourceFactory.OpenTopo;
        }
    }

    static String attribution(Context c) { return attribution(c, false); }

    static String attribution(Context c, boolean drive) {
        int s = style(c, drive);
        String a = s == 1 ? "© OpenStreetMap contributors" : s == 2 ? "© CyclOSM · OSM contributors"
                : s == 3 || s == 6 || s == 7 || s == 8 ? "Contains OS data © Crown copyright and database rights"
                : s >= 4 ? "Maps © Thunderforest · Data © OpenStreetMap contributors"
                : "© OpenStreetMap contributors · OpenTopoMap (CC-BY-SA)";
        if (prefs(c).getBoolean("trails", false)) a += " · waymarkedtrails.org";
        return a;
    }

    /** Applies the chosen style and, if switched on, the marked hiking/cycling routes overlay. */
    static void apply(Context c, MapView map) { apply(c, map, false); }

    static void apply(Context c, MapView map, boolean drive) {
        int st = style(c, drive);
        map.setTileSource(source(c, st));
        List<Overlay> old = new ArrayList<>();
        for (Overlay o : map.getOverlays()) {
            if (o instanceof TilesOverlay) old.add(o);
            if (o instanceof OsExplorerOverlay) { ((OsExplorerOverlay) o).shutdown(); old.add(o); }
        }
        map.getOverlays().removeAll(old);
        if (!drive && prefs(c).getBoolean("trails", false)) {
            boolean bike = "bike".equals(prefs(c).getString("mode", "walk"));
            TilesOverlay t = new TilesOverlay(new MapTileProviderBasic(c.getApplicationContext(), bike ? CYCLING : HIKING), c);
            t.setLoadingBackgroundColor(Color.TRANSPARENT);
            t.setLoadingLineColor(Color.TRANSPARENT);
            map.getOverlays().add(0, t);
        }
        // OS Explorer: rebuilt from OS's British-grid squares and laid over the Topo map.
        if (st == OS) map.getOverlays().add(0, OsExplorerOverlay.auto(c, map, osKey(c)));
        if (st == OS_EXPLORER) map.getOverlays().add(0, OsExplorerOverlay.explorer(c, map, osKey(c)));
        if (st == OS_LANDRANGER) map.getOverlays().add(0, OsExplorerOverlay.landranger(c, map, osKey(c)));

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
