package dev.immersiveportals.classic.travel;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.UUID;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.util.FakePlayer;

import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.PortalFlags;

public class PortalFalls {

    private static final Map<Entity, Landing> PENDING = new IdentityHashMap<>();
    private static final int FLOOR = PortalFlags.TELEPORTABLE | PortalFlags.CROSS_COLLISION;

    private PortalFalls() {}

    private record Landing(WorldServer world, UUID id, int networkId, Vec3D feet, float distance, Runnable original) {

        private void apply(Entity entity) {
            if (entity.isDead || !entity.isEntityAlive()
                || entity.worldObj != world
                || entity.dimension != world.provider.dimensionId
                || DimensionManager.getWorld(entity.dimension) != world
                || world.getEntityByID(networkId) != entity
                || !id.equals(entity.getUniqueID())) return;
            float next = entity.fallDistance;
            entity.fallDistance = distance;
            try {
                original.run();
            } finally {
                entity.fallDistance = next;
            }
        }
    }

    private static boolean floor(Entity entity, Vec3D feet, PortalFace face) {
        var portal = face.portal();
        if (!portal.hasFlag(FLOOR) || portal.hasFlag(PortalFlags.MIRROR)
            || portal.hasFlag(PortalFlags.CLOSING)
            || portal.hasFlag(PortalFlags.PLAYER_SPECIFIC) && !(entity instanceof EntityPlayerMP)
            || !face.group()
                .visibleTo(entity.getUniqueID()))
            return false;
        var normal = portal.normalAt(feet);
        return PortalContact.horizontal(normal) && normal.y() > 0
            && Math.abs(portal.signedDistance(feet)) <= .35
            && portal.projectsInside(feet);
    }

    public static Vec3D candidate(Entity entity, float distance) {
        if (!(entity instanceof EntityLivingBase) || entity instanceof FakePlayer
            || !(entity.worldObj instanceof WorldServer world)
            || !(distance > 0)
            || !Float.isFinite(distance)
            || entity.isDead
            || !PortalConfig.entityTravel && !(entity instanceof EntityPlayerMP)
            || entity.ridingEntity != null) return null;
        var faces = PortalTravel.collisionFaces(world, entity.boundingBox, .35);
        if (faces.isEmpty() || PENDING.containsKey(entity)) return null;
        var feet = new Vec3D(entity.posX, entity.boundingBox.minY, entity.posZ);
        for (var face : faces) {
            if (floor(entity, feet, face)) return feet;
        }
        return null;
    }

    public static void defer(Entity entity, Vec3D feet, float distance, Runnable original) {
        PENDING.put(
            entity,
            new Landing(
                (WorldServer) entity.worldObj,
                entity.getUniqueID(),
                entity.getEntityId(),
                feet,
                distance,
                original));
    }

    public static float distance(Entity entity) {
        if (!(entity.worldObj instanceof WorldServer) || PENDING.isEmpty()) return entity.fallDistance;
        var landing = PENDING.get(entity);
        return landing == null ? entity.fallDistance : Math.max(entity.fallDistance, landing.distance());
    }

    public static void before(Entity entity, PortalFace face) {
        var landing = PENDING.get(entity);
        if (landing != null && !floor(entity, landing.feet(), face)) {
            PENDING.remove(entity);
            landing.apply(entity);
        }
    }

    public static void crossed(Entity entity) {
        PENDING.remove(entity);
    }

    public static void finish() {
        if (PENDING.isEmpty()) return;
        try {
            PENDING.forEach((entity, landing) -> landing.apply(entity));
        } finally {
            PENDING.clear();
        }
    }

    public static void reset() {
        PENDING.clear();
    }
}
