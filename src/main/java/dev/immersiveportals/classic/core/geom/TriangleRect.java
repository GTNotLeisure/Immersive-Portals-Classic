// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.core.geom;

public class TriangleRect {

    private TriangleRect() {}

    public static boolean overlaps(double[] t, int off, Rect2D r) {
        double ax = t[off], ay = t[off + 1], bx = t[off + 2], by = t[off + 3], cx = t[off + 4], cy = t[off + 5];
        if (Math.max(ax, Math.max(bx, cx)) <= r.minU() || Math.min(ax, Math.min(bx, cx)) >= r.maxU()) {
            return false;
        }
        if (Math.max(ay, Math.max(by, cy)) <= r.minV() || Math.min(ay, Math.min(by, cy)) >= r.maxV()) {
            return false;
        }
        return !separates(ax, ay, bx, by, cx, cy, r) && !separates(bx, by, cx, cy, ax, ay, r)
            && !separates(cx, cy, ax, ay, bx, by, r);
    }

    private static boolean separates(double px, double py, double qx, double qy, double ox, double oy, Rect2D r) {
        double nx = qy - py, ny = px - qx;
        double triSide = nx * (ox - px) + ny * (oy - py);
        double sign = Math.signum(triSide);
        if (sign == 0) {
            return false;
        }
        double[] xs = { r.minU(), r.maxU(), r.maxU(), r.minU() };
        double[] ys = { r.minV(), r.minV(), r.maxV(), r.maxV() };
        for (int i = 0; i < 4; i++) {
            double s = nx * (xs[i] - px) + ny * (ys[i] - py);
            if (s * sign > 0) {
                return false;
            }
        }
        return true;
    }
}
