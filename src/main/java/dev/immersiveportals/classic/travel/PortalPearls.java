package dev.immersiveportals.classic.travel;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

import net.minecraft.block.Block;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityEnderPearl;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.DamageSource;
import net.minecraft.util.MathHelper;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.MovingObjectPosition.MovingObjectType;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.living.EnderTeleportEvent;

import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.api.PortalStats;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.compat.Protection;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.math.Quat;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.portal.PortalRay;
import dev.immersiveportals.classic.server.LoadedSight;
import dev.immersiveportals.classic.server.PortalDamage;

public class PortalPearls {

    private static final String REMOTE = "ipclassic:remotePearl";
    private static final double EPSILON = 1e-5;
    private static final int ACCESS = PortalFlags.VISIBLE | PortalFlags.TELEPORTABLE | PortalFlags.INTERACTABLE;
    private static final Map<EntityPlayerMP, Object> SESSIONS = new WeakHashMap<>();
    private static final Map<EntityEnderPearl, Flight> FLIGHTS = new WeakHashMap<>();
    private static final List<Impact> PENDING = new ArrayList<>();

    private record Leg(PortalFace face, WeakReference<WorldServer> source, WeakReference<WorldServer> target,
        Vec3D start, Vec3D entry, Vec3D arrival, long opened) {

        private boolean current(PortalRegistry registry) {
            var group = face.group();
            return registry.find(group.id()) == group && registry.revision(group.id()) == opened;
        }
    }

    private record Route(UUID projectile, WeakReference<EntityPlayerMP> owner,
        WeakReference<NetHandlerPlayServer> connection, Object session, Vec3D launch, List<Leg> legs) {

        private boolean current(EntityPlayerMP player) {
            return player != null && owner.get() == player
                && session == SESSIONS.get(player)
                && connection.get() == player.playerNetServerHandler
                && player.playerNetServerHandler != null
                && player.playerNetServerHandler.playerEntity == player;
        }
    }

    private record Flight(Route route, WeakReference<EntityEnderPearl> entity, WeakReference<WorldServer> world,
        Vec3D start, Vec3D end) {

        private boolean current(EntityEnderPearl pearl, WorldServer at) {
            return entity.get() == pearl && world.get() == at
                && route.projectile()
                    .equals(pearl.getUniqueID())
                && pearl.getThrower() instanceof EntityPlayerMP owner
                && route.current(owner);
        }
    }

    private record Impact(Route route, EntityEnderPearl projectile, WorldServer world, Vec3D start, Vec3D end,
        Entity hit, int x, int y, int z, Block block, int metadata, TileEntity tile) {}

    private PortalPearls() {}

    public static void reset() {
        SESSIONS.clear();
        FLIGHTS.clear();
        PENDING.clear();
    }

    public static void invalidate(EntityPlayerMP player) {
        SESSIONS.remove(player);
    }

    public static void launched(EntityEnderPearl pearl) {
        if (pearl.getClass() != EntityEnderPearl.class || !(pearl.worldObj instanceof WorldServer world)
            || !(pearl.getThrower() instanceof EntityPlayerMP owner)
            || owner.worldObj != world
            || !PortalConfig.entityTravel
            || !PortalConfig.useThroughPortals
            || owner.playerNetServerHandler == null) return;
        var point = new Vec3D(pearl.posX, pearl.posY, pearl.posZ);
        var route = new Route(
            pearl.getUniqueID(),
            new WeakReference<>(owner),
            new WeakReference<>(owner.playerNetServerHandler),
            SESSIONS.computeIfAbsent(owner, key -> new Object()),
            point,
            List.of());
        FLIGHTS.put(pearl, new Flight(route, new WeakReference<>(pearl), new WeakReference<>(world), point, point));
    }

    /**
     * Observe the exact native ray each tick. A replacement, reload, or external teleport interrupts the path.
     */
    public static void advance(EntityEnderPearl pearl) {
        if (!(pearl.worldObj instanceof WorldServer world)) return;
        var flight = FLIGHTS.remove(pearl);
        if (flight == null || !flight.current(pearl, world)
            || pearl.isDead
            || !active(world)
            || world.getEntityByID(pearl.getEntityId()) != pearl
            || !PortalConfig.entityTravel
            || !PortalConfig.useThroughPortals) return;
        var start = new Vec3D(pearl.posX, pearl.posY, pearl.posZ);
        var end = start.add(pearl.motionX, pearl.motionY, pearl.motionZ);
        var owner = flight.route()
            .owner()
            .get();
        if (owner == null || !owner.isEntityAlive()
            || !flight.end()
                .approxEquals(start, EPSILON)
            || !loaded(world, start, end)
            || anotherGate(owner, world, flight.start(), flight.end())) return;
        FLIGHTS.put(pearl, new Flight(flight.route(), flight.entity(), flight.world(), start, end));
    }

    public static void markRemote(EntityEnderPearl pearl) {
        // Set this before any destination join callback can run vanilla's same-world branch.
        if (pearl.getClass() == EntityEnderPearl.class) pearl.getEntityData()
            .setBoolean(REMOTE, true);
    }

    public static boolean permits(Entity entity, PortalFace face, WorldServer source, WorldServer target, Vec3D start,
        Vec3D entry, Vec3D arrival) {
        return !(entity instanceof EntityEnderPearl pearl) || pearl.getClass() != EntityEnderPearl.class
            || source == target && !pearl.getEntityData()
                .getBoolean(REMOTE)
            || extend(pearl, face, source, target, start, entry, arrival) != null;
    }

    private static Route extend(EntityEnderPearl pearl, PortalFace face, WorldServer source, WorldServer target,
        Vec3D start, Vec3D entry, Vec3D arrival) {
        var flight = FLIGHTS.get(pearl);
        try {
            if (flight == null || !flight.current(pearl, source)
                || !flight.start()
                    .approxEquals(start, EPSILON)
                || !(pearl.getThrower() instanceof EntityPlayerMP owner)) return null;
            var previous = flight.route();
            var to = flight.end();
            double fraction = face.portal()
                .crossingFraction(start, to, 0);
            if (!Double.isFinite(fraction) || !start.lerp(to, fraction)
                .approxEquals(entry, EPSILON)) return null;
            var legs = new ArrayList<>(previous.legs());
            legs.add(
                new Leg(
                    face,
                    flight.world(),
                    new WeakReference<>(target),
                    start,
                    entry,
                    arrival,
                    PortalTravel.openedAt(face.group())));
            var route = new Route(
                previous.projectile(),
                previous.owner(),
                previous.connection(),
                previous.session(),
                previous.launch(),
                List.copyOf(legs));
            return valid(route, owner, target) ? route : null;
        } catch (RuntimeException | LinkageError incompatible) {
            ImmersivePortals.LOG.warn("Could not authorize ender pearl crossing", incompatible);
            return null;
        }
    }

    public static void crossed(EntityEnderPearl before, EntityEnderPearl pearl, PortalFace face, WorldServer source,
        WorldServer target, Vec3D start, Vec3D entry) {
        if (pearl.getClass() != EntityEnderPearl.class) return;
        if (source != target) markRemote(pearl);
        var arrival = new Vec3D(pearl.posX, pearl.posY, pearl.posZ);
        var route = extend(before, face, source, target, start, entry, arrival);
        FLIGHTS.remove(before);
        if (route != null && route.projectile()
            .equals(pearl.getUniqueID())
            && pearl.getThrower() == route.owner()
                .get())
            FLIGHTS.put(
                pearl,
                new Flight(route, new WeakReference<>(pearl), new WeakReference<>(target), arrival, arrival));
    }

    private static boolean active(WorldServer world) {
        return world != null && DimensionManager.getWorld(world.provider.dimensionId) == world
            && !world.captureBlockSnapshots
            && !world.restoringBlockSnapshots
            && (world.provider.dimensionId != -1 || world.func_73046_m()
                .getAllowNether());
    }

    private static boolean valid(Route route, EntityPlayerMP player, WorldServer destination) {
        if (!PortalConfig.entityTravel || !PortalConfig.useThroughPortals
            || route.legs()
                .isEmpty()
            || route.legs()
                .size() > PortalConfig.maxDepth
            || !route.current(player)) return false;
        var world = route.legs()
            .get(0)
            .source()
            .get();
        if (!active(world) || !PortalTravel.pearlTraveller(player, world) || !permitted(player, world, route.launch()))
            return false;
        var registry = PortalRegistry.get(world);
        for (var leg : route.legs()) {
            var next = leg.target()
                .get();
            var face = leg.face();
            var portal = face.portal();
            if (leg.source()
                .get() != world || !active(next)
                || !leg.current(registry)
                || !face.group()
                    .visibleTo(player.getUniqueID())
                || !portal.hasFlag(ACCESS)
                || portal.hasFlag(PortalFlags.MIRROR)
                || portal.hasFlag(PortalFlags.CLOSING)
                || portal.hasFlag(PortalFlags.PLAYER_SPECIFIC)
                || Integer.parseInt(portal.dimension()) != world.provider.dimensionId
                || Integer.parseInt(portal.targetDimension()) != next.provider.dimensionId
                || !NetherPortals.intact(face.group())) return false;
            var direction = leg.entry()
                .sub(leg.start());
            double length = direction.length();
            if (!(length > 0 && length <= 32 + EPSILON)) return false;
            var ray = PortalRay.cast(
                player,
                registry.nearby(world.provider.dimensionId, leg.start(), length + EPSILON),
                leg.start(),
                direction.normalized(),
                length + EPSILON,
                0);
            if (ray == null || ray.face()
                .group() != face.group()
                || ray.face()
                    .role() != face.role()
                || !ray.entrance()
                    .approxEquals(leg.entry(), EPSILON))
                return false;
            var front = leg.entry()
                .addScaled(direction.normalized(), -Math.min(EPSILON, length));
            var exit = portal.warp()
                .applyPoint(leg.entry())
                .addScaled(
                    portal.warp()
                        .applyDirection(portal.normalAt(leg.entry())),
                    -EPSILON);
            if (!permitted(player, world, front) || !permitted(player, next, exit)
                || !clear(world, leg.start(), front)
                || !clear(next, exit, leg.arrival())
                || anotherGate(player, next, exit, leg.arrival())) return false;
            world = next;
        }
        return world == destination;
    }

    private static boolean permitted(EntityPlayerMP player, WorldServer world, Vec3D point) {
        return permitted(
            player,
            world,
            MathHelper.floor_double(point.x()),
            MathHelper.floor_double(point.y()),
            MathHelper.floor_double(point.z()));
    }

    private static boolean permitted(EntityPlayerMP player, WorldServer world, int x, int y, int z) {
        return y >= 0 && y < world.getHeight()
            && Cell.loadedColumn(world, x >> 4, z >> 4) != null
            && Protection.allowUse(player, world, x, y, z)
            && Protection.allowItem(player, world, x, z, new ItemStack(Items.ender_pearl));
    }

    private static boolean loaded(WorldServer world, Vec3D start, Vec3D end) {
        return LoadedSight.loaded(world, start, end, 32);
    }

    private static boolean clear(WorldServer world, Vec3D start, Vec3D end) {
        return LoadedSight.clear(world, start, end, 32);
    }

    public static boolean impact(EntityEnderPearl pearl, MovingObjectPosition hit) {
        if (!(pearl.worldObj instanceof WorldServer world) || pearl.getClass() != EntityEnderPearl.class
            || !pearl.getEntityData()
                .getBoolean(REMOTE))
            return false;
        var flight = FLIGHTS.remove(pearl);
        try {
            if (flight == null || !flight.current(pearl, world)
                || pearl.isDead
                || world.getEntityByID(pearl.getEntityId()) != pearl
                || pearl.dimension != world.provider.dimensionId
                || !(pearl.getThrower() instanceof EntityPlayerMP owner)
                || !valid(flight.route(), owner, world)
                || hit == null
                || hit.entityHit == null && hit.typeOfHit != MovingObjectType.BLOCK
                || hit.entityHit != null && hit.typeOfHit != MovingObjectType.ENTITY) return true;
            var start = new Vec3D(pearl.posX, pearl.posY, pearl.posZ);
            var end = start.add(pearl.motionX, pearl.motionY, pearl.motionZ);
            if (!flight.start()
                .approxEquals(start, EPSILON)
                || !flight.end()
                    .approxEquals(end, EPSILON)
                || !loaded(world, start, end)) return true;
            int x = hit.blockX, y = hit.blockY, z = hit.blockZ;
            var victim = hit.entityHit;
            if (victim == null && !permitted(owner, world, x, y, z)) return true;
            var block = victim == null ? world.getBlock(x, y, z) : null;
            int meta = block == null ? 0 : world.getBlockMetadata(x, y, z);
            var tile = block != null && block.hasTileEntity(meta) ? world.getTileEntity(x, y, z) : null;
            if (block != null && block.hasTileEntity(meta) && tile == null) return true;
            var impact = new Impact(flight.route(), pearl, world, start, end, victim, x, y, z, block, meta, tile);
            if (!unchanged(impact, owner)) return true;
            if (victim != null && !PortalDamage.attack(victim, DamageSource.causeThrownDamage(pearl, owner), 0))
                return true;
            PENDING.add(impact);
            return true;
        } catch (RuntimeException | LinkageError incompatible) {
            ImmersivePortals.LOG.warn("Could not authorize ender pearl impact", incompatible);
            return true;
        } finally {
            // Consume once even when the route has expired. Vanilla's own same-world branch must not run afterward.
            pearl.setDead();
        }
    }

    private static boolean unchanged(Impact impact, EntityPlayerMP player) {
        var world = impact.world();
        var start = impact.start();
        var end = impact.end();
        var pearl = impact.projectile();
        if (pearl.worldObj != world || pearl.getThrower() != player
            || !impact.route()
                .projectile()
                .equals(pearl.getUniqueID())
            || !loaded(world, start, end)) return false;
        var victim = impact.hit();
        Vec3D point;
        if (victim != null) {
            if (victim == player || victim.worldObj != world
                || !victim.isEntityAlive()
                || !victim.canBeCollidedWith()
                || victim.dimension != world.provider.dimensionId
                || world.getEntityByID(victim.getEntityId()) != victim
                || victim.boundingBox == null
                || victim instanceof EntityPlayerMP other && (!world.func_73046_m()
                    .isPVPEnabled() || !player.canAttackPlayer(other) || !other.canAttackPlayer(player))
                || !Protection.allowEntity(player, victim)) return false;
            var hit = victim.boundingBox.expand(.3F, .3F, .3F)
                .calculateIntercept(PortalRay.vector(start), PortalRay.vector(end));
            if (hit == null || hit.hitVec == null) return false;
            point = PortalRay.point(hit.hitVec);
            if (!clear(world, start, point) || !permitted(player, world, point)
                || !permitted(player, world, new Vec3D(victim.posX, victim.posY, victim.posZ))) return false;
        } else {
            int x = impact.x(), y = impact.y(), z = impact.z();
            if (!permitted(player, world, x, y, z) || world.getBlock(x, y, z) != impact.block()
                || world.getBlockMetadata(x, y, z) != impact.metadata()
                || impact.tile() != null && (impact.tile()
                    .isInvalid() || world.getTileEntity(x, y, z) != impact.tile()))
                return false;
            var hit = world.rayTraceBlocks(PortalRay.vector(start), PortalRay.vector(end));
            if (hit == null || hit.hitVec == null
                || hit.typeOfHit != MovingObjectType.BLOCK
                || hit.blockX != x
                || hit.blockY != y
                || hit.blockZ != z) return false;
            point = PortalRay.point(hit.hitVec);
        }
        // A callback or a later entity tick can put another collider in front of the recorded victim or block.
        return PortalProjectiles.firstEntity(world, pearl, start, end) + EPSILON >= start.distanceTo(point)
            && !anotherGate(player, world, start, point);
    }

    private static boolean anotherGate(EntityPlayerMP player, WorldServer world, Vec3D start, Vec3D end) {
        var delta = end.sub(start);
        double length = delta.length();
        if (length <= EPSILON) return false;
        var faces = PortalRegistry.get(world)
            .nearby(world.provider.dimensionId, start, length);
        return PortalRay.cast(player, faces, start, delta.normalized(), length, 0) != null;
    }

    private static boolean safe(Impact impact, EntityPlayerMP player, PortalMotion arrival) {
        var world = impact.world();
        var point = arrival.position();
        if (!valid(impact.route(), player, world) || !unchanged(impact, player)
            || !point.isFinite()
            || !(player.width > 0 && player.width <= 32)
            || !(player.height > 0 && player.height <= 64)
            || Math.abs(point.x()) >= 29999984
            || Math.abs(point.z()) >= 29999984
            || !(point.y() - player.yOffset >= 0 && point.y() - player.yOffset + player.height <= world.getHeight())
            || !clear(world, impact.start(), point)
            || anotherGate(player, world, impact.start(), point)) return false;
        double half = player.width * .5;
        int x0 = MathHelper.floor_double(point.x() - half), x1 = MathHelper.floor_double(point.x() + half);
        int z0 = MathHelper.floor_double(point.z() - half), z1 = MathHelper.floor_double(point.z() + half);
        double floor = point.y() - player.yOffset;
        int y0 = MathHelper.floor_double(floor), y1 = MathHelper.floor_double(floor + player.height - EPSILON);
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++)
            for (int y = y0; y <= y1; y++) if (!permitted(player, world, x, y, z)) return false;
        if (!PortalTravel.pearlExit(player, world, arrival)) return false;
        /**
         * A protection or collision callback can retire an earlier leg and reopen its group in place.
         */
        var registry = PortalRegistry.get(world);
        for (var leg : impact.route()
            .legs()) if (!leg.current(registry)) return false;
        return true;
    }

    public static void finish(MinecraftServer server) {
        if (PENDING.isEmpty()) return;
        var impacts = List.copyOf(PENDING);
        PENDING.clear();
        for (var impact : impacts) PortalStats.crossing(transfer(server, impact));
    }

    private static boolean transfer(MinecraftServer server, Impact impact) {
        var route = impact.route();
        var player = route.owner()
            .get();
        var world = impact.world();
        var source = route.legs()
            .get(0)
            .source()
            .get();
        var first = route.legs()
            .get(0)
            .face();
        PortalMotion arrival;
        float damage;
        try {
            if (!valid(route, player, world) || !unchanged(impact, player)) return false;
            var before = new Vec3D(player.posX, player.posY, player.posZ);
            var point = impact.start();
            var event = new EnderTeleportEvent(player, point.x(), point.y(), point.z(), 5);
            if (MinecraftForge.EVENT_BUS.post(event) || !Float.isFinite(event.attackDamage)
                || event.attackDamage < 0
                || !before.approxEquals(new Vec3D(player.posX, player.posY, player.posZ), EPSILON)) return false;
            damage = event.attackDamage;
            var position = new Vec3D(event.targetX, event.targetY, event.targetZ);
            var velocity = PortalMotion
                .limit(new Vec3D(player.motionX, player.motionY, player.motionZ), PortalMotion.MAX_PLAYER_SPEED);
            arrival = new PortalMotion(
                position,
                velocity,
                player.rotationYaw,
                player.rotationPitch,
                0,
                Quat.IDENTITY,
                0);
            if (!safe(impact, player, arrival)
                || MinecraftForge.EVENT_BUS.post(new PortalTravelEvent.Pre(player, first, source, world, arrival)))
                return false;
            if (player.openContainer != player.inventoryContainer) player.closeScreen();
            if (player.openContainer != player.inventoryContainer
                || !before.approxEquals(new Vec3D(player.posX, player.posY, player.posZ), EPSILON)
                || !safe(impact, player, arrival)) return false;
        } catch (RuntimeException | LinkageError incompatible) {
            ImmersivePortals.LOG.warn("Could not authorize ender pearl transfer", incompatible);
            return false;
        }
        if (!PortalTeleporter.pearl(server, player, world, arrival)) return false;
        var last = route.legs()
            .get(
                route.legs()
                    .size() - 1)
            .face();
        PortalTravel.pearlArrived(
            player,
            last.group()
                .id(),
            server.getTickCounter());
        ImmersivePortals.instance.streaming()
            .crossing(source, player.getEntityId(), player);
        player.fallDistance = 0;
        if (damage > 0) player.attackEntityFrom(DamageSource.fall, damage);
        MinecraftForge.EVENT_BUS.post(new PortalTravelEvent.Post(player, first, source, world, arrival));
        return true;
    }
}
