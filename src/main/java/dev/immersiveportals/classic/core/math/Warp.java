// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.core.math;

import java.util.Objects;

public class Warp {

    public static final Warp IDENTITY = new Warp(Mat3D.IDENTITY, Vec3D.ZERO, 1.0, Mat3D.IDENTITY);

    private final Mat3D linear;
    private final Vec3D offset;
    private final double scale;
    private final Mat3D orthogonal;

    private Warp(Mat3D linear, Vec3D offset, double scale, Mat3D orthogonal) {
        this.linear = linear;
        this.offset = offset;
        this.scale = scale;
        this.orthogonal = orthogonal;
    }

    public static Warp ofMatrix(Mat3D linear, Vec3D offset) {
        double det = linear.determinant();
        if (!(Math.abs(det) > 1.0e-18)) {
            throw new IllegalArgumentException("degenerate warp (det = " + det + ")");
        }
        double s = Math.cbrt(Math.abs(det));
        Mat3D q = linear.mul(1.0 / s);
        Mat3D check = q.mul(q.transpose());
        if (!check.approxEquals(Mat3D.IDENTITY, 1.0e-6)) {
            throw new IllegalArgumentException("linear part is not a similarity");
        }
        return new Warp(linear, offset, s, q);
    }

    public static Warp between(Vec3D entryOrigin, Vec3D exitOrigin, Quat rotation, double scale, Vec3D mirrorNormal) {
        if (!(scale > 0) || !Double.isFinite(scale)) {
            throw new IllegalArgumentException("scale must be finite and > 0: " + scale);
        }
        Mat3D q = rotation.normalized()
            .toMatrix();
        if (mirrorNormal != null) {
            q = q.mul(Mat3D.reflection(mirrorNormal));
        }
        Mat3D l = q.mul(scale);
        Vec3D t = exitOrigin.sub(l.transform(entryOrigin));
        return new Warp(l, t, scale, q);
    }

    public static Warp translation(Vec3D delta) {
        return new Warp(Mat3D.IDENTITY, delta, 1.0, Mat3D.IDENTITY);
    }

    public static Warp rotationAbout(Vec3D pivot, Quat rotation) {
        return between(pivot, pivot, rotation, 1.0, null);
    }

    public static Warp scalingAbout(Vec3D pivot, double scale) {
        return between(pivot, pivot, Quat.IDENTITY, scale, null);
    }

    public Vec3D applyPoint(Vec3D p) {
        return linear.transform(p)
            .add(offset);
    }

    public Vec3D applyVector(Vec3D v) {
        return linear.transform(v);
    }

    public Vec3D applyDirection(Vec3D d) {
        return orthogonal.transform(d);
    }

    public Box3D applyBox(Box3D box) {
        Vec3D c = applyPoint(box.center());
        Vec3D h = box.halfExtents();
        double ex = Math.abs(linear.m00()) * h.x() + Math.abs(linear.m01()) * h.y() + Math.abs(linear.m02()) * h.z();
        double ey = Math.abs(linear.m10()) * h.x() + Math.abs(linear.m11()) * h.y() + Math.abs(linear.m12()) * h.z();
        double ez = Math.abs(linear.m20()) * h.x() + Math.abs(linear.m21()) * h.y() + Math.abs(linear.m22()) * h.z();
        return new Box3D(c.x() - ex, c.y() - ey, c.z() - ez, c.x() + ex, c.y() + ey, c.z() + ez);
    }

    public Plane3D applyPlane(Plane3D plane) {
        return new Plane3D(applyPoint(plane.point()), applyDirection(plane.normal()).normalized());
    }

    public Frame3D applyFrame(Frame3D frame) {
        return new Frame3D(applyPoint(frame.origin()), applyDirection(frame.axisU()), applyDirection(frame.axisV()));
    }

    public Warp inverse() {
        Mat3D qInv = orthogonal.transpose();
        Mat3D lInv = qInv.mul(1.0 / scale);
        Vec3D tInv = lInv.transform(offset)
            .negate();
        return new Warp(lInv, tInv, 1.0 / scale, qInv);
    }

    public Warp then(Warp next) {
        Mat3D l = next.linear.mul(linear);
        Vec3D t = next.linear.transform(offset)
            .add(next.offset);
        return new Warp(l, t, scale * next.scale, next.orthogonal.mul(orthogonal));
    }

    public Mat3D linear() {
        return linear;
    }

    public Vec3D offset() {
        return offset;
    }

    public double scale() {
        return scale;
    }

    public Mat3D orthogonal() {
        return orthogonal;
    }

    public boolean mirrored() {
        return orthogonal.determinant() < 0;
    }

    public Quat rotationPart(Vec3D reflectionNormal) {
        if (!mirrored()) {
            return Quat.fromMatrix(orthogonal);
        }
        return Quat.fromMatrix(orthogonal.mul(Mat3D.reflection(reflectionNormal)));
    }

    public boolean isIdentity(double eps) {
        return linear.approxEquals(Mat3D.IDENTITY, eps) && offset.approxEquals(Vec3D.ZERO, eps);
    }

    public boolean approxEquals(Warp o, double eps) {
        return linear.approxEquals(o.linear, eps) && offset.approxEquals(o.offset, eps);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof Warp w)) {
            return false;
        }
        return linear.equals(w.linear) && offset.equals(w.offset);
    }

    @Override
    public int hashCode() {
        return Objects.hash(linear, offset);
    }

    @Override
    public String toString() {
        return "Warp{scale=" + scale + ", mirrored=" + mirrored() + ", offset=" + offset + ", linear=" + linear + "}";
    }
}
