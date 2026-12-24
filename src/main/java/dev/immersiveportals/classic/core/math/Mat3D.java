// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.core.math;

public record Mat3D(double m00, double m01, double m02, double m10, double m11, double m12, double m20, double m21,
    double m22) {

    public static final Mat3D IDENTITY = new Mat3D(1, 0, 0, 0, 1, 0, 0, 0, 1);

    public static Mat3D ofColumns(Vec3D c0, Vec3D c1, Vec3D c2) {
        return new Mat3D(c0.x(), c1.x(), c2.x(), c0.y(), c1.y(), c2.y(), c0.z(), c1.z(), c2.z());
    }

    public static Mat3D diagonal(double a, double b, double c) {
        return new Mat3D(a, 0, 0, 0, b, 0, 0, 0, c);
    }

    public static Mat3D uniformScale(double s) {
        return diagonal(s, s, s);
    }

    public static Mat3D reflection(Vec3D normal) {
        Vec3D n = normal.normalized();
        double x = n.x(), y = n.y(), z = n.z();
        return new Mat3D(
            1 - 2 * x * x,
            -2 * x * y,
            -2 * x * z,
            -2 * y * x,
            1 - 2 * y * y,
            -2 * y * z,
            -2 * z * x,
            -2 * z * y,
            1 - 2 * z * z);
    }

    public Vec3D transform(Vec3D v) {
        return new Vec3D(
            m00 * v.x() + m01 * v.y() + m02 * v.z(),
            m10 * v.x() + m11 * v.y() + m12 * v.z(),
            m20 * v.x() + m21 * v.y() + m22 * v.z());
    }

    public Mat3D mul(Mat3D o) {
        return new Mat3D(
            m00 * o.m00 + m01 * o.m10 + m02 * o.m20,
            m00 * o.m01 + m01 * o.m11 + m02 * o.m21,
            m00 * o.m02 + m01 * o.m12 + m02 * o.m22,
            m10 * o.m00 + m11 * o.m10 + m12 * o.m20,
            m10 * o.m01 + m11 * o.m11 + m12 * o.m21,
            m10 * o.m02 + m11 * o.m12 + m12 * o.m22,
            m20 * o.m00 + m21 * o.m10 + m22 * o.m20,
            m20 * o.m01 + m21 * o.m11 + m22 * o.m21,
            m20 * o.m02 + m21 * o.m12 + m22 * o.m22);
    }

    public Mat3D mul(double s) {
        return new Mat3D(m00 * s, m01 * s, m02 * s, m10 * s, m11 * s, m12 * s, m20 * s, m21 * s, m22 * s);
    }

    public Mat3D transpose() {
        return new Mat3D(m00, m10, m20, m01, m11, m21, m02, m12, m22);
    }

    public double determinant() {
        return m00 * (m11 * m22 - m12 * m21) - m01 * (m10 * m22 - m12 * m20) + m02 * (m10 * m21 - m11 * m20);
    }

    public Mat3D inverse() {
        double det = determinant();
        if (Math.abs(det) < 1.0e-18) {
            throw new ArithmeticException("singular matrix");
        }
        double inv = 1.0 / det;
        return new Mat3D(
            (m11 * m22 - m12 * m21) * inv,
            (m02 * m21 - m01 * m22) * inv,
            (m01 * m12 - m02 * m11) * inv,
            (m12 * m20 - m10 * m22) * inv,
            (m00 * m22 - m02 * m20) * inv,
            (m02 * m10 - m00 * m12) * inv,
            (m10 * m21 - m11 * m20) * inv,
            (m01 * m20 - m00 * m21) * inv,
            (m00 * m11 - m01 * m10) * inv);
    }

    public Vec3D column(int c) {
        return switch (c) {
            case 0 -> new Vec3D(m00, m10, m20);
            case 1 -> new Vec3D(m01, m11, m21);
            case 2 -> new Vec3D(m02, m12, m22);
            default -> throw new IllegalArgumentException("column " + c);
        };
    }

    public boolean approxEquals(Mat3D o, double eps) {
        return Math.abs(m00 - o.m00) <= eps && Math.abs(m01 - o.m01) <= eps
            && Math.abs(m02 - o.m02) <= eps
            && Math.abs(m10 - o.m10) <= eps
            && Math.abs(m11 - o.m11) <= eps
            && Math.abs(m12 - o.m12) <= eps
            && Math.abs(m20 - o.m20) <= eps
            && Math.abs(m21 - o.m21) <= eps
            && Math.abs(m22 - o.m22) <= eps;
    }

    public void writeColumnMajor(double[] out, int offset) {
        out[offset] = m00;
        out[offset + 1] = m10;
        out[offset + 2] = m20;
        out[offset + 3] = m01;
        out[offset + 4] = m11;
        out[offset + 5] = m21;
        out[offset + 6] = m02;
        out[offset + 7] = m12;
        out[offset + 8] = m22;
    }
}
