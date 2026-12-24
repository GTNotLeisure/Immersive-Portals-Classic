// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.core.math;

public record Box3D(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {

    public enum PlaneSide {
        FRONT,
        BACK,
        STRADDLING
    }

    public static Box3D of(Vec3D a, Vec3D b) {
        return new Box3D(
            Math.min(a.x(), b.x()),
            Math.min(a.y(), b.y()),
            Math.min(a.z(), b.z()),
            Math.max(a.x(), b.x()),
            Math.max(a.y(), b.y()),
            Math.max(a.z(), b.z()));
    }

    public static Box3D around(Vec3D center, double halfX, double halfY, double halfZ) {
        return new Box3D(
            center.x() - halfX,
            center.y() - halfY,
            center.z() - halfZ,
            center.x() + halfX,
            center.y() + halfY,
            center.z() + halfZ);
    }

    public static Box3D enclosing(Iterable<Vec3D> points) {
        double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
        boolean any = false;
        for (Vec3D p : points) {
            any = true;
            minX = Math.min(minX, p.x());
            minY = Math.min(minY, p.y());
            minZ = Math.min(minZ, p.z());
            maxX = Math.max(maxX, p.x());
            maxY = Math.max(maxY, p.y());
            maxZ = Math.max(maxZ, p.z());
        }
        if (!any) {
            throw new IllegalArgumentException("no points");
        }
        return new Box3D(minX, minY, minZ, maxX, maxY, maxZ);
    }

    public Vec3D center() {
        return new Vec3D((minX + maxX) * 0.5, (minY + maxY) * 0.5, (minZ + maxZ) * 0.5);
    }

    public Vec3D halfExtents() {
        return new Vec3D((maxX - minX) * 0.5, (maxY - minY) * 0.5, (maxZ - minZ) * 0.5);
    }

    public double sizeX() {
        return maxX - minX;
    }

    public double sizeY() {
        return maxY - minY;
    }

    public double sizeZ() {
        return maxZ - minZ;
    }

    public boolean isEmpty() {
        return !(maxX > minX) || !(maxY > minY) || !(maxZ > minZ);
    }

    public boolean contains(Vec3D p) {
        return p.x() >= minX && p.x() <= maxX && p.y() >= minY && p.y() <= maxY && p.z() >= minZ && p.z() <= maxZ;
    }

    public boolean intersects(Box3D o) {
        return minX < o.maxX && maxX > o.minX && minY < o.maxY && maxY > o.minY && minZ < o.maxZ && maxZ > o.minZ;
    }

    public Box3D union(Box3D o) {
        return new Box3D(
            Math.min(minX, o.minX),
            Math.min(minY, o.minY),
            Math.min(minZ, o.minZ),
            Math.max(maxX, o.maxX),
            Math.max(maxY, o.maxY),
            Math.max(maxZ, o.maxZ));
    }

    public Box3D intersection(Box3D o) {
        double x0 = Math.max(minX, o.minX), y0 = Math.max(minY, o.minY), z0 = Math.max(minZ, o.minZ);
        double x1 = Math.min(maxX, o.maxX), y1 = Math.min(maxY, o.maxY), z1 = Math.min(maxZ, o.maxZ);
        if (x0 >= x1 || y0 >= y1 || z0 >= z1) {
            return null;
        }
        return new Box3D(x0, y0, z0, x1, y1, z1);
    }

    public Box3D inflate(double d) {
        return new Box3D(minX - d, minY - d, minZ - d, maxX + d, maxY + d, maxZ + d);
    }

    public Box3D offset(Vec3D d) {
        return new Box3D(minX + d.x(), minY + d.y(), minZ + d.z(), maxX + d.x(), maxY + d.y(), maxZ + d.z());
    }

    public Box3D expandTowards(Vec3D d) {
        return new Box3D(
            d.x() < 0 ? minX + d.x() : minX,
            d.y() < 0 ? minY + d.y() : minY,
            d.z() < 0 ? minZ + d.z() : minZ,
            d.x() > 0 ? maxX + d.x() : maxX,
            d.y() > 0 ? maxY + d.y() : maxY,
            d.z() > 0 ? maxZ + d.z() : maxZ);
    }

    public Vec3D corner(int index) {
        return new Vec3D(
            (index & 1) == 0 ? minX : maxX,
            (index & 2) == 0 ? minY : maxY,
            (index & 4) == 0 ? minZ : maxZ);
    }

    public PlaneSide sideOf(Plane3D plane) {
        Vec3D c = center();
        Vec3D h = halfExtents();
        Vec3D n = plane.normal();
        double r = h.x() * Math.abs(n.x()) + h.y() * Math.abs(n.y()) + h.z() * Math.abs(n.z());
        double d = plane.signedDistance(c);
        if (d > r) {
            return PlaneSide.FRONT;
        }
        if (d < -r) {
            return PlaneSide.BACK;
        }
        return PlaneSide.STRADDLING;
    }

    public Box3D clipToFront(Plane3D plane) {
        PlaneSide side = sideOf(plane);
        if (side == PlaneSide.FRONT) {
            return this;
        }
        if (side == PlaneSide.BACK) {
            return null;
        }
        double x0 = Double.POSITIVE_INFINITY, y0 = Double.POSITIVE_INFINITY, z0 = Double.POSITIVE_INFINITY;
        double x1 = Double.NEGATIVE_INFINITY, y1 = Double.NEGATIVE_INFINITY, z1 = Double.NEGATIVE_INFINITY;
        boolean any = false;
        double[] dist = new double[8];
        Vec3D[] corners = new Vec3D[8];
        for (int i = 0; i < 8; i++) {
            corners[i] = corner(i);
            dist[i] = plane.signedDistance(corners[i]);
            if (dist[i] >= 0) {
                Vec3D p = corners[i];
                x0 = Math.min(x0, p.x());
                y0 = Math.min(y0, p.y());
                z0 = Math.min(z0, p.z());
                x1 = Math.max(x1, p.x());
                y1 = Math.max(y1, p.y());
                z1 = Math.max(z1, p.z());
                any = true;
            }
        }
        for (int i = 0; i < 8; i++) {
            for (int bit = 1; bit <= 4; bit <<= 1) {
                int j = i | bit;
                if (j == i) {
                    continue;
                }
                if ((dist[i] < 0) != (dist[j] < 0)) {
                    double t = dist[i] / (dist[i] - dist[j]);
                    Vec3D p = corners[i].lerp(corners[j], t);
                    x0 = Math.min(x0, p.x());
                    y0 = Math.min(y0, p.y());
                    z0 = Math.min(z0, p.z());
                    x1 = Math.max(x1, p.x());
                    y1 = Math.max(y1, p.y());
                    z1 = Math.max(z1, p.z());
                    any = true;
                }
            }
        }
        if (!any) {
            return null;
        }
        return new Box3D(x0, y0, z0, x1, y1, z1);
    }
}
