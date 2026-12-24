// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.core.math;

public record Quat(double w, double x, double y, double z) {

    public static final Quat IDENTITY = new Quat(1, 0, 0, 0);

    private static final double EPS = 1.0e-9;

    public static Quat axisAngle(Vec3D axis, double radians) {
        Vec3D a = axis.normalized();
        if (a == Vec3D.ZERO || Math.abs(radians) < 1.0e-15) {
            return IDENTITY;
        }
        double half = radians * 0.5;
        double s = Math.sin(half);
        return new Quat(Math.cos(half), a.x() * s, a.y() * s, a.z() * s);
    }

    public static Quat axisAngleDegrees(Vec3D axis, double degrees) {
        return axisAngle(axis, Math.toRadians(degrees));
    }

    public static Quat between(Vec3D from, Vec3D to) {
        Vec3D f = from.normalized();
        Vec3D t = to.normalized();
        double d = f.dot(t);
        if (d > 1.0 - 1.0e-12) {
            return IDENTITY;
        }
        if (d < -1.0 + 1.0e-12) {
            return axisAngle(f.anyPerpendicular(), Math.PI);
        }
        Vec3D c = f.cross(t);
        return new Quat(1.0 + d, c.x(), c.y(), c.z()).normalized();
    }

    public static Quat fromBasis(Vec3D xImage, Vec3D yImage) {
        Vec3D zImage = xImage.cross(yImage);
        return fromMatrix(Mat3D.ofColumns(xImage, yImage, zImage));
    }

    public static Quat fromMatrix(Mat3D m) {
        double trace = m.m00() + m.m11() + m.m22();
        double qw, qx, qy, qz;
        if (trace > 0) {
            double s = Math.sqrt(trace + 1.0) * 2.0;
            qw = 0.25 * s;
            qx = (m.m21() - m.m12()) / s;
            qy = (m.m02() - m.m20()) / s;
            qz = (m.m10() - m.m01()) / s;
        } else if (m.m00() > m.m11() && m.m00() > m.m22()) {
            double s = Math.sqrt(1.0 + m.m00() - m.m11() - m.m22()) * 2.0;
            qw = (m.m21() - m.m12()) / s;
            qx = 0.25 * s;
            qy = (m.m01() + m.m10()) / s;
            qz = (m.m02() + m.m20()) / s;
        } else if (m.m11() > m.m22()) {
            double s = Math.sqrt(1.0 + m.m11() - m.m00() - m.m22()) * 2.0;
            qw = (m.m02() - m.m20()) / s;
            qx = (m.m01() + m.m10()) / s;
            qy = 0.25 * s;
            qz = (m.m12() + m.m21()) / s;
        } else {
            double s = Math.sqrt(1.0 + m.m22() - m.m00() - m.m11()) * 2.0;
            qw = (m.m10() - m.m01()) / s;
            qx = (m.m02() + m.m20()) / s;
            qy = (m.m12() + m.m21()) / s;
            qz = 0.25 * s;
        }
        return new Quat(qw, qx, qy, qz).normalized();
    }

    public Quat mul(Quat o) {
        return new Quat(
            w * o.w - x * o.x - y * o.y - z * o.z,
            w * o.x + x * o.w + y * o.z - z * o.y,
            w * o.y - x * o.z + y * o.w + z * o.x,
            w * o.z + x * o.y - y * o.x + z * o.w);
    }

    public Quat conjugate() {
        return new Quat(w, -x, -y, -z);
    }

    public Quat inverse() {
        double n = normSquared();
        if (n < 1.0e-24) {
            return IDENTITY;
        }
        return new Quat(w / n, -x / n, -y / n, -z / n);
    }

    public double normSquared() {
        return w * w + x * x + y * y + z * z;
    }

    public Quat normalized() {
        double n2 = normSquared();
        if (Math.abs(n2 - 1.0) < 1.0e-15) {
            return this;
        }
        double n = Math.sqrt(n2);
        if (n < 1.0e-12) {
            return IDENTITY;
        }
        return new Quat(w / n, x / n, y / n, z / n);
    }

    public double dot(Quat o) {
        return w * o.w + x * o.x + y * o.y + z * o.z;
    }

    public Quat negate() {
        return new Quat(-w, -x, -y, -z);
    }

    public Quat canonical() {
        return w < 0 ? negate() : this;
    }

    public Vec3D rotate(Vec3D v) {
        double tx = 2.0 * (y * v.z() - z * v.y());
        double ty = 2.0 * (z * v.x() - x * v.z());
        double tz = 2.0 * (x * v.y() - y * v.x());
        return new Vec3D(
            v.x() + w * tx + (y * tz - z * ty),
            v.y() + w * ty + (z * tx - x * tz),
            v.z() + w * tz + (x * ty - y * tx));
    }

    public double angle() {
        double cw = Math.min(1.0, Math.abs(w) / Math.sqrt(normSquared()));
        return 2.0 * Math.acos(cw);
    }

    public Vec3D axis() {
        Vec3D v = new Vec3D(x, y, z);
        double len = v.length();
        if (len < 1.0e-12) {
            return Vec3D.UNIT_Y;
        }
        return w < 0 ? v.div(-len) : v.div(len);
    }

    public Mat3D toMatrix() {
        double xx = x * x, yy = y * y, zz = z * z;
        double xy = x * y, xz = x * z, yz = y * z;
        double wx = w * x, wy = w * y, wz = w * z;
        return new Mat3D(
            1 - 2 * (yy + zz),
            2 * (xy - wz),
            2 * (xz + wy),
            2 * (xy + wz),
            1 - 2 * (xx + zz),
            2 * (yz - wx),
            2 * (xz - wy),
            2 * (yz + wx),
            1 - 2 * (xx + yy));
    }

    public boolean sameRotation(Quat o, double epsilon) {
        return Math.abs(Math.abs(normalized().dot(o.normalized())) - 1.0) <= epsilon;
    }

    public boolean isIdentity(double epsilon) {
        return sameRotation(IDENTITY, epsilon);
    }

    public boolean isIdentity() {
        return isIdentity(EPS);
    }

    public static Quat slerp(Quat a, Quat b, double t) {
        double d = a.dot(b);
        Quat end = b;
        if (d < 0) {
            end = b.negate();
            d = -d;
        }
        if (d > 0.9995) {
            return nlerp(a, end, t);
        }
        double theta0 = Math.acos(d);
        double theta = theta0 * t;
        double sin0 = Math.sin(theta0);
        double s1 = Math.sin(theta) / sin0;
        double s0 = Math.cos(theta) - d * s1;
        return new Quat(a.w * s0 + end.w * s1, a.x * s0 + end.x * s1, a.y * s0 + end.y * s1, a.z * s0 + end.z * s1)
            .normalized();
    }

    public static Quat nlerp(Quat a, Quat b, double t) {
        Quat end = a.dot(b) < 0 ? b.negate() : b;
        return new Quat(
            a.w + (end.w - a.w) * t,
            a.x + (end.x - a.x) * t,
            a.y + (end.y - a.y) * t,
            a.z + (end.z - a.z) * t).normalized();
    }
}
