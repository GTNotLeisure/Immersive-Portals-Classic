package dev.immersiveportals.classic.travel;

import java.util.Map;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.MathHelper;
import net.minecraft.world.WorldServer;

import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.core.math.Plane3D;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;

public class PortalSweep {

    private static final double EPSILON = 1e-6;
    private static final double MARGIN = 4e-5;
    private static final double MAX_INSET = .25;

    private final WorldServer world;
    private final Vec3D delta;
    private final Plane3D exitPlane;
    private double obstacle = Double.POSITIVE_INFINITY;
    private double hazard = Double.POSITIVE_INFINITY;
    private double entrance = Double.POSITIVE_INFINITY;
    private double approach;
    private int axes;

    private record Hit(double fraction, double until, int axes) {}

    public PortalSweep(WorldServer world, Vec3D delta) {
        this(world, delta, null);
    }

    public PortalSweep(WorldServer world, Vec3D delta, Plane3D exitPlane) {
        this.world = world;
        this.delta = delta;
        this.exitPlane = exitPlane;
    }

    public static boolean dangerous(Block block, WorldServer world, int x, int y, int z) {
        return block == Blocks.portal || block == Blocks.end_portal
            || block == Blocks.fire
            || block.getMaterial() == Material.lava
            || block.isBurning(world, x, y, z);
    }

    public static boolean companionBox(Map<Entity, Entity> companions, AxisAlignedBB box) {
        if (!companions.isEmpty()) {
            for (var other : companions.values()) if (other.boundingBox == box) return true;
        }
        return false;
    }

    public static boolean clear(Entity entity, WorldServer world, Vec3D start, Vec3D end,
        Map<Entity, Entity> companions) {
        return clear(entity, world, start, end, companions, false);
    }

    public static boolean clear(Entity entity, WorldServer world, Vec3D start, Vec3D end,
        Map<Entity, Entity> companions, boolean checkEntrances) {
        return clear(entity, world, start, end, companions, checkEntrances, null);
    }

    public static boolean clear(Entity entity, WorldServer world, Vec3D start, Vec3D end,
        Map<Entity, Entity> companions, boolean checkEntrances, Plane3D exitPlane) {
        if (start.approxEquals(end, EPSILON)) return true;
        var check = new PortalSweep(world, end.sub(start), exitPlane);
        check.trace(entity, start, companions);
        if (checkEntrances) check.entrances(PortalRegistry.get(world), entity, start);
        return check.obstacle > 1 && check.hazard > 1 && check.entrance > 1;
    }

    public static boolean adjust(Entity entity, WorldServer world, Vec3D start, Vec3D shift,
        Map<Entity, Entity> companions, Plane3D exitPlane) {
        var check = new PortalSweep(world, shift, exitPlane);
        check.trace(entity, start, companions, true);
        if (check.obstacle <= 1 || check.hazard <= 1) return false;
        check.entrances(PortalRegistry.get(world), entity, start);
        return check.entrance > 1;
    }

    /**
     * Leave just enough room for the next native move to reach a second opening. Its permissions,
     * group, backing and target must still pass the ordinary crossing checks on that update.
     */
    public void entrances(PortalRegistry registry, Entity root, Vec3D origin) {
        if (delta.lengthSquared() < EPSILON * EPSILON) return;
        var start = origin.add(0, root.height * .5 - root.yOffset, 0);
        var center = start.addScaled(delta, .5);
        double radius = delta.length() * .5 + Math.max(root.height, root.width);
        for (var face : registry.nearby(world.provider.dimensionId, center, radius)) {
            var portal = face.portal();
            if (!face.group()
                .visibleTo(root.getUniqueID()) || !portal.hasFlag(PortalFlags.TELEPORTABLE)
                || portal.hasFlag(PortalFlags.MIRROR)
                || portal.hasFlag(PortalFlags.CLOSING)
                || portal.hasFlag(PortalFlags.PLAYER_SPECIFIC) && !(root instanceof EntityPlayerMP)) continue;
            /*
             * Ignore the eyes crossing the back face of a shared floor as the body moves away.
             */
            boolean centered = PortalWall.floor(root, face) && PortalWall.ready(root, face, start);
            double fraction;
            if (centered) {
                var contact = PortalContact.floorCenter(root, portal, start, start.add(delta));
                if (contact == null) continue;
                fraction = contact.fraction();
            } else fraction = PortalContact.approaching(root, world, portal, origin, delta);
            if (fraction < entrance) {
                entrance = fraction;
                var reference = centered ? start : origin.add(0, PortalProjectiles.referenceHeight(root), 0);
                var point = reference.addScaled(delta, fraction);
                approach = Math.abs(delta.dot(portal.normalAt(point)));
            }
        }
    }

    public static AxisAlignedBB body(Entity entity, Vec3D origin) {
        double half = entity.width * .5;
        double feet = origin.y() - entity.yOffset;
        double seat = PortalRelations.seatDepth(entity);
        double shrink = Math.max(0, Math.min(EPSILON, Math.min(half, (entity.height - seat) * .5)));
        return AxisAlignedBB.getBoundingBox(
            origin.x() - half + shrink,
            feet + seat + shrink,
            origin.z() - half + shrink,
            origin.x() + half - shrink,
            feet + entity.height - shrink,
            origin.z() + half - shrink);
    }

    /** Test the actual overlap against the exit half-space. Clipping a tilted solid to an AABB fills empty corners. */
    public static boolean blocks(AxisAlignedBB body, AxisAlignedBB box, Plane3D plane) {
        return frontDepth(body, box, plane) > 1e-9 && !inset(box, plane);
    }

    /*
     * Only a backing that straddles the opening can leave a thin lip. Keep attachments entirely in front.
     */
    protected static boolean inset(AxisAlignedBB box, Plane3D plane) {
        if (plane == null || !PortalContact.axialWall(plane.normal())) return false;
        boolean x = Math.abs(
            plane.normal()
                .x())
            > .5;
        double low = x ? box.minX : box.minZ;
        double high = x ? box.maxX : box.maxZ;
        double at = x ? plane.point()
            .x()
            : plane.point()
                .z();
        if (at <= low || at >= high) return false;
        return ((x ? plane.normal()
            .x()
            : plane.normal()
                .z())
            > 0 ? high - at : at - low) <= PortalSnapshot.WALL_INSET + 1e-9;
    }

    public static double frontDepth(AxisAlignedBB body, AxisAlignedBB box, Plane3D plane) {
        if (!body.intersectsWith(box)) return Double.NEGATIVE_INFINITY;
        if (plane == null) return Double.POSITIVE_INFINITY;
        var normal = plane.normal();
        var point = plane.point();
        double x = normal.x() > 0 ? Math.min(body.maxX, box.maxX) : Math.max(body.minX, box.minX);
        double y = normal.y() > 0 ? Math.min(body.maxY, box.maxY) : Math.max(body.minY, box.minY);
        double z = normal.z() > 0 ? Math.min(body.maxZ, box.maxZ) : Math.max(body.minZ, box.minZ);
        return (x - point.x()) * normal.x() + (y - point.y()) * normal.y() + (z - point.z()) * normal.z();
    }

    private Hit solid(AxisAlignedBB body, AxisAlignedBB box) {
        var hit = intersect(body, box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ);
        if (hit == null || exitPlane == null || hit.fraction() > obstacle + 1e-9) return hit;
        var normal = exitPlane.normal();
        var point = exitPlane.point();
        double x = normal.x(), y = normal.y(), z = normal.z();
        double bx = ((x > 0 ? box.maxX : box.minX) - point.x()) * x;
        double by = ((y > 0 ? box.maxY : box.minY) - point.y()) * y;
        double bz = ((z > 0 ? box.maxZ : box.minZ) - point.z()) * z;
        double front = bx + by + bz;
        if (front <= 1e-9 || inset(box, exitPlane)) return null;
        if (front >= Math.abs(x) * (box.maxX - box.minX) + Math.abs(y) * (box.maxY - box.minY)
            + Math.abs(z) * (box.maxZ - box.minZ)) return hit;
        double ax = ((x > 0 ? body.maxX : body.minX) - point.x()) * x;
        double ay = ((y > 0 ? body.maxY : body.minY) - point.y()) * y;
        double az = ((z > 0 ? body.maxZ : body.minZ) - point.z()) * z;
        double vx = x * delta.x(), vy = y * delta.y(), vz = z * delta.z();
        int active = (x != 0 ? 1 : 0) | (y != 0 ? 2 : 0) | (z != 0 ? 4 : 0);
        int blocked = hit.axes();
        double enter = hit.fraction(), leave = hit.until();
        // On each axis the furthest point of the overlap is the lesser of the two projected bounds.
        // Every combination of moving and fixed bounds must reach the front in the same time interval.
        for (int mask = active; mask != 0; mask = (mask - 1) & active) {
            double depth = ((mask & 1) == 0 ? bx : ax) + ((mask & 2) == 0 ? by : ay)
                + ((mask & 4) == 0 ? bz : az)
                - 1e-9;
            double speed = ((mask & 1) == 0 ? 0 : vx) + ((mask & 2) == 0 ? 0 : vy) + ((mask & 4) == 0 ? 0 : vz);
            if (Math.abs(speed) < 1e-12) {
                if (depth <= 0) return null;
                continue;
            }
            double t = -depth / speed;
            if (speed < 0) leave = Math.min(leave, t);
            else if (t >= enter - 1e-9) {
                if (t > enter + 1e-9) blocked = 0;
                int incoming = (vx > 0 ? 1 : 0) | (vy > 0 ? 2 : 0) | (vz > 0 ? 4 : 0);
                blocked |= mask & incoming;
                enter = Math.max(enter, t);
            }
            if (enter >= leave) return null;
        }
        return new Hit(enter, leave, blocked);
    }

    public void trace(Entity entity, Vec3D origin, Map<Entity, Entity> companions) {
        trace(entity, origin, companions, false);
    }

    /*
     * Measure an axial backing from the exit plane. A side step can only leave a shallow overlap.
     */
    private boolean clears(int axis, double low, double high, double obstacleLow, double obstacleHigh) {
        double step = delta.get(axis);
        if (step == 0 || (step > 0 ? obstacleLow > low : obstacleHigh < high)) return false;
        double depth = step > 0 ? obstacleHigh - low : high - obstacleLow;
        if (depth > Math.abs(step)) return false;
        if (exitPlane != null && exitPlane.normal()
            .get(axis) * Math.signum(step) >= 1 - 1e-9) {
            double plane = exitPlane.point()
                .get(axis);
            return step > 0 ? obstacleLow <= plane && obstacleHigh - plane <= MAX_INSET + EPSILON
                : obstacleHigh >= plane && plane - obstacleLow <= MAX_INSET + EPSILON;
        }
        if (depth > (high - low) * .5 + EPSILON) return false;
        if (exitPlane == null) return true;
        double outward = exitPlane.normal()
            .get(axis) * Math.signum(step);
        return depth * outward <= MAX_INSET + EPSILON;
    }

    private boolean separating(AxisAlignedBB body, AxisAlignedBB box) {
        return blocks(body, box, exitPlane) && (clears(0, body.minX, body.maxX, box.minX, box.maxX)
            || clears(1, body.minY, body.maxY, box.minY, box.maxY)
            || clears(2, body.minZ, body.maxZ, box.minZ, box.maxZ));
    }

    private void trace(Entity entity, Vec3D origin, Map<Entity, Entity> companions, boolean adjusting) {
        if (delta.lengthSquared() < EPSILON * EPSILON) return;
        var body = body(entity, origin);
        var bounds = body.addCoord(delta.x(), delta.y(), delta.z());
        for (var box : world.getCollidingBoundingBoxes(entity, bounds)) {
            if (companionBox(companions, box) || adjusting && separating(body, box)) continue;
            stop(solid(body, box));
        }
        int minX = MathHelper.floor_double(bounds.minX), maxX = MathHelper.floor_double(bounds.maxX);
        int minY = Math.max(0, MathHelper.floor_double(bounds.minY));
        int maxY = Math.min(world.getHeight() - 1, MathHelper.floor_double(bounds.maxY));
        int minZ = MathHelper.floor_double(bounds.minZ), maxZ = MathHelper.floor_double(bounds.maxZ);
        boolean narrow = maxX - minX > 2 || maxZ - minZ > 2;
        for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
            for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
                int left = cx << 4, back = cz << 4;
                if (Cell.loadedColumn(world, cx, cz) == null) {
                    stop(intersect(body, left, -64, back, left + 16, world.getHeight() + 64, back + 16));
                    continue;
                }
                for (int x = Math.max(left, minX); x <= Math.min(left + 15, maxX); x++) {
                    for (int z = Math.max(back, minZ); z <= Math.min(back + 15, maxZ); z++) {
                        int low = minY, high = maxY;
                        if (narrow) {
                            // A diagonal sweep occupies each XZ column for only part of the step.
                            var span = intersect(body, x, minY, z, x + 1, maxY + 1, z + 1);
                            if (span == null || span.fraction() > obstacle) continue;
                            double a = delta.y() * span.fraction();
                            double b = delta.y() * Math.min(span.until(), obstacle);
                            low = Math.max(low, MathHelper.floor_double(body.minY + Math.min(a, b) - EPSILON));
                            high = Math.min(high, MathHelper.floor_double(body.maxY + Math.max(a, b) + EPSILON));
                        }
                        for (int y = low; y <= high; y++) {
                            var block = world.getBlock(x, y, z);
                            if (block == Blocks.air || !dangerous(block, world, x, y, z)) continue;
                            var hit = intersect(body, x, y, z, x + 1, y + 1, z + 1);
                            if (hit != null) hazard = Math.min(hazard, hit.fraction());
                        }
                    }
                }
            }
        }
    }

    private void stop(Hit hit) {
        if (hit == null || hit.fraction() > obstacle + 1e-9) return;
        if (hit.fraction() < obstacle - 1e-9) axes = 0;
        axes |= hit.axes();
        obstacle = Math.min(obstacle, hit.fraction());
    }

    private Hit intersect(AxisAlignedBB body, double x0, double y0, double z0, double x1, double y1, double z1) {
        double enter = Double.NEGATIVE_INFINITY, leave = Double.POSITIVE_INFINITY;
        int blocked = 0;
        for (int axis = 0; axis < 3; axis++) {
            double near = axis == 0 ? x0 - body.maxX : axis == 1 ? y0 - body.maxY : z0 - body.maxZ;
            double far = axis == 0 ? x1 - body.minX : axis == 1 ? y1 - body.minY : z1 - body.minZ;
            double speed = delta.get(axis);
            if (Math.abs(speed) < 1e-12) {
                if (near >= 0 || far <= 0) return null;
                continue;
            }
            double a = (speed > 0 ? near : far) / speed;
            double b = (speed > 0 ? far : near) / speed;
            if (a > enter + 1e-9) blocked = 0;
            if (a >= enter - 1e-9) blocked |= 1 << axis;
            enter = Math.max(enter, a);
            leave = Math.min(leave, b);
            if (enter >= leave || leave <= 0 || enter > 1) return null;
        }
        return new Hit(Math.max(0, enter), Math.min(1, leave), blocked);
    }

    private boolean reachesEntrance() {
        return entrance <= 1 && entrance <= obstacle + 1e-9;
    }

    public boolean safe() {
        return hazard > Math.min(1, Math.min(obstacle, entrance));
    }

    public PortalMotion limit(PortalMotion motion) {
        boolean next = reachesEntrance();
        double fraction = next ? entrance : obstacle;
        if (fraction > 1) return motion;
        double speed = next ? Math.max(EPSILON, approach) : delta.length();
        double allowed = Math.max(0, fraction - MARGIN / speed);
        var point = motion.position()
            .addScaled(delta, allowed - 1);
        int blocked = next ? 0 : axes;
        for (int axis = 0; axis < 3; axis++) if (motion.velocity()
            .get(axis) * delta.get(axis) < 0) blocked &= ~(1 << axis);
        return motion.stopped(point, blocked);
    }
}
