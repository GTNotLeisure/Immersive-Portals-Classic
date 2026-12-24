package dev.immersiveportals.classic.travel;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.MathHelper;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.util.FakePlayer;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.client.ClientPortals;
import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.geom.FramelessShape;
import dev.immersiveportals.classic.core.math.Box3D;
import dev.immersiveportals.classic.core.math.Plane3D;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;

public class PortalCollision {

    private static final double EPSILON = 1e-7;
    private static final int FLAGS = PortalFlags.TELEPORTABLE | PortalFlags.CROSS_COLLISION | PortalFlags.VISIBLE;
    private static final Set<Class<?>> REPORTED = ConcurrentHashMap.newKeySet();

    private PortalCollision() {}

    public static List<AxisAlignedBB> merge(World world, Entity mover, AxisAlignedBB area, List<AxisAlignedBB> local) {
        if (mover == null || mover.worldObj != world
            || mover.noClip
            || mover.isDead
            || mover.ridingEntity != null
            || !(mover.width > 0 && mover.width <= 32 && mover.height > 0 && mover.height <= 64)
            || !(mover instanceof EntityPlayer) && !PortalConfig.entityTravel
            || PortalProjectiles.flight(mover)) return local;
        List<PortalFace> faces;
        PortalFace check = null;
        boolean preview = false;
        if (world.isRemote) {
            preview = !(mover instanceof EntityPlayer) || !localPlayer(mover);
            if (preview && !previewMover(mover, local)) return local;
            faces = null;
        } else {
            if (!(world instanceof WorldServer server) || mover instanceof FakePlayer
                || server.captureBlockSnapshots
                || server.restoringBlockSnapshots) return local;
            check = PortalWall.pending(server, mover, area);
            faces = check == null ? PortalTravel.collisionFaces(server, area) : List.of(check);
            if (faces.isEmpty() || !PortalTravel.eligible(mover)) return local;
        }
        var bounds = box(area);
        if (bounds.isEmpty() || bounds.sizeX() > 64 || bounds.sizeY() > 96 || bounds.sizeZ() > 64) return local;
        if (faces == null) faces = nearbyClient(
            mover.dimension,
            bounds.center(),
            bounds.halfExtents()
                .length() + PortalSnapshot.WALL_INSET);
        if (faces.isEmpty()) return local;
        PortalFace nearest = null;
        Box3D projected = null;
        boolean shared = false;
        double first = Double.POSITIVE_INFINITY;
        var body = box(mover.boundingBox).center();
        var sweep = bounds.center()
            .sub(body)
            .mul(2);
        for (var face : faces) {
            var portal = face.portal();
            if (!portal.hasFlag(FLAGS) || portal.hasFlag(PortalFlags.MIRROR)
                || portal.curved()
                || portal.hasFlag(PortalFlags.CLOSING)
                || world.isRemote && !preview && denied(portal)
                || preview && !PortalWall.shared(mover, face)
                || !face.group()
                    .visibleTo(mover.getUniqueID())
                || portal.hasFlag(PortalFlags.PLAYER_SPECIFIC) && !(mover instanceof EntityPlayer)) continue;
            double gap = portal.signedDistance(body);
            boolean checking = check == face;
            if (!checking && gap < -EPSILON) continue;
            var normal = portal.frame()
                .normal();
            boolean lip = !checking && bounds.sideOf(portal.plane()) != Box3D.PlaneSide.STRADDLING;
            if (lip && (local.isEmpty() || !upright(portal) || !inset(local, portal.plane()))) continue;
            double approach = -sweep.dot(normal);
            if (Math.abs(gap) <= EPSILON && approach < -EPSILON) continue;
            double reach = (Math.abs(normal.x()) + Math.abs(normal.z())) * mover.width * .5
                + Math.abs(normal.y()) * mover.height * .5;
            double fraction = checking ? -1
                : approach > EPSILON ? Math.max(0, gap - reach) / approach : 1 + Math.max(0, gap);
            if (!PortalContact.precedes(face, fraction, nearest, first)) continue;
            var atContact = approach > EPSILON ? body.addScaled(sweep, Math.min(1, fraction)) : body;
            Box3D far;
            boolean wall = false;
            if (PortalContact.horizontal(normal)) {
                wall = PortalWall.floor(mover, face) && PortalContact.fitsEntry(mover, portal, body);
                boolean floor = normal.y() > 0;
                double speed = floor ? -mover.motionY : mover.motionY;
                if (!wall && speed < -.1) continue;
                double refY = floor ? mover.boundingBox.minY : mover.boundingBox.maxY;
                var ref = new Vec3D(mover.posX, refY, mover.posZ);
                double distance = portal.signedDistance(ref);
                if (!wall && (distance < -mover.height || distance > Math.max(.8, speed + .5)
                    || !PortalContact.fitsEntry(mover, portal, atContact))) continue;
                var probe = bounds.clipToFront(
                    portal.plane()
                        .shifted(-Math.max(mover.height, 1)));
                if (probe != null) probe = probe.clipToFront(
                    portal.plane()
                        .flipped());
                if (probe == null || probe.isEmpty()) continue;
                far = portal.warp()
                    .applyBox(probe);
            } else if (upright(portal)) {
                wall = PortalWall.supported(mover, face) && PortalContact.fitsEntry(mover, portal, body);
                if (!wall && (checking || lip || !PortalContact.fitsEntry(mover, portal, atContact))) continue;
                var behind = wallHalf(
                    lip ? bounds.expandTowards(normal.mul(-PortalSnapshot.WALL_INSET)) : bounds,
                    portal.plane(),
                    false,
                    checking ? Double.POSITIVE_INFINITY : mover.width * .5);
                if (behind == null) continue;
                far = portal.warp()
                    .applyBox(behind);
                if (Math.min(far.sizeX(), far.sizeZ()) < EPSILON) continue;
            } else {
                if (!PortalContact.fitsEntry(mover, portal, atContact)) continue;
                var probe = bounds.clipToFront(
                    portal.plane()
                        .flipped());
                if (probe == null || probe.isEmpty()) continue;
                far = portal.warp()
                    .applyBox(probe);
            }
            if (!bounded(far) || !world.isRemote && !NetherPortals.intact(face.group())) continue;
            // Do not feed one gate's projected boxes into another gate's local clipping pass.
            nearest = face;
            projected = far;
            shared = wall;
            first = fraction;
        }
        if (nearest == null) return local;
        var portal = nearest.portal();
        if (mover instanceof EntityPlayer && portal.shape() instanceof FramelessShape
            && PortalContact.horizontal(
                portal.plane()
                    .normal())
            && flushSupport(local, portal, mover.boundingBox)) return local;
        int dimension = Integer.parseInt(portal.targetDimension());
        var destination = world.isRemote ? clientWorld(dimension, projected) : DimensionManager.getWorld(dimension);
        if (destination == null || destination.provider.dimensionId != dimension
            || destination.captureBlockSnapshots
            || destination.restoringBlockSnapshots
            || dimension == -1 && world instanceof WorldServer server
                && !server.func_73046_m()
                    .getAllowNether())
            return local;
        if (!shared && PortalContact.horizontal(
            portal.frame()
                .normal()))
            return combinedHorizontal(mover, local, portal, projected, destination, body);
        if (shared || upright(portal))
            return combined(mover, local, nearest, projected, destination, body, shared, bounds, check != null);
        if (PortalContact.axialWall(
            portal.plane()
                .normal())
            || destination instanceof WorldServer server && !loaded(server, projected)) return local;
        return clipLocal(local, portal, body);
    }

    /*
     * A player crosses at foot or head contact. Keep the physical support until the server accepts the move.
     */
    private static boolean flushSupport(List<AxisAlignedBB> local, PortalSnapshot portal, AxisAlignedBB body) {
        boolean floor = portal.plane()
            .normal()
            .y() > 0;
        double y = portal.frame()
            .origin()
            .y();
        for (var box : local) {
            if (box != null && box.maxX > body.minX
                && box.minX < body.maxX
                && box.maxZ > body.minZ
                && box.minZ < body.maxZ
                && Math.abs((floor ? box.maxY : box.minY) - y) <= EPSILON) return true;
        }
        return false;
    }

    public static boolean upright(PortalSnapshot portal) {
        var normal = portal.plane()
            .normal();
        if (!PortalContact.axialWall(normal)) return false;
        var warp = portal.warp();
        if (Math.abs(warp.scale() - 1) > 1e-9 || !warp.applyDirection(Vec3D.UNIT_Y)
            .approxEquals(Vec3D.UNIT_Y, 1e-9)) return false;
        var axis = warp.applyDirection(normal);
        return Math.min(Math.abs(axis.x()), Math.abs(axis.z())) <= 1e-9;
    }

    private static boolean inset(List<AxisAlignedBB> obstacles, Plane3D plane) {
        for (var obstacle : obstacles) if (obstacle != null && PortalSweep.inset(obstacle, plane)) return true;
        return false;
    }

    private static boolean bounded(Box3D box) {
        // A scaled link can magnify a sub-block step into a very large column query.
        return !box.isEmpty() && box.sizeX() <= 64
            && box.sizeY() <= 96
            && box.sizeZ() <= 64
            && box.sizeX() * box.sizeY() * box.sizeZ() <= 32768
            && box.minX() > -29999984
            && box.maxX() < 29999984
            && box.minZ() > -29999984
            && box.maxZ() < 29999984;
    }

    public static boolean loaded(WorldServer world, Box3D projected) {
        int maxX = MathHelper.floor_double(projected.maxX() - EPSILON) >> 4;
        int maxZ = MathHelper.floor_double(projected.maxZ() - EPSILON) >> 4;
        for (int x = MathHelper.floor_double(projected.minX() + EPSILON) >> 4; x <= maxX; x++) {
            for (int z = MathHelper.floor_double(projected.minZ() + EPSILON) >> 4; z <= maxZ; z++) {
                if (Cell.loadedColumn(world, x, z) == null) return false;
            }
        }
        return true;
    }

    private static List<AxisAlignedBB> obstacles(Entity mover, World destination, Box3D projected,
        AxisAlignedBB query) {
        if (destination instanceof WorldServer server && !loaded(server, projected)) return null;
        int minX = MathHelper.floor_double(projected.minX() + EPSILON);
        int maxX = MathHelper.floor_double(projected.maxX() - EPSILON);
        // Fences and walls in the block below can extend into the query.
        int minY = Math.max(0, MathHelper.floor_double(projected.minY()) - 1);
        int maxY = Math.min(destination.getHeight() - 1, MathHelper.floor_double(projected.maxY() - EPSILON));
        int minZ = MathHelper.floor_double(projected.minZ() + EPSILON);
        int maxZ = MathHelper.floor_double(projected.maxZ() - EPSILON);
        var obstacles = new ArrayList<AxisAlignedBB>();
        // Do not call World.getCollidingBoundingBoxes here. Same-world links share its temporary list.
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int y = minY; y <= maxY; y++) {
                    var block = destination.getBlock(x, y, z);
                    if (block == Blocks.air) continue;
                    if (!addBlockBoxes(block, destination, x, y, z, query, obstacles, mover)) return null;
                }
            }
        }
        return obstacles;
    }

    public static boolean addBlockBoxes(Block block, World world, int x, int y, int z, AxisAlignedBB query,
        List<AxisAlignedBB> obstacles, Entity mover) {
        try {
            block.addCollisionBoxesToList(world, x, y, z, query, obstacles, mover);
            return true;
        } catch (RuntimeException | LinkageError incompatible) {
            if (REPORTED.add(block.getClass())) ImmersivePortals.LOG.warn(
                "Could not project collision for {}",
                block.getClass()
                    .getName(),
                incompatible);
            return false;
        }
    }

    public static double backingDepth(Entity entity, WorldServer world, Vec3D position, Plane3D plane) {
        var body = PortalSweep.body(entity, position);
        var bounds = box(body);
        if (!bounded(bounds)) return Double.NEGATIVE_INFINITY;
        var boxes = obstacles(entity, world, bounds, body);
        if (boxes == null) return Double.NEGATIVE_INFINITY;
        double depth = Double.NEGATIVE_INFINITY;
        for (var obstacle : boxes) {
            if (obstacle != null) depth = Math.max(depth, PortalSweep.frontDepth(body, obstacle, plane));
        }
        return depth;
    }

    /**
     * Recheck the occupied half after a change to the destination or a stationary traveller's dimensions.
     */
    public static boolean clearRemote(Entity entity, PortalSnapshot portal) {
        var source = entity.worldObj;
        var body = entity.boundingBox.contract(1e-6, 1e-6, 1e-6);
        /*
         * Cut in the destination so the mapped box ends exactly at the backing floor or wall.
         */
        var warp = portal.warp();
        var exit = warp.applyPlane(portal.plane())
            .flipped();
        var projected = wallHalf(warp.applyBox(box(body)), exit, true, Double.POSITIVE_INFINITY);
        if (projected == null) return true;
        if (!bounded(projected)) return false;
        int dimension = Integer.parseInt(portal.targetDimension());
        var destination = source.isRemote ? clientWorld(dimension, projected) : DimensionManager.getWorld(dimension);
        if (destination == null || destination.provider.dimensionId != dimension
            || destination.captureBlockSnapshots
            || destination.restoringBlockSnapshots
            || dimension == -1 && source instanceof WorldServer server
                && !server.func_73046_m()
                    .getAllowNether())
            return false;
        var query = nativeBox(projected);
        var boxes = obstacles(entity, destination, projected, query);
        if (boxes == null) return false;
        for (var obstacle : boxes) {
            if (obstacle != null && obstacle.intersectsWith(query) && PortalSweep.blocks(query, obstacle, exit))
                return false;
        }
        return true;
    }

    /**
     * The vanilla suffocation test samples eight cubes instead of using the movement collision list.
     */
    public static boolean behindEyes(Entity entity) {
        var portal = opening(entity);
        if (portal == null) return false;
        boolean backing = false;
        for (int i = 0; i < 8; i++) {
            double dx = ((i & 1) == 0 ? -.5f : .5f) * entity.width * .8f;
            double dy = (i & 2) == 0 ? -.05f : .05f;
            double dz = ((i & 4) == 0 ? -.5f : .5f) * entity.width * .8f;
            int x = MathHelper.floor_double(entity.posX + dx);
            int y = MathHelper.floor_double(entity.posY + entity.getEyeHeight() + dy);
            int z = MathHelper.floor_double(entity.posZ + dz);
            if (!entity.worldObj.getBlock(x, y, z)
                .isNormalCube()) continue;
            if (!behind(portal, x, y, z)) return false;
            backing = true;
        }
        return backing;
    }

    public static boolean backingCube(Entity mover, int x, int y, int z) {
        var box = mover.boundingBox;
        if (x + 1 <= box.minX || x >= box.maxX
            || y + 1 <= box.minY
            || y >= box.maxY
            || z + 1 <= box.minZ
            || z >= box.maxZ) return false;
        var portal = opening(mover);
        return portal != null && behind(portal, x, y, z);
    }

    private static boolean behind(PortalSnapshot portal, int x, int y, int z) {
        var normal = portal.frame()
            .normal();
        var origin = portal.frame()
            .origin();
        double dx = x + (normal.x() > 0 ? 1 : 0) - origin.x();
        double dy = y + (normal.y() > 0 ? 1 : 0) - origin.y();
        double dz = z + (normal.z() > 0 ? 1 : 0) - origin.z();
        double depth = dx * normal.x() + dy * normal.y() + dz * normal.z();
        return depth <= EPSILON || PortalContact.axialWall(normal) && depth <= PortalSnapshot.WALL_INSET + 1e-9;
    }

    /**
     * Items and experience orbs ask separately whether they should be pushed out of a solid.
     */
    public static List<AxisAlignedBB> pushBoxes(Entity mover, List<AxisAlignedBB> obstacles) {
        if (obstacles.isEmpty()) return obstacles;
        var portal = opening(mover);
        if (portal == null) return obstacles;
        List<AxisAlignedBB> visible = null;
        for (int i = 0; i < obstacles.size(); i++) {
            var obstacle = obstacles.get(i);
            if (obstacle == null || PortalSweep.blocks(mover.boundingBox, obstacle, portal.plane())) {
                if (visible != null) visible.add(obstacle);
            } else if (visible == null) {
                visible = new ArrayList<>(obstacles.subList(0, i));
            }
        }
        return visible == null ? obstacles : visible;
    }

    private static PortalSnapshot opening(Entity mover) {
        var world = mover.worldObj;
        if (world == null || mover.isDead
            || !PortalConfig.seamlessTravel
            || mover.ridingEntity != null
            || !(mover.width > 0 && mover.width <= 32 && mover.height > 0 && mover.height <= 64)) return null;
        var bounds = box(mover.boundingBox);
        var center = bounds.center();
        List<PortalFace> faces;
        if (world.isRemote) {
            faces = nearbyClient(
                mover.dimension,
                center,
                bounds.halfExtents()
                    .length() + PortalSnapshot.WALL_INSET);
        } else {
            if (!(world instanceof WorldServer server)) return null;
            faces = PortalTravel.collisionFaces(server, mover.boundingBox);
            if (faces.isEmpty() || !PortalTravel.eligible(mover)) return null;
        }
        PortalSnapshot current = null;
        for (var face : faces) {
            var portal = face.portal();
            double gap = portal.signedDistance(center);
            double radius = PortalWall.extent(mover, portal);
            if (gap >= radius + PortalSnapshot.WALL_INSET || gap <= -radius
                || gap < -EPSILON && !crossing(mover, face)
                || !PortalWall.shared(mover, face)
                || !PortalContact.fitsEntry(mover, portal, center)
                || (world.isRemote ? denied(portal) : !NetherPortals.intact(face.group()))
                || !clearRemote(mover, portal)) continue;
            if (gap < -EPSILON) return portal;
            if (current == null) current = portal;
        }
        return current;
    }

    /*
     * A client step can put the eyes past the plane before the server delivers the world change.
     */
    private static boolean crossing(Entity mover, PortalFace face) {
        var portal = face.portal();
        if (!PortalContact.axialWall(
            portal.plane()
                .normal()))
            return false;
        return mover.worldObj.isRemote ? crossingClient(mover, portal) : PortalWall.crossed(mover, face);
    }

    @SideOnly(Side.CLIENT)
    private static boolean crossingClient(Entity mover, PortalSnapshot portal) {
        return localPlayer(mover) && (portal.id()
            .equals(PortalHandoff.pendingFace())
            || portal.signedDistance(new Vec3D(mover.lastTickPosX, mover.lastTickPosY, mover.lastTickPosZ))
                >= -EPSILON);
    }

    /**
     * Snap an axial cut to its dominant coordinate. A residual yaw component must not leave a thin solid lip.
     */
    private static Box3D wallHalf(Box3D box, Plane3D plane, boolean front, double depth) {
        var normal = plane.normal();
        int axis = Math.abs(normal.x()) > .5 ? 0 : Math.abs(normal.y()) > .5 ? 1 : 2;
        boolean positive = (normal.get(axis) > 0) == front;
        double origin = plane.point()
            .get(axis);
        double low = axis == 0 ? box.minX() : axis == 1 ? box.minY() : box.minZ();
        double high = axis == 0 ? box.maxX() : axis == 1 ? box.maxY() : box.maxZ();
        double from = Math.max(low, positive ? origin : origin - depth);
        double to = Math.min(high, positive ? origin + depth : origin);
        if (from == low && to == high) return box;
        if (to - from <= EPSILON) return null;
        return switch (axis) {
            case 0 -> new Box3D(from, box.minY(), box.minZ(), to, box.maxY(), box.maxZ());
            case 1 -> new Box3D(box.minX(), from, box.minZ(), box.maxX(), to, box.maxZ());
            default -> new Box3D(box.minX(), box.minY(), from, box.maxX(), box.maxY(), to);
        };
    }

    /**
     * A body admitted in full may straddle a backing whose block centre lies outside the opening.
     */
    private static List<AxisAlignedBB> clipWall(Entity mover, List<AxisAlignedBB> local, PortalFace face, Vec3D body,
        Box3D bounds, boolean pending) {
        if (local.isEmpty()) return local;
        var portal = face.portal();
        var plane = portal.plane();
        boolean horizontal = PortalContact.horizontal(plane.normal());
        List<AxisAlignedBB> result = null;
        boolean backing = false;
        for (int i = 0; i < local.size(); i++) {
            var obstacle = local.get(i);
            if (obstacle == null) continue;
            var block = box(obstacle);
            var front = PortalSweep.inset(obstacle, plane) ? null
                : wallHalf(block, plane, true, Double.POSITIVE_INFINITY);
            if (front == block) {
                if (result != null) result.add(obstacle);
                continue;
            }
            if (result == null) {
                result = new ArrayList<>(local.size() + 2);
                result.addAll(local.subList(0, i));
            }
            if (horizontal
                || obstacle.maxY > mover.boundingBox.minY + EPSILON && obstacle.minY < mover.boundingBox.maxY - EPSILON)
                backing = true;
            if (front != null) result.add(nativeBox(front));
        }
        if (result == null) return local;
        if (!backing) return result;
        var normal = plane.normal();
        int first = horizontal ? 0 : 1;
        int lateral = horizontal || Math.abs(normal.x()) > .5 ? 2 : 0;
        var step = bounds.center()
            .sub(body)
            .mul(2);
        double along = step.get(first);
        double across = step.get(lateral);
        if (Math.abs(along) > EPSILON) {
            for (var obstacle : result)
                if (obstacle != null) along = horizontal ? obstacle.calculateXOffset(mover.boundingBox, along)
                    : obstacle.calculateYOffset(mover.boundingBox, along);
        }
        if ((Math.abs(along) > EPSILON || Math.abs(across) > EPSILON) && !PortalContact.fitsWallStep(
            mover,
            portal,
            body,
            Vec3D.ZERO.with(first, along)
                .with(lateral, across))) {
            if (portal.signedDistance(body) >= PortalWall.extent(mover, portal) - EPSILON) return local;
            /**
             * Resolve the two tangent axes in vanilla order, Y then X then Z.
             */
            double allowed = limit(mover, portal, body, Vec3D.ZERO, first, along);
            if (allowed != along) result.add(rim(mover.boundingBox, bounds, first, allowed, along > 0));
            double side = limit(mover, portal, body, Vec3D.ZERO.with(first, allowed), lateral, across);
            if (side != across) result.add(rim(mover.boundingBox, bounds, lateral, side, across > 0));
        }
        if (!pending && mover.worldObj instanceof WorldServer server) PortalWall.cut(server, mover, face, bounds);
        return result;
    }

    private static double limit(Entity mover, PortalSnapshot portal, Vec3D body, Vec3D step, int axis,
        double distance) {
        if (distance == 0 || PortalContact.fitsWallStep(mover, portal, body, step.with(axis, distance)))
            return distance;
        double low = 0, high = distance;
        for (int i = 0; i < 20 && Math.abs(high - low) > EPSILON; i++) {
            double middle = (low + high) * .5;
            if (PortalContact.fitsWallStep(mover, portal, body, step.with(axis, middle))) low = middle;
            else high = middle;
        }
        return low;
    }

    private static AxisAlignedBB rim(AxisAlignedBB body, Box3D bounds, int axis, double distance, boolean positive) {
        var result = nativeBox(bounds);
        if (axis == 0) {
            if (positive) result.minX = body.maxX + distance;
            else result.maxX = body.minX + distance;
        } else if (axis == 1) {
            if (positive) result.minY = body.maxY + distance;
            else result.maxY = body.minY + distance;
        } else {
            if (positive) result.minZ = body.maxZ + distance;
            else result.maxZ = body.minZ + distance;
        }
        return result;
    }

    private static List<AxisAlignedBB> combined(Entity mover, List<AxisAlignedBB> local, PortalFace face,
        Box3D projected, World destination, Vec3D body, boolean shared, Box3D bounds, boolean pending) {
        var portal = face.portal();
        if (destination == mover.worldObj && !local.isEmpty()) local = new ArrayList<>(local);
        var query = nativeBox(projected);
        var obstacles = obstacles(mover, destination, projected, query);
        if (obstacles == null) return local;
        var near = shared ? clipWall(mover, local, face, body, bounds, pending) : local;
        if (shared && pending && mover.worldObj instanceof WorldServer server)
            PortalWall.cut(server, mover, face, bounds);
        if (obstacles.isEmpty()) return near;
        var result = new ArrayList<>(near);
        var reverse = portal.warp()
            .inverse();
        var exit = portal.warp()
            .applyPlane(portal.plane())
            .flipped();
        for (var obstacle : obstacles) {
            if (obstacle == null || !obstacle.intersectsWith(query) || shared && PortalSweep.inset(obstacle, exit))
                continue;
            var remote = box(obstacle);
            var overlap = remote.intersection(projected);
            if (overlap == null || !shared && !portal.projectsInside(reverse.applyPoint(overlap.center()))) continue;
            var clipped = wallHalf(reverse.applyBox(remote), portal.plane(), false, Double.POSITIVE_INFINITY);
            if (clipped == null) continue;
            var mapped = nativeBox(clipped);
            // Rounding a flush floor a fraction upward would turn it into a horizontal wall.
            if (Math.abs(mapped.maxY - mover.boundingBox.minY) <= EPSILON) mapped.maxY = mover.boundingBox.minY;
            if (Math.abs(mapped.minY - mover.boundingBox.maxY) <= EPSILON) mapped.minY = mover.boundingBox.maxY;
            result.add(mapped);
        }
        return result;
    }

    /**
     * Projects destination block collisions through a horizontal floor portal (supporting both
     * floor-to-ceiling and floor-to-wall links). If the destination is partially obstructed,
     * the remote obstacle is mapped back as solid support at or below the portal plane so
     * entities rest cleanly on top instead of twitching between clip and denied-crossing.
     */
    private static List<AxisAlignedBB> combinedHorizontal(Entity mover, List<AxisAlignedBB> local,
        PortalSnapshot portal, Box3D projected, World destination, Vec3D body) {
        if (destination == mover.worldObj && !local.isEmpty()) local = new ArrayList<>(local);
        var query = nativeBox(projected);
        var obstacles = obstacles(mover, destination, projected, query);
        if (obstacles == null) return local;
        var exitPlane = portal.warp()
            .applyPlane(portal.plane())
            .flipped();
        var result = new ArrayList<>(clipLocal(local, portal, body));
        if (obstacles.isEmpty()) return result;
        var reverse = portal.warp()
            .inverse();
        for (var obstacle : obstacles) {
            if (obstacle == null || !obstacle.intersectsWith(query)) continue;
            var remote = box(obstacle);
            // Ignore blocks strictly behind the exit portal plane (the exit's own backing wall/ceiling).
            if (remote.sideOf(exitPlane) == Box3D.PlaneSide.BACK) continue;
            var frontRemote = remote.clipToFront(exitPlane);
            if (frontRemote == null || frontRemote.isEmpty()) continue;
            var mappedBox = reverse.applyBox(frontRemote);
            if (mappedBox == null || mappedBox.isEmpty()) continue;
            // Clamp the mapped obstacle's top flush to the portal surface when it protrudes right at the aperture
            // so the entity stands solidly on the portal level without jittering vertically.
            double planeY = portal.frame()
                .origin()
                .y();
            var mapped = nativeBox(mappedBox);
            if (portal.frame()
                .normal()
                .y() > 0) {
                if (mapped.maxY > planeY - 0.15 && mapped.maxY < planeY + 0.05) mapped.maxY = planeY;
                if (Math.abs(mapped.maxY - mover.boundingBox.minY) <= EPSILON) mapped.maxY = mover.boundingBox.minY;
            } else {
                if (mapped.minY < planeY + 0.15 && mapped.minY > planeY - 0.05) mapped.minY = planeY;
                if (Math.abs(mapped.minY - mover.boundingBox.maxY) <= EPSILON) mapped.minY = mover.boundingBox.maxY;
            }
            result.add(mapped);
        }
        return result;
    }

    /**
     * Clips local collision boxes that straddle a portal plane (such as slabs, stairs, or half-blocks
     * embedded in the aperture) to the front side of the portal so their far-side half does not block
     * entities crossing through the opening.
     */
    private static List<AxisAlignedBB> clipLocal(List<AxisAlignedBB> local, PortalSnapshot portal, Vec3D body) {
        if (local.isEmpty() || portal.signedDistance(body) < -EPSILON) return local;
        List<AxisAlignedBB> result = null;
        var plane = portal.plane();
        for (int i = 0; i < local.size(); i++) {
            var bb = local.get(i);
            if (bb == null) continue;
            var b = box(bb);
            var side = b.sideOf(plane);
            if (side == Box3D.PlaneSide.FRONT || !portal.projectsInside(plane.project(b.center()))) {
                if (result != null) result.add(bb);
                continue;
            }
            if (result == null) {
                result = new ArrayList<>(local.size());
                result.addAll(local.subList(0, i));
            }
            if (side == Box3D.PlaneSide.BACK) continue;
            var front = b.clipToFront(plane);
            if (front != null && !front.isEmpty()) result.add(nativeBox(front));
        }
        return result == null ? local : result;
    }

    private static Box3D box(AxisAlignedBB box) {
        return new Box3D(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ);
    }

    private static AxisAlignedBB nativeBox(Box3D box) {
        return AxisAlignedBB.getBoundingBox(box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ());
    }

    @SideOnly(Side.CLIENT)
    private static boolean localPlayer(Entity entity) {
        var client = Minecraft.getMinecraft();
        return client != null && client.thePlayer == entity
            && client.theWorld == entity.worldObj
            && client.func_152345_ab();
    }

    @SideOnly(Side.CLIENT)
    private static boolean previewMover(Entity mover, List<AxisAlignedBB> local) {
        if (local.isEmpty() || !PortalConfig.seamlessTravel) return false;
        var body = mover.boundingBox;
        boolean vertical = !mover.onGround && mover.motionY != 0;
        for (var obstacle : local) {
            if (obstacle == null
                || !vertical && (obstacle.maxY <= body.minY + EPSILON || obstacle.minY >= body.maxY - EPSILON))
                continue;
            var client = Minecraft.getMinecraft();
            return client != null && client.theWorld == mover.worldObj
                && client.func_152345_ab()
                && client.theWorld.getEntityByID(mover.getEntityId()) == mover;
        }
        return false;
    }

    @SideOnly(Side.CLIENT)
    private static List<PortalFace> nearbyClient(int dimension, Vec3D center, double radius) {
        var client = Minecraft.getMinecraft();
        if (client == null || client.theWorld == null || !client.func_152345_ab()) return List.of();
        return ClientPortals.nearby(dimension, center, radius);
    }

    @SideOnly(Side.CLIENT)
    private static boolean denied(PortalSnapshot portal) {
        return PortalHandoff.denied(portal.id());
    }

    @SideOnly(Side.CLIENT)
    private static World clientWorld(int dimension, Box3D bounds) {
        var current = Minecraft.getMinecraft().theWorld;
        boolean live = current.provider.dimensionId == dimension;
        boolean snapshot = true;
        var terrain = ClientPortals.terrain();
        int maxX = MathHelper.floor_double(bounds.maxX() - EPSILON) >> 4;
        int maxZ = MathHelper.floor_double(bounds.maxZ() - EPSILON) >> 4;
        for (int cx = MathHelper.floor_double(bounds.minX() + EPSILON) >> 4; cx <= maxX; cx++) {
            for (int cz = MathHelper.floor_double(bounds.minZ() + EPSILON) >> 4; cz <= maxZ; cz++) {
                if (live && current.getChunkFromChunkCoords(cx, cz)
                    .isEmpty()) live = false;
                if (snapshot && !terrain.hasColumn(dimension, cx, cz)) snapshot = false;
            }
        }
        if (live) return current;
        return snapshot && terrain.blocks(dimension) instanceof World remote ? remote : null;
    }
}
