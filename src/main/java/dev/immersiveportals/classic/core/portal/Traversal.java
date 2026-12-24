// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.core.portal;

import java.util.Optional;
import java.util.function.Predicate;

import dev.immersiveportals.classic.core.geom.FramelessShape;
import dev.immersiveportals.classic.core.geom.Rect2D;
import dev.immersiveportals.classic.core.math.Box3D;
import dev.immersiveportals.classic.core.math.LookAngles;
import dev.immersiveportals.classic.core.math.Vec3D;

public class Traversal {

    public static final double SURFACE_TOLERANCE = 1.0e-3;

    public static final double MAX_SPEED = 15.0;

    private Traversal() {}

    public record Crossing(PortalSnapshot portal, double fraction) {}

    public record Carried(Vec3D position, Vec3D velocity, double yaw, double pitch, double scale) {}

    public static Optional<Crossing> firstCrossing(Iterable<PortalSnapshot> portals, Vec3D from, Vec3D to,
        Predicate<PortalSnapshot> canUse) {
        return firstCrossing(portals, from, to, canUse, SURFACE_TOLERANCE);
    }

    public static Optional<Crossing> firstCrossing(Iterable<PortalSnapshot> portals, Vec3D from, Vec3D to,
        Predicate<PortalSnapshot> canUse, double tolerance) {
        Crossing best = null;
        for (PortalSnapshot p : portals) {
            if (!p.hasFlag(PortalFlags.TELEPORTABLE) || !canUse.test(p)) {
                continue;
            }
            double t = p.crossingFraction(from, to, tolerance);
            if (!Double.isNaN(t) && (best == null || t < best.fraction())) {
                best = new Crossing(p, t);
            }
        }
        return Optional.ofNullable(best);
    }

    public static final double EXIT_CLEARANCE = 0.01;
    private static final double PLANE_SEPARATION = 1.0e-6;
    private static final double MIN_PROJECTION_SQUARED = 1.0 / 16;

    /*
     * An open upright plane needs only a stable side. Collision handling clears any actual backing.
     */
    public static double exitClearance(PortalSnapshot portal) {
        if (portal.curved() || portal.shape() instanceof FramelessShape door && (door.mounted() || door.exitMounted()))
            return EXIT_CLEARANCE;
        var normal = portal.plane()
            .normal();
        return Math.abs(normal.y()) <= 1e-9 && Math.abs(
            portal.warp()
                .applyDirection(normal)
                .y())
            <= 1e-9 ? PLANE_SEPARATION : EXIT_CLEARANCE;
    }

    public static Carried carry(PortalSnapshot p, Vec3D position, Vec3D velocity, double yawDeg, double pitchDeg) {
        return carry(p, position, velocity, yawDeg, pitchDeg, position);
    }

    /**
     * Apply clearance relative to the crossed patch, even when the remaining motion spans a whole tube.
     */
    public static Carried carry(PortalSnapshot p, Vec3D position, Vec3D velocity, double yawDeg, double pitchDeg,
        Vec3D hit) {
        var tangent = p.tangentAt(hit);
        var pos = p.warp()
            .applyPoint(position);
        double side = tangent.signedDistance(position) * p.warp()
            .scale();
        if (side > -EXIT_CLEARANCE) {
            double separation = exitClearance(p) + side;
            if (separation > 0) pos = pos.add(exitOffset(p, hit, position, separation));
        }
        Vec3D vel = p.warp()
            .applyVector(velocity);
        double speed = vel.length();
        if (speed > MAX_SPEED) {
            vel = vel.mul(MAX_SPEED / speed);
        }
        double[] look = LookAngles.throughWarp(p.warp(), yawDeg, pitchDeg);
        return new Carried(
            pos,
            vel,
            look[0],
            look[1],
            p.warp()
                .scale());
    }

    /**
     * Keep a level crossing on its path. A downward nudge at a slanted doorway can put the feet inside a flat floor.
     */
    public static Vec3D exitOffset(PortalSnapshot portal, Vec3D hit, Vec3D end, double distance) {
        var warp = portal.warp();
        var outward = warp.applyDirection(portal.normalAt(hit))
            .normalized()
            .negate();
        double horizontal = outward.x() * outward.x() + outward.z() * outward.z();
        if (horizontal < MIN_PROJECTION_SQUARED || distance > EXIT_CLEARANCE + SURFACE_TOLERANCE
            || Math.abs(end.y() - hit.y()) > 1e-6
            || portal.curved()
            || portal.shape() instanceof FramelessShape door && (door.mounted() || door.exitMounted())
            || warp.mirrored()
            || !warp.applyVector(Vec3D.UNIT_Y)
                .approxEquals(Vec3D.UNIT_Y, 1e-9))
            return outward.mul(distance);
        var remaining = warp.applyVector(end.sub(hit));
        double dx = remaining.x(), dz = remaining.z();
        double projection = outward.x() * dx + outward.z() * dz;
        if (projection > 1e-10 && projection * projection >= MIN_PROJECTION_SQUARED * (dx * dx + dz * dz)) {
            return new Vec3D(dx * distance / projection, 0, dz * distance / projection);
        }
        return new Vec3D(outward.x() * distance / horizontal, 0, outward.z() * distance / horizontal);
    }

    public record Split(Box3D nearSide, Box3D farSide) {}

    public static Split split(PortalSnapshot p, Box3D box) {
        if (!p.hasFlag(PortalFlags.CROSS_COLLISION)) {
            return null;
        }
        var plane = p.tangentAt(box.center())
            .plane();
        Box3D.PlaneSide side = box.sideOf(plane);
        if (side != Box3D.PlaneSide.STRADDLING) {
            return null;
        }
        if (!p.shape()
            .overlaps(footprint(p, box))) {
            return null;
        }
        Box3D near = box.clipToFront(plane);
        Box3D behind = box.clipToFront(plane.flipped());
        Box3D far = behind == null ? null
            : p.warp()
                .applyBox(behind);
        return new Split(near, far);
    }

    public static Rect2D footprint(PortalSnapshot p, Box3D box) {
        double minU = Double.POSITIVE_INFINITY, minV = Double.POSITIVE_INFINITY;
        double maxU = Double.NEGATIVE_INFINITY, maxV = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < 8; i++) {
            Vec3D l = p.surfaceLocal(box.corner(i));
            minU = Math.min(minU, l.x());
            maxU = Math.max(maxU, l.x());
            minV = Math.min(minV, l.y());
            maxV = Math.max(maxV, l.y());
        }
        return new Rect2D(minU, minV, maxU, maxV);
    }
}
