// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.core.math;

public record Plane3D(Vec3D point, Vec3D normal) {

    public double signedDistance(Vec3D p) {
        return (p.x() - point.x()) * normal.x() + (p.y() - point.y()) * normal.y() + (p.z() - point.z()) * normal.z();
    }

    public boolean isInFront(Vec3D p) {
        return signedDistance(p) > 0;
    }

    public Vec3D project(Vec3D p) {
        return p.addScaled(normal, -signedDistance(p));
    }

    public Plane3D flipped() {
        return new Plane3D(point, normal.negate());
    }

    public Plane3D shifted(double distance) {
        return new Plane3D(point.addScaled(normal, distance), normal);
    }

    public double intersectSegment(Vec3D a, Vec3D b) {
        double da = signedDistance(a);
        double db = signedDistance(b);
        if ((da > 0 && db > 0) || (da < 0 && db < 0)) {
            return Double.NaN;
        }
        double denom = da - db;
        if (Math.abs(denom) < 1.0e-15) {
            return da == 0 ? 0.0 : Double.NaN;
        }
        return da / denom;
    }

    public double intersectRay(Vec3D origin, Vec3D dir) {
        double denom = dir.dot(normal);
        if (Math.abs(denom) < 1.0e-15) {
            return Double.NaN;
        }
        return -signedDistance(origin) / denom;
    }

    public double[] equation() {
        return new double[] { normal.x(), normal.y(), normal.z(), -normal.dot(point) };
    }
}
