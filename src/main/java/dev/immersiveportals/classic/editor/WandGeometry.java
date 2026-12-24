package dev.immersiveportals.classic.editor;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.MathHelper;
import net.minecraft.world.World;
import net.minecraftforge.common.util.ForgeDirection;

import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.api.PortalGroup;
import dev.immersiveportals.classic.core.geom.CylinderShape;
import dev.immersiveportals.classic.core.geom.Rect2D;
import dev.immersiveportals.classic.core.geom.RectShape;
import dev.immersiveportals.classic.core.geom.Shape2D;
import dev.immersiveportals.classic.core.math.Frame3D;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.editor.PortalAnchor.Transform;
import dev.immersiveportals.classic.editor.WandState.Lock;
import dev.immersiveportals.classic.editor.WandState.Mark;
import dev.immersiveportals.classic.portal.LoadedRay;

public class WandGeometry {

    public record Opening(Frame3D frame, double width, double height, Shape2D shape) {

        private static final Shape2D UNIT = RectShape.centered(1, 1);

        public Opening(Frame3D frame, double width, double height) {
            this(frame, width, height, UNIT);
        }

        public Opening {
            if (shape instanceof CylinderShape cylinder && width > 0
                && height > 0
                && Double.isFinite(width * height)
                && !cylinder.bounds()
                    .equals(Rect2D.centered(width, height))) {
                shape = CylinderShape.centered(width, height, cylinder.angleRadians());
            }
        }

        public static Opening at(Frame3D origin, Shape2D shape) {
            var bounds = shape.bounds();
            return new Opening(
                origin.movedTo(origin.toWorld(bounds.centerU(), bounds.centerV(), 0)),
                bounds.width(),
                bounds.height(),
                shape);
        }

        public double u(double value) {
            var bounds = shape.bounds();
            return (value - bounds.centerU()) * width / bounds.width();
        }

        public double v(double value) {
            var bounds = shape.bounds();
            return (value - bounds.centerV()) * height / bounds.height();
        }

        public Vec3D point(double u, double v, double offset) {
            return shape instanceof CylinderShape cylinder ? cylinder.point(frame, u, v, offset)
                : frame.toWorld(u, v, offset);
        }

        public double clearance() {
            if (shape instanceof CylinderShape cylinder && cylinder.radius() < 0)
                return Math.min(PlacementSpace.DEPTH, -cylinder.radius());
            return PlacementSpace.DEPTH;
        }

        private double handleU() {
            if (shape instanceof CylinderShape cylinder)
                return Math.min(width * .5, Math.abs(cylinder.radius()) * Math.PI * .5);
            return width * .5;
        }

        public Vec3D corner(int u, int v) {
            return point(handleU() * u, height * v / 2, 0);
        }

        public boolean valid() {
            return width >= PortalEdit.MIN_SIZE && height >= PortalEdit.MIN_SIZE
                && width <= PortalGroup.MAX_SIZE
                && height <= PortalGroup.MAX_SIZE
                && frame != null
                && frame.origin()
                    .isFinite()
                && Math.abs(
                    frame.axisU()
                        .lengthSquared() - 1)
                    < 1.0e-6
                && Math.abs(
                    frame.axisV()
                        .lengthSquared() - 1)
                    < 1.0e-6
                && Math.abs(
                    frame.axisU()
                        .dot(frame.axisV()))
                    < 1.0e-6;
        }
    }

    public record Cursor(Vec3D point, Frame3D surface, boolean visible) {}

    public record Handle(int u, int v, Vec3D grip) {

        public Handle(int u, int v) {
            this(u, v, null);
        }
    }

    private WandGeometry() {}

    public static double snap(double value, int grid) {
        return grid == 0 ? value : Math.rint(value * grid) / grid;
    }

    public static Vec3D snap(Vec3D point, int grid) {
        if (grid == 0) return point;
        return new Vec3D(snap(point.x(), grid), snap(point.y(), grid), snap(point.z(), grid));
    }

    private static class SurfaceSnap {

        private final Vec3D point;
        private final int grid;
        private Vec3D nearest;
        private double distance = Double.POSITIVE_INFINITY;

        private SurfaceSnap(Vec3D point, int grid) {
            this.point = point;
            this.grid = grid;
        }

        private double coordinate(double value, double min, double max) {
            if (value <= min) return min;
            if (value >= max) return max;
            double aligned = min + Math.round((value - min) * grid) / (double) grid;
            return max - value < Math.abs(aligned - value) ? max : aligned;
        }

        private void candidate(double x, double y, double z) {
            double dx = point.x() - x, dy = point.y() - y, dz = point.z() - z;
            double d = dx * dx + dy * dy + dz * dz;
            if (d < distance) {
                nearest = new Vec3D(x, y, z);
                distance = d;
            }
        }

        private void box(double x0, double y0, double z0, double x1, double y1, double z1) {
            if (!(x0 < x1 && y0 < y1 && z0 < z1)) return;
            double x = coordinate(point.x(), x0, x1);
            double y = coordinate(point.y(), y0, y1);
            double z = coordinate(point.z(), z0, z1);
            candidate(x0, y, z);
            candidate(x1, y, z);
            candidate(x, y0, z);
            candidate(x, y1, z);
            candidate(x, y, z0);
            candidate(x, y, z1);
        }

        private Vec3D find(World world) {
            int cx = MathHelper.floor_double(point.x());
            int cy = MathHelper.floor_double(point.y());
            int cz = MathHelper.floor_double(point.z());
            var collisions = new ArrayList<AxisAlignedBB>(4);
            var area = AxisAlignedBB.getBoundingBox(cx - 2, cy - 2, cz - 2, cx + 3, cy + 3, cz + 3);
            for (int x = cx - 1; x <= cx + 1; x++) {
                for (int y = cy - 1; y <= cy + 1; y++) {
                    for (int z = cz - 1; z <= cz + 1; z++) {
                        if (!LoadedRay.present(world, x, y, z)) continue;
                        collisions.clear();
                        world.getBlock(x, y, z)
                            .addCollisionBoxesToList(world, x, y, z, area, collisions, null);
                        for (var b : collisions) box(b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ);
                        // Keep the unit cell as an additional reference for air and compound outlines.
                        if (collisions.size() != 1) box(x, y, z, x + 1, y + 1, z + 1);
                        if (distance == 0) return nearest;
                    }
                }
            }
            return nearest == null ? snap(point, grid) : nearest;
        }
    }

    private static Vec3D surface(World world, Vec3D point, int grid) {
        return grid == 0 || !point.isFinite() ? point : new SurfaceSnap(point, grid).find(world);
    }

    public static Vec3D look(EntityPlayer player) {
        var direction = player.getLookVec();
        return new Vec3D(direction.xCoord, direction.yCoord, direction.zCoord).normalized();
    }

    private static Vec3D intersection(EntityPlayer player, Vec3D anchor, Vec3D normal) {
        var eye = PortalAnchor.eye(player);
        var ray = look(player);
        double slope = ray.dot(normal);
        if (Math.abs(slope) < 1.0e-5) return null;
        double distance = anchor.sub(eye)
            .dot(normal) / slope;
        return distance > 0.03 && distance <= PortalAnchor.RANGE ? eye.addScaled(ray, distance) : null;
    }

    public static Cursor cursor(EntityPlayer player, WandState state) {
        Vec3D eye = PortalAnchor.eye(player);
        Vec3D direction = look(player);
        Vec3D end = eye.addScaled(direction, PortalAnchor.RANGE);
        var hit = LoadedRay.trace(player.worldObj, eye, end)
            .hit();
        Vec3D point = hit == null ? eye.addScaled(direction, 5)
            : new Vec3D(hit.hitVec.xCoord, hit.hitVec.yCoord, hit.hitVec.zCoord);
        ForgeDirection facing = hit == null ? PortalAnchor.forward(player)
            .getOpposite() : ForgeDirection.getOrientation(hit.sideHit);
        var marks = state.marks();
        int count = marks.size();
        boolean ignoreBlocks = count >= 3 || state.entry() != null
            || state.move() != null
            || state.mode() == WandState.Mode.COPY && state.pending();
        if (count % 3 == 2) {
            Vec3D anchor = marks.get(count - 2)
                .point();
            Vec3D horizontal = marks.get(count - 1)
                .point()
                .sub(anchor)
                .normalized();
            Vec3D crossing = intersection(player, anchor, horizontal);
            if (crossing != null && (ignoreBlocks || PortalAnchor.clearPath(player, crossing))) point = crossing;
            Vec3D height = surface(player.worldObj, point, state.grid()).sub(anchor)
                .rejectFrom(horizontal);
            if (count == 5) height = height.normalized()
                .mul(exitHeight(marks));
            point = anchor.add(height);
            Vec3D axis = horizontal.anyPerpendicular();
            Frame3D plane = new Frame3D(anchor, axis, horizontal.cross(axis));
            return new Cursor(point, plane, visible(player, point, ignoreBlocks));
        }
        Vec3D snapped = surface(player.worldObj, point, state.grid());
        var frame = new PortalAnchor(player.dimension, snapped, facing).frame();
        return new Cursor(snapped, frame, visible(player, snapped, ignoreBlocks));
    }

    public static boolean visible(EntityPlayer player, Vec3D point) {
        return point.isFinite() && point.y() >= 0
            && point.y() <= 256
            && point.distanceSquaredTo(PortalAnchor.eye(player)) <= PortalAnchor.RANGE * PortalAnchor.RANGE;
    }

    public static boolean visible(EntityPlayer player, Vec3D point, boolean ignoreBlocks) {
        return visible(player, point) && (ignoreBlocks || PortalAnchor.clearPath(player, point));
    }

    public static double exitHeight(List<Mark> marks) {
        double base = marks.get(0)
            .point()
            .distanceTo(
                marks.get(1)
                    .point());
        double height = marks.get(0)
            .point()
            .distanceTo(
                marks.get(2)
                    .point());
        double width = marks.get(3)
            .point()
            .distanceTo(
                marks.get(4)
                    .point());
        return base < 1.0e-8 ? 0 : width * height / base;
    }

    public static Opening opening(Vec3D left, Vec3D right, Vec3D top) {
        Vec3D u = right.sub(left);
        Vec3D v = top.sub(left)
            .rejectFrom(u);
        Vec3D center = left.add(
            u.add(v)
                .mul(0.5));
        return new Opening(new Frame3D(center, u.normalized(), v.normalized()), u.length(), v.length());
    }

    public static Opening opening(List<Mark> marks, int start) {
        return opening(
            marks.get(start)
                .point(),
            marks.get(start + 1)
                .point(),
            marks.get(start + 2)
                .point());
    }

    public static Opening opening(PortalFace face) {
        return Opening.at(
            face.portal()
                .frame(),
            face.portal()
                .shape());
    }

    public static Handle handle(EntityPlayer player, PortalFace face) {
        return handle(player, face, false);
    }

    public static Handle handle(EntityPlayer player, PortalFace face, boolean move) {
        var portal = face.portal();
        var from = PortalAnchor.eye(player);
        var to = from.addScaled(look(player), PortalAnchor.RANGE);
        double t = face.group()
            .twoSided() ? portal.crossingFraction(from, to, 0) : portal.surfaceFraction(from, to);
        if (!Double.isFinite(t)) return new Handle(0, 0);
        var hit = from.lerp(to, t);
        var opening = opening(face);
        var grip = opening.frame()
            .toLocal(hit);
        if (move) return new Handle(0, 0, grip);
        var local = portal.surfaceLocal(hit);
        var bounds = portal.shape()
            .bounds();
        double x = local.x() - bounds.centerU(), y = local.y() - bounds.centerV();
        int u = Math.abs(x) < opening.handleU() * .54 ? 0 : x < 0 ? -1 : 1;
        int v = Math.abs(y) < bounds.height() * .27 ? 0 : y < 0 ? -1 : 1;
        return new Handle(u, v, grip);
    }

    /**
     * Drag in the plane through the actual grab point, including its depth on a curved surface.
     */
    public static Opening drag(EntityPlayer player, Opening source, WandState state) {
        var selected = state.selection();
        int u = selected.u(), v = selected.v();
        Frame3D frame = source.frame();
        var grip = selected.grip();
        var anchor = grip == null ? source.corner(u, v) : frame.toWorld(grip.x(), grip.y(), grip.z());
        double w = source.width(), h = source.height();
        if (u == 0 && v == 0) {
            var plane = grip != null && source.shape() instanceof CylinderShape cylinder ? cylinder.tangent(frame, grip)
                : frame;
            Vec3D point = intersection(player, anchor, plane.normal());
            if (point == null || !visible(player, point)) return null;
            Vec3D delta = point.sub(anchor);
            double dx = snap(delta.dot(plane.axisU()), state.grid());
            double dy = snap(delta.dot(plane.axisV()), state.grid());
            if (Math.abs(dx) + Math.abs(dy) < 1e-8) return source;
            var movement = plane.axisU()
                .mul(dx)
                .addScaled(plane.axisV(), dy);
            return new Opening(frame.translated(movement), w, h, source.shape());
        }

        var drag = state.drag();
        int pivotU = drag.centered() ? 0 : -u, pivotV = drag.centered() ? 0 : -v;
        var pivot = source.corner(pivotU, pivotV);
        var span = source.corner(u, v)
            .sub(pivot);
        var lateral = u == 0 ? frame.axisU() : span.rejectFrom(frame.axisV());
        var normal = lateral.normalized()
            .cross(frame.axisV());
        var point = intersection(player, anchor, normal);
        if (point == null || !visible(player, point)) return null;
        var delta = point.sub(grip == null ? pivot : anchor);
        double width = u == 0 || drag.lock() == Lock.WIDTH ? w
            : (grip == null ? 0 : w) + snap(w * delta.dot(lateral) / lateral.lengthSquared(), state.grid());
        double height = v == 0 || drag.lock() == Lock.HEIGHT ? h
            : (grip == null ? 0 : h) + snap(delta.dot(frame.axisV()) * 2 / (v - pivotV), state.grid());
        if (Math.abs(width - w) + Math.abs(height - h) < 1e-8) return source;
        if (!(width > 0 && height > 0 && Double.isFinite(width * height))) return null;
        if (drag.lock() == Lock.ASPECT) {
            boolean horizontal = v == 0 || u != 0 && Math.abs(width / w - 1) >= Math.abs(height / h - 1);
            if (horizontal) height = h * (width / w);
            else width = w * (height / h);
        }
        var resized = new Opening(frame, width, height, source.shape());
        if (drag.centered()) return resized;
        var translation = pivot.sub(resized.corner(pivotU, pivotV));
        return new Opening(frame.translated(translation), width, height, resized.shape());
    }

    public static boolean validResize(PortalFace face, Opening opening) {
        if (opening == null || !opening.valid()) return false;
        double scale = face.group()
            .primary()
            .scale();
        double ratio = PortalAnchor.atExit(face.role()) ? 1 / scale : scale;
        return (!PortalAnchor.atExit(face.role())
            || Math.min(opening.width(), opening.height()) * ratio >= PortalEdit.MIN_SIZE)
            && Math.max(opening.width(), opening.height()) * ratio <= PortalGroup.MAX_SIZE;
    }

    public static PortalAnchor paste(EntityPlayer player, WandState state, Cursor cursor) {
        return paste(player, state, cursor, Transform.NONE);
    }

    public static PortalAnchor paste(EntityPlayer player, WandState state, Cursor cursor, Transform transform) {
        var look = PortalAnchor.forward(player);
        if (state.flat()) {
            var normal = player.rotationPitch < 0 ? ForgeDirection.DOWN : ForgeDirection.UP;
            return transform
                .apply(new PortalAnchor(player.dimension, cursor.point(), normal, PortalAnchor.flatYaw(look)));
        }
        var center = cursor.point()
            .add(0, state.previewHeight() / 2, 0);
        return transform.apply(new PortalAnchor(player.dimension, center, look.getOpposite()));
    }
}
