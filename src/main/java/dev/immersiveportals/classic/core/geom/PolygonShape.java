// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.core.geom;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class PolygonShape implements Shape2D {

    public static final String KIND = "polygon";

    private final double[] coords;
    private final double[] triangles;
    private final Rect2D bounds;
    private final double area;
    private final boolean convex;

    private PolygonShape(double[] ccwCoords) {
        this.coords = ccwCoords;
        this.triangles = EarClipper.triangulate(ccwCoords);
        double minU = Double.POSITIVE_INFINITY, minV = Double.POSITIVE_INFINITY;
        double maxU = Double.NEGATIVE_INFINITY, maxV = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < ccwCoords.length; i += 2) {
            minU = Math.min(minU, ccwCoords[i]);
            maxU = Math.max(maxU, ccwCoords[i]);
            minV = Math.min(minV, ccwCoords[i + 1]);
            maxV = Math.max(maxV, ccwCoords[i + 1]);
        }
        this.bounds = new Rect2D(minU, minV, maxU, maxV);
        this.area = Math.abs(signedArea(ccwCoords));
        this.convex = convex(ccwCoords);
    }

    public static PolygonShape of(double[] coords) {
        double[] cleaned = clean(coords);
        if (cleaned.length < 6) {
            throw new IllegalArgumentException("polygon needs at least 3 non-collinear vertices");
        }
        if (signedArea(cleaned) < 0) {
            cleaned = reverse(cleaned);
        }
        return new PolygonShape(cleaned);
    }

    public static PolygonShape of(List<Vec2D> vertices) {
        double[] c = new double[vertices.size() * 2];
        for (int i = 0; i < vertices.size(); i++) {
            c[i * 2] = vertices.get(i)
                .u();
            c[i * 2 + 1] = vertices.get(i)
                .v();
        }
        return of(c);
    }

    public static PolygonShape ellipse(double width, double height, int segments) {
        int n = Math.max(3, segments);
        double[] c = new double[n * 2];
        for (int i = 0; i < n; i++) {
            double a = (Math.PI * 2.0 * i) / n;
            c[i * 2] = Math.cos(a) * width * 0.5;
            c[i * 2 + 1] = Math.sin(a) * height * 0.5;
        }
        return of(c);
    }

    @Override
    public String kind() {
        return KIND;
    }

    public double[] coordinates() {
        return coords.clone();
    }

    public int vertexCount() {
        return coords.length / 2;
    }

    /**
     * Only a proven convex outline admits a projected box by testing its vertices alone.
     */
    public boolean isConvex() {
        return convex;
    }

    private static boolean convex(double[] points) {
        int n = points.length;
        double x = points[0] - points[n - 2], y = points[1] - points[n - 1];
        boolean wrapped = false;
        for (int i = 0; i < n; i += 2) {
            int j = i + 2 == n ? 0 : i + 2;
            double dx = points[j] - points[i], dy = points[j + 1] - points[i + 1];
            double left = x * dy, right = y * dx;
            if (!(left - right > 8 * Math.ulp(Math.abs(left) + Math.abs(right)))) return false;
            /*
             * Reject star polygons whose edges complete multiple revolutions despite consistent turns.
             */
            if (y <= 0 && dy > 0) {
                if (wrapped) return false;
                wrapped = true;
            }
            x = dx;
            y = dy;
        }
        return wrapped;
    }

    public List<Vec2D> vertices() {
        List<Vec2D> out = new ArrayList<>(coords.length / 2);
        for (int i = 0; i < coords.length; i += 2) {
            out.add(new Vec2D(coords[i], coords[i + 1]));
        }
        return out;
    }

    @Override
    public boolean contains(double u, double v) {
        if (!bounds.contains(u, v)) {
            return false;
        }
        boolean inside = false;
        int n = coords.length / 2;
        for (int i = 0, j = n - 1; i < n; j = i++) {
            double ui = coords[i * 2], vi = coords[i * 2 + 1];
            double uj = coords[j * 2], vj = coords[j * 2 + 1];
            if ((vi > v) != (vj > v)) {
                double cross = (uj - ui) * (v - vi) / (vj - vi) + ui;
                if (u < cross) {
                    inside = !inside;
                }
            }
        }
        return inside;
    }

    @Override
    public Rect2D bounds() {
        return bounds;
    }

    @Override
    public double area() {
        return area;
    }

    @Override
    public double[] triangles() {
        return triangles.clone();
    }

    @Override
    public int triangleCount() {
        return triangles.length / 6;
    }

    @Override
    public boolean overlaps(Rect2D rect) {
        if (!bounds.overlaps(rect)) {
            return false;
        }
        for (int i = 0; i < triangles.length; i += 6) {
            if (TriangleRect.overlaps(triangles, i, rect)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public PolygonShape scaled(double su, double sv) {
        double[] c = coords.clone();
        for (int i = 0; i < c.length; i += 2) {
            c[i] *= su;
            c[i + 1] *= sv;
        }
        return of(c);
    }

    @Override
    public PolygonShape translated(double du, double dv) {
        double[] c = coords.clone();
        for (int i = 0; i < c.length; i += 2) {
            c[i] += du;
            c[i + 1] += dv;
        }
        return new PolygonShape(c);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof PolygonShape p && Arrays.equals(coords, p.coords);
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(coords);
    }

    @Override
    public String toString() {
        return "PolygonShape" + vertices();
    }

    public static double signedArea(double[] c) {
        double a = 0;
        int n = c.length / 2;
        for (int i = 0, j = n - 1; i < n; j = i++) {
            a += (c[j * 2] * c[i * 2 + 1]) - (c[i * 2] * c[j * 2 + 1]);
        }
        return a * 0.5;
    }

    private static double[] reverse(double[] c) {
        int n = c.length / 2;
        double[] r = new double[c.length];
        for (int i = 0; i < n; i++) {
            r[i * 2] = c[(n - 1 - i) * 2];
            r[i * 2 + 1] = c[(n - 1 - i) * 2 + 1];
        }
        return r;
    }

    private static double[] clean(double[] c) {
        if (c.length % 2 != 0) {
            throw new IllegalArgumentException("odd coordinate count");
        }
        List<double[]> pts = new ArrayList<>();
        for (int i = 0; i < c.length; i += 2) {
            if (!Double.isFinite(c[i]) || !Double.isFinite(c[i + 1])) {
                throw new IllegalArgumentException("non-finite vertex");
            }
            double[] p = { c[i], c[i + 1] };
            if (!pts.isEmpty()) {
                double[] last = pts.get(pts.size() - 1);
                if (Math.abs(last[0] - p[0]) < 1.0e-9 && Math.abs(last[1] - p[1]) < 1.0e-9) {
                    continue;
                }
            }
            pts.add(p);
        }
        if (pts.size() > 1) {
            double[] first = pts.get(0), last = pts.get(pts.size() - 1);
            if (Math.abs(last[0] - first[0]) < 1.0e-9 && Math.abs(last[1] - first[1]) < 1.0e-9) {
                pts.remove(pts.size() - 1);
            }
        }
        boolean changed = true;
        while (changed && pts.size() >= 3) {
            changed = false;
            for (int i = 0; i < pts.size(); i++) {
                double[] a = pts.get((i + pts.size() - 1) % pts.size());
                double[] b = pts.get(i);
                double[] d = pts.get((i + 1) % pts.size());
                double cross = (b[0] - a[0]) * (d[1] - a[1]) - (b[1] - a[1]) * (d[0] - a[0]);
                if (Math.abs(cross) < 1.0e-12) {
                    pts.remove(i);
                    changed = true;
                    break;
                }
            }
        }
        double[] out = new double[pts.size() * 2];
        for (int i = 0; i < pts.size(); i++) {
            out[i * 2] = pts.get(i)[0];
            out[i * 2 + 1] = pts.get(i)[1];
        }
        return out;
    }
}
