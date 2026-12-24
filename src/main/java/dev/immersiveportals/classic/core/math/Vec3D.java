// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.core.math;

public record Vec3D(double x, double y, double z) {

    public static final Vec3D ZERO = new Vec3D(0, 0, 0);
    public static final Vec3D UNIT_X = new Vec3D(1, 0, 0);
    public static final Vec3D UNIT_Y = new Vec3D(0, 1, 0);
    public static final Vec3D UNIT_Z = new Vec3D(0, 0, 1);

    public static Vec3D of(double x, double y, double z) {
        return new Vec3D(x, y, z);
    }

    public static Vec3D unit(int axis) {
        return switch (axis) {
            case 0 -> UNIT_X;
            case 1 -> UNIT_Y;
            case 2 -> UNIT_Z;
            default -> throw new IllegalArgumentException("axis " + axis);
        };
    }

    public Vec3D add(Vec3D o) {
        return new Vec3D(x + o.x, y + o.y, z + o.z);
    }

    public Vec3D add(double dx, double dy, double dz) {
        return new Vec3D(x + dx, y + dy, z + dz);
    }

    public Vec3D sub(Vec3D o) {
        return new Vec3D(x - o.x, y - o.y, z - o.z);
    }

    public Vec3D mul(double s) {
        return new Vec3D(x * s, y * s, z * s);
    }

    public Vec3D mul(Vec3D o) {
        return new Vec3D(x * o.x, y * o.y, z * o.z);
    }

    public Vec3D div(double s) {
        return new Vec3D(x / s, y / s, z / s);
    }

    public Vec3D addScaled(Vec3D dir, double s) {
        return new Vec3D(x + dir.x * s, y + dir.y * s, z + dir.z * s);
    }

    public Vec3D negate() {
        return new Vec3D(-x, -y, -z);
    }

    public double dot(Vec3D o) {
        return x * o.x + y * o.y + z * o.z;
    }

    public Vec3D cross(Vec3D o) {
        return new Vec3D(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x);
    }

    public double lengthSquared() {
        return x * x + y * y + z * z;
    }

    public double length() {
        return Math.sqrt(lengthSquared());
    }

    public double distanceSquaredTo(Vec3D o) {
        double dx = x - o.x, dy = y - o.y, dz = z - o.z;
        return dx * dx + dy * dy + dz * dz;
    }

    public double distanceTo(Vec3D o) {
        return Math.sqrt(distanceSquaredTo(o));
    }

    public Vec3D normalized() {
        double len = length();
        if (len < 1.0e-12) {
            return ZERO;
        }
        return new Vec3D(x / len, y / len, z / len);
    }

    public Vec3D lerp(Vec3D to, double t) {
        return new Vec3D(x + (to.x - x) * t, y + (to.y - y) * t, z + (to.z - z) * t);
    }

    public Vec3D projectOnto(Vec3D axis) {
        double d = axis.lengthSquared();
        if (d < 1.0e-24) {
            return ZERO;
        }
        return axis.mul(dot(axis) / d);
    }

    public Vec3D rejectFrom(Vec3D axis) {
        return sub(projectOnto(axis));
    }

    public Vec3D anyPerpendicular() {
        Vec3D helper = Math.abs(x) < 0.9 ? UNIT_X : UNIT_Y;
        return cross(helper).normalized();
    }

    public double get(int axis) {
        return switch (axis) {
            case 0 -> x;
            case 1 -> y;
            case 2 -> z;
            default -> throw new IllegalArgumentException("axis " + axis);
        };
    }

    public Vec3D with(int axis, double value) {
        return switch (axis) {
            case 0 -> new Vec3D(value, y, z);
            case 1 -> new Vec3D(x, value, z);
            case 2 -> new Vec3D(x, y, value);
            default -> throw new IllegalArgumentException("axis " + axis);
        };
    }

    public double maxAbsComponent() {
        return Math.max(Math.abs(x), Math.max(Math.abs(y), Math.abs(z)));
    }

    public int dominantAxis() {
        double ax = Math.abs(x), ay = Math.abs(y), az = Math.abs(z);
        if (ax >= ay && ax >= az) {
            return 0;
        }
        return ay >= az ? 1 : 2;
    }

    public boolean isFinite() {
        return Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z);
    }

    public boolean approxEquals(Vec3D o, double epsilon) {
        return Math.abs(x - o.x) <= epsilon && Math.abs(y - o.y) <= epsilon && Math.abs(z - o.z) <= epsilon;
    }

    @Override
    public String toString() {
        return "(" + x + ", " + y + ", " + z + ")";
    }
}
