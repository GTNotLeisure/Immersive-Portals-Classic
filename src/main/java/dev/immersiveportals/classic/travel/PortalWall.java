package dev.immersiveportals.classic.travel;

import java.util.IdentityHashMap;
import java.util.Map;

import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.DimensionManager;

import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.math.Box3D;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.GroupRole;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.core.portal.PortalGroupLayout;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;

public class PortalWall {

    private static final double EPSILON = 1e-6;
    private static final double CLEARANCE = 1e-5;
    private static final Map<Entity, Contact> CONTACTS = new IdentityHashMap<>();

    private record Contact(WorldServer world, PortalFace face, Vec3D start, Box3D sweep, int round) {}

    private PortalWall() {}

    public static void reset() {
        CONTACTS.clear();
    }

    /**
     * Only a reciprocal link that preserves the upright body can support the same split on both sides.
     */
    public static boolean supported(Entity entity, PortalFace face) {
        return !face.portal()
            .curved() && PortalCollision.upright(face.portal()) && eligible(entity, face);
    }

    /*
     * A shared floor keeps the body upright and axis-aligned. Players retain their native camera path.
     */
    protected static boolean floor(Entity entity, PortalFace face) {
        var portal = face.portal();
        if (entity instanceof EntityPlayer || portal.curved()
            || portal.hasFlag(PortalFlags.END_FRAME)
            || portal.hasFlag(PortalFlags.FLIP_BACKFACE)
            || Math.abs(
                portal.frame()
                    .normal()
                    .x())
                > 1e-9
            || Math.abs(
                portal.frame()
                    .normal()
                    .z())
                > 1e-9)
            return false;
        var warp = portal.warp();
        return Math.abs(warp.scale() - 1) <= 1e-9 && warp.applyDirection(Vec3D.UNIT_Y)
            .approxEquals(Vec3D.UNIT_Y, 1e-9)
            && PortalContact.axialWall(warp.applyDirection(Vec3D.UNIT_X))
            && eligible(entity, face);
    }

    protected static boolean shared(Entity entity, PortalFace face) {
        return supported(entity, face) || floor(entity, face);
    }

    private static boolean eligible(Entity entity, PortalFace face) {
        var portal = face.portal();
        var box = entity.boundingBox;
        return PortalConfig.seamlessTravel && face.group()
            .twoWay()
            && portal.hasFlag(PortalFlags.TELEPORTABLE | PortalFlags.VISIBLE | PortalFlags.CROSS_COLLISION)
            && !portal.hasFlag(PortalFlags.CLOSING)
            && !portal.hasFlag(PortalFlags.MIRROR)
            && (!portal.hasFlag(PortalFlags.FLIP_BACKFACE) || face.role() == GroupRole.PRIMARY
                || face.role() == GroupRole.REVERSE)
            && !portal.curved()
            && entity.height > 2 * EPSILON
            && entity.width > 2 * EPSILON
            && Math.abs(box.maxX - box.minX - entity.width) <= EPSILON
            && Math.abs(box.maxZ - box.minZ - entity.width) <= EPSILON
            && Math.abs(box.maxY - box.minY - entity.height) <= EPSILON
            && (entity instanceof EntityPlayer
                || PortalConfig.entityTravel && !portal.hasFlag(PortalFlags.PLAYER_SPECIFIC))
            && entity.riddenByEntity == null
            && PortalRelations.independent(entity)
            && !PortalRelations.newBoat(entity)
            && !PortalProjectiles.flight(entity)
            && face.group()
                .visibleTo(entity.getUniqueID())
            && !PortalRelations.holdsLead(entity);
    }

    /**
     * The moving box includes step smoothing and can shift before a resize updates the entity coordinates.
     */
    private static Vec3D position(Entity mover) {
        var box = mover.boundingBox;
        return new Vec3D((box.minX + box.maxX) * .5, box.minY + mover.yOffset, (box.minZ + box.maxZ) * .5);
    }

    protected static double extent(Entity mover, PortalSnapshot portal) {
        return (PortalContact.horizontal(
            portal.frame()
                .normal()) ? mover.height : mover.width)
            * .5;
    }

    private static Vec3D center(Entity mover, Vec3D origin) {
        return origin.add(0, mover.height * .5 - mover.yOffset, 0);
    }

    public static boolean ready(Entity entity, PortalFace face, Vec3D point) {
        var portal = face.portal();
        int dimension = Integer.parseInt(portal.targetDimension());
        var world = DimensionManager.getWorld(dimension);
        if (!PortalTravel.active(world) || world.provider.dimensionId != dimension
            || dimension == -1 && !world.func_73046_m()
                .getAllowNether())
            return false;
        var center = portal.warp()
            .applyPoint(point);
        double half = entity.width * .5;
        return PortalCollision.loaded(world, Box3D.around(center, half, entity.height * .5, half));
    }

    /**
     * Remember only native movement sweeps that actually cut a local backing.
     */
    public static void cut(WorldServer world, Entity mover, PortalFace face, Box3D sweep) {
        var box = mover.boundingBox;
        if (sweep.minX() > box.minX + EPSILON || sweep.maxX() < box.maxX - EPSILON
            || sweep.minY() > box.minY + EPSILON
            || sweep.maxY() < box.maxY - EPSILON
            || sweep.minZ() > box.minZ + EPSILON
            || sweep.maxZ() < box.maxZ - EPSILON) return;
        var start = position(mover);
        var previous = CONTACTS.get(mover);
        if (previous != null && previous.world() == world
            && previous.face() == face
            && face.portal()
                .signedDistance(center(mover, start)) < extent(mover, face.portal()))
            start = previous.start();
        CONTACTS.put(mover, new Contact(world, face, start, sweep, PortalTravel.motionRound()));
    }

    /*
     * A late gate removal must release the body before vanilla pushes it out of the wall in a random direction.
     */
    protected static void beforeUpdate(Entity mover, PortalRegistry registry) {
        if (CONTACTS.isEmpty()) return;
        var contact = CONTACTS.get(mover);
        if (contact == null || registry.current(contact.face())) return;
        CONTACTS.remove(mover);
        retain(mover, contact, registry);
    }

    protected static boolean crossed(Entity mover, PortalFace face) {
        var contact = CONTACTS.get(mover);
        return contact != null && contact.face() == face
            && contact.world() == mover.worldObj
            && contact.round() == PortalTravel.motionRound()
            && contact.sweep() != null
            && contact.sweep()
                .contains(center(mover, position(mover)));
    }

    /**
     * A contracted position check or another accepted packet may follow a crossing before the server tick ends.
     */
    public static PortalFace pending(WorldServer world, Entity mover, AxisAlignedBB check) {
        if (!(mover instanceof EntityPlayerMP player) || !PortalTravel.collecting() || CONTACTS.isEmpty()) return null;
        var box = mover.boundingBox;
        var contact = CONTACTS.get(mover);
        if (contact == null || contact.world() != world
            || contact.round() != PortalTravel.motionRound()
            || contact.sweep() == null
            || !PortalRegistry.get(world)
                .current(contact.face()))
            return null;
        var position = position(mover);
        double gap = contact.face()
            .portal()
            .signedDistance(position);
        if (gap >= 0) return null;
        var sweep = contact.sweep();
        if (box.minX < sweep.minX() - EPSILON || box.maxX > sweep.maxX() + EPSILON
            || box.minY < sweep.minY() - EPSILON
            || box.maxY > sweep.maxY() + EPSILON
            || box.minZ < sweep.minZ() - EPSILON
            || box.maxZ > sweep.maxZ() + EPSILON) return null;
        if (check.minX > box.minX && check.maxX < box.maxX
            && check.minZ > box.minZ
            && check.maxZ < box.maxZ
            && check.minY > box.minY
            && check.maxY < box.maxY) return contact.face();
        if (check.minX > box.minX || check.maxX < box.maxX
            || check.minY > box.minY
            || check.maxY < box.maxY
            || check.minZ > box.minZ
            || check.maxZ < box.maxZ
            || !(player.playerNetServerHandler instanceof PortalTravel.PlayerMoves moves)) return null;
        var path = moves.ipclassic$acceptedMoves(
            world.func_73046_m()
                .getTickCounter());
        if (path == null || !path.accepted(path.size() - 1)) return null;
        var end = new Vec3D(
            check.minX + check.maxX - position.x(),
            position.y(),
            check.minZ + check.maxZ - position.z());
        if (contact.face()
            .portal()
            .signedDistance(end) >= gap
            || contact.start()
                .distanceSquaredTo(end) > 32 * 32)
            return null;
        return contact.face();
    }

    public static void arrived(Entity original, Entity moved, WorldServer world, PortalFace entry, boolean shared) {
        CONTACTS.remove(original);
        if (!shared || moved.worldObj != world || moved.isDead) return;
        var portal = entry.portal();
        var point = position(moved);
        var outward = portal.warp()
            .applyDirection(
                portal.frame()
                    .normal())
            .negate();
        var center = center(moved, point);
        double depth = center.sub(portal.exitOrigin())
            .dot(outward);
        double radius = extent(moved, portal);
        if (depth >= radius + PortalSnapshot.WALL_INSET || depth < -EPSILON
            || world.getCollidingBoundingBoxes(moved, PortalSweep.body(moved, point))
                .isEmpty())
            return;
        var opposite = entry.role()
            .paired();
        for (var face : PortalRegistry.get(world)
            .faces(entry.group())) {
            if (face.role() != opposite) continue;
            CONTACTS.put(moved, new Contact(world, face, point, null, PortalTravel.motionRound()));
            return;
        }
        /**
         * A dimension listener may remove the opening after the native player transfer has committed.
         */
        var oldExit = portal.reverse(
            PortalGroupLayout.memberId(
                entry.group()
                    .id(),
                opposite));
        CONTACTS.put(
            moved,
            new Contact(
                world,
                new PortalFace(entry.group(), opposite, oldExit),
                point,
                null,
                PortalTravel.motionRound()));
    }

    /**
     * A denied crossing, closed link, changed size or newly blocked remote half must release the local body.
     */
    public static void finish(PortalRegistry registry) {
        if (CONTACTS.isEmpty()) return;
        for (var iterator = CONTACTS.entrySet()
            .iterator(); iterator.hasNext();) {
            var entry = iterator.next();
            var mover = entry.getKey();
            var contact = entry.getValue();
            if (!retain(mover, contact, registry)) iterator.remove();
        }
    }

    private static boolean retain(Entity mover, Contact contact, PortalRegistry registry) {
        var world = contact.world();
        if (mover.worldObj != world || mover.noClip
            || mover.ridingEntity != null
            || !PortalRelations.present(mover)
            || !PortalTravel.active(world)
            || !(mover.width > 0 && mover.width <= 32)
            || !(mover.height > 0 && mover.height <= 64)) return false;
        var face = contact.face();
        var portal = face.portal();
        var position = position(mover);
        var center = center(mover, position);
        double radius = extent(mover, portal);
        double gap = portal.signedDistance(center);
        if (gap >= radius + PortalSnapshot.WALL_INSET || !position.isFinite()) return false;
        if (gap >= radius - EPSILON && world.getCollidingBoundingBoxes(mover, PortalSweep.body(mover, position))
            .isEmpty()) return false;
        double before = portal.signedDistance(center(mover, contact.start()));
        boolean crossed = gap < -EPSILON || gap <= 1e-9 && before > EPSILON;
        if (crossed && (contact.sweep() == null || !contact.sweep()
            .contains(center) || contact.round() != PortalTravel.motionRound())
            && (gap <= -radius || !portal.projectsInside(center))) return false;
        if (!crossed && registry.current(face)
            && shared(mover, face)
            && PortalContact.fitsEntry(mover, portal, center)
            && NetherPortals.intact(face.group())
            && PortalCollision.clearRemote(mover, portal)) return true;
        if (!crossed && world.getCollidingBoundingBoxes(mover, PortalSweep.body(mover, position))
            .isEmpty()) return false;
        var normal = portal.frame()
            .normal();
        double depth = PortalContact.axialWall(normal)
            ? PortalCollision.backingDepth(mover, world, position, portal.plane())
            : 0;
        double lip = Math.max(0, Math.min(depth, PortalSnapshot.WALL_INSET));
        var safe = position.addScaled(normal, radius + lip + CLEARANCE - gap);
        if (!clear(mover, contact, position, safe)) {
            safe = contact.start();
            if (before < radius || position.distanceSquaredTo(safe) > 32 * 32 || !clear(mover, contact, position, safe))
                return false;
        }
        double inward = Math
            .min(0, mover.motionX * normal.x() + mover.motionY * normal.y() + mover.motionZ * normal.z());
        mover.motionX -= inward * normal.x();
        mover.motionY -= inward * normal.y();
        mover.motionZ -= inward * normal.z();
        mover.isCollided = true;
        if (PortalContact.horizontal(normal)) {
            mover.isCollidedVertically = true;
            mover.onGround = normal.y() > 0;
        } else mover.isCollidedHorizontally = true;
        if (mover instanceof EntityPlayerMP player) {
            player.playerNetServerHandler
                .setPlayerLocation(safe.x(), safe.y(), safe.z(), player.rotationYaw, player.rotationPitch);
        } else {
            mover.setPositionAndRotation(safe.x(), safe.y(), safe.z(), mover.rotationYaw, mover.rotationPitch);
            world.updateEntityWithOptionalForce(mover, false);
        }
        return false;
    }

    private static boolean clear(Entity mover, Contact contact, Vec3D start, Vec3D end) {
        var world = contact.world();
        var target = PortalSweep.body(mover, end);
        var path = target.addCoord(start.x() - end.x(), start.y() - end.y(), start.z() - end.z());
        return PortalCollision
            .loaded(world, new Box3D(path.minX, path.minY, path.minZ, path.maxX, path.maxY, path.maxZ))
            && world.getCollidingBoundingBoxes(mover, target)
                .isEmpty()
            && PortalSweep.clear(
                mover,
                world,
                start,
                end,
                Map.of(),
                false,
                contact.face()
                    .portal()
                    .plane());
    }
}
