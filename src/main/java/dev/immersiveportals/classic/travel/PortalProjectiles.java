package dev.immersiveportals.classic.travel;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import net.minecraft.entity.DataWatcher.WatchableObject;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.item.EntityEnderPearl;
import net.minecraft.entity.item.EntityTNTPrimed;
import net.minecraft.entity.projectile.EntityArrow;
import net.minecraft.entity.projectile.EntityFireball;
import net.minecraft.entity.projectile.EntityLargeFireball;
import net.minecraft.entity.projectile.EntityThrowable;
import net.minecraft.entity.projectile.EntityWitherSkull;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.DamageSource;
import net.minecraft.util.MathHelper;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.Vec3;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.DimensionManager;

import com.google.common.collect.MapMaker;

import cpw.mods.fml.common.registry.IThrowableEntity;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalExplosive;
import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.api.PortalProjectile;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.client.ClientPortals;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;
import dev.immersiveportals.classic.core.portal.Traversal;
import dev.immersiveportals.classic.mixins.early.MixinPortalArrow;
import dev.immersiveportals.classic.mixins.early.MixinPortalFireball;
import dev.immersiveportals.classic.mixins.early.MixinPortalThrowable;
import dev.immersiveportals.classic.mixins.early.MixinPortalTnt;

public class PortalProjectiles {

    public record Impact(Vec3D point, int ticks) {}

    public interface Deferred {

        public Impact ipclassic$getImpact();

        public void ipclassic$setImpact(Impact impact);

        public default void ipclassic$clearDeferredImpact() {
            ipclassic$setImpact(null);
        }
    }

    private static final Set<Entity> TRACKED = Collections.newSetFromMap(
        new MapMaker().weakKeys()
            .makeMap());
    private static final Map<Entity, UUID> TRAVERSED = new MapMaker().weakKeys()
        .makeMap();
    private static final Map<Entity, Entity> MOVED = new IdentityHashMap<>();
    private static final Map<Class<?>, PortalExplosive<Entity>> EXPLOSIVES = new IdentityHashMap<>();
    private static final Set<Class<?>> LOCAL_ONLY = Collections.newSetFromMap(new IdentityHashMap<>());

    private PortalProjectiles() {}

    public static boolean flight(Entity entity) {
        return entity instanceof EntityArrow || entity instanceof EntityThrowable
            || entity instanceof EntityFireball
            || entity instanceof PortalProjectile.Thrown;
    }

    public static boolean embedded(Entity entity) {
        return entity instanceof MixinPortalArrow arrow && arrow.ipclassic$isEmbedded()
            || entity instanceof MixinPortalThrowable thrown && thrown.ipclassic$isEmbedded()
            || entity instanceof MixinPortalFireball ball && ball.ipclassic$isEmbedded()
            || entity instanceof PortalProjectile.Thrown shot && shot.ipclassic$isEmbedded();
    }

    /**
     * Returns the vertical offset used for portal intersection checks.
     * Vanilla traces projectiles from {@code posY} rather than eye height.
     */
    public static double referenceHeight(Entity entity) {
        return flight(entity) ? 0 : entity.getEyeHeight();
    }

    /**
     * Called after the projectile's own terrain trace and before it applies the first impact.
     */
    public static boolean defer(Entity entity, MovingObjectPosition terrain) {
        if (!(entity instanceof Deferred state) || entity.worldObj == null || entity.isDead) return false;
        if (entity.worldObj.isRemote) return hold(entity, terrain, state);
        var previous = state.ipclassic$getImpact();
        if (previous != null) {
            /*
             * Some projectiles run several native flight steps before the server decides a single crossing.
             */
            if (previous.ticks() == PortalTravel.motionRound()) return true;
            state.ipclassic$clearDeferredImpact();
            return false;
        }
        if (!PortalTravel.deferProjectile(entity, terrain)) return false;
        state.ipclassic$setImpact(new Impact(null, PortalTravel.motionRound()));
        return true;
    }

    @SideOnly(Side.CLIENT)
    private static boolean hold(Entity entity, MovingObjectPosition terrain, Deferred state) {
        if (!PortalConfig.entityTravel || entity.isDead || terrain == null && !hitsEntities(entity)) return false;
        var velocity = new Vec3D(entity.motionX, entity.motionY, entity.motionZ);
        double length = velocity.length();
        if (!(length > 0 && length <= 32)) return false;
        var from = new Vec3D(entity.posX, entity.posY, entity.posZ);
        var to = from.add(velocity);
        var faces = ClientPortals.nearby(entity.dimension, from.lerp(to, .5), length * .5 + 1e-5);
        if (beforeImpact(entity, terrain, faces, from, to) == null) {
            state.ipclassic$clearDeferredImpact();
            return false;
        }
        /*
         * Bound the wait for server confirmation when the local portal is stale.
         */
        var previous = state.ipclassic$getImpact();
        if (previous != null && previous.point()
            .approxEquals(from, 1e-5)) {
            int elapsed = entity.ticksExisted - previous.ticks();
            return elapsed >= 0 && elapsed < 6;
        }
        state.ipclassic$setImpact(new Impact(from, entity.ticksExisted));
        return true;
    }

    private static boolean hitsEntities(Entity projectile) {
        boolean client = projectile.worldObj.isRemote;
        return projectile instanceof PortalProjectile shot ? shot.ipclassic$hitsEntities(client)
            : !client || !(projectile instanceof EntityThrowable);
    }

    private static Vec3 vector(Vec3D point) {
        return Vec3.createVectorHelper(point.x(), point.y(), point.z());
    }

    /**
     * Returns the distance to the nearest entity hit along the segment before the portal,
     * matching vanilla's 0.3-block hitbox expansion and shooter immunity ticks.
     */
    public static double firstEntity(World world, Entity projectile, Vec3D from, Vec3D to) {
        if (!hitsEntities(projectile)) return Double.POSITIVE_INFINITY;
        var a = vector(from);
        var b = vector(to);
        double side = 1 + projectile.width * .5;
        var bounds = AxisAlignedBB
            .getBoundingBox(
                Math.min(from.x(), to.x()),
                Math.min(from.y(), to.y()),
                Math.min(from.z(), to.z()),
                Math.max(from.x(), to.x()),
                Math.max(from.y(), to.y()),
                Math.max(from.z(), to.z()))
            .expand(side, 1 + projectile.height, side);
        var shooter = owner(projectile);
        boolean grace = projectile instanceof MixinPortalArrow arrow && arrow.ipclassic$getFlightTime() < 5
            || projectile instanceof MixinPortalThrowable thrown && thrown.ipclassic$getFlightTime() < 5
            || projectile instanceof MixinPortalFireball ball && ball.ipclassic$getFlightTime() < 25
            || projectile instanceof PortalProjectile.Thrown shot && shot.ipclassic$ignoresShooter();
        /*
         * The shooter may already have crossed this tick while the projectile is still being swept.
         */
        var moved = grace && shooter != null && PortalTravel.processing() ? MOVED.get(shooter) : null;
        double nearest = Double.POSITIVE_INFINITY;
        for (Object value : world.getEntitiesWithinAABBExcludingEntity(projectile, bounds)) {
            if (!(value instanceof Entity other) || other.isDead
                || !other.canBeCollidedWith()
                || grace && (other == shooter || other == moved
                    || projectile instanceof EntityFireball
                        && (other.isEntityEqual(shooter) || moved != null && other.isEntityEqual(moved))))
                continue;
            var hit = other.boundingBox.expand(.3F, .3F, .3F)
                .calculateIntercept(a, b);
            if (hit != null) nearest = Math.min(nearest, a.distanceTo(hit.hitVec));
        }
        return nearest;
    }

    /**
     * The same comparison drives server travel and the client's decision to hold a premature local impact.
     */
    public static PortalFace beforeImpact(Entity entity, MovingObjectPosition terrain, List<PortalFace> faces,
        Vec3D from, Vec3D to) {
        double nearest = Double.POSITIVE_INFINITY;
        PortalFace selected = null;
        for (var face : faces) {
            var portal = face.portal();
            if (!portal.hasFlag(PortalFlags.TELEPORTABLE) || portal.hasFlag(PortalFlags.MIRROR)
                || portal.hasFlag(PortalFlags.CLOSING)
                || portal.hasFlag(PortalFlags.PLAYER_SPECIFIC)) continue;
            double fraction = portal.crossingFraction(from, to, 0);
            if (PortalContact.precedes(face, fraction, selected, nearest)) {
                nearest = fraction;
                selected = face;
            }
        }
        if (selected == null) return null;
        double distance = from.distanceTo(to) * nearest;
        if (terrain != null && (terrain.hitVec == null
            || from.distanceTo(new Vec3D(terrain.hitVec.xCoord, terrain.hitVec.yCoord, terrain.hitVec.zCoord))
                < distance - 1e-5))
            return null;
        double actor = firstEntity(entity.worldObj, entity, from, to);
        if (actor <= distance + 1e-5 || terrain == null && !Double.isFinite(actor)) return null;
        return selected;
    }

    /**
     * Returns true if carrying the projectile's remaining motion through the exit
     * would enter unloaded chunks or skip a block or entity hit on the destination side.
     */
    public static boolean blockedExit(WorldServer world, Entity projectile, PortalSnapshot portal,
        PortalContact contact) {
        if (contact.anchor()
            .distanceSquaredTo(contact.hit()) < 1e-10) return false;
        var warp = portal.warp();
        Vec3D outward = warp.applyDirection(portal.normalAt(contact.hit()))
            .negate()
            .normalized();
        var from = PortalMotion.exitAnchor(portal, contact);
        var to = warp.applyPoint(contact.anchor());
        double separation = from.sub(to)
            .dot(outward);
        if (separation > 0) to = to.add(Traversal.exitOffset(portal, contact.hit(), contact.anchor(), separation));
        double length = from.distanceTo(to);
        if (length <= 1e-6) return false;
        if (!(length <= 32)) return true;
        var gates = PortalRegistry.get(world)
            .nearby(world.provider.dimensionId, from.lerp(to, .5), length * .5 + 1e-5);
        for (var face : gates) {
            var next = face.portal();
            if (next.hasFlag(PortalFlags.TELEPORTABLE) && !next.hasFlag(PortalFlags.MIRROR)
                && !next.hasFlag(PortalFlags.CLOSING)
                && !next.hasFlag(PortalFlags.PLAYER_SPECIFIC)
                && Double.isFinite(next.crossingFraction(from, to, 0))) return true;
        }
        if (!world.checkChunksExist(
            MathHelper.floor_double(Math.min(from.x(), to.x())) - 1,
            0,
            MathHelper.floor_double(Math.min(from.z(), to.z())) - 1,
            MathHelper.floor_double(Math.max(from.x(), to.x())) + 1,
            world.getHeight() - 1,
            MathHelper.floor_double(Math.max(from.z(), to.z())) + 1)) return true;
        var hit = projectile instanceof EntityArrow ? world.func_147447_a(vector(from), vector(to), false, true, false)
            : world.rayTraceBlocks(vector(from), vector(to));
        return hit != null || Double.isFinite(firstEntity(world, projectile, from, to));
    }

    @SuppressWarnings("unchecked")
    public static <T extends Entity> boolean register(Class<T> type, PortalExplosive<? super T> provider) {
        if (type == EntityTNTPrimed.class || EntityLivingBase.class.isAssignableFrom(type)) return false;
        // Dispatch is by exact runtime class and both arguments are checked before calling the provider.
        return EXPLOSIVES.putIfAbsent(type, (PortalExplosive<Entity>) provider) == null;
    }

    public static void requireProvider(Class<? extends Entity> type) {
        LOCAL_ONLY.add(type);
    }

    public static boolean copyExplosive(Entity source, Entity target) {
        var type = source.getClass();
        var provider = EXPLOSIVES.get(type);
        if (provider == null
            && (LOCAL_ONLY.contains(type) || source instanceof EntityTNTPrimed && type != EntityTNTPrimed.class))
            return false;
        if (provider == null && !(source instanceof EntityTNTPrimed)) return true;
        if (target.getClass() != type) return false;
        // Vanilla NBT truncates this counter to a signed byte even when the live counter is larger.
        if (source instanceof EntityTNTPrimed tnt) ((EntityTNTPrimed) target).fuse = tnt.fuse;
        return provider == null || provider.copy(source, target);
    }

    public static boolean matchesExplosive(Entity source, Entity target) {
        var provider = EXPLOSIVES.get(source.getClass());
        if (provider == null && !(source instanceof EntityTNTPrimed)) return true;
        if (source.getClass() != target.getClass()) return false;
        try {
            if (source instanceof EntityTNTPrimed tnt && tnt.fuse != ((EntityTNTPrimed) target).fuse) return false;
            var igniter = owner(source);
            return owner(target) == MOVED.getOrDefault(igniter, igniter)
                && (provider == null || provider.matches(source, target));
        } catch (RuntimeException | LinkageError incompatible) {
            ImmersivePortals.LOG.warn(
                "Could not verify explosive {}",
                source.getClass()
                    .getName(),
                incompatible);
            return false;
        }
    }

    public static boolean preservesFlightAge(Entity source) {
        if (source instanceof PortalProjectile) return true;
        if (!(source instanceof EntityThrowable || source instanceof EntityFireball)) return false;
        /*
         * Shots with extra metadata may populate it on tick one. Entity itself watches only flags and air.
         */
        List<WatchableObject> fields = source.getDataWatcher()
            .getAllWatched();
        if (fields == null) return true;
        for (var field : fields) if (field.getDataValueId() > 1) return false;
        return true;
    }

    public static boolean copyFlight(Entity source, Entity target) {
        if (!(source instanceof PortalProjectile) && !flight(source)) return true;
        if (source.getClass() != target.getClass()) return false;
        /*
         * A loading constructor can give a fired projectile a zero-sized body. Arrival rebuilds its bounds.
         */
        target.width = source.width;
        target.height = source.height;
        target.yOffset = source.yOffset;
        target.myEntitySize = source.myEntitySize;
        if (preservesFlightAge(source)) target.ticksExisted = source.ticksExisted;
        return !(target instanceof PortalProjectile shot) || shot.ipclassic$restoreFlight(source);
    }

    public static boolean matchesFlight(Entity source, Entity target, PortalSnapshot portal) {
        if (!flight(source)) return true;
        if (source.getClass() != target.getClass() || embedded(target)) return false;
        try {
            if (source.ticksExisted != target.ticksExisted && preservesFlightAge(source)) return false;
            if (target instanceof PortalProjectile shot && !shot.ipclassic$matchesFlight(source)) return false;
            var shooter = owner(source);
            if (owner(target) != MOVED.getOrDefault(shooter, shooter)) return false;
            if (source instanceof PortalProjectile.Thrown shot && target instanceof PortalProjectile.Thrown moved)
                return shot.ipclassic$getFlightTime() == moved.ipclassic$getFlightTime();
            if (source instanceof EntityArrow arrow && target instanceof EntityArrow moved)
                return arrow.arrowShake == moved.arrowShake && arrow.canBePickedUp == moved.canBePickedUp
                    && arrow.getDamage() == moved.getDamage()
                    && arrow.getIsCritical() == moved.getIsCritical()
                    && source instanceof MixinPortalArrow from
                    && target instanceof MixinPortalArrow to
                    && from.ipclassic$getFlightTime() == to.ipclassic$getFlightTime()
                    && from.ipclassic$getKnockback() == to.ipclassic$getKnockback();
            if (source instanceof EntityThrowable thrown && target instanceof EntityThrowable moved)
                return thrown.throwableShake == moved.throwableShake && source instanceof MixinPortalThrowable from
                    && target instanceof MixinPortalThrowable to
                    && from.ipclassic$getFlightTime() == to.ipclassic$getFlightTime();
            if (source instanceof EntityFireball ball && target instanceof EntityFireball moved) {
                var acceleration = portal.warp()
                    .applyDirection(new Vec3D(ball.accelerationX, ball.accelerationY, ball.accelerationZ));
                return acceleration
                    .approxEquals(new Vec3D(moved.accelerationX, moved.accelerationY, moved.accelerationZ), 1e-8)
                    && source instanceof MixinPortalFireball from
                    && target instanceof MixinPortalFireball to
                    && from.ipclassic$getFlightTime() == to.ipclassic$getFlightTime()
                    && (!(source instanceof EntityLargeFireball large)
                        || large.field_92057_e == ((EntityLargeFireball) target).field_92057_e)
                    && (!(source instanceof EntityWitherSkull skull)
                        || skull.isInvulnerable() == ((EntityWitherSkull) target).isInvulnerable());
            }
            return false;
        } catch (RuntimeException | LinkageError incompatible) {
            ImmersivePortals.LOG.warn(
                "Could not check projectile {}",
                source.getClass()
                    .getName(),
                incompatible);
            return false;
        }
    }

    public static void reset() {
        TRACKED.clear();
        TRAVERSED.clear();
        MOVED.clear();
    }

    /**
     * Record only committed crossings. A projectile can change ownership when reflected after arrival.
     */
    protected static void crossed(Entity projectile) {
        boolean flight = flight(projectile);
        if (!flight && !(projectile instanceof EntityTNTPrimed) && !EXPLOSIVES.containsKey(projectile.getClass()))
            return;
        try {
            var shooter = owner(projectile);
            if (shooter == null) {
                TRACKED.remove(projectile);
                TRAVERSED.remove(projectile);
            } else {
                /*
                 * A same-world crossing can precede a dimension change by the shooter or igniter.
                 */
                TRACKED.add(projectile);
                if (flight) TRAVERSED.put(projectile, shooter.getUniqueID());
            }
        } catch (RuntimeException | LinkageError incompatible) {
            TRACKED.remove(projectile);
            TRAVERSED.remove(projectile);
            ImmersivePortals.LOG.warn(
                "Could not retain the shooter of {}",
                projectile.getClass()
                    .getName(),
                incompatible);
        }
    }

    /**
     * Apply the incoming direction to base knockback and preserve the original damage source.
     */
    public static Vec3D impactOrigin(Entity victim, DamageSource source) {
        if (!source.isProjectile() || source.isExplosion() || !(victim.worldObj instanceof WorldServer)) return null;
        var projectile = source.getSourceOfDamage();
        if (projectile == null || projectile.worldObj != victim.worldObj) return null;
        var expected = TRAVERSED.get(projectile);
        if (expected == null || !(source.getEntity() instanceof EntityLivingBase shooter)
            || !expected.equals(shooter.getUniqueID())) return null;
        double x = projectile.motionX, z = projectile.motionZ;
        double horizontal = x * x + z * z;
        if (!Double.isFinite(horizontal)) return null;
        if (horizontal < 1e-12) return new Vec3D(projectile.posX, projectile.posY, projectile.posZ);
        double length = Math.sqrt(horizontal);
        return new Vec3D(victim.posX - x / length, victim.posY, victim.posZ - z / length);
    }

    public static void transfer(Entity source, Entity target, PortalSnapshot portal) {
        if (target instanceof Deferred deferred) deferred.ipclassic$clearDeferredImpact();
        if (source instanceof EntityFireball ball && target instanceof EntityFireball moved) {
            var acceleration = portal.warp()
                .applyDirection(new Vec3D(ball.accelerationX, ball.accelerationY, ball.accelerationZ));
            moved.accelerationX = acceleration.x();
            moved.accelerationY = acceleration.y();
            moved.accelerationZ = acceleration.z();
        }
        if (source == target) return;
        if (target instanceof EntityEnderPearl pearl) PortalPearls.markRemote(pearl);
        if (source instanceof EntityWitherSkull skull && target instanceof EntityWitherSkull moved)
            moved.setInvulnerable(skull.isInvulnerable());
        // Vanilla NBT omits the in-flight clocks that decide when the shooter can be hit again.
        if (source instanceof EntityArrow arrow && target instanceof EntityArrow moved) {
            moved.setIsCritical(arrow.getIsCritical());
            moved.arrowShake = arrow.arrowShake;
            moved.canBePickedUp = arrow.canBePickedUp;
            if (source instanceof MixinPortalArrow from && target instanceof MixinPortalArrow to) {
                to.ipclassic$setFlightTime(from.ipclassic$getFlightTime());
                moved.setKnockbackStrength(from.ipclassic$getKnockback());
            }
        } else if (source instanceof MixinPortalFireball from && target instanceof MixinPortalFireball to) {
            to.ipclassic$setFlightTime(from.ipclassic$getFlightTime());
        } else if (source instanceof EntityThrowable thrown && target instanceof EntityThrowable moved
            && source instanceof MixinPortalThrowable from
            && target instanceof MixinPortalThrowable to) {
                moved.throwableShake = thrown.throwableShake;
                to.ipclassic$setFlightTime(from.ipclassic$getFlightTime());
            }
        var owner = owner(source);
        if (owner == null) return;
        assign(target, MOVED.getOrDefault(owner, owner));
    }

    private static Entity owner(Entity projectile) {
        var provider = EXPLOSIVES.get(projectile.getClass());
        if (provider != null) return provider.igniter(projectile);
        if (projectile instanceof EntityTNTPrimed tnt) return tnt.getTntPlacedBy();
        if (projectile instanceof EntityArrow arrow) return arrow.shootingEntity;
        if (projectile instanceof EntityFireball ball) return ball.shootingEntity;
        if (projectile instanceof PortalProjectile.Thrown shot) return shot.ipclassic$getShooter();
        if (projectile instanceof IThrowableEntity modded) return modded.getThrower();
        if (projectile instanceof EntityThrowable thrown) return thrown.getThrower();
        return null;
    }

    private static void assign(Entity projectile, Entity owner) {
        var provider = EXPLOSIVES.get(projectile.getClass());
        if (provider != null) provider.setIgniter(projectile, (EntityLivingBase) owner);
        else if (projectile instanceof MixinPortalTnt tnt) tnt.ipclassic$setIgniter((EntityLivingBase) owner);
        else if (projectile instanceof EntityArrow arrow) arrow.shootingEntity = owner;
        else if (projectile instanceof EntityFireball ball) ball.shootingEntity = (EntityLivingBase) owner;
        else if (projectile instanceof PortalProjectile.Thrown shot) shot.ipclassic$setShooter(owner);
        else if (projectile instanceof IThrowableEntity modded) modded.setThrower(owner);
        else if (projectile instanceof MixinPortalThrowable thrown)
            thrown.ipclassic$setThrower((EntityLivingBase) owner);
    }

    public static void moved(Entity source, Entity copy) {
        MOVED.put(source, copy);
    }

    public static void finish(boolean cleanup) {
        try {
            if (!MOVED.isEmpty() || cleanup) TRACKED.removeIf(PortalProjectiles::refresh);
        } finally {
            MOVED.clear();
        }
    }

    private static boolean refresh(Entity projectile) {
        if (projectile.isDead) return true;
        try {
            var owner = owner(projectile);
            if (owner == null) return true;
            var moved = MOVED.get(owner);
            if (moved != null) {
                assign(projectile, moved);
                return false;
            }
            if (!owner.isDead && owner.worldObj != null && DimensionManager.getWorld(owner.dimension) == owner.worldObj)
                return false;
            // Do not keep a dead shooter or an unloaded world alive via an embedded projectile.
            assign(projectile, null);
        } catch (RuntimeException | LinkageError incompatible) {
            ImmersivePortals.LOG.warn(
                "Could not update owner of {}",
                projectile.getClass()
                    .getName(),
                incompatible);
        }
        return true;
    }
}
