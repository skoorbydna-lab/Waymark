package uk.skoorbydna.waymark.watch;

import android.content.Context;

import org.osmdroid.config.Configuration;
import org.osmdroid.config.IConfigurationProvider;

import java.io.File;

/** Map tile settings: tiles you've viewed are cached so those areas work offline. */
final class MapSetup {
    private static boolean done;

    static void init(Context c) {
        if (done) return;
        done = true;
        IConfigurationProvider cfg = Configuration.getInstance();
        cfg.load(c, c.getSharedPreferences("osmdroid", Context.MODE_PRIVATE));
        cfg.setUserAgentValue(c.getPackageName());
        File base = new File(c.getFilesDir(), "osmdroid");
        cfg.setOsmdroidBasePath(base);
        cfg.setOsmdroidTileCache(new File(base, "tiles"));
        cfg.setTileFileSystemCacheMaxBytes(150L * 1024 * 1024);
        cfg.setTileFileSystemCacheTrimBytes(150L * 1024 * 1024 * 5 / 6);
    }
}
