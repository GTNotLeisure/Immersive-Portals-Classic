// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.core.math;

public record Frame3D(Vec3D origin, Vec3D axisU, Vec3D axisV) {

    public static Frame3D orthonormal(Vec3D origin, Vec3D u, Vec3D vHint) {
        Vec3D nu = u.normalized();
        Vec3D nv = vHint.rejectFrom(nu)
            .normalized();
        if (nu == Vec3D.ZERO || nv == Vec3D.ZERO) {
            throw new IllegalArgumentException("degenerate frame axes " + u + " / " + vHint);
        }
        return new Frame3D(origin, nu, nv);
    }

    public static Frame3D fromOrientation(Vec3D origin, Quat orientation) {
        Quat q = orientation.normalized();
        return new Frame3D(origin, q.rotate(Vec3D.UNIT_X), q.rotate(Vec3D.UNIT_Y));
    }

    public Vec3D normal() {
        return axisU.cross(axisV);
    }

    public Quat orientation() {
        return Quat.fromBasis(axisU, axisV);
    }

    public Plane3D plane() {
        return new Plane3D(origin, normal());
    }

    public Vec3D toLocal(Vec3D world) {
        Vec3D d = world.sub(origin);
        return new Vec3D(d.dot(axisU), d.dot(axisV), d.dot(normal()));
    }

    public Vec3D toWorld(double u, double v, double n) {
        Vec3D nn = normal();
        return new Vec3D(
            origin.x() + axisU.x() * u + axisV.x() * v + nn.x() * n,
            origin.y() + axisU.y() * u + axisV.y() * v + nn.y() * n,
            origin.z() + axisU.z() * u + axisV.z() * v + nn.z() * n);
    }

    public double signedDistance(Vec3D world) {
        return world.sub(origin)
            .dot(normal());
    }

    public Frame3D reversed() {
        return new Frame3D(origin, axisU.negate(), axisV);
    }

    public Frame3D movedTo(Vec3D newOrigin) {
        return new Frame3D(newOrigin, axisU, axisV);
    }

    public Frame3D translated(Vec3D delta) {
        return new Frame3D(origin.add(delta), axisU, axisV);
    }

    public Frame3D rotated(Quat q) {
        return new Frame3D(origin, q.rotate(axisU), q.rotate(axisV));
    }

    public boolean approxEquals(Frame3D o, double eps) {
        return origin.approxEquals(o.origin, eps) && axisU.approxEquals(o.axisU, eps)
            && axisV.approxEquals(o.axisV, eps);
    }
}
