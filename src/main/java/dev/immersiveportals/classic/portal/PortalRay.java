package dev.immersiveportals.classic.portal;

import java.util.List;
import java.util.function.Function;

import net.minecraft.block.Block;
import net.minecraft.entity.Entity;
import net.minecraft.entity.passive.EntityAnimal;
import net.minecraft.entity.passive.EntityHorse;
import net.minecraft.entity.passive.EntityWolf;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Items;
import net.minecraft.item.EnumAction;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.MathHelper;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.Vec3;
import net.minecraft.world.World;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.fluids.IFluidBlock;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.api.PortalItemUse;
import dev.immersiveportals.classic.api.PortalItemUse.Mode;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.api.PortalTool;
import dev.immersiveportals.classic.client.ClientPortals;
import dev.immersiveportals.classic.compat.EnderConduits;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.compat.MultipartHits;
import dev.immersiveportals.classic.compat.SGCraftPortals;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.math.Warp;
import dev.immersiveportals.classic.core.portal.PlaneApproach;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.frameless.DoorTool;

public record PortalRay(PortalFace face, Vec3D entrance, Vec3D start, Vec3D end, double blocks, double entities,
    PortalRay parent) {

    private static final double EPSILON = 0.0001;

    public interface Observer {

        PlaneApproach ipclassic$approach();
    }

    public interface Snapshot extends Cloneable {

        MovingObjectPosition ipclassic$copyHit();
    }

    private static class CutHit extends MovingObjectPosition {

        private CutHit(int x, int y, int z, ForgeDirection side, Vec3 point) {
            super(x, y, z, side.ordinal(), point);
        }
    }

    public static boolean cut(MovingObjectPosition hit) {
        return hit instanceof CutHit;
    }

    public static MovingObjectPosition copyHit(MovingObjectPosition hit) {
        if (hit instanceof Snapshot snapshot) {
            var copy = snapshot.ipclassic$copyHit();
            var point = hit.hitVec;
            if (point != null) copy.hitVec = Vec3.createVectorHelper(point.xCoord, point.yCoord, point.zCoord);
            return copy;
        }
        var copy = cut(hit)
            ? new CutHit(hit.blockX, hit.blockY, hit.blockZ, ForgeDirection.getOrientation(hit.sideHit), hit.hitVec)
            : new MovingObjectPosition(hit.blockX, hit.blockY, hit.blockZ, hit.sideHit, hit.hitVec);
        copy.typeOfHit = hit.typeOfHit;
        copy.entityHit = hit.entityHit;
        copy.subHit = hit.subHit;
        copy.hitInfo = hit.hitInfo;
        return copy;
    }

    public static int part(MovingObjectPosition hit) {
        if (hit.getClass() != MovingObjectPosition.class && !cut(hit) && Mods.multipart())
            return MultipartHits.part(hit);
        return hit.hitInfo != null && Mods.enderMenus() ? EnderConduits.part(hit) : hit.subHit;
    }

    /** Pick the same texture face for a cut and its interaction, including ties on diagonal surfaces. */
    public static ForgeDirection cutSide(Vec3D normal) {
        if (!normal.isFinite() || normal.lengthSquared() < 1e-12) return ForgeDirection.UNKNOWN;
        double x = Math.abs(normal.x()), y = Math.abs(normal.y()), z = Math.abs(normal.z());
        if (y >= x && y >= z) return normal.y() > 0 ? ForgeDirection.UP : ForgeDirection.DOWN;
        if (x >= z) return normal.x() > 0 ? ForgeDirection.EAST : ForgeDirection.WEST;
        return normal.z() > 0 ? ForgeDirection.SOUTH : ForgeDirection.NORTH;
    }

    public static boolean editing(EntityPlayer player) {
        var stack = player.getHeldItem();
        if (stack == null) return false;
        if (stack.getItem() instanceof DoorTool tool && tool.kind() == DoorTool.Kind.LAUNCHER) {
            return false;
        }
        return stack.getItem() instanceof PortalTool;
    }

    /**
     * These actions belong to the player. Projectiles start in the source world and cross by ordinary travel.
     */
    public static boolean usesAir(EntityPlayer player) {
        return itemMode(player) == Mode.PLAYER;
    }

    public static boolean feeding(EntityPlayer player, Entity target) {
        if (!(target instanceof EntityAnimal animal) || !animal.isEntityAlive()) return false;
        var stack = player.getHeldItem();
        try {
            if (stack == null || stack.getItemUseAction() != EnumAction.eat) return false;
            if (animal instanceof EntityHorse horse) {
                if (horse.func_110256_cu() || horse.riddenByEntity != null) return false;
                var item = stack.getItem();
                boolean golden = item == Items.golden_apple || item == Items.golden_carrot;
                if (golden || item == Items.apple || item == Items.bread) {
                    return !horse.isTame() || !horse.isAdultHorse()
                        || horse.getHealth() < horse.getMaxHealth()
                        || golden && horse.getGrowingAge() == 0;
                }
            }
            if (!animal.isBreedingItem(stack)) return false;
            if (animal instanceof EntityWolf wolf && wolf.isTamed() && wolf.getHealth() < 20) return true;
            return animal.getGrowingAge() == 0 && !animal.isInLove();
        } catch (RuntimeException | LinkageError unavailable) {
            return false;
        }
    }

    public static boolean picksLiquid(EntityPlayer player) {
        return PortalItemUse.picksLiquid(player, player.getHeldItem());
    }

    public static Mode itemMode(EntityPlayer player) {
        return PortalItemUse.resolve(player, player.getHeldItem());
    }

    public static boolean collidable(World world, MovingObjectPosition hit, boolean liquids, boolean solid) {
        if (hit == null || hit.typeOfHit != MovingObjectPosition.MovingObjectType.BLOCK
            || !world.blockExists(hit.blockX, hit.blockY, hit.blockZ)) return false;
        var block = world.getBlock(hit.blockX, hit.blockY, hit.blockZ);
        return block.canCollideCheck(world.getBlockMetadata(hit.blockX, hit.blockY, hit.blockZ), liquids)
            && (!solid || block.getCollisionBoundingBoxFromPool(world, hit.blockX, hit.blockY, hit.blockZ) != null);
    }

    public static boolean occludedItemHit(EntityPlayer player, World world, MovingObjectPosition hit) {
        if (player.worldObj != world || player instanceof FakePlayer
            || hit == null
            || hit.hitVec == null
            || hit.typeOfHit != MovingObjectPosition.MovingObjectType.BLOCK
            || editing(player)) return false;
        var eye = eye(player);
        var delta = point(hit.hitVec).sub(eye);
        double distance = delta.length();
        if (!(distance > EPSILON) || !Double.isFinite(distance)) return false;
        double radius = Math.min(16, distance + EPSILON);
        var faces = world.isRemote ? clientFaces(player, eye, radius)
            : PortalRegistry.get(world)
                .nearby(player.dimension, eye, radius);
        return !faces.isEmpty() && castFromPlayer(player, faces, eye, delta.div(distance), radius, 0) != null;
    }

    @SideOnly(Side.CLIENT)
    private static List<PortalFace> clientFaces(EntityPlayer player, Vec3D eye, double radius) {
        return ClientPortals.nearby(player.dimension, eye, radius);
    }

    public static Vec3D eye(EntityPlayer player) {
        double offset = player.getEyeHeight() - (player.worldObj.isRemote ? player.getDefaultEyeHeight() : 0);
        return new Vec3D(player.posX, player.posY + offset, player.posZ);
    }

    public static Vec3 vector(Vec3D point) {
        return Vec3.createVectorHelper(point.x(), point.y(), point.z());
    }

    public static Vec3D point(Vec3 vector) {
        return new Vec3D(vector.xCoord, vector.yCoord, vector.zCoord);
    }

    /**
     * Compose the complete path when vanilla placement needs the player's view from the exit.
     */
    public Warp transform() {
        var warp = face.portal()
            .warp();
        return parent == null ? warp
            : parent.transform()
                .then(warp);
    }

    public double projectedDistanceSquared(EntityPlayer player, Vec3D position) {
        double distance = start.distanceTo(position);
        for (var ray = this; ray != null; ray = ray.parent) {
            Vec3D origin = ray.parent == null ? eye(player) : ray.parent.start;
            distance = origin.distanceTo(ray.entrance) + distance / ray.face.portal()
                .warp()
                .scale();
        }
        return distance * distance;
    }

    /**
     * Menus and mining retain access only while every traversed face still belongs to the same route.
     */
    public boolean samePath(PortalRay previous) {
        for (var ray = this; ray != null; ray = ray.parent) {
            // Indexed faces are immutable until an edit. A portal can be removed and rebuilt under the same UUID.
            if (previous == null || ray.face != previous.face) return false;
            previous = previous.parent;
        }
        return previous == null;
    }

    public boolean usable() {
        var portal = face.portal();
        return portal.hasFlag(PortalFlags.INTERACTABLE) && !portal.hasFlag(PortalFlags.MIRROR);
    }

    public int dimension() {
        return Integer.parseInt(
            face.portal()
                .targetDimension());
    }

    public double reach() {
        return Math.max(blocks, entities);
    }

    public static double entityReach(double reach, boolean creative) {
        return creative ? 6 : Math.min(reach, 3);
    }

    /**
     * The nearest visible surface also occludes clicks when it is a mirror or interaction is disabled.
     */
    public static PortalRay cast(EntityPlayer player, List<PortalFace> faces, Vec3D eye, Vec3D direction,
        double blockReach, double entityReach) {
        return cast(player, faces, eye, direction, blockReach, entityReach, null, false);
    }

    private static PlaneApproach approach(EntityPlayer player) {
        return player instanceof Observer observer ? observer.ipclassic$approach() : null;
    }

    public static boolean facing(EntityPlayer player, PortalFace face, Vec3D origin) {
        return PlaneApproach.facing(face.portal(), face.role(), origin, player.dimension, approach(player));
    }

    /*
     * Only the first player segment can start on the opening. Continuations and projectiles stay directional.
     */
    public static PortalRay castFromPlayer(EntityPlayer player, List<PortalFace> faces, Vec3D eye, Vec3D direction,
        double blockReach, double entityReach) {
        return cast(player, faces, eye, direction, blockReach, entityReach, null, true);
    }

    private static PortalRay cast(EntityPlayer player, List<PortalFace> faces, Vec3D eye, Vec3D direction,
        double blockReach, double entityReach, PortalRay parent, boolean playerOrigin) {
        if (faces.isEmpty()) return null;
        double reach = Math.max(blockReach, entityReach);
        var end = eye.addScaled(direction, reach);
        var history = playerOrigin ? approach(player) : null;
        PortalFace hit = null;
        double best = 1;
        for (var face : faces) {
            var portal = face.portal();
            if (!face.group()
                .visibleTo(player.getUniqueID()) || !portal.hasFlag(PortalFlags.VISIBLE)) continue;
            double fraction = playerOrigin
                ? PlaneApproach.first(portal, face.role(), eye, end, player.dimension, history)
                : portal.crossingFraction(eye, end, 0);
            if (fraction < best) {
                hit = face;
                best = fraction;
            }
        }
        if (hit == null) return null;
        var entrance = eye.lerp(end, best);
        var warp = hit.portal()
            .warp();
        var exit = warp.applyPoint(entrance);
        var outgoing = warp.applyDirection(direction)
            .normalized();
        double spent = eye.distanceTo(entrance);
        double blocks = remaining(blockReach, spent, warp.scale());
        double entities = remaining(entityReach, spent, warp.scale());
        return new PortalRay(
            hit,
            entrance,
            exit.addScaled(outgoing, EPSILON),
            exit.addScaled(outgoing, Math.max(EPSILON, Math.max(blocks, entities))),
            blocks,
            entities,
            parent);
    }

    private static double remaining(double reach, double spent, double scale) {
        return Math.max(0, Math.min(reach, (reach - spent) * scale));
    }

    /**
     * Local hits closer than the sampled surface mask that opening, including on the far side of a curved wall.
     */
    public boolean obscuredBy(Vec3D eye, MovingObjectPosition hit) {
        if (hit == null || hit.hitVec == null || hit.typeOfHit == MovingObjectPosition.MovingObjectType.MISS)
            return false;
        double limit = eye.distanceTo(entrance) - EPSILON;
        return limit > 0 && eye.distanceSquaredTo(point(hit.hitVec)) < limit * limit;
    }

    public boolean clearEntrance(EntityPlayer player, Vec3D eye, boolean liquids) {
        double distance = eye.distanceTo(entrance);
        if (distance <= EPSILON) return true;
        var approach = entrance.addScaled(eye.sub(entrance), EPSILON / distance);
        var world = player.worldObj;
        var obstacle = !world.isRemote && Mods.enderMenus()
            ? EnderConduits.trace(player, () -> world.rayTraceBlocks(vector(eye), vector(approach), liquids))
            : world.rayTraceBlocks(vector(eye), vector(approach), liquids);
        if (obstacle != null || insideSolid(world, eye)) return false;
        return nearest(
            player,
            candidates(player.worldObj, player, eye, approach),
            eye,
            approach,
            null,
            eye.distanceTo(approach),
            true,
            entity -> entity.boundingBox) == null;
    }

    // Vanilla reports no intercept when both ray endpoints are inside the same full cube.
    public static boolean insideSolid(World world, Vec3D point) {
        int x = MathHelper.floor_double(point.x());
        int y = MathHelper.floor_double(point.y());
        int z = MathHelper.floor_double(point.z());
        var block = world.getBlock(x, y, z);
        if (!(block.isOpaqueCube() && block.renderAsNormalBlock()) && !block.isNormalCube(world, x, y, z)) return false;
        var bounds = block.getCollisionBoundingBoxFromPool(world, x, y, z);
        return bounds != null && bounds.isVecInside(vector(point));
    }

    /**
     * Test the first visible cell from just outside its near face, without visiting the hidden cell behind the plane.
     */
    public Vec3 blockStart() {
        return vector(
            start.addScaled(
                end.sub(start)
                    .normalized(),
                -2 * EPSILON));
    }

    public MovingObjectPosition traceBlocks(World world, boolean liquids) {
        return traceBlocks(world, liquids, true);
    }

    public MovingObjectPosition traceBlocks(World world, boolean liquids, EntityPlayer player) {
        return Mods.enderMenus() ? EnderConduits.trace(player, () -> traceBlocks(world, liquids))
            : traceBlocks(world, liquids);
    }

    public MovingObjectPosition traceBlocks(World world, boolean liquids, boolean atExit) {
        int x = MathHelper.floor_double(start.x());
        int y = MathHelper.floor_double(start.y());
        int z = MathHelper.floor_double(start.z());
        var first = world.getBlock(x, y, z);
        if (first.canCollideCheck(world.getBlockMetadata(x, y, z), liquids)) {
            var hit = first.collisionRayTrace(world, x, y, z, blockStart(), vector(end));
            if (atExit) {
                var cut = cut(world, first, x, y, z, hit);
                if (cut != null) return cut;
            }
            if (hit != null && point(hit.hitVec).distanceSquaredTo(start) <= 4 * EPSILON * EPSILON) return hit;
            // An embedded exit must not let a second portal inside the solid expose its destination.
            if (insideSolid(world, start)) return new MovingObjectPosition(x, y, z, -1, vector(start), false);
        }
        return world.rayTraceBlocks(vector(start), vector(end), liquids);
    }

    private MovingObjectPosition cut(World world, Block block, int x, int y, int z, MovingObjectPosition nativeHit) {
        int type = block.getRenderType();
        boolean standard = type == 0;
        if (type < 0 || block.getMaterial()
            .isLiquid()
            || block instanceof IFluidBlock
            || !standard && !(block.isOpaqueCube() && block.renderAsNormalBlock())
            || !block.getMaterial()
                .blocksMovement() && (!standard || nativeHit == null)
            || Mods.sgPortals() && SGCraftPortals.isStargateBlock(block)
            || nativeHit != null && (nativeHit.getClass() != MovingObjectPosition.class || nativeHit.subHit != -1
                || nativeHit.hitInfo != null))
            return null;
        var portal = face.portal();
        var warp = portal.warp();
        var exit = warp.applyPoint(entrance);
        var offset = start.sub(exit);
        var normal = warp.applyDirection(portal.normalAt(entrance));
        if (Math.abs(offset.length() - EPSILON) > 1e-8 || offset.dot(normal) >= 0
            || exit.x() <= x
            || exit.x() >= x + 1
            || exit.y() <= y
            || exit.y() >= y + 1
            || exit.z() <= z
            || exit.z() >= z + 1) return null;
        var side = cutSide(normal);
        if (side == ForgeDirection.UNKNOWN) return null;
        var bounds = standard && !(block.isOpaqueCube() && block.renderAsNormalBlock())
            ? BlockBounds.at(world, block, x, y, z)
            : block.getCollisionBoundingBoxFromPool(world, x, y, z);
        var contact = vector(exit);
        if (bounds == null || !bounds.isVecInside(contact) || !bounds.isVecInside(vector(start))) return null;
        return new CutHit(x, y, z, side, contact);
    }

    public MovingObjectPosition pick(EntityPlayer player, Iterable<?> candidates, MovingObjectPosition block) {
        return pick(player, candidates, block, entity -> entity.boundingBox);
    }

    public MovingObjectPosition pick(EntityPlayer player, Iterable<?> candidates, MovingObjectPosition block,
        Function<Entity, AxisAlignedBB> bounds) {
        if (block != null && block.typeOfHit == MovingObjectPosition.MovingObjectType.MISS) return null;
        if (cut(block)) return blocks > 0 ? block : null;
        var hit = nearest(player, candidates, start, end, block, entities, false, bounds);
        if (hit == null || hit.entityHit != null) return hit;
        return blocks > 0 && start.distanceSquaredTo(point(hit.hitVec)) <= blocks * blocks ? hit : null;
    }

    public static List<?> candidates(World world, EntityPlayer player, Vec3D start, Vec3D end) {
        var bounds = AxisAlignedBB.getBoundingBox(start.x(), start.y(), start.z(), start.x(), start.y(), start.z());
        var delta = end.sub(start);
        return world.getEntitiesWithinAABBExcludingEntity(
            player,
            bounds.addCoord(delta.x(), delta.y(), delta.z())
                .expand(1, 1, 1));
    }

    private MovingObjectPosition nearest(EntityPlayer player, Iterable<?> candidates, Vec3D start, Vec3D end,
        MovingObjectPosition block, double entityReach, boolean beforeEntrance,
        Function<Entity, AxisAlignedBB> bounds) {
        if (entityReach <= EPSILON) return block;
        var from = vector(start);
        var to = vector(end);
        double best = block == null ? entityReach : Math.min(entityReach, from.distanceTo(block.hitVec));
        var result = block;
        for (var candidate : candidates) {
            if (!(candidate instanceof Entity entity) || entity == player
                || entity.getEntityId() == player.getEntityId()
                || entity.isDead
                || !entity.canBeCollidedWith()
                || entity == player.ridingEntity && !entity.canRiderInteract()) continue;
            var body = bounds.apply(entity);
            if (body == null) continue;
            double margin = entity.getCollisionBorderSize();
            var box = body.expand(margin, margin, margin);
            var hit = box.calculateIntercept(from, to);
            var point = box.isVecInside(from) ? from : hit == null ? null : hit.hitVec;
            if (point == null) continue;
            double distance = point.distanceTo(from);
            if (distance < best && exposed(body, beforeEntrance, block)) {
                result = new MovingObjectPosition(entity, point);
                best = distance;
            }
        }
        return result;
    }

    // A targeting margin may extend past a wall or a portal even when the entire entity is on its hidden side.
    private boolean exposed(AxisAlignedBB box, boolean beforeEntrance, MovingObjectPosition wall) {
        var portal = face.portal();
        var normal = portal.normalAt(entrance);
        var origin = entrance;
        if (!beforeEntrance) {
            normal = portal.warp()
                .applyDirection(normal)
                .negate();
            origin = portal.warp()
                .applyPoint(entrance);
        }
        double x = normal.x() > 0 ? box.maxX : box.minX;
        double y = normal.y() > 0 ? box.maxY : box.minY;
        double z = normal.z() > 0 ? box.maxZ : box.minZ;
        if ((x - origin.x()) * normal.x() + (y - origin.y()) * normal.y() + (z - origin.z()) * normal.z() <= 0)
            return false;
        if (wall == null) return true;
        var point = wall.hitVec;
        return switch (wall.sideHit) {
            case 0 -> box.minY < point.yCoord;
            case 1 -> box.maxY > point.yCoord;
            case 2 -> box.minZ < point.zCoord;
            case 3 -> box.maxZ > point.zCoord;
            case 4 -> box.minX < point.xCoord;
            case 5 -> box.maxX > point.xCoord;
            default -> false;
        };
    }

    /**
     * Find the next entrance before querying blocks or entities. Its parent ends just before the plane so
     * client and server never need the hidden continuation loaded to reach a nested destination.
     */
    public PortalRay continuation(EntityPlayer player, List<PortalFace> faces) {
        var next = next(player, faces, null);
        if (next == null) return null;
        double distance = start.distanceTo(next.entrance);
        double length = Math.max(0, distance - EPSILON);
        var stop = length == 0 ? start : start.lerp(next.entrance, length / distance);
        var visible = new PortalRay(
            face,
            entrance,
            start,
            stop,
            Math.min(blocks, length),
            Math.min(entities, length),
            parent);
        return new PortalRay(next.face, next.entrance, next.start, next.end, next.blocks, next.entities, visible);
    }

    /**
     * A nearer block or entity wins over a second entrance. A non-interactive entrance still occludes the ray.
     */
    public PortalRay next(EntityPlayer player, List<PortalFace> faces, MovingObjectPosition hit) {
        if (faces.isEmpty() || Math.max(blocks, entities) <= EPSILON * 2) return null;
        Vec3D limit = hit == null ? end : point(hit.hitVec);
        if (start.distanceSquaredTo(limit) <= 4 * EPSILON * EPSILON) return null;
        var next = cast(
            player,
            faces,
            start,
            end.sub(start)
                .normalized(),
            blocks,
            entities,
            this,
            false);
        if (next == null || hit != null && start.distanceTo(limit) <= start.distanceTo(next.entrance) + EPSILON)
            return null;
        return next;
    }
}
