package dev.immersiveportals.classic.core.geom;

import java.util.Arrays;
import java.util.function.Predicate;

import dev.immersiveportals.classic.core.math.Box3D;
import dev.immersiveportals.classic.core.math.Frame3D;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.math.Warp;

public class ApertureProjection {

    /*
     * Reserve one vertex per lower and upper bound pair plus four edges for each rectangle.
     */
    private static final int LIMITS = 2 * 6 + 2;
    private static final int CAPACITY = 4 + LIMITS * LIMITS / 4 + 4;
    private final Vec3D eye;
    private final Box3D source;
    private final double[] limits = new double[LIMITS * 4];
    private double[] polygon = new double[CAPACITY * 2];
    private double[] scratch = new double[CAPACITY * 2];
    private double[] footprint;
    private int count;
    private Vec3D offset;
    private Vec3D axisU;
    private Vec3D axisV;
    private Shape2D mesh;
    private double[] triangles;
    private Arc arc;

    public ApertureProjection(Vec3D eye, Box3D source) {
        this.eye = eye;
        this.source = source;
    }

    /*
     * Each box face bounds eye + (offset + u U + v V) / t, where 0 < t < 1.
     */
    public Vec3D witness(Frame3D frame, Shape2D shape, Warp toSource, Warp toTarget, Box3D target,
        Predicate<Vec3D> accepts) {
        if (target.isEmpty()) return null;
        offset = toSource.applyPoint(frame.origin())
            .sub(eye);
        axisU = toSource.applyVector(frame.axisU());
        axisV = toSource.applyVector(frame.axisV());
        if (shape instanceof CylinderShape) offset = offset.addScaled(
            axisU,
            shape.bounds()
                .centerU());
        limit(0, 0, 0, 0, 1);
        limit(1, 0, 0, 1, -1);
        box(2, source, eye, offset, axisU, axisV);
        box(
            8,
            target,
            toTarget.applyPoint(eye),
            toTarget.applyVector(offset),
            toTarget.applyVector(axisU),
            toTarget.applyVector(axisV));
        return select(
            shape,
            shape instanceof CylinderShape ? toSource.applyVector(frame.normal()) : null,
            toTarget,
            accepts);
    }

    /*
     * The same patch of the aperture must lie in both columns, with no projection from a viewer.
     */
    public boolean intersects(Frame3D frame, Shape2D shape, Warp toTarget, Box3D target) {
        if (target.isEmpty() || source.isEmpty()) return false;
        offset = frame.origin();
        axisU = frame.axisU();
        axisV = frame.axisV();
        var normal = frame.normal();
        boolean curved = shape instanceof CylinderShape;
        if (curved) offset = offset.addScaled(
            axisU,
            shape.bounds()
                .centerU());
        limit(0, 0, 0, 0, 0);
        limit(1, 0, 0, 0, 0);
        surfaceBox(2, source, offset, axisU, axisV, curved ? null : normal);
        surfaceBox(
            8,
            target,
            toTarget.applyPoint(offset),
            toTarget.applyVector(axisU),
            toTarget.applyVector(axisV),
            curved ? null
                : toTarget.applyDirection(normal)
                    .negate());
        return select(shape, normal, toTarget, null) != null;
    }

    private Vec3D select(Shape2D shape, Vec3D normal, Warp toTarget, Predicate<Vec3D> accepts) {
        if (shape instanceof CylinderShape cylinder) {
            if (arc == null) arc = new Arc();
            return arc.witness(cylinder, normal, toTarget, accepts);
        }
        var bounds = shape.bounds();
        rectangle(bounds);
        project(null);
        if (count < 3) return null;
        if (shape.isRectangular()) return center(accepts);
        if (shape instanceof AnnulusShape ring) return ellipse(bounds, ring.innerRatio(), 1, accepts);
        if (shape instanceof FramelessShape door) {
            clip(0, 1, -bounds.centerV() - door.bottom());
            return ellipse(bounds, 0, FramelessShape.ADMISSION, accepts);
        }
        int size = count;
        if (footprint == null || footprint.length < size * 2) footprint = new double[polygon.length];
        System.arraycopy(polygon, 0, footprint, 0, size * 2);
        if (shape instanceof RectUnionShape union) {
            for (var part : union.parts()) {
                restore(size);
                clip(1, 0, -part.minU());
                clip(-1, 0, part.maxU());
                clip(0, 1, -part.minV());
                clip(0, -1, part.maxV());
                var point = center(accepts);
                if (point != null) return point;
            }
        } else {
            if (mesh != shape) {
                triangles = shape.triangles();
                mesh = shape;
            }
            for (int i = 0; i < triangles.length; i += 6) {
                double ax = triangles[i], ay = triangles[i + 1], bx = triangles[i + 2], by = triangles[i + 3];
                double cx = triangles[i + 4], cy = triangles[i + 5];
                double sign = Math.signum((bx - ax) * (cy - ay) - (by - ay) * (cx - ax));
                if (sign == 0) continue;
                restore(size);
                edge(ax, ay, bx, by, sign);
                edge(bx, by, cx, cy, sign);
                edge(cx, cy, ax, ay, sign);
                var point = center(accepts);
                if (point != null) return point;
            }
        }
        return null;
    }

    private void box(int index, Box3D box, Vec3D origin, Vec3D start, Vec3D u, Vec3D v) {
        var min = box.corner(0);
        var max = box.corner(7);
        for (int axis = 0; axis < 3; axis++, index += 2) {
            limit(index, u.get(axis), v.get(axis), start.get(axis), origin.get(axis) - min.get(axis));
            limit(index + 1, -u.get(axis), -v.get(axis), -start.get(axis), max.get(axis) - origin.get(axis));
        }
    }

    /*
     * A planar face exactly on a column wall belongs only to the side open to traffic.
     */
    private void surfaceBox(int index, Box3D box, Vec3D start, Vec3D u, Vec3D v, Vec3D facing) {
        var min = box.corner(0);
        var max = box.corner(7);
        for (int axis = 0; axis < 3; axis++, index += 2) {
            double a = u.get(axis), b = v.get(axis);
            double low = start.get(axis) - min.get(axis), high = max.get(axis) - start.get(axis);
            if (facing != null && Math.abs(a) + Math.abs(b) < 1e-12) {
                a = b = 0;
                if (Math.abs(low) < 1e-8) low = facing.get(axis) > 0 ? 0 : -1;
                if (Math.abs(high) < 1e-8) high = facing.get(axis) < 0 ? 0 : -1;
            }
            limit(index, a, b, low, 0);
            limit(index + 1, -a, -b, high, 0);
        }
    }

    private void limit(int index, double u, double v, double constant, double depth) {
        int i = 4 * index;
        limits[i] = u;
        limits[i + 1] = v;
        limits[i + 2] = constant;
        limits[i + 3] = depth;
    }

    /*
     * Eliminate t by comparing every lower bound with every upper bound. Each pair clips one half-plane.
     */
    private void project(Arc curved) {
        for (int i = 0; i < limits.length && count >= 3; i += 4) {
            double lower = limits[i + 3];
            if (lower == 0) {
                if (curved == null) clip(limits[i], limits[i + 1], limits[i + 2]);
                else curved.add(limits[i], limits[i + 1], curved.normals[i / 4], limits[i + 2]);
            }
            if (lower <= 0) continue;
            for (int j = 0; j < limits.length && count >= 3; j += 4) {
                double upper = -limits[j + 3];
                if (upper <= 0) continue;
                double u = upper * limits[i] + lower * limits[j];
                double v = upper * limits[i + 1] + lower * limits[j + 1];
                double c = upper * limits[i + 2] + lower * limits[j + 2];
                if (curved == null) clip(u, v, c);
                else curved.add(u, v, upper * curved.normals[i / 4] + lower * curved.normals[j / 4], c);
            }
        }
    }

    private void rectangle(Rect2D rect) {
        count = 4;
        polygon[0] = polygon[6] = rect.minU();
        polygon[2] = polygon[4] = rect.maxU();
        polygon[1] = polygon[3] = rect.minV();
        polygon[5] = polygon[7] = rect.maxV();
    }

    private void restore(int size) {
        count = size;
        System.arraycopy(footprint, 0, polygon, 0, 2 * size);
    }

    private void edge(double ax, double ay, double bx, double by, double sign) {
        clip((ay - by) * sign, (bx - ax) * sign, (by * ax - bx * ay) * sign);
    }

    private void clip(double u, double v, double constant) {
        if (count < 3) return;
        if (scratch.length < count * 2 + 2) scratch = Arrays.copyOf(scratch, scratch.length * 2);
        int n = 0;
        double x = polygon[count * 2 - 2], y = polygon[count * 2 - 1];
        double before = u * x + v * y + constant;
        for (int i = 0; i < count * 2; i += 2) {
            double a = polygon[i], b = polygon[i + 1];
            double after = u * a + v * b + constant;
            if (before < 0 && after > 0 || before > 0 && after < 0) {
                double fraction = before / (before - after);
                scratch[n++] = x + (a - x) * fraction;
                scratch[n++] = y + (b - y) * fraction;
            }
            if (after >= 0) {
                scratch[n++] = a;
                scratch[n++] = b;
            }
            x = a;
            y = b;
            before = after;
        }
        var previous = polygon;
        polygon = scratch;
        scratch = previous;
        count = n / 2;
    }

    private Vec2D interior() {
        if (count < 3) return null;
        double u = 0, v = 0, area = 0;
        for (int i = 0; i < count * 2; i += 2) {
            u += polygon[i];
            v += polygon[i + 1];
            if (i >= 4) area += (polygon[i - 2] - polygon[0]) * (polygon[i + 1] - polygon[1])
                - (polygon[i - 1] - polygon[1]) * (polygon[i] - polygon[0]);
        }
        return area > 0 ? new Vec2D(u / count, v / count) : null;
    }

    private Vec3D center(Predicate<Vec3D> accepts) {
        var sample = interior();
        return sample == null ? null : point(sample.u(), sample.v(), accepts);
    }

    private Vec3D ellipse(Rect2D bounds, double inner, double outer, Predicate<Vec3D> accepts) {
        var sample = interior();
        if (sample == null) return null;
        double u = sample.u(), v = sample.v();
        double width = bounds.width() * .5, height = bounds.height() * .5;
        double x = (u - bounds.centerU()) / width, y = (v - bounds.centerV()) / height;
        double radius = x * x + y * y;
        boolean hole = radius <= inner * inner && inner > 0;
        if (!hole && radius < outer * outer) return point(u, v, accepts);

        /*
         * The greatest radius occurs at a vertex and the least at the origin or on an edge.
         */
        double best = radius, endX = x, endY = y;
        double ax = (polygon[count * 2 - 2] - bounds.centerU()) / width;
        double ay = (polygon[count * 2 - 1] - bounds.centerV()) / height;
        boolean containsOrigin = true;
        for (int i = 0; i < count * 2; i += 2) {
            double bx = (polygon[i] - bounds.centerU()) / width;
            double by = (polygon[i + 1] - bounds.centerV()) / height;
            double dx = bx - ax, dy = by - ay;
            containsOrigin &= ax * by >= ay * bx;
            double length = dx * dx + dy * dy;
            double t = hole || length == 0 ? 1 : Math.max(0, Math.min(1, -(ax * dx + ay * dy) / length));
            double px = ax + dx * t, py = ay + dy * t;
            double r = px * px + py * py;
            if (hole ? r > best : r < best) {
                best = r;
                endX = px;
                endY = py;
            }
            ax = bx;
            ay = by;
        }
        if (!hole && containsOrigin) best = endX = endY = 0;
        double low = Math.max(inner * inner, Math.min(radius, best));
        double high = Math.min(outer * outer, Math.max(radius, best));
        if (!(low < high)) return null;
        double dx = endX - x, dy = endY - y;
        double length = dx * dx + dy * dy;
        double nearest = -(x * dx + y * dy) / length;
        double cross = x * dy - y * dx;
        double delta = Math.sqrt(Math.max(0, ((low + high) * .5 - cross * cross / length) / length));
        double t = hole ? nearest + delta : nearest - delta;
        if (!(t > 0 && t < 1)) return null;
        return point(u + width * dx * t, v + height * dy * t, accepts);
    }

    private Vec3D point(double u, double v, Predicate<Vec3D> accepts) {
        return point(u, v, 0, null, accepts);
    }

    private Vec3D point(double u, double v, double z, Vec3D normal, Predicate<Vec3D> accepts) {
        double low = 0, high = 1;
        for (int i = 0; i < limits.length; i += 4) {
            double value = limits[i] * u + limits[i + 1] * v + limits[i + 2];
            if (normal != null) value += arc.normals[i / 4] * z;
            double depth = limits[i + 3];
            if (depth > 0) low = Math.max(low, -value / depth);
            else if (depth < 0) high = Math.min(high, -value / depth);
            else if (value < 0) return null;
        }
        if (!(low < high)) return null;
        var ray = offset.addScaled(axisU, u)
            .addScaled(axisV, v);
        if (normal != null) ray = ray.addScaled(normal, z);
        if (accepts == null) return ray;
        var point = eye.addScaled(ray, 2 / (low + high));
        return source.contains(point) && accepts.test(point) ? point : null;
    }

    /*
     * Eliminate both ray depth and height. The remaining convex footprint intersects the actual circular arc.
     */
    private class Arc {

        private final double[] normals = new double[LIMITS];
        private final double[] heights = new double[4 * (LIMITS * LIMITS / 4 + 2)];
        private int size;

        private Vec3D witness(CylinderShape cylinder, Vec3D normal, Warp toTarget, Predicate<Vec3D> accepts) {
            double radius = cylinder.radius();
            double half = Math.abs(cylinder.angleRadians()) * .5;
            double width = Math.abs(radius) * Math.sin(Math.min(half, Math.PI * .5));
            double sin = Math.sin(half * .5);
            double end = -2 * radius * sin * sin;
            rectangle(new Rect2D(-width, Math.min(0, end), width, Math.max(0, end)));
            if (accepts != null) {
                double u = -offset.dot(axisU) / axisU.lengthSquared();
                double n = -offset.dot(normal) / normal.lengthSquared();
                clip(u / radius, 1 + n / radius, n);
                if (count < 3) return null;
            }
            coefficients(2, normal);
            coefficients(8, toTarget.applyVector(normal));
            size = 0;
            add(
                0,
                1,
                0,
                -cylinder.bounds()
                    .minV());
            add(
                0,
                -1,
                0,
                cylinder.bounds()
                    .maxV());
            project(this);
            var sample = interior();
            if (sample == null) return null;
            double x = sample.u(), z = sample.v();
            double value = x * x + z * (z + 2 * radius);
            if (value == 0) return lift(x, z, normal, accepts);
            double ax = polygon[2 * count - 2], az = polygon[2 * count - 1];
            boolean containsAxis = value > 0;
            for (int i = 0; i < count * 2; i += 2) {
                double bx = polygon[i], bz = polygon[i + 1];
                if (containsAxis && ax * (bz + radius) < (az + radius) * bx) containsAxis = false;
                double dx = bx - ax, dz = bz - az;
                double length = dx * dx + dz * dz;
                double t = value < 0 || length == 0 ? 1
                    : Math.min(1, Math.max(0, -(ax * dx + (az + radius) * dz) / length));
                double px = ax + dx * t, pz = az + dz * t;
                ax = bx;
                az = bz;
                double side = px * px + pz * (pz + 2 * radius);
                if (value > 0 ? side >= 0 : side <= 0) continue;
                dx = px - x;
                dz = pz - z;
                double a = dx * dx + dz * dz;
                double b = x * dx + (z + radius) * dz;
                double root = Math.sqrt(Math.max(0, b * b - a * value));
                double fraction = value > 0 ? value / (root - b) : b < 0 ? (root - b) / a : -value / (root + b);
                var accepted = lift(x + fraction * dx, z + fraction * dz, normal, accepts);
                if (accepted != null) return accepted;
            }
            if (containsAxis) {
                double scale = Math.abs(radius) / Math.hypot(x, z + radius);
                return lift(x * scale, (z + radius) * scale - radius, normal, accepts);
            }
            return null;
        }

        private void coefficients(int index, Vec3D axis) {
            for (int i = 0; i < 3; i++) {
                normals[index++] = axis.get(i);
                normals[index++] = -axis.get(i);
            }
        }

        private void add(double u, double v, double n, double constant) {
            if (v == 0) {
                clip(u, n, constant);
                return;
            }
            for (int i = 0; i < size && count >= 3; i += 4) {
                double other = heights[i + 1];
                if ((other > 0) == (v > 0)) continue;
                clip(
                    Math.abs(other) * u + Math.abs(v) * heights[i],
                    Math.abs(other) * n + Math.abs(v) * heights[i + 2],
                    Math.abs(other) * constant + Math.abs(v) * heights[i + 3]);
            }
            heights[size++] = u;
            heights[size++] = v;
            heights[size++] = n;
            heights[size++] = constant;
        }

        private Vec3D lift(double x, double z, Vec3D normal, Predicate<Vec3D> accepts) {
            double low = Double.NEGATIVE_INFINITY, high = Double.POSITIVE_INFINITY;
            for (int i = 0; i < size; i += 4) {
                double slope = heights[i + 1];
                double limit = -(heights[i] * x + heights[i + 2] * z + heights[i + 3]) / slope;
                if (slope > 0) low = Math.max(low, limit);
                else high = Math.min(high, limit);
            }
            return low < high ? point(x, (low + high) * .5, z, normal, accepts) : null;
        }
    }
}
