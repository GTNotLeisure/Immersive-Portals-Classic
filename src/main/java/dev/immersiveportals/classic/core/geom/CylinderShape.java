package dev.immersiveportals.classic.core.geom;

import dev.immersiveportals.classic.core.math.Box3D;
import dev.immersiveportals.classic.core.math.Frame3D;
import dev.immersiveportals.classic.core.math.Vec3D;

public record CylinderShape(Rect2D bounds, double angleRadians) implements Shape2D {

    public static final String KIND = "cylinder";
    public static final double TURN = 2 * Math.PI;
    private static final double EPSILON = 1e-9;

    public CylinderShape {
        if (!(Math.abs(angleRadians) >= 1e-5 && Math.abs(angleRadians) <= TURN + 1e-12
            && bounds.width() > 0
            && bounds.height() > 0
            && Double.isFinite(bounds.area())
            && Double.isFinite(bounds.width() / angleRadians))) throw new IllegalArgumentException("Invalid bend");
        if (Math.abs(angleRadians) >= TURN - 1e-12) angleRadians = Math.copySign(TURN, angleRadians);
    }

    public static CylinderShape centered(double width, double height, double angleRadians) {
        return new CylinderShape(Rect2D.centered(width, height), angleRadians);
    }

    @Override
    public String kind() {
        return KIND;
    }

    public double radius() {
        return bounds.width() / angleRadians;
    }

    public boolean closed() {
        return Math.abs(angleRadians) == TURN;
    }

    public int segments() {
        // Keep principal axes exactly on mesh edges, including at the closed seam.
        return 4 * (int) Math.ceil(24 * Math.abs(angleRadians) / TURN);
    }

    @Override
    public boolean contains(double u, double v) {
        return u >= bounds.minU() - EPSILON && u <= bounds.maxU() + EPSILON
            && v >= bounds.minV() - EPSILON
            && v <= bounds.maxV() + EPSILON;
    }

    @Override
    public boolean overlaps(Rect2D rect) {
        return bounds.overlaps(rect);
    }

    @Override
    public double area() {
        return bounds.area();
    }

    public Vec3D point(Frame3D frame, double u, double v) {
        return point(frame, u, v, 0);
    }

    /**
     * Positive offsets follow the local normal. They do not change the angle of a generator.
     */
    public Vec3D point(Frame3D frame, double u, double v, double offset) {
        double r = radius();
        double theta = (u - bounds.centerU()) / r;
        double x = closed() && (u == bounds.minU() || u == bounds.maxU()) ? 0 : (r + offset) * Math.sin(theta);
        double half = Math.sin(theta * .5);
        return frame.toWorld(bounds.centerU() + x, v, offset - 2 * (r + offset) * half * half);
    }

    /**
     * A concave back can be visible through either open end even with the eye outside the radius.
     */
    public boolean faces(Vec3D local, double tolerance) {
        double r = radius();
        double x = local.x() - bounds.centerU(), z = local.z() + r;
        double half = Math.abs(angleRadians) * .5;
        double best = Math.abs(Math.atan2(x, z)) <= half ? Math.hypot(x, z)
            : Math.abs(x) * Math.sin(half) + z * Math.cos(half);
        return best - r > -tolerance;
    }

    public double signedDistance(Vec3D local) {
        double r = radius();
        double x = local.x() - bounds.centerU();
        double z = local.z();
        double rho = Math.hypot(x, z + r);
        return Math.signum(r) * (x * x + z * (z + 2 * r)) / (rho + Math.abs(r));
    }

    public Vec3D unwrap(Vec3D local) {
        double r = radius();
        double x = local.x() - bounds.centerU(), z = local.z() + r;
        double sign = Math.signum(r);
        double theta = Math.abs(x) + Math.abs(z) < EPSILON ? 0 : Math.atan2(sign * x, sign * z);
        return new Vec3D(bounds.centerU() + theta * r, local.y(), signedDistance(local));
    }

    public Frame3D tangent(Frame3D frame, Vec3D local) {
        double r = radius();
        double x = local.x() - bounds.centerU(), z = local.z() + r;
        double rho = Math.hypot(x, z);
        if (rho < EPSILON) return frame.movedTo(frame.toWorld(bounds.centerU(), local.y(), 0));
        double scale = Math.signum(r) / rho;
        double sin = x * scale, cos = z * scale;
        var origin = frame.toWorld(bounds.centerU() + r * sin, local.y(), r * (cos - 1));
        return new Frame3D(
            origin,
            frame.axisU()
                .mul(cos)
                .addScaled(frame.normal(), -sin),
            frame.axisV());
    }

    public double distanceTo(Frame3D frame, Vec3D point) {
        var uv = unwrap(frame.toLocal(point));
        double u = Math.max(bounds.minU(), Math.min(bounds.maxU(), uv.x()));
        double v = Math.max(bounds.minV(), Math.min(bounds.maxV(), uv.y()));
        if (u == uv.x()) return Math.hypot(uv.y() - v, uv.z());
        return point.distanceTo(point(frame, u, v));
    }

    /**
     * Solve the ray against the analytic cylinder. The end points can both lie outside a fast crossing.
     */
    public double crossingFraction(Vec3D from, Vec3D to, double tolerance) {
        double t = supportingFraction(from, to, tolerance);
        if (!Double.isFinite(t)) return Double.NaN;
        var uv = unwrap(from.lerp(to, t));
        return contains(uv.x(), uv.y()) ? t : Double.NaN;
    }

    /**
     * Also usable for projecting a block's overhanging corners outside the finite aperture.
     */
    public double supportingFraction(Vec3D from, Vec3D to, double tolerance) {
        double r = radius();
        double x = from.x() - bounds.centerU(), z = from.z();
        double dx = to.x() - from.x(), dz = to.z() - z;
        double a = dx * dx + dz * dz;
        if (!(a > 1e-24)) return Double.NaN;
        double b = x * dx + (z + r) * dz;
        double c = x * x + z * (z + 2 * r);
        double disc = b * b - a * c;
        if (!(disc > 1e-20 * a * r * r)) return Double.NaN;
        // The near root faces out, the far root faces in. Use the conjugate to avoid cancellation.
        double root = Math.copySign(Math.sqrt(disc), r);
        double t = b * root < 0 ? c / (root - b) : -(b + root) / a;
        if (!(t > 0)) return Double.NaN;
        if (t > 1) {
            double remaining = signedDistance(to);
            if (remaining < -EPSILON || remaining > Math.max(0, tolerance) + EPSILON || (a + b) * r >= 0)
                return Double.NaN;
            t = 1;
        }
        return t;
    }

    /**
     * Include every extremum of the arc in each world axis, independent of render tessellation.
     */
    public Box3D worldBounds(Frame3D frame) {
        var result = edge(frame, bounds.minU()).union(edge(frame, bounds.maxU()));
        var normal = frame.normal();
        for (int axis = 0; axis < 3; axis++) {
            double start = Math.atan2(
                frame.axisU()
                    .get(axis),
                normal.get(axis));
            for (int i = -1; i <= 1; i++) {
                double theta = start + i * Math.PI;
                if (Math.abs(theta) <= .5 * Math.abs(angleRadians))
                    result = result.union(edge(frame, bounds.centerU() + radius() * theta));
            }
        }
        return result;
    }

    private Box3D edge(Frame3D frame, double u) {
        return Box3D.of(point(frame, u, bounds.minV()), point(frame, u, bounds.maxV()));
    }

    @Override
    public double[] triangles() {
        int count = segments();
        var vertices = new double[count * 12];
        double lo = bounds.minV(), hi = bounds.maxV(), prev = bounds.minU();
        for (int i = 1; i <= count; i++) {
            double next = i == count ? bounds.maxU() : bounds.minU() + bounds.width() * i / count;
            int k = (i - 1) * 12;
            vertices[k] = vertices[k + 6] = vertices[k + 10] = prev;
            vertices[k + 2] = vertices[k + 4] = vertices[k + 8] = next;
            vertices[k + 1] = vertices[k + 3] = vertices[k + 7] = lo;
            vertices[k + 5] = vertices[k + 9] = vertices[k + 11] = hi;
            prev = next;
        }
        return vertices;
    }

    @Override
    public int triangleCount() {
        return segments() * 2;
    }

    @Override
    public CylinderShape scaled(double su, double sv) {
        return new CylinderShape(bounds.scaled(su, sv), su < 0 ? -angleRadians : angleRadians);
    }

    @Override
    public CylinderShape translated(double du, double dv) {
        return new CylinderShape(bounds.translated(du, dv), angleRadians);
    }
}
