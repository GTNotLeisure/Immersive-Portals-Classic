package dev.immersiveportals.classic.travel;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.UUID;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityCreature;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.ai.EntityAITasks.EntityAITaskEntry;
import net.minecraft.entity.passive.EntityAnimal;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.util.MathHelper;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.math.Box3D;
import dev.immersiveportals.classic.core.math.LookAngles;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;

public class PortalFollowing {

    private static final int TIMEOUT = 80;
    private static final Map<Entity, Passage> RECENT = new IdentityHashMap<>();
    private static final Map<EntityCreature, Guide> ACTIVE = new IdentityHashMap<>();

    public interface Goal {

        public EntityLivingBase ipclassic$leader();

        public double ipclassic$speed();

        public boolean ipclassic$follows(EntityCreature follower, EntityLivingBase leader);
    }

    private record Passage(PortalFace face, long opened, Vec3D entry, WorldServer source, WorldServer destination,
        EntityLivingBase leader, UUID id, int tick) {}

    private record Guide(Passage passage, Goal goal) {}

    private PortalFollowing() {}

    public static void reset() {
        RECENT.clear();
        ACTIVE.clear();
    }

    public static void begin(int tick) {
        RECENT.clear();
        if (!ACTIVE.isEmpty()) ACTIVE.entrySet()
            .removeIf(entry -> {
                var passage = entry.getValue()
                    .passage();
                return tick - passage.tick() >= TIMEOUT || !PortalRelations.present(entry.getKey())
                    || !PortalRelations.present(passage.leader())
                    || !PortalTravel.active(passage.source())
                    || !PortalTravel.active(passage.destination())
                    || PortalTravel.openedAt(
                        passage.face()
                            .group())
                        != passage.opened();
            });
    }

    public static void stop(Entity entity) {
        if (!ACTIVE.isEmpty()) ACTIVE.remove(entity);
    }

    /**
     * Keep one real walking command when replacing the navigator. New AI goals still run before the move helper.
     */
    public static double walkingSpeed(EntityLivingBase actor, PortalSnapshot portal, PortalMotion arrival) {
        if (!(actor instanceof EntityCreature mob) || !PortalConfig.seamlessTravel
            || !mob.onGround
            || mob.moveForward <= 0
            || !PortalRelations.independent(mob)
            || mob.riddenByEntity != null
            || arrival.stoppedAxes() != 0
            || arrival.velocity()
                .y() > 0
            || !PortalCollision.upright(portal)
            || mob.getNavigator() == null
            || mob.getMoveHelper() == null
            || mob.getNavigator()
                .noPath() && !ACTIVE.containsKey(mob))
            return 0;
        var velocity = arrival.velocity();
        var direction = LookAngles.direction(arrival.yaw(), 0);
        if (velocity.dot(direction) <= 1e-5 || velocity.dot(
            portal.warp()
                .applyDirection(
                    portal.frame()
                        .normal()))
            >= 0) return 0;
        return mob.getMoveHelper()
            .getSpeed();
    }

    public static void resumeWalk(EntityLivingBase actor, double speed) {
        if (!(speed > 0) || !Double.isFinite(speed)
            || !(actor instanceof EntityCreature mob)
            || !(mob.worldObj instanceof WorldServer world)) return;
        try {
            var feet = new Vec3D(mob.posX, mob.posY, mob.posZ);
            var forward = feet.addScaled(LookAngles.direction(mob.rotationYaw, 0), .5);
            if (Math.abs(mob.boundingBox.minY - Math.rint(mob.boundingBox.minY)) > 1e-5
                || !supported(world, feet, feet, mob.yOffset)
                || !supported(world, feet, forward, mob.yOffset)) return;
            walk(mob, forward, speed);
            mob.onGround = true;
        } catch (RuntimeException | LinkageError incompatible) {
            ImmersivePortals.LOG.debug("Keeping native walking for {}", mob.getUniqueID(), incompatible);
        }
    }

    /**
     * Match the helper's integer foot height. A positive rounding error on a level path requests a jump.
     */
    private static void walk(EntityCreature mob, Vec3D point, double speed) {
        int floor = MathHelper.floor_double(mob.boundingBox.minY + .5);
        mob.getMoveHelper()
            .setMoveTo(point.x(), floor, point.z(), speed);
    }

    public static void crossed(Entity original, Entity moved, WorldServer source, WorldServer destination,
        PortalFace face, long opened, Vec3D entry, int tick) {
        stop(original);
        if (!PortalConfig.entityTravel || !PortalConfig.seamlessTravel
            || !face.group()
                .twoWay()
            || !(moved instanceof EntityLivingBase living)
            || !(living instanceof EntityPlayerMP || living instanceof EntityAnimal)
            || face.portal()
                .hasFlag(PortalFlags.PLAYER_SPECIFIC)
            || !PortalCollision.upright(face.portal())) return;
        RECENT.put(original, new Passage(face, opened, entry, source, destination, living, living.getUniqueID(), tick));
    }

    /**
     * Read the running goal before the native AI loses its former target.
     */
    public static void update(WorldServer world, EntityCreature mob) {
        if (ACTIVE.isEmpty() && RECENT.isEmpty()) return;
        var guide = ACTIVE.remove(mob);
        boolean first = guide == null;
        if (first && RECENT.isEmpty()) return;
        try {
            if (!mob.onGround || !PortalRelations.independent(mob)
                || mob.riddenByEntity != null
                || mob.getAttackTarget() != null
                || mob.getMoveHelper()
                    .isUpdating()
                || !first && !mob.getNavigator()
                    .noPath())
                return;
            if (first) {
                for (Object task : mob.tasks.taskEntries) {
                    if (!(task instanceof EntityAITaskEntry entry) || !(entry.action instanceof Goal goal)) continue;
                    var passage = RECENT.get(goal.ipclassic$leader());
                    if (passage == null || passage.source() != world) continue;
                    guide = new Guide(passage, goal);
                    break;
                }
            }
            if (guide == null || !guide.goal()
                .ipclassic$follows(
                    mob,
                    guide.passage()
                        .leader()))
                return;
            double speed = guide.goal()
                .ipclassic$speed();
            if (!(speed > 0) || !Double.isFinite(speed)) return;
            var point = approach(world, mob, guide.passage());
            if (point == null) return;
            if (first) mob.getNavigator()
                .clearPathEntity();
            walk(mob, point, speed);
            mob.getLookHelper()
                .setLookPosition(point.x(), point.y() + mob.getEyeHeight(), point.z(), 10, mob.getVerticalFaceSpeed());
            ACTIVE.put(mob, guide);
        } catch (RuntimeException | LinkageError incompatible) {
            ImmersivePortals.LOG.debug("Keeping native navigation for {}", mob.getUniqueID(), incompatible);
        }
    }

    private static Vec3D approach(WorldServer world, EntityCreature mob, Passage passage) {
        var leader = passage.leader();
        var face = passage.face();
        var portal = face.portal();
        if (world != passage.source() || leader.worldObj != passage.destination()
            || !leader.isEntityAlive()
            || !PortalTravel.active(world)
            || !PortalTravel.active(passage.destination())
            || !leader.getUniqueID()
                .equals(passage.id())
            || !PortalRelations.present(leader)
            || PortalTravel.openedAt(face.group()) != passage.opened()
            || !PortalWall.supported(mob, face)
            || !NetherPortals.intact(face.group())) return null;
        double floor = mob.boundingBox.minY;
        var feet = new Vec3D(mob.posX, floor + mob.yOffset, mob.posZ);
        var entry = passage.entry()
            .with(1, feet.y());
        var center = entry.with(1, floor + mob.height * .5);
        var exit = portal.warp()
            .applyPoint(entry);
        var outward = portal.warp()
            .applyDirection(
                portal.frame()
                    .normal())
            .negate();
        var beyond = new Vec3D(leader.posX, leader.posY, leader.posZ).sub(exit);
        if (portal.signedDistance(feet) < 0 || feet.distanceSquaredTo(entry) > 100
            || beyond.lengthSquared() > 256
            || beyond.dot(outward) < 0
            || !PortalContact.fitsEntry(mob, portal, center)
            || !PortalWall.ready(mob, face, center)) return null;
        double half = mob.width * .5;
        var ahead = exit.addScaled(outward, half + .05);
        if (!PortalCollision.loaded(
            world,
            Box3D.of(feet, entry)
                .inflate(half))
            || !PortalCollision.loaded(
                passage.destination(),
                Box3D.of(exit, ahead)
                    .inflate(half))
            || !supported(world, feet, entry, mob.yOffset)
            || !supported(passage.destination(), exit, ahead, mob.yOffset)
            || !PortalSweep.clear(mob, world, feet, entry, Map.of(), false, portal.plane())
            || PortalTravel.openedAt(face.group()) != passage.opened()) return null;
        return entry.addScaled(
            portal.frame()
                .normal(),
            -half - .05);
    }

    private static boolean supported(WorldServer world, Vec3D from, Vec3D to, float offset) {
        int steps = Math.max(1, (int) Math.ceil(from.distanceTo(to) * 2));
        int y = MathHelper.floor_double(from.y() - offset - 1e-4);
        if (y < 0 || y >= world.getHeight()) return false;
        for (int i = 1; i <= steps; i++) {
            var point = from.lerp(to, (double) i / steps);
            int x = MathHelper.floor_double(point.x()), z = MathHelper.floor_double(point.z());
            if (Cell.loadedColumn(world, x >> 4, z >> 4) == null || !World.doesBlockHaveSolidTopSurface(world, x, y, z))
                return false;
        }
        return true;
    }
}
