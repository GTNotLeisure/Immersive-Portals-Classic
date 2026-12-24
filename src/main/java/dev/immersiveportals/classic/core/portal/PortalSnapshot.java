// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.core.portal;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import dev.immersiveportals.classic.core.geom.AnnulusShape;
import dev.immersiveportals.classic.core.geom.CylinderShape;
import dev.immersiveportals.classic.core.geom.Rect2D;
import dev.immersiveportals.classic.core.geom.Shape2D;
import dev.immersiveportals.classic.core.math.Box3D;
import dev.immersiveportals.classic.core.math.Frame3D;
import dev.immersiveportals.classic.core.math.Mat3D;
import dev.immersiveportals.classic.core.math.Plane3D;
import dev.immersiveportals.classic.core.math.Quat;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.math.Warp;

public class PortalSnapshot {

    public static final double WALL_INSET = 1.0 / 16;

    private final UUID id;
    private final String dimension;
    private final Frame3D frame;
    private final Shape2D shape;
    private final String targetDimension;
    private final Warp warp;
    private final int flags;

    private enum ViewSide {
        SINGLE,
        BOTH,
        COMPANION
    }

    private final ViewSide viewSide;
    private final Plane3D plane;
    private final Box3D bounds;

    private PortalSnapshot(UUID id, String dimension, Frame3D frame, Shape2D shape, String targetDimension, Warp warp,
        int flags) {
        this(id, dimension, frame, shape, targetDimension, warp, flags, ViewSide.SINGLE);
    }

    private PortalSnapshot(UUID id, String dimension, Frame3D frame, Shape2D shape, String targetDimension, Warp warp,
        int flags, ViewSide viewSide) {
        /*
         * A rotated back face needs its own camera and aperture even on a continuous cylinder.
         */
        this.viewSide = turnsBackFace(flags) ? ViewSide.SINGLE : viewSide;
        this.id = Objects.requireNonNull(id, "id");
        this.dimension = Objects.requireNonNull(dimension, "dimension");
        this.frame = Objects.requireNonNull(frame, "frame");
        this.shape = Objects.requireNonNull(shape, "shape");
        this.targetDimension = Objects.requireNonNull(targetDimension, "targetDimension");
        this.warp = Objects.requireNonNull(warp, "warp");
        this.flags = flags;
        this.plane = frame.plane();
        this.bounds = shape instanceof CylinderShape cylinder ? cylinder.worldBounds(frame)
            : computeBounds(frame, shape.bounds());
    }

    public static PortalSnapshot create(UUID id, String dimension, Frame3D frame, Shape2D shape, String targetDimension,
        Vec3D exitOrigin, Quat rotation, double scale, int flags) {
        boolean mirror = PortalFlags.has(flags, PortalFlags.MIRROR);
        Warp warp = Warp.between(frame.origin(), exitOrigin, rotation, scale, mirror ? frame.normal() : null);
        return new PortalSnapshot(id, dimension, frame, shape, targetDimension, warp, flags);
    }

    public static PortalSnapshot withWarp(UUID id, String dimension, Frame3D frame, Shape2D shape,
        String targetDimension, Warp warp, int flags) {
        return new PortalSnapshot(id, dimension, frame, shape, targetDimension, warp, flags);
    }

    private static Box3D computeBounds(Frame3D frame, Rect2D r) {
        List<Vec3D> corners = new ArrayList<>(4);
        corners.add(frame.toWorld(r.minU(), r.minV(), 0));
        corners.add(frame.toWorld(r.maxU(), r.minV(), 0));
        corners.add(frame.toWorld(r.maxU(), r.maxV(), 0));
        corners.add(frame.toWorld(r.minU(), r.maxV(), 0));
        return Box3D.enclosing(corners);
    }

    public UUID id() {
        return id;
    }

    public String dimension() {
        return dimension;
    }

    public Frame3D frame() {
        return frame;
    }

    public Shape2D shape() {
        return shape;
    }

    public String targetDimension() {
        return targetDimension;
    }

    public Warp warp() {
        return warp;
    }

    public int flags() {
        return flags;
    }

    public boolean hasFlag(int flag) {
        return PortalFlags.has(flags, flag);
    }

    public Plane3D plane() {
        return plane;
    }

    public Box3D bounds() {
        return bounds;
    }

    public Box3D exitBounds() {
        return warp.applyBox(bounds);
    }

    public Vec3D exitOrigin() {
        return warp.applyPoint(frame.origin());
    }

    public boolean curved() {
        return shape instanceof CylinderShape;
    }

    /**
     * Coordinates on the developed aperture, followed by the oriented distance to its supporting surface.
     */
    public Vec3D surfaceLocal(Vec3D point) {
        var local = frame.toLocal(point);
        return shape instanceof CylinderShape cylinder ? cylinder.unwrap(local) : local;
    }

    public Vec3D surfacePoint(double u, double v) {
        return shape instanceof CylinderShape cylinder ? cylinder.point(frame, u, v) : frame.toWorld(u, v, 0);
    }

    public Frame3D tangentAt(Vec3D point) {
        return shape instanceof CylinderShape cylinder ? cylinder.tangent(frame, frame.toLocal(point)) : frame;
    }

    public Vec3D normalAt(Vec3D point) {
        return tangentAt(point).normal();
    }

    public double signedDistance(Vec3D point) {
        return shape instanceof CylinderShape cylinder ? cylinder.signedDistance(frame.toLocal(point))
            : plane.signedDistance(point);
    }

    public boolean isInFront(Vec3D p) {
        return signedDistance(p) > 0;
    }

    /**
     * Both directions have the same camera. Travel still uses independent oriented faces.
     */
    public boolean drawsBothSides() {
        return curved() && viewSide == ViewSide.BOTH;
    }

    public PortalSnapshot shareView() {
        return curved() && !turnsBackFace(flags)
            ? new PortalSnapshot(id, dimension, frame, shape, targetDimension, warp, flags, ViewSide.BOTH)
            : this;
    }

    private static boolean turnsBackFace(int flags) {
        return PortalFlags.has(flags, PortalFlags.FLIP_BACKFACE) && !PortalFlags.has(flags, PortalFlags.MIRROR);
    }

    public boolean faces(Vec3D eye, double tolerance) {
        if (curved() && viewSide != ViewSide.SINGLE) return viewSide == ViewSide.BOTH;
        return shape instanceof CylinderShape cylinder ? cylinder.faces(frame.toLocal(eye), tolerance)
            : plane.signedDistance(eye) > -tolerance;
    }

    public boolean projectsInside(Vec3D p) {
        Vec3D l = surfaceLocal(p);
        return shape.contains(l.x(), l.y());
    }

    /**
     * Closest hit on either side. Editing a one-sided opening from behind must not make it traversable.
     */
    public double surfaceFraction(Vec3D from, Vec3D to) {
        if (Math.abs(signedDistance(from)) <= 1e-9 && projectsInside(from)) return 0;
        double front = crossingFraction(from, to, 0);
        if (!curved() && Double.isFinite(front)) return front;
        double back = crossingFraction(to, from, 0);
        if (!Double.isFinite(back)) return front;
        return Double.isFinite(front) ? Math.min(front, 1 - back) : 1 - back;
    }

    public double crossingFraction(Vec3D from, Vec3D to, double tolerance) {
        if (shape instanceof CylinderShape cylinder)
            return cylinder.crossingFraction(frame.toLocal(from), frame.toLocal(to), tolerance);
        double d0 = plane.signedDistance(from);
        double d1 = plane.signedDistance(to);
        if (!(d0 > 0) || d1 > tolerance || d0 <= d1) {
            return Double.NaN;
        }
        double t = d1 >= 0 ? 1.0 : d0 / (d0 - d1);
        Vec3D hit = from.lerp(to, t);
        Vec3D l = frame.toLocal(hit);
        return shape.contains(l.x(), l.y()) ? t : Double.NaN;
    }

    public double distanceTo(Vec3D p) {
        if (shape instanceof CylinderShape cylinder) return cylinder.distanceTo(frame, p);
        if (shape instanceof AnnulusShape ring) {
            var local = frame.toLocal(p);
            return Math.hypot(ring.distanceTo(local.x(), local.y()), local.z());
        }
        return Math.sqrt(planarDistanceSquared(p, plane.signedDistance(p)));
    }

    /*
     * Keep analytic curved distances and the original rounding near the radius.
     */
    public boolean withinDistance(Vec3D point, double radius) {
        if (!(radius >= 0)) return false;
        if (shape instanceof CylinderShape cylinder) return cylinder.distanceTo(frame, point) <= radius;
        double depth = plane.signedDistance(point);
        if (Math.abs(depth) > radius) return false;
        if (shape instanceof AnnulusShape) return distanceTo(point) <= radius;
        double distance = planarDistanceSquared(point, depth);
        double limit = radius * radius;
        if (distance < limit) return true;
        return distance <= Math.nextUp(Math.nextUp(limit)) && Math.sqrt(distance) <= radius;
    }

    private double planarDistanceSquared(Vec3D point, double depth) {
        var origin = frame.origin();
        double x = point.x() - origin.x(), y = point.y() - origin.y(), z = point.z() - origin.z();
        var axisU = frame.axisU();
        var axisV = frame.axisV();
        double u = x * axisU.x() + y * axisU.y() + z * axisU.z();
        double v = x * axisV.x() + y * axisV.y() + z * axisV.z();
        Rect2D r = shape.bounds();
        double du = u < r.minU() ? r.minU() - u : (u > r.maxU() ? u - r.maxU() : 0);
        double dv = v < r.minV() ? r.minV() - v : (v > r.maxV() ? v - r.maxV() : 0);
        return du * du + dv * dv + depth * depth;
    }

    public PortalSnapshot reverse(UUID reverseId) {
        Frame3D exitFrame = warp.applyFrame(frame)
            .reversed();
        double s = warp.scale();
        Shape2D exitShape = shape.forExit(s);
        return new PortalSnapshot(
            reverseId,
            targetDimension,
            exitFrame,
            exitShape,
            dimension,
            warp.inverse(),
            flags,
            viewSide);
    }

    public PortalSnapshot flipped(UUID flippedId) {
        Frame3D back = frame.reversed();
        Shape2D backShape = shape.scaled(-1, 1);
        var side = switch (viewSide) {
            case BOTH -> ViewSide.COMPANION;
            case COMPANION -> ViewSide.BOTH;
            case SINGLE -> ViewSide.SINGLE;
        };
        Warp backWarp = warp;
        if (turnsBackFace(flags)) {
            // Rotate the exit warp by 180 degrees around the exit up axis so entering the back face
            // exits from the opposite face of the destination portal instead of the same side.
            Frame3D exitFrame = warp.applyFrame(frame);
            Warp turn = Warp.rotationAbout(exitFrame.origin(), Quat.axisAngleDegrees(exitFrame.axisV(), 180));
            backWarp = warp.then(turn);
        }
        return new PortalSnapshot(flippedId, dimension, back, backShape, targetDimension, backWarp, flags, side);
    }

    public PortalSnapshot withShape(Shape2D newShape) {
        return new PortalSnapshot(id, dimension, frame, newShape, targetDimension, warp, flags, viewSide);
    }

    public PortalSnapshot withWarp(Warp newWarp) {
        return new PortalSnapshot(id, dimension, frame, shape, targetDimension, newWarp, flags, viewSide);
    }

    public PortalSnapshot withFlags(int newFlags) {
        if (PortalFlags.has(newFlags, PortalFlags.MIRROR) != PortalFlags.has(flags, PortalFlags.MIRROR)) {
            throw new IllegalArgumentException("mirror flag changes the warp; rebuild the snapshot instead");
        }
        return new PortalSnapshot(id, dimension, frame, shape, targetDimension, warp, newFlags, viewSide);
    }

    public PortalSnapshot withFrame(Frame3D newFrame) {
        Mat3D oldAxes = Mat3D.ofColumns(frame.axisU(), frame.axisV(), frame.normal());
        Mat3D newAxes = Mat3D.ofColumns(newFrame.axisU(), newFrame.axisV(), newFrame.normal());
        Mat3D relative = oldAxes.mul(newAxes.transpose());
        Warp newToOld = Warp.ofMatrix(
            relative,
            frame.origin()
                .sub(relative.transform(newFrame.origin())));
        return new PortalSnapshot(
            id,
            dimension,
            newFrame,
            shape,
            targetDimension,
            newToOld.then(warp),
            flags,
            viewSide);
    }

    @Override
    public String toString() {
        return "PortalSnapshot{" + id + " " + dimension + " → " + targetDimension + " @ " + frame.origin() + "}";
    }
}
