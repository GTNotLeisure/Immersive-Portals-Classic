package dev.immersiveportals.classic.frameless;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.MathHelper;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.world.World;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.util.ForgeDirection;

import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.client.ClientPortals;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.geom.FramelessShape;
import dev.immersiveportals.classic.core.math.Frame3D;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.editor.PortalAnchor;
import dev.immersiveportals.classic.editor.WandGeometry;
import dev.immersiveportals.classic.portal.LoadedRay;
import dev.immersiveportals.classic.portal.PortalRay;

public record DoorAim(DoorSite site, Vec3D impact, MovingObjectPosition hit, List<Segment> segments) {

    public record Segment(int dimension, Vec3D start, Vec3D end, PortalFace crossing, Vec3D traceEnd) {

        public Segment(int dimension, Vec3D start, Vec3D end) {
            this(dimension, start, end, null);
        }

        public Segment(int dimension, Vec3D start, Vec3D end, PortalFace crossing) {
            this(dimension, start, end, crossing, end);
        }
    }

    public record Tuning(EntityPlayer player, Vec3D eye, Vec3D direction, double limit) {

        public double distance(Frame3D frame, FramelessShape shape) {
            double slope = direction.dot(frame.normal());
            if (Math.abs(slope) < 1e-8) return Double.POSITIVE_INFINITY;
            double distance = -frame.signedDistance(eye) / slope;
            if (distance < 0 || distance > limit) return Double.POSITIVE_INFINITY;
            var point = eye.addScaled(direction, distance);
            var local = frame.toLocal(point);
            return shape.contains(local.x(), local.y()) && PortalAnchor.clearPath(player, point) ? distance
                : Double.POSITIVE_INFINITY;
        }
    }

    public static Tuning tuning(EntityPlayer player, PortalFace face) {
        var eye = PortalAnchor.eye(player);
        var direction = WandGeometry.look(player);
        double length = PortalAnchor.RANGE;
        if (face != null) {
            double fraction = face.portal()
                .surfaceFraction(eye, eye.addScaled(direction, length));
            if (Double.isFinite(fraction)) length *= fraction;
        }
        return new Tuning(player, eye, direction, length);
    }

    public DoorAim {
        segments = List.copyOf(segments);
    }

    /** Recheck a launched ray after callbacks and at impact without tying the flight to the player's new aim. */
    public boolean routeIntact(EntityPlayer player) {
        if (segments.isEmpty()) return true;
        var registry = PortalRegistry.get(player.worldObj);
        for (var segment : segments) {
            if (!DoorAccess.enabled(segment.dimension())) return false;
            var world = DimensionManager.getWorld(segment.dimension());
            if (world == null) return false;
            var expected = segment.crossing();
            var start = segment.start();
            var end = segment.end();
            var direction = end.sub(start)
                .normalized();
            if (direction == Vec3D.ZERO) return false;
            double distance = start.distanceTo(end);
            var faces = registry.nearby(segment.dimension(), start, distance + .001);
            var current = PortalRay.cast(player, faces, start, direction, distance + .001, 0);
            if (expected != null) {
                if (!PortalConfig.useThroughPortals || current == null
                    || !current.usable()
                    || current.face()
                        .group() != expected.group()
                    || current.face()
                        .role() != expected.role()
                    || current.entrance()
                        .distanceSquaredTo(end) > 1e-8)
                    return false;
            } else if (current != null && current.entrance()
                .distanceSquaredTo(end) > 1e-8) return false;
            /*
             * Vanilla rejects very short ray components after stepping into the final block.
             */
            var trace = LoadedRay.trace(world, start, segment.traceEnd());
            if (!trace.complete()) return false;
            var actual = trace.hit();
            if (expected != null) {
                if (current.obscuredBy(start, actual)) return false;
            } else if (hit == null ? actual != null
                : actual == null || actual.blockX != hit.blockX
                    || actual.blockY != hit.blockY
                    || actual.blockZ != hit.blockZ
                    || actual.sideHit != hit.sideHit
                    || PortalRay.point(actual.hitVec)
                        .distanceSquaredTo(impact) > 1e-8)
                return false;
        }
        return true;
    }

    public DoorAim(DoorSite site, Vec3D impact, MovingObjectPosition hit) {
        this(site, impact, hit, List.of());
    }

    private static int floor(double value) {
        return MathHelper.floor_double(value);
    }

    protected static DoorSite snap(DoorSite site, Vec3D point, int grid) {
        if (grid == 2) return site;
        double dx = WandGeometry.snap(point.x(), grid) - site.x() - .5;
        double dz = WandGeometry.snap(point.z(), grid) - site.z() - .5;
        return site.shifted(Math.max(-.5, Math.min(.5, dx)), Math.max(-.5, Math.min(.5, dz)));
    }

    public static DoorAim anchor(EntityPlayer player, DoorSettings settings) {
        int grid = DoorTool.grid(player.getHeldItem());
        var place = DoorTool.floating(player.getHeldItem());
        var eye = PortalRay.eye(player);
        var ray = PortalRay.point(player.getLook(1))
            .normalized();
        var world = player.worldObj;
        if (place.enabled()) {
            var end = eye.addScaled(ray, place.distance());
            var trace = LoadedRay.trace(world, eye, end);
            if (!trace.complete()) return null;
            var hit = trace.hit();
            var impact = hit == null ? end : PortalRay.point(hit.hitVec);
            var site = floating(place, player.dimension, impact, hit, ray, player.rotationYaw, grid);
            return new DoorAim(site, impact, hit);
        }
        var hit = LoadedRay.trace(world, eye, eye.addScaled(ray, 16))
            .hit();
        var forward = PortalAnchor.forward(player);
        var impact = hit == null ? eye.addScaled(ray, 6) : PortalRay.point(hit.hitVec);
        var side = hit == null ? ForgeDirection.UNKNOWN : ForgeDirection.getOrientation(hit.sideHit);
        int dimension = player.dimension;
        if (player.rotationPitch >= 25 && side == ForgeDirection.UP) {
            var floor = new DoorSite(dimension, hit.blockX, hit.blockY + 1, hit.blockZ, side, forward, true);
            var site = snap(floor, impact, grid);
            double lead = site.base()
                .sub(eye)
                .dot(DoorSite.axis(forward));
            int advance = Math.max(0, (int) Math.ceil(settings.height() * .5 + 2.1 - lead));
            return new DoorAim(site.offset(forward.offsetX * advance, 0, forward.offsetZ * advance), impact, hit);
        }
        if (player.rotationPitch <= -45) {
            if (side == ForgeDirection.DOWN) {
                var site = new DoorSite(dimension, hit.blockX, hit.blockY - 1, hit.blockZ, side, forward, true);
                return new DoorAim(snap(site, impact, grid), impact, hit);
            }
            if (hit == null || eye.distanceSquaredTo(impact) > 25) {
                var cell = eye.addScaled(ray, 5);
                var site = new DoorSite(
                    dimension,
                    floor(cell.x()),
                    floor(cell.y()) - 1,
                    floor(cell.z()),
                    ForgeDirection.DOWN,
                    forward,
                    true);
                return new DoorAim(snap(site, cell, grid), cell, hit);
            }
        }
        if (side != ForgeDirection.UNKNOWN && side.offsetY == 0) {
            var wall = wall(world, hit, side, settings, impact, grid);
            if (wall != null) return new DoorAim(wall, impact, hit);
        }
        int y = hit == null ? floor(player.boundingBox.minY) : hit.blockY + (side == ForgeDirection.UP ? 1 : 0);
        double reach = hit == null ? 6
            : Math.max(4, Math.min(12, Math.hypot(impact.x() - eye.x(), impact.z() - eye.z())));
        var direction = new Vec3D(ray.x(), 0, ray.z()).normalized();
        if (direction == Vec3D.ZERO) direction = DoorSite.axis(forward);
        var point = eye.addScaled(direction, reach);
        var site = new DoorSite(
            dimension,
            floor(point.x()),
            y,
            floor(point.z()),
            forward.getOpposite(),
            ForgeDirection.UP,
            false);
        return new DoorAim(upright(world, snap(site, point, grid)), impact, hit);
    }

    private static DoorSite floating(DoorPlacement place, int dimension, Vec3D impact, MovingObjectPosition hit,
        Vec3D look, float yaw, int grid) {
        var center = hit == null ? impact : impact.addScaled(look, -.02);
        var site = place.site(dimension, center, look, yaw, grid);
        if (hit == null || grid == 0) return site;
        var outward = DoorSite.axis(ForgeDirection.getOrientation(hit.sideHit));
        if (site.base()
            .sub(impact)
            .dot(outward) > 1e-8) return site;
        return place.site(
            dimension,
            site.base()
                .addScaled(outward, grid == 2 ? 1 : 1.0 / grid),
            look,
            yaw,
            grid);
    }

    public static DoorSite upright(World world, int x, int feet, int z, ForgeDirection face) {
        return upright(world, new DoorSite(world.provider.dimensionId, x, feet, z, face, ForgeDirection.UP, false));
    }

    private static DoorSite upright(World world, DoorSite initial) {
        int x = initial.x(), feet = initial.y(), z = initial.z();
        for (int delta = 0; delta <= 4; delta++) {
            if (DoorSpace.standing(world, x, feet + delta, z)) return initial.offset(0, delta, 0);
            if (delta > 0 && DoorSpace.standing(world, x, feet - delta, z)) return initial.offset(0, -delta, 0);
        }
        return initial;
    }

    private static DoorSite wall(World world, MovingObjectPosition hit, ForgeDirection side, DoorSettings settings,
        Vec3D impact, int grid) {
        var initial = new DoorSite(
            world.provider.dimensionId,
            hit.blockX + side.offsetX,
            hit.blockY,
            hit.blockZ + side.offsetZ,
            side,
            ForgeDirection.UP,
            true);
        var target = snap(initial, impact, grid);
        int x = target.x(), z = target.z();
        var boxes = new ArrayList<AxisAlignedBB>();
        for (int y = hit.blockY; y >= Math.max(1, hit.blockY - 12); y--) {
            if (!DoorSpace.clear(world, x, y, z, true, boxes)) break;
            if (!DoorSpace.sturdy(world, x, y - 1, z, ForgeDirection.UP)) continue;
            var site = target.offset(0, y - target.y(), 0);
            return DoorSpace.wall(world, site, settings) ? site : null;
        }
        return null;
    }

    public static DoorAim shot(EntityPlayer player, DoorSettings settings, DoorSite first) {
        return shot(player, settings, first, PortalConfig.launcherMaxRange);
    }

    public static DoorAim shot(EntityPlayer player, DoorSettings settings, DoorSite first, int maxRange) {
        var eye = PortalRay.eye(player);
        var dir = PortalRay.point(player.getLook(1))
            .normalized();
        var world = player.worldObj;
        var origin = eye;
        var look = dir;
        var place = DoorTool.floating(player.getHeldItem());
        double remaining = DoorTool.limitRange(maxRange);
        if (place.enabled()) remaining = Math.min(remaining, place.distance());
        var segments = new ArrayList<Segment>(4);
        MovingObjectPosition hit;
        Vec3D impact;
        int dim = player.dimension;
        for (int depth = 0;; depth++) {
            var faces = world.isRemote ? ClientPortals.nearby(dim, origin, remaining)
                : PortalRegistry.get(world)
                    .nearby(dim, origin, remaining);
            var crossing = PortalRay.cast(player, faces, origin, look, remaining, 0);
            var end = crossing == null ? origin.addScaled(look, remaining) : crossing.entrance();
            var trace = LoadedRay.trace(world, origin, end);
            if (!trace.complete()) return null;
            if (crossing == null || crossing.obscuredBy(origin, trace.hit())) {
                hit = trace.hit();
                impact = hit == null ? end : PortalRay.point(hit.hitVec);
                segments.add(new Segment(dim, origin, impact, null, end));
                break;
            }
            if (!PortalConfig.useThroughPortals || !crossing.usable() || depth >= 3) return null;
            var face = crossing.face();
            segments.add(new Segment(dim, origin, end, face));
            double unused = remaining - origin.distanceTo(end);
            remaining = Math.min(unused, crossing.blocks()) - .0001;
            if (remaining <= .0001) return null;
            var warp = face.portal()
                .warp();
            origin = crossing.start();
            look = warp.applyDirection(look)
                .normalized();
            dim = crossing.dimension();
            if (world.isRemote) {
                if (dim == player.dimension
                    && LoadedRay.present(player.worldObj, floor(origin.x()), floor(origin.y()), floor(origin.z())))
                    world = player.worldObj;
                else if (ClientPortals.terrain()
                    .blocks(dim) instanceof World remote) world = remote;
                else return null;
            } else {
                if (!DoorAccess.enabled(dim)) return null;
                world = DimensionManager.getWorld(dim);
                if (world == null) return null;
            }
        }
        int grid = DoorTool.grid(player.getHeldItem());
        if (place.enabled()) {
            var site = floating(place, dim, impact, hit, look, player.rotationYaw, grid);
            if (grid != 0 && !site.base()
                .approxEquals(impact, 1e-8)) {
                var snapped = LoadedRay.trace(world, origin, site.base());
                if (!snapped.complete() || snapped.hit() != null) return null;
            }
            return new DoorAim(site, impact, hit, segments);
        }
        var forward = cardinal(look);
        var side = hit == null ? ForgeDirection.UNKNOWN : ForgeDirection.getOrientation(hit.sideHit);
        if (side.offsetY != 0) {
            var plane = new DoorSite(dim, hit.blockX, hit.blockY + side.offsetY, hit.blockZ, side, forward, true);
            var site = snap(plane, impact, grid);
            if (DoorSpace.flat(world, site, settings, true)) return new DoorAim(site, impact, hit, segments);
        } else if (side != ForgeDirection.UNKNOWN) {
            var wall = wall(world, hit, side, settings, impact, grid);
            if (wall != null) return new DoorAim(wall, impact, hit, segments);
        }
        int x = hit == null ? floor(impact.x()) : hit.blockX + side.offsetX;
        int y = hit == null ? floor(impact.y()) : hit.blockY + side.offsetY;
        int z = hit == null ? floor(impact.z()) : hit.blockZ + side.offsetZ;
        if (Math.abs(look.y()) >= Math.sqrt(.5)) {
            var normal = look.y() > 0 ? ForgeDirection.DOWN : ForgeDirection.UP;
            var site = new DoorSite(dim, x, y, z, normal, forward, true);
            return new DoorAim(snap(site, impact, grid), impact, hit, segments);
        }
        var site = new DoorSite(dim, x, y, z, forward.getOpposite(), ForgeDirection.UP, false);
        return new DoorAim(upright(world, snap(site, impact, grid)), impact, hit, segments);
    }

    private static ForgeDirection cardinal(Vec3D dir) {
        if (Math.abs(dir.x()) >= Math.abs(dir.z())) {
            return dir.x() >= 0 ? ForgeDirection.EAST : ForgeDirection.WEST;
        }
        return dir.z() >= 0 ? ForgeDirection.SOUTH : ForgeDirection.NORTH;
    }
}
