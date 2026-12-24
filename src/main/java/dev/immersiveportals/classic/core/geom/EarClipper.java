// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.core.geom;

public class EarClipper {

    private EarClipper() {}

    public static double[] triangulate(double[] c) {
        int n = c.length / 2;
        int[] idx = new int[n];
        for (int i = 0; i < n; i++) {
            idx[i] = i;
        }
        double[] out = new double[(n - 2) * 6];
        int o = 0;
        int remaining = n;
        int guard = 0;
        int i = 0;
        while (remaining > 3 && guard < remaining * remaining + 16) {
            guard++;
            int prev = idx[(i + remaining - 1) % remaining];
            int curr = idx[i % remaining];
            int next = idx[(i + 1) % remaining];
            if (isEar(c, idx, remaining, prev, curr, next)) {
                o = emit(c, out, o, prev, curr, next);
                int pos = i % remaining;
                System.arraycopy(idx, pos + 1, idx, pos, remaining - pos - 1);
                remaining--;
                guard = 0;
                if (i >= remaining) {
                    i = 0;
                }
            } else {
                i = (i + 1) % remaining;
            }
        }
        if (remaining > 3) {
            for (int k = 1; k + 1 < remaining; k++) {
                o = emit(c, out, o, idx[0], idx[k], idx[k + 1]);
            }
        } else {
            o = emit(c, out, o, idx[0], idx[1], idx[2]);
        }
        if (o != out.length) {
            double[] trimmed = new double[o];
            System.arraycopy(out, 0, trimmed, 0, o);
            return trimmed;
        }
        return out;
    }

    private static int emit(double[] c, double[] out, int o, int a, int b, int d) {
        out[o++] = c[a * 2];
        out[o++] = c[a * 2 + 1];
        out[o++] = c[b * 2];
        out[o++] = c[b * 2 + 1];
        out[o++] = c[d * 2];
        out[o++] = c[d * 2 + 1];
        return o;
    }

    private static boolean isEar(double[] c, int[] idx, int remaining, int a, int b, int d) {
        double ax = c[a * 2], ay = c[a * 2 + 1];
        double bx = c[b * 2], by = c[b * 2 + 1];
        double dx = c[d * 2], dy = c[d * 2 + 1];
        double cross = (bx - ax) * (dy - ay) - (by - ay) * (dx - ax);
        if (cross <= 1.0e-12) {
            return false;
        }
        for (int k = 0; k < remaining; k++) {
            int p = idx[k];
            if (p == a || p == b || p == d) {
                continue;
            }
            if (pointInTriangle(c[p * 2], c[p * 2 + 1], ax, ay, bx, by, dx, dy)) {
                return false;
            }
        }
        return true;
    }

    private static boolean pointInTriangle(double px, double py, double ax, double ay, double bx, double by, double cx,
        double cy) {
        double d1 = (px - bx) * (ay - by) - (ax - bx) * (py - by);
        double d2 = (px - cx) * (by - cy) - (bx - cx) * (py - cy);
        double d3 = (px - ax) * (cy - ay) - (cx - ax) * (py - ay);
        boolean hasNeg = d1 < 0 || d2 < 0 || d3 < 0;
        boolean hasPos = d1 > 0 || d2 > 0 || d3 > 0;
        return !(hasNeg && hasPos);
    }
}
