// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.core.plan;

import java.util.ArrayList;
import java.util.List;

import dev.immersiveportals.classic.core.geom.Rect2D;
import dev.immersiveportals.classic.core.math.Box3D;
import dev.immersiveportals.classic.core.math.Frame3D;
import dev.immersiveportals.classic.core.math.Plane3D;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;

public class ViewCone {

    public static final ViewCone UNBOUNDED = new ViewCone(List.of());

    private final List<Plane3D> planes;

    private ViewCone(List<Plane3D> planes) {
        this.planes = planes;
    }

    public List<Plane3D> planes() {
        return planes;
    }

    public static ViewCone through(PortalSnapshot portal, Vec3D eye) {
        if (!portal.faces(eye, 0)) {
            return null;
        }
        // A single convex cone cannot represent the field of view inside a tube.
        if (portal.curved()) return UNBOUNDED;
        Frame3D f = portal.frame();
        Rect2D r = portal.shape()
            .bounds();
        Vec3D[] corners = { f.toWorld(r.minU(), r.minV(), 0), f.toWorld(r.maxU(), r.minV(), 0),
            f.toWorld(r.maxU(), r.maxV(), 0), f.toWorld(r.minU(), r.maxV(), 0) };
        Vec3D center = f.toWorld(r.centerU(), r.centerV(), 0);
        List<Plane3D> planes = new ArrayList<>(5);
        planes.add(
            portal.plane()
                .flipped());
        for (int i = 0; i < 4; i++) {
            Vec3D a = corners[i];
            Vec3D b = corners[(i + 1) % 4];
            Vec3D n = a.sub(eye)
                .cross(b.sub(eye))
                .normalized();
            if (n == Vec3D.ZERO) {
                continue;
            }
            Plane3D p = new Plane3D(eye, n);
            Vec3D probe = center;
            if (p.signedDistance(probe) < 0) {
                p = p.flipped();
            }
            planes.add(p);
        }
        List<Plane3D> mapped = new ArrayList<>(planes.size());
        for (Plane3D p : planes) {
            mapped.add(
                portal.warp()
                    .applyPlane(p));
        }
        return new ViewCone(List.copyOf(mapped));
    }

    public boolean mayContain(Box3D box) {
        return mayContain(box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ());
    }

    /**
     * Same separating-plane test as Box3D.sideOf. Compute the center and half extents once per section.
     */
    public boolean mayContain(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        if (planes.isEmpty()) return true;
        double x = (minX + maxX) * 0.5;
        double y = (minY + maxY) * 0.5;
        double z = (minZ + maxZ) * 0.5;
        double halfX = (maxX - minX) * 0.5;
        double halfY = (maxY - minY) * 0.5;
        double halfZ = (maxZ - minZ) * 0.5;
        for (Plane3D plane : planes) {
            var point = plane.point();
            var normal = plane.normal();
            double distance = (x - point.x()) * normal.x() + (y - point.y()) * normal.y()
                + (z - point.z()) * normal.z();
            double radius = Math.abs(normal.x()) * halfX + Math.abs(normal.y()) * halfY + Math.abs(normal.z()) * halfZ;
            if (distance < -radius) return false;
        }
        return true;
    }

    public boolean contains(Vec3D point) {
        for (Plane3D p : planes) {
            if (p.signedDistance(point) < 0) {
                return false;
            }
        }
        return true;
    }

    public ViewCone and(ViewCone other) {
        if (planes.isEmpty()) {
            return other;
        }
        if (other.planes.isEmpty()) {
            return this;
        }
        List<Plane3D> all = new ArrayList<>(planes);
        all.addAll(other.planes);
        return new ViewCone(List.copyOf(all));
    }

    public ViewCone mapped(PortalSnapshot portal) {
        List<Plane3D> mapped = new ArrayList<>(planes.size());
        for (Plane3D p : planes) {
            mapped.add(
                portal.warp()
                    .applyPlane(p));
        }
        return new ViewCone(List.copyOf(mapped));
    }
}
