package uk.skoorbydna.waymark.core;

/**
 * GPS (WGS84) latitude/longitude to British National Grid (OSGB36) easting/northing.
 * Uses the standard 7-parameter Helmert shift, accurate to a few metres – fine for showing OS maps.
 */
public final class OsGrid {
    private OsGrid() { }

    /** Returns {easting, northing} in metres. */
    public static double[] toGrid(double latDeg, double lonDeg) {
        // 1. WGS84 lat/lon -> cartesian (GRS80/WGS84 ellipsoid, height 0).
        double a1 = 6378137.0, b1 = 6356752.314245;
        double e21 = 1 - (b1 * b1) / (a1 * a1);
        double phi = Math.toRadians(latDeg), lam = Math.toRadians(lonDeg);
        double sp = Math.sin(phi), cp = Math.cos(phi);
        double nu1 = a1 / Math.sqrt(1 - e21 * sp * sp);
        double x1 = nu1 * cp * Math.cos(lam), y1 = nu1 * cp * Math.sin(lam), z1 = (1 - e21) * nu1 * sp;

        // 2. Helmert transform WGS84 -> OSGB36.
        double tx = -446.448, ty = 125.157, tz = -542.060;
        double s = 20.4894e-6;
        double rx = Math.toRadians(-0.1502 / 3600), ry = Math.toRadians(-0.2470 / 3600), rz = Math.toRadians(-0.8421 / 3600);
        double x2 = tx + (1 + s) * x1 - rz * y1 + ry * z1;
        double y2 = ty + rz * x1 + (1 + s) * y1 - rx * z1;
        double z2 = tz - ry * x1 + rx * y1 + (1 + s) * z1;

        // 3. Cartesian -> lat/lon on Airy 1830.
        double a = 6377563.396, b = 6356256.909;
        double e2 = 1 - (b * b) / (a * a);
        double p = Math.sqrt(x2 * x2 + y2 * y2);
        double lat = Math.atan2(z2, p * (1 - e2));
        for (int i = 0; i < 10; i++) {
            double nu = a / Math.sqrt(1 - e2 * Math.sin(lat) * Math.sin(lat));
            double next = Math.atan2(z2 + e2 * nu * Math.sin(lat), p);
            if (Math.abs(next - lat) < 1e-12) { lat = next; break; }
            lat = next;
        }
        double lon = Math.atan2(y2, x2);
        return project(lat, lon);
    }

    /** OSGB36 lat/lon (radians) -> National Grid (Transverse Mercator). */
    public static double[] project(double phi, double lam) {
        double a = 6377563.396, b = 6356256.909, f0 = 0.9996012717;
        double phi0 = Math.toRadians(49), lam0 = Math.toRadians(-2);
        double n0 = -100000, e0 = 400000;
        double e2 = 1 - (b * b) / (a * a), n = (a - b) / (a + b), n2 = n * n, n3 = n2 * n;
        double sin = Math.sin(phi), cos = Math.cos(phi);
        double nu = a * f0 / Math.sqrt(1 - e2 * sin * sin);
        double rho = a * f0 * (1 - e2) / Math.pow(1 - e2 * sin * sin, 1.5);
        double eta2 = nu / rho - 1;
        double ma = (1 + n + (5.0 / 4) * n2 + (5.0 / 4) * n3) * (phi - phi0);
        double mb = (3 * n + 3 * n * n + (21.0 / 8) * n3) * Math.sin(phi - phi0) * Math.cos(phi + phi0);
        double mc = ((15.0 / 8) * n2 + (15.0 / 8) * n3) * Math.sin(2 * (phi - phi0)) * Math.cos(2 * (phi + phi0));
        double md = (35.0 / 24) * n3 * Math.sin(3 * (phi - phi0)) * Math.cos(3 * (phi + phi0));
        double m = b * f0 * (ma - mb + mc - md);
        double cos3 = cos * cos * cos, cos5 = cos3 * cos * cos;
        double tan2 = Math.tan(phi) * Math.tan(phi), tan4 = tan2 * tan2;
        double i1 = m + n0;
        double ii = (nu / 2) * sin * cos;
        double iii = (nu / 24) * sin * cos3 * (5 - tan2 + 9 * eta2);
        double iiia = (nu / 720) * sin * cos5 * (61 - 58 * tan2 + tan4);
        double iv = nu * cos;
        double v = (nu / 6) * cos3 * (nu / rho - tan2);
        double vi = (nu / 120) * cos5 * (5 - 18 * tan2 + tan4 + 14 * eta2 - 58 * tan2 * eta2);
        double dl = lam - lam0, dl2 = dl * dl, dl3 = dl2 * dl, dl4 = dl3 * dl, dl5 = dl4 * dl, dl6 = dl5 * dl;
        double north = i1 + ii * dl2 + iii * dl4 + iiia * dl6;
        double east = e0 + iv * dl + v * dl3 + vi * dl5;
        return new double[]{east, north};
    }
}
