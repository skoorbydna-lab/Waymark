package uk.skoorbydna.waymark.watch;

import android.app.Application;

import uk.skoorbydna.waymark.core.Units;

public class WaymarkApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        Units.imperial = getSharedPreferences("waymark", MODE_PRIVATE).getBoolean("imperial", false);
        // If the app crashes, keep the error so it can be shown (and sent to Claude) next time.
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try {
                java.io.StringWriter sw = new java.io.StringWriter();
                e.printStackTrace(new java.io.PrintWriter(sw));
                String text = "Waymark " + versionName() + "\n" + sw;
                try (java.io.FileOutputStream o = new java.io.FileOutputStream(new java.io.File(getFilesDir(), "crash.txt"))) {
                    o.write(text.getBytes("UTF-8"));
                }
            } catch (Exception ignored) { }
            if (prev != null) prev.uncaughtException(t, e);
        });
    }

    private String versionName() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception e) { return "?"; }
    }

    /** Returns and clears the last crash report, or null. */
    static String takeCrash(android.content.Context c) {
        java.io.File f = new java.io.File(c.getFilesDir(), "crash.txt");
        if (!f.exists()) return null;
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            byte[] b = new byte[(int) Math.min(f.length(), 20000)];
            int n = in.read(b);
            return new String(b, 0, Math.max(0, n), "UTF-8");
        } catch (Exception e) {
            return null;
        } finally {
            f.delete();
        }
    }
}
