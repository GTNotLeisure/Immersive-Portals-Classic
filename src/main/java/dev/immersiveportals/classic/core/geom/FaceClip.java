package dev.immersiveportals.classic.core.geom;

import dev.immersiveportals.classic.core.math.Box3D;
import dev.immersiveportals.classic.core.math.Plane3D;
import dev.immersiveportals.classic.core.math.Vec3D;

public class FaceClip {

    private static final double EPSILON = 1e-8;
    private final Vec3D[] input = new Vec3D[12];
    private final Vec3D[] scratch = new Vec3D[12];

    public record Face(Vec3D a, Vec3D b, Vec3D c, Vec3D d, Vec3D normal, Box3D bounds) {

        public Face(Vec3D a, Vec3D b, Vec3D c, Vec3D d) {
            this(
                a,
                b,
                c,
                d,
                b.sub(a)
                    .cross(d.sub(a))
                    .normalized(),
                Box3D.of(a, c)
                    .union(Box3D.of(b, d)));
        }

        public boolean intersects(Box3D box) {
            if (bounds.minX() > box.maxX() + EPSILON || bounds.maxX() < box.minX() - EPSILON
                || bounds.minY() > box.maxY() + EPSILON
                || bounds.maxY() < box.minY() - EPSILON
                || bounds.minZ() > box.maxZ() + EPSILON
                || bounds.maxZ() < box.minZ() - EPSILON) return false;
            double distance = normal.dot(
                box.center()
                    .sub(a));
            double extent = (Math.abs(normal.x()) * box.sizeX() + Math.abs(normal.y()) * box.sizeY()
                + Math.abs(normal.z()) * box.sizeZ()) * .5;
            // A volume entirely on the camera side of the cut never contributes an exposed face.
            return distance < extent - EPSILON && distance >= -extent - EPSILON;
        }
    }

    public int clip(Face face, Box3D box) {
        return clip(face, box, null, null, true);
    }

    /** Keep two additional half-spaces. A face lying exactly on a shared diagonal belongs to one prism. */
    public int clip(Face face, Box3D box, Plane3D diagonal, Plane3D surface, boolean includeDiagonal) {
        if (!face.intersects(box)) return 0;
        input[0] = face.a();
        input[1] = face.b();
        input[2] = face.c();
        input[3] = face.d();
        int n = clip(input, scratch, 4, 0, box.minX(), 1);
        n = clip(scratch, input, n, 0, box.maxX(), -1);
        n = clip(input, scratch, n, 1, box.minY(), 1);
        n = clip(scratch, input, n, 1, box.maxY(), -1);
        n = clip(input, scratch, n, 2, box.minZ(), 1);
        n = clip(scratch, input, n, 2, box.maxZ(), -1);
        if (diagonal != null && surface != null) {
            n = clip(input, scratch, n, diagonal, includeDiagonal);
            n = clip(scratch, input, n, surface, false);
        }
        if (n < 3) return 0;
        double area = 0;
        for (int i = 2; i < n; i++) area += input[i - 1].sub(input[0])
            .cross(input[i].sub(input[0]))
            .dot(face.normal());
        return area > 1e-12 ? n : 0;
    }

    public Vec3D point(int index) {
        return input[index];
    }

    private static int clip(Vec3D[] source, Vec3D[] target, int count, int axis, double limit, int side) {
        if (count < 3) return 0;
        var a = source[count - 1];
        double d = signed(a, axis, limit, side);
        int n = 0;
        for (int i = 0; i < count; i++) {
            var b = source[i];
            double t = signed(b, axis, limit, side);
            if (d * t < 0) target[n++] = a.lerp(b, d / (d - t));
            if (t >= 0) target[n++] = b;
            a = b;
            d = t;
        }
        return n;
    }

    private static int clip(Vec3D[] source, Vec3D[] target, int count, Plane3D plane, boolean includeBoundary) {
        if (count < 3) return 0;
        var a = source[count - 1];
        double d = plane.signedDistance(a);
        boolean inside = false;
        int n = 0;
        for (int i = 0; i < count; i++) {
            var b = source[i];
            double t = plane.signedDistance(b);
            if (t > EPSILON) inside = true;
            if (d > EPSILON && t < -EPSILON || t > EPSILON && d < -EPSILON) target[n++] = a.lerp(b, d / (d - t));
            if (t >= -EPSILON) target[n++] = b;
            a = b;
            d = t;
        }
        return includeBoundary || inside ? n : 0;
    }

    private static double signed(Vec3D point, int axis, double limit, int side) {
        double value = point.get(axis) - limit;
        return Math.abs(value) <= EPSILON ? 0 : side * value;
    }
}
