package dev.immersiveportals.classic.travel;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.item.EntityXPOrb;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.entity.projectile.EntityArrow;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.MathHelper;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.util.FakePlayer;

import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.compat.CollectibleItems;
import dev.immersiveportals.classic.compat.Protection;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.math.Box3D;
import dev.immersiveportals.classic.core.math.TransformedBox;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.math.Warp;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.portal.PortalRay;
import dev.immersiveportals.classic.server.LoadedSight;

public record PickupReach(Search search, PortalFace face, WorldServer world, Entity entity, UUID id, int networkId,
    Box3D body, Vec3D position, Vec3D point, Vec3D projection, double distance, Vec3D front, Vec3D exit) {

    private static final double EPSILON = 1e-4;
    private static final int ACCESS = PortalFlags.VISIBLE | PortalFlags.INTERACTABLE | PortalFlags.TELEPORTABLE;
    private static final Set<Class<?>> WARNED = ConcurrentHashMap.newKeySet();
    private static final ThreadLocal<Boolean> SEARCHING = new ThreadLocal<>();

    @FunctionalInterface
    public interface Selector {

        public List<?> select(WorldServer world, AxisAlignedBB box);
    }

    public record Search(EntityPlayerMP player, UUID id, int networkId, NetHandlerPlayServer connection,
        WorldServer world, Vec3D feet, Box3D playerBox, Entity mount, Box3D mountBox, Vec3D origin, Box3D area,
        double radius, ItemStack tool, Item toolItem, PortalRegistry registry, long revision,
        List<PortalFace> entrances) {

        private boolean unchanged() {
            return player.worldObj == world && player.playerNetServerHandler == connection
                && player.getEntityId() == networkId
                && id.equals(player.getUniqueID())
                && player.ridingEntity == mount
                && same(player, feet, playerBox)
                && (mount == null || !mount.isDead && mount.worldObj == world && same(mount.boundingBox, mountBox))
                && (tool == null || tool.stackSize > 0 && toolItem != null && tool.getItem() == toolItem)
                && registry.revision() == revision;
        }
    }

    private static boolean same(Entity entity, Vec3D position, Box3D body) {
        return entity.posX == position.x() && entity.posY == position.y()
            && entity.posZ == position.z()
            && same(entity.boundingBox, body);
    }

    private static boolean same(AxisAlignedBB box, Box3D body) {
        return box != null && box.minX == body.minX()
            && box.minY == body.minY()
            && box.minZ == body.minZ()
            && box.maxX == body.maxX()
            && box.maxY == body.maxY()
            && box.maxZ == body.maxZ();
    }

    private static void warn(Throwable failure) {
        if (WARNED.add(failure.getClass()))
            ImmersivePortals.LOG.warn("Skipping an unavailable cross-portal pickup query", failure);
    }

    public static boolean enabled(EntityPlayerMP player) {
        return PortalConfig.entityTravel && PortalConfig.useThroughPortals
            && PortalConfig.maxDepth > 0
            && !(player instanceof FakePlayer)
            && !player.isDead
            && player.isEntityAlive()
            && !player.isPlayerSleeping()
            && !player.playerConqueredTheEnd
            && player.worldObj instanceof WorldServer world
            && player.dimension == world.provider.dimensionId
            && active(world)
            && world.getEntityByID(player.getEntityId()) == player
            && player.playerNetServerHandler != null
            && player.playerNetServerHandler.playerEntity == player
            && player.playerNetServerHandler.netManager != null
            && player.playerNetServerHandler.netManager.isChannelOpen();
    }

    private static boolean active(WorldServer world) {
        return PortalTravel.active(world) && (world.provider.dimensionId != -1 || world.func_73046_m()
            .getAllowNether());
    }

    public static Box3D bounds(AxisAlignedBB box) {
        return new Box3D(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ);
    }

    public static List<PickupReach> find(EntityPlayerMP player, AxisAlignedBB box, Vec3D origin, ItemStack tool,
        List<?> local, Selector selector) {
        if (SEARCHING.get() != null || PortalPickup.collecting()) return List.of();
        SEARCHING.set(true);
        try {
            return search(player, box, origin, tool, local, selector);
        } catch (RuntimeException | LinkageError failure) {
            warn(failure);
            return List.of();
        } finally {
            SEARCHING.remove();
        }
    }

    private static List<PickupReach> search(EntityPlayerMP player, AxisAlignedBB box, Vec3D origin, ItemStack tool,
        List<?> local, Selector selector) {
        if (!enabled(player) || box == null || !origin.isFinite()) return List.of();
        var area = bounds(box);
        if (area.isEmpty() || area.sizeX() > 80 || area.sizeY() > 80 || area.sizeZ() > 80) return List.of();
        var source = player.getServerForPlayer();
        var registry = PortalRegistry.get(source);
        double radius = area.halfExtents()
            .length() + origin.distanceTo(area.center());
        if (!(radius > 0 && radius <= 80)) return List.of();
        var faces = registry.nearby(player.dimension, origin, radius + 1);
        if (faces.isEmpty()) return List.of();
        var search = new Search(
            player,
            player.getUniqueID(),
            player.getEntityId(),
            player.playerNetServerHandler,
            source,
            new Vec3D(player.posX, player.posY, player.posZ),
            bounds(player.boundingBox),
            player.ridingEntity,
            player.ridingEntity == null ? null : bounds(player.ridingEntity.boundingBox),
            origin,
            area,
            radius,
            tool,
            tool == null ? null : tool.getItem(),
            registry,
            registry.revision(),
            faces);
        var excluded = local == null || local.isEmpty() ? null : new IdentityHashMap<Object, Boolean>(local.size());
        if (excluded != null) for (var entry : local) excluded.put(entry, true);
        IdentityHashMap<Entity, PickupReach> nearest = null;
        for (var face : faces) {
            var portal = face.portal();
            if (!PortalRay.facing(player, face, origin) || !accessible(face, player)) continue;
            var target = DimensionManager.getWorld(Integer.parseInt(portal.targetDimension()));
            if (!active(target)) continue;
            var exits = portal.exitBounds();
            var projected = portal.warp()
                .applyBox(area)
                .intersection(exits.inflate(radius + 1));
            if (projected == null || projected.sizeX() > 128 || projected.sizeY() > 128 || projected.sizeZ() > 128)
                continue;
            var query = AxisAlignedBB.getBoundingBox(
                projected.minX(),
                projected.minY(),
                projected.minZ(),
                projected.maxX(),
                projected.maxY(),
                projected.maxZ());
            var selected = selector.select(target, query);
            if (selected == null || selected.isEmpty()) continue;
            TransformedBox scan = null;
            List<PortalFace> barriers = null;
            for (var candidate : selected) {
                if (!(candidate instanceof Entity entity) || excluded != null && excluded.containsKey(entity)
                    || PortalPickup.attempted(player, entity)
                    || !eligible(player, target, entity, false, tool != null)) continue;
                var body = bounds(entity.boundingBox);
                if (!projected.intersects(body)) continue;
                if (scan == null) scan = new TransformedBox(area, portal.warp());
                var projectedBody = scan.project(body);
                if (projectedBody == null) continue;
                if (barriers == null) barriers = registry.nearby(
                    target.provider.dimensionId,
                    exits.center(),
                    exits.halfExtents()
                        .length() + radius
                        + 2);
                var path = route(
                    search,
                    face,
                    target,
                    entity,
                    body,
                    projectedBody,
                    scan.inverse(),
                    barriers,
                    nearest == null ? null : nearest.get(entity));
                if (path != null && path.open()) {
                    if (nearest == null) nearest = new IdentityHashMap<>(4);
                    nearest.put(entity, path);
                }
            }
        }
        if (nearest == null || !search.unchanged()) return List.of();
        var result = new ArrayList<>(nearest.values());
        result.sort(
            Comparator.comparingDouble(PickupReach::distance)
                .thenComparingInt(
                    hit -> hit.entity()
                        .getEntityId()));
        return result;
    }

    private static boolean accessible(PortalFace face, EntityPlayerMP player) {
        var portal = face.portal();
        return portal.hasFlag(ACCESS) && !portal.hasFlag(PortalFlags.MIRROR)
            && !portal.hasFlag(PortalFlags.CLOSING)
            && face.group()
                .visibleTo(player.getUniqueID())
            && NetherPortals.intact(face.group());
    }

    private static boolean eligible(EntityPlayerMP player, WorldServer world, Entity entity, boolean afterEvent,
        boolean magnet) {
        if (!(entity instanceof EntityItem || entity instanceof EntityXPOrb || entity instanceof EntityArrow)
            || entity.worldObj != world
            || entity.dimension != world.provider.dimensionId
            || !entity.isEntityAlive()
            || PortalPickup.blocked(entity)
            || entity.ridingEntity != null
            || entity.riddenByEntity != null
            || entity.boundingBox == null
            || world.getEntityByID(entity.getEntityId()) != entity) return false;
        if (entity instanceof EntityItem item) {
            var stack = CollectibleItems.stack(item);
            var owner = item.func_145798_i();
            return item.delayBeforeCanPickup <= 0 && stack != null
                && (!magnet || !item.getEntityData()
                    .getBoolean("PreventRemoteMovement"))
                && (stack.stackSize > 0 || afterEvent && stack.stackSize == 0)
                && (owner == null || owner.equals(player.getCommandSenderName())
                    || (long) item.lifespan - item.age <= 200);
        }
        if (entity instanceof EntityXPOrb orb) return orb.field_70532_c == 0 && orb.xpValue > 0;
        var arrow = (EntityArrow) entity;
        return PortalProjectiles.embedded(arrow) && arrow.arrowShake <= 0
            && (arrow.canBePickedUp == 1 || arrow.canBePickedUp == 2 && player.capabilities.isCreativeMode);
    }

    private static PickupReach route(Search search, PortalFace face, WorldServer target, Entity entity, Box3D body,
        Box3D projectedBody, Warp reverse, List<PortalFace> barriers, PickupReach previous) {
        var position = new Vec3D(entity.posX, entity.posY, entity.posZ);
        // The arrow's native hit point remains just outside its supporting block, even on a ceiling.
        var point = entity instanceof EntityArrow ? position : body.center();
        if (!point.isFinite() || !body.inflate(EPSILON)
            .contains(point)) return null;
        var projection = reverse.applyPoint(point);
        var origin = search.origin();
        double projectedDistance = origin.distanceTo(projection);
        if (!(projectedDistance > EPSILON) || previous != null && previous.distance() <= projectedDistance) return null;
        var direction = projection.sub(origin)
            .div(projectedDistance);
        var ray = PortalRay
            .castFromPlayer(search.player(), search.entrances(), origin, direction, projectedDistance + EPSILON, 0);
        if (ray == null || ray.face()
            .group() != face.group()
            || ray.face()
                .role() != face.role())
            return null;

        double approach = origin.distanceTo(ray.entrance());
        if (approach > projectedDistance + 1e-8) return null;
        var front = ray.entrance()
            .addScaled(direction, -Math.min(approach, EPSILON));
        var exitPoint = face.portal()
            .warp()
            .applyPoint(ray.entrance());
        double remaining = exitPoint.distanceTo(point);
        var exit = remaining >= EPSILON ? ray.start() : point;
        // A magnifying portal cannot extend a magnet's actual range. A shrinking portal cannot extend
        // its projected range. Both the radial and per-axis bounds of the native query still apply.
        double distance = Math.max(projectedDistance, approach + remaining);
        if (distance > search.radius() + Math.min(
            1,
            body.halfExtents()
                .length())
            || previous != null && previous.distance() <= distance
            || distance > projectedDistance && !projectedBody.offset(direction.mul(distance - projectedDistance))
                .intersects(search.area()))
            return null;
        if (remaining > EPSILON && PortalRay.cast(
            search.player(),
            barriers,
            exit,
            point.sub(exit)
                .normalized(),
            remaining,
            0) != null) return null;
        return new PickupReach(
            search,
            face,
            target,
            entity,
            entity.getUniqueID(),
            entity.getEntityId(),
            body,
            position,
            point,
            projection,
            distance,
            front,
            exit);
    }

    public boolean current() {
        return current(false, null);
    }

    public boolean afterEvent() {
        // Forge ALLOW handlers can leave a zero-count stack for EntityItem to finalize and remove.
        return current(true, null);
    }

    public boolean current(boolean afterEvent, Predicate<PickupReach> permission) {
        if (SEARCHING.get() != null) return false;
        SEARCHING.set(true);
        try {
            var player = search.player();
            boolean magnet = search.tool() != null;
            if (!unchanged() || !enabled(player)
                || !active(world)
                || !eligible(player, world, entity, afterEvent, magnet)
                || permission != null && !permission.test(this)) return false;
            // Faces are immutable until the registry changes. A callback can add an occluder, replace
            // this group under its UUID, or change another portal along the route.
            return search.registry()
                .find(
                    face.group()
                        .id())
                == face.group() && accessible(face, player)
                && open()
                && unchanged()
                && active(world)
                && enabled(player)
                && eligible(player, world, entity, afterEvent, magnet);
        } catch (RuntimeException | LinkageError failure) {
            warn(failure);
            return false;
        } finally {
            SEARCHING.remove();
        }
    }

    private boolean unchanged() {
        return search.unchanged() && !search.player().isDead
            && !entity.isDead
            && entity.worldObj == world
            && networkId == entity.getEntityId()
            && id.equals(entity.getUniqueID())
            && same(entity, position, body);
    }

    private boolean open() {
        var source = search.world();
        var origin = search.origin();
        return LoadedSight.clear(source, origin, front, 81) && LoadedSight.clear(world, exit, point, 81)
            && permitted(source, origin)
            && permitted(source, front)
            && permitted(world, exit)
            && permitted(world, point)
            && Protection.allowEntity(search.player(), entity)
            && search.registry()
                .revision() == search.revision();
    }

    public boolean permitsTool(ItemStack stack) {
        return stack != null && stack.stackSize > 0
            && stack.getItem() != null
            && permitsTool(search.world(), search.origin(), stack)
            && permitsTool(search.world(), front, stack)
            && permitsTool(world, exit, stack)
            && permitsTool(world, point, stack);
    }

    private boolean permitsTool(WorldServer at, Vec3D position, ItemStack stack) {
        return Protection.allowItem(
            search.player(),
            at,
            MathHelper.floor_double(position.x()),
            MathHelper.floor_double(position.z()),
            stack);
    }

    private boolean permitted(WorldServer at, Vec3D position) {
        int x = MathHelper.floor_double(position.x()), y = MathHelper.floor_double(position.y());
        int z = MathHelper.floor_double(position.z());
        return y >= 0 && y < at.getHeight()
            && Protection.allowUse(search.player(), at, x, y, z)
            && (search.tool() == null || Protection.allowItem(search.player(), at, x, z, search.tool()));
    }

    /** Some native selectors call getChunk unconditionally. Give those selectors only resident columns. */
    public static List<?> selectLoaded(WorldServer world, AxisAlignedBB box, Selector selector) {
        if (loaded(world, box)) return selector.select(world, box);
        var matches = new ArrayList<>();
        int maxX = MathHelper.floor_double(box.maxX) >> 4;
        int maxZ = MathHelper.floor_double(box.maxZ) >> 4;
        for (int x = MathHelper.floor_double(box.minX) >> 4; x <= maxX; x++) {
            double left = Math.max(box.minX, x * 16.0);
            // Ender IO includes floor(max / 16). Keep the upper bound inside the current column.
            double right = Math.min(box.maxX, x * 16.0 + 16 - 1e-7);
            if (right <= left) continue;
            for (int z = MathHelper.floor_double(box.minZ) >> 4; z <= maxZ; z++) {
                if (Cell.loadedColumn(world, x, z) == null) continue;
                double near = Math.max(box.minZ, z * 16.0);
                double far = Math.min(box.maxZ, z * 16.0 + 16 - 1e-7);
                if (far <= near) continue;
                var part = AxisAlignedBB.getBoundingBox(left, box.minY, near, right, box.maxY, far);
                var selected = selector.select(world, part);
                if (selected != null) matches.addAll(selected);
            }
        }
        return matches;
    }

    private static boolean loaded(WorldServer world, AxisAlignedBB box) {
        int maxX = MathHelper.floor_double(box.maxX) >> 4;
        int maxZ = MathHelper.floor_double(box.maxZ) >> 4;
        for (int x = MathHelper.floor_double(box.minX) >> 4; x <= maxX; x++)
            for (int z = MathHelper.floor_double(box.minZ) >> 4; z <= maxZ; z++)
                if (Cell.loadedColumn(world, x, z) == null) return false;
        return true;
    }
}
