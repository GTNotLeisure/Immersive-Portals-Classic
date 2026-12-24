package dev.immersiveportals.classic.core.geom;

import java.util.Arrays;
import java.util.Comparator;

import dev.immersiveportals.classic.core.math.Frame3D;
import dev.immersiveportals.classic.core.math.Vec3D;

public class ConvexSection {

    private static final Comparator<Vec3D> ORDER = Comparator.comparingDouble(Vec3D::x)
        .thenComparingDouble(Vec3D::y);
    private final Frame3D frame;
    private final CylinderShape bend;
    private final int clipAxis;
    private final double minimum;
    private final double maximum;
    private final double scaleU;
    private final double scaleV;
    private final Vec3D[] corners = new Vec3D[8];
    private final Vec3D[] points = new Vec3D[32];
    private final Vec3D[] hull = new Vec3D[66];
    private final Vec3D[] clipped = new Vec3D[36];
    private final Vec3D[] facing = new Vec3D[36];
    private int size;
    private int count;

    private ConvexSection(Frame3D frame, CylinderShape bend, double minimum, double maximum, double scaleU,
        double scaleV) {
        this.frame = frame;
        this.bend = bend;
        clipAxis = bend == null ? 2 : 1;
        this.minimum = minimum;
        this.maximum = maximum;
        this.scaleU = scaleU;
        this.scaleV = scaleV;
    }

    public static ConvexSection cylindrical(Frame3D frame, CylinderShape cylinder) {
        return new ConvexSection(
            frame,
            cylinder,
            cylinder.bounds()
                .minV(),
            cylinder.bounds()
                .maxV(),
            1,
            1);
    }

    public static ConvexSection planar(Frame3D frame, double clearance, double scaleU, double scaleV) {
        return new ConvexSection(frame, null, 0, clearance, scaleU, scaleV);
    }

    public int box(Vec3D center, Vec3D half, double inset) {
        size = 0;
        double low = minimum + inset, high = maximum - inset;
        if (high <= low) {
            count = 0;
            return 0;
        }
        for (int i = 0; i < 8; i++) {
            var point = frame.toLocal(
                center.add(
                    (i & 1) == 0 ? -half.x() : half.x(),
                    (i & 2) == 0 ? -half.y() : half.y(),
                    (i & 4) == 0 ? -half.z() : half.z()));
            corners[i] = point;
            collect(point, low, high);
            for (int bit = 1; bit < 8; bit <<= 1) if ((i & bit) != 0) intersect(point, corners[i ^ bit], low, high);
        }
        count = convexHull();
        return count;
    }

    public int triangle(Vec3D a, Vec3D b, Vec3D c, double margin) {
        size = 0;
        double low = minimum - margin, high = maximum + margin;
        corners[0] = frame.toLocal(a);
        corners[1] = frame.toLocal(b);
        corners[2] = frame.toLocal(c);
        for (int i = 0; i < 3; i++) {
            collect(corners[i], low, high);
            intersect(corners[i], corners[(i + 1) % 3], low, high);
        }
        count = convexHull();
        return count;
    }

    public Vec3D vertex(int index) {
        return hull[index];
    }

    private void collect(Vec3D point, double min, double max) {
        double value = point.get(clipAxis);
        if (value >= min && value <= max) add(point);
    }

    private void intersect(Vec3D a, Vec3D b, double min, double max) {
        double from = a.get(clipAxis), to = b.get(clipAxis);
        double lo = Math.min(from, to), hi = Math.max(from, to);
        if (lo < min && min < hi) add(a.lerp(b, (min - from) / (to - from)));
        if (lo < max && max < hi) add(a.lerp(b, (max - from) / (to - from)));
    }

    private void add(Vec3D point) {
        if (bend != null) {
            double sign = Math.signum(bend.radius());
            points[size++] = new Vec3D(
                (point.x() - bend.bounds()
                    .centerU()) * sign,
                (point.z() + bend.radius()) * sign,
                0);
        } else if (scaleU != 1 || scaleV != 1) {
            points[size++] = new Vec3D(point.x() * scaleU, point.y() * scaleV, 0);
        } else points[size++] = point;
    }

    private static double turn(Vec3D a, Vec3D b, Vec3D c) {
        return (b.x() - a.x()) * (c.y() - a.y()) - (b.y() - a.y()) * (c.x() - a.x());
    }

    private int convexHull() {
        Arrays.sort(points, 0, size, ORDER);
        int n = 0;
        for (int i = 0; i < size; i++) {
            while (n > 1 && turn(hull[n - 2], hull[n - 1], points[i]) <= 0) n--;
            hull[n++] = points[i];
        }
        int end = n;
        for (int i = size - 2; i >= 0; i--) {
            while (n > end && turn(hull[n - 2], hull[n - 1], points[i]) <= 0) n--;
            hull[n++] = points[i];
        }
        return n > 1 ? n - 1 : n;
    }

    public boolean ring(double inner, double outer, double epsilon) {
        return radial(hull, count, inner, outer, epsilon);
    }

    public boolean ellipse(double floor, double radius, double epsilon) {
        if (floor <= -radius) return ring(0, radius, epsilon);
        int n = cut(hull, count, clipped, 0, 1, floor);
        return radial(clipped, n, 0, radius, epsilon);
    }

    /**
     * Clip to the approached side first. A partial bend can span the wrap seam, so each angular half
     * is clipped separately. A zero-thickness shell still needs a non-tangent intersection.
     */
    public boolean cylinder(double clearance, Vec3D direction, double epsilon) {
        if (count == 0 || bend == null) return false;
        int n = count;
        var source = hull;
        if (direction != null) {
            n = cut(hull, n, facing, -direction.dot(frame.axisU()), -direction.dot(frame.normal()), 0);
            if (n < 3) return false;
            source = facing;
        }
        double inner = Math.abs(bend.radius()), outer = Math.abs(bend.radius() + clearance);
        double lo = Math.min(inner, outer), hi = Math.max(inner, outer);
        if (bend.closed()) return radial(source, n, lo, hi, epsilon);
        double half = Math.abs(bend.angleRadians()) * .5;
        return sector(source, n, 1, half, lo, hi, epsilon) || sector(source, n, -1, half, lo, hi, epsilon);
    }

    private boolean sector(Vec3D[] source, int n, int side, double half, double lo, double hi, double epsilon) {
        int length = cut(source, n, clipped, side, 0, 0);
        length = cut(clipped, length, points, -side * Math.cos(half), Math.sin(half), 0);
        return radial(points, length, lo, hi, epsilon);
    }

    private static int cut(Vec3D[] source, int count, Vec3D[] out, double x, double y, double offset) {
        if (count == 0) return 0;
        int n = 0;
        var a = source[count - 1];
        double d = a.x() * x + a.y() * y - offset;
        for (int i = 0; i < count; i++) {
            var b = source[i];
            double t = b.x() * x + b.y() * y - offset;
            if (d * t < 0) out[n++] = a.lerp(b, d / (d - t));
            if (t >= 0) out[n++] = b;
            a = b;
            d = t;
        }
        return n;
    }

    /**
     * A convex section reaches every radius between its nearest edge and farthest vertex.
     */
    private static boolean radial(Vec3D[] polygon, int count, double lo, double hi, double epsilon) {
        if (count == 0) return false;
        boolean inside = count >= 3;
        double min = Double.POSITIVE_INFINITY, max = 0;
        var a = polygon[count - 1];
        for (int i = 0; i < count; i++) {
            var b = polygon[i];
            if (a.x() * b.y() < a.y() * b.x()) inside = false;
            double dx = b.x() - a.x(), dy = b.y() - a.y(), d = dx * dx + dy * dy;
            double t = d == 0 ? 0 : Math.max(0, Math.min(1, -(dx * a.x() + dy * a.y()) / d));
            double x = a.x() + dx * t, y = a.y() + dy * t;
            min = Math.min(min, x * x + y * y);
            max = Math.max(max, a.x() * a.x() + a.y() * a.y());
            a = b;
        }
        return max > (lo + epsilon) * (lo + epsilon) && (inside || min < (hi - epsilon) * (hi - epsilon));
    }
}
