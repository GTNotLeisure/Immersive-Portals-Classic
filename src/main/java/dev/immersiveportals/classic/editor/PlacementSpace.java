package dev.immersiveportals.classic.editor;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.compat.Protection;
import dev.immersiveportals.classic.core.geom.AnnulusShape;
import dev.immersiveportals.classic.core.geom.CylinderShape;
import dev.immersiveportals.classic.core.math.Frame3D;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;
import dev.immersiveportals.classic.editor.WandGeometry.Opening;

public record PlacementSpace(List<Cell> obstructions, boolean unknown, boolean overlap) {

    private static final double EPSILON = 1.0e-7;
    public static final double DEPTH = 0.6;
    private static final PlacementSpace UNAVAILABLE = new PlacementSpace(List.of(), true, false);

    public record Cell(int x, int y, int z) {}

    public PlacementSpace {
        obstructions = List.copyOf(obstructions);
    }

    public boolean clear() {
        return !unknown && !overlap && obstructions.isEmpty();
    }

    public static PlacementSpace inspect(World world, Frame3D frame, double width, double height) {
        return inspect(world, frame, width, height, List.of(), null);
    }

    public static PlacementSpace inspect(World world, Frame3D frame, double width, double height,
        Iterable<PortalFace> nearby, UUID replacing) {
        return inspect(world, new Opening(frame, width, height), nearby, replacing);
    }

    public static PlacementSpace inspect(World world, Opening opening, Iterable<PortalFace> nearby, UUID replacing) {
        if (world == null || !opening.valid()) return UNAVAILABLE;
        var volume = new Volume(opening);
        var obstacles = new ArrayList<Cell>();
        boolean known = volume.visit(world, null, obstacles);
        return new PlacementSpace(obstacles, !known, volume.overlaps(nearby, replacing));
    }

    public static boolean overlaps(Opening opening, Iterable<PortalFace> nearby, UUID replacing) {
        return !opening.valid() || new Volume(opening).overlaps(nearby, replacing);
    }

    /**
     * Recheck a projector shot in its original dimension. This operation never forces a column or replaces a block.
     */
    public static boolean permitted(WorldServer world, EntityPlayerMP player, Frame3D frame, double width,
        double height, UUID replacing) {
        return permitted(world, player, new Opening(frame, width, height), replacing);
    }

    public static boolean permitted(WorldServer world, EntityPlayerMP player, Opening opening, UUID replacing) {
        if (world == null || player == null || !opening.valid()) return false;
        var volume = new Volume(opening);
        if (!volume.visit(world, player, null)) return false;
        var nearby = PortalRegistry.get(world)
            .nearby(
                world.provider.dimensionId,
                opening.frame()
                    .origin(),
                Math.hypot(opening.width(), opening.height()) * 0.5 + DEPTH);
        return !volume.overlaps(nearby, replacing);
    }

    private record Axis(double x, double y, double z, double radius) {

        private boolean separates(double dx, double dy, double dz, double hx, double hy, double hz) {
            double limit = radius + Math.abs(x) * hx + Math.abs(y) * hy + Math.abs(z) * hz;
            return Math.abs(x * dx + y * dy + z * dz) >= limit - EPSILON;
        }
    }

    private static class Volume {

        private final Opening opening;
        private final Vec3D center;
        private final OpeningSection section;
        private final double width;
        private final double depth;
        private final List<Axis> axes = new ArrayList<>(15);
        private final int[] min = new int[3];
        private final int[] max = new int[3];

        private Volume(Opening opening) {
            this.opening = opening;
            var frame = opening.frame();
            var normal = frame.normal();
            if (opening.shape()
                .isRectangular()) {
                section = null;
                width = opening.width();
                depth = DEPTH;
                center = frame.origin()
                    .addScaled(normal, depth * .5);
            } else {
                section = new OpeningSection(opening);
                var extent = section.lateralBounds();
                width = extent.width();
                depth = extent.height();
                center = frame.origin()
                    .addScaled(normal, extent.centerV());
            }
            for (int i = 0; i < 3; i++) {
                var unit = Vec3D.unit(i);
                double extent = project(unit);
                min[i] = (int) Math.floor(center.get(i) - extent + EPSILON);
                max[i] = (int) Math.floor(center.get(i) + extent - EPSILON);
                add(unit);
            }
            // Only skew frames need the remaining separating axes.
            for (var edge : List.of(frame.axisU(), frame.axisV(), normal)) {
                if (Math.abs(edge.get(edge.dominantAxis())) == 1) continue;
                add(edge);
                for (int i = 0; i < 3; i++) add(edge.cross(Vec3D.unit(i)));
            }
        }

        private double project(Vec3D direction) {
            var frame = opening.frame();
            return (Math.abs(direction.dot(frame.axisU())) * width
                + Math.abs(direction.dot(frame.axisV())) * opening.height()
                + Math.abs(direction.dot(frame.normal())) * depth) * 0.5;
        }

        private void add(Vec3D direction) {
            if (direction.lengthSquared() <= 1.0e-16) return;
            var unit = direction.normalized();
            for (var axis : axes) {
                if (Math.abs(axis.x * unit.x() + axis.y * unit.y() + axis.z * unit.z()) >= 1 - 1.0e-14) return;
            }
            axes.add(new Axis(unit.x(), unit.y(), unit.z(), project(unit)));
        }

        private boolean intersects(double x, double y, double z, double hx, double hy, double hz) {
            double dx = x - center.x(), dy = y - center.y(), dz = z - center.z();
            for (Axis axe : axes) {
                if (axe.separates(dx, dy, dz, hx, hy, hz)) return false;
            }
            return section == null || section.box(x, y, z, hx, hy, hz);
        }

        private boolean blocked(World world, int x, int y, int z, List<AxisAlignedBB> collisions) {
            if (world.isAirBlock(x, y, z)) return false;
            var block = world.getBlock(x, y, z);
            if (block.hasTileEntity(world.getBlockMetadata(x, y, z))) return true;
            collisions.clear();
            var cell = AxisAlignedBB.getBoundingBox(x, y, z, x + 1, y + 1, z + 1);
            block.addCollisionBoxesToList(world, x, y, z, cell, collisions, null);
            for (var box : collisions) {
                if (intersects(
                    (box.minX + box.maxX) * .5,
                    (box.minY + box.maxY) * .5,
                    (box.minZ + box.maxZ) * .5,
                    (box.maxX - box.minX) * .5,
                    (box.maxY - box.minY) * .5,
                    (box.maxZ - box.minZ) * .5)) return true;
            }
            return false;
        }

        private boolean visit(World world, EntityPlayerMP player, List<Cell> obstacles) {
            if (min[0] < -30000000 || max[0] >= 30000000
                || min[2] < -30000000
                || max[2] >= 30000000
                || max[1] < 0
                || min[1] >= world.getHeight()) return false;
            var collisions = new ArrayList<AxisAlignedBB>();
            boolean known = true;
            // Project the thin slab onto its dominant plane, then visit only the cells within its depth span.
            // A 64 x 64 oblique opening should not require visiting its entire axis-aligned bounding volume.
            var normal = opening.frame()
                .normal();
            int k = normal.dominantAxis(), a = (k + 1) % 3, b = (k + 2) % 3;
            double da = normal.get(a) / normal.get(k), db = normal.get(b) / normal.get(k);
            double reach = (Math.abs(da) + Math.abs(db) + depth / Math.abs(normal.get(k))) * .5;
            for (int i = min[a]; i <= max[a]; i++) {
                double plane = center.get(k) - da * (i + .5 - center.get(a));
                for (int j = min[b]; j <= max[b]; j++) {
                    double middle = plane - db * (j + .5 - center.get(b));
                    int first = Math.max(min[k], (int) Math.floor(middle - reach));
                    int last = Math.min(max[k], (int) Math.floor(middle + reach));
                    for (int h = first; h <= last; h++) {
                        int x = k == 0 ? h : a == 0 ? i : j;
                        int y = k == 1 ? h : a == 1 ? i : j;
                        int z = k == 2 ? h : a == 2 ? i : j;
                        if ((section != null || axes.size() > 3) && !intersects(x + .5, y + .5, z + .5, .5, .5, .5))
                            continue;
                        if (!world.blockExists(x, y, z)) {
                            if (player != null) return false;
                            known = false;
                            continue;
                        }
                        if (player != null && !Protection.allowEdit(player, (WorldServer) world, x, y, z)) return false;
                        try {
                            if (!blocked(world, x, y, z, collisions)) continue;
                        } catch (RuntimeException | LinkageError failure) {
                            // A block requiring an entity for its collision query cannot certify a free opening.
                            if (player != null) return false;
                            known = false;
                            continue;
                        }
                        if (obstacles == null) return false;
                        obstacles.add(new Cell(x, y, z));
                    }
                }
            }
            return known;
        }

        private boolean overlaps(Iterable<PortalFace> nearby, UUID replacing) {
            for (var other : nearby) {
                if (other.group()
                    .id()
                    .equals(replacing)) continue;
                if (intersects(other.portal())) return true;
            }
            return false;
        }

        /**
         * Clip the eight opening corners and their twelve edges to the other surface's vertical extent.
         */
        private List<Vec3D> section(PortalSnapshot portal, double[] half, int axis, double low, double high) {
            var points = new ArrayList<Vec3D>(12);
            var corners = new Vec3D[8];
            for (int i = 0; i < 8; i++) {
                var point = opening.frame()
                    .toWorld(
                        (i & 1) == 0 ? -half[0] : half[0],
                        (i & 2) == 0 ? -half[1] : half[1],
                        DEPTH * .5 + ((i & 4) == 0 ? -half[2] : half[2]));
                var a = portal.frame()
                    .toLocal(point);
                corners[i] = a;
                double from = a.get(axis);
                if (from >= low && from <= high) points.add(a);
                for (int bit = 1; bit < 8; bit <<= 1) {
                    if ((i & bit) == 0) continue;
                    var b = corners[i ^ bit];
                    double to = b.get(axis);
                    double min = Math.min(from, to), max = Math.max(from, to);
                    if (low > min && low < max) points.add(a.lerp(b, (low - from) / (to - from)));
                    if (high != low && high > min && high < max) points.add(a.lerp(b, (high - from) / (to - from)));
                }
            }
            return points;
        }

        /**
         * A convex slice intersects an annulus exactly when its range of radii overlaps the ring.
         */
        private boolean ring(PortalSnapshot portal, AnnulusShape shape, double[] half) {
            var points = section(portal, half, 2, 0, 0);
            if (points.isEmpty()) return false;
            var bounds = shape.bounds();
            var center = opening.frame()
                .toLocal(portal.surfacePoint(bounds.centerU(), bounds.centerV()));
            boolean containsCenter = Math.abs(center.x()) <= half[0] && Math.abs(center.y()) <= half[1]
                && Math.abs(center.z() - DEPTH * .5) <= half[2];
            double min = containsCenter ? 0 : Double.POSITIVE_INFINITY, max = 0;
            for (int i = 0; i < points.size(); i++) {
                var p = points.get(i);
                var a = new Vec3D(
                    (p.x() - bounds.centerU()) * 2 / bounds.width(),
                    (p.y() - bounds.centerV()) * 2 / bounds.height(),
                    0);
                points.set(i, a);
                min = Math.min(min, a.lengthSquared());
                max = Math.max(max, a.lengthSquared());
                for (int j = 0; j < i && min > 1; j++) {
                    var delta = points.get(j)
                        .sub(a);
                    double length = delta.lengthSquared();
                    if (length == 0) continue;
                    double t = Math.max(0, Math.min(1, -a.dot(delta) / length));
                    min = Math.min(
                        min,
                        a.addScaled(delta, t)
                            .lengthSquared());
                }
            }
            return min <= 1 && max >= shape.innerRatio() * shape.innerRatio();
        }

        /**
         * Test one complete ruling in case the projected opening contains the entire arc.
         */
        private boolean containsArc(PortalSnapshot portal, CylinderShape shape, double[] half) {
            var bounds = shape.bounds();
            var a = opening.frame()
                .toLocal(portal.surfacePoint(bounds.centerU(), bounds.minV()))
                .add(0, 0, -DEPTH * .5);
            var b = opening.frame()
                .toLocal(portal.surfacePoint(bounds.centerU(), bounds.maxV()))
                .add(0, 0, -DEPTH * .5);
            double from = 0, to = 1;
            for (int axis = 0; axis < 3; axis++) {
                double v = a.get(axis), delta = b.get(axis) - v;
                if (Math.abs(delta) < 1e-12) {
                    if (Math.abs(v) > half[axis]) return false;
                    continue;
                }
                double first = (-half[axis] - v) / delta, last = (half[axis] - v) / delta;
                from = Math.max(from, Math.min(first, last));
                to = Math.min(to, Math.max(first, last));
                if (from > to) return false;
            }
            return true;
        }

        private boolean cylinder(PortalSnapshot portal, CylinderShape shape, double[] half) {
            if (containsArc(portal, shape, half)) return true;
            var bounds = shape.bounds();
            var points = section(portal, half, 1, bounds.minV(), bounds.maxV());
            // Projection along the cylinder axis stays convex. Its boundary edges are among these chords,
            // and every chord is inside the opening. Check both orientations to cover both circle roots.
            for (int i = 0; i < points.size(); i++) {
                var a = points.get(i);
                if (Math.abs(shape.signedDistance(a)) < 1e-10 && shape.contains(
                    shape.unwrap(a)
                        .x(),
                    a.y())) return true;
                for (int j = 0; j < i; j++) {
                    var b = points.get(j);
                    if (Double.isFinite(shape.crossingFraction(a, b, 0))
                        || Double.isFinite(shape.crossingFraction(b, a, 0))) return true;
                }
            }
            return false;
        }

        private boolean intersects(PortalSnapshot portal) {
            if (section != null) return section.surface(portal);
            double[] half = { opening.width() * .5 - EPSILON, opening.height() * .5 - EPSILON, DEPTH * .5 + EPSILON };
            if (portal.shape() instanceof AnnulusShape shape) return ring(portal, shape, half);
            if (portal.shape() instanceof CylinderShape shape) return cylinder(portal, shape, half);
            var vertices = portal.shape()
                .triangles();
            var source = portal.frame();
            var frame = opening.frame();
            var points = new Vec3D[12];
            var scratch = new Vec3D[12];
            for (int i = 0; i < vertices.length; i += 6) {
                for (int j = 0; j < 3; j++) {
                    var point = source.toWorld(vertices[i + 2 * j], vertices[i + 2 * j + 1], 0);
                    points[j] = frame.toLocal(point)
                        .add(0, 0, -DEPTH * .5);
                }
                int count = 3;
                for (int axis = 0; axis < 3 && count != 0; axis++) {
                    count = clip(points, scratch, count, axis, 1, half[axis]);
                    count = clip(scratch, points, count, axis, -1, half[axis]);
                }
                if (count > 0) return true;
            }
            return false;
        }

        private static int clip(Vec3D[] input, Vec3D[] output, int size, int axis, int sign, double limit) {
            if (size == 0) return 0;
            int n = 0;
            var previous = input[size - 1];
            double a = sign * previous.get(axis) - limit;
            for (int i = 0; i < size; i++) {
                var point = input[i];
                double b = sign * point.get(axis) - limit;
                if ((a > 0) != (b > 0)) output[n++] = previous.addScaled(point.sub(previous), a / (a - b));
                if (b <= 0) output[n++] = point;
                previous = point;
                a = b;
            }
            return n;
        }
    }
}
