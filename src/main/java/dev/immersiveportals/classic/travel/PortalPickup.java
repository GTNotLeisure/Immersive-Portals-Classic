package dev.immersiveportals.classic.travel;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.item.EntityXPOrb;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.entity.projectile.EntityArrow;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.world.WorldServer;
import net.minecraftforge.event.entity.player.EntityItemPickupEvent;
import net.minecraftforge.event.entity.player.PlayerPickupXpEvent;

import com.google.common.collect.MapMaker;

import cpw.mods.fml.common.eventhandler.Event;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.portal.PortalRay;

public class PortalPickup {

    private static final ThreadLocal<Attempt> ACTIVE = new ThreadLocal<>();
    private static final ThreadLocal<Set<Entity>> STAGING = new ThreadLocal<>();
    private static final ThreadLocal<Set<EntityItem>> INSERTING = new ThreadLocal<>();
    private static final Map<EntityPlayerMP, Map<Entity, Boolean>> TRIED = new IdentityHashMap<>();
    private static final Set<Entity> PULLED = Collections.newSetFromMap(new IdentityHashMap<>());
    private static final Set<EntityXPOrb> ORBS = Collections.newSetFromMap(
        new MapMaker().weakKeys()
            .makeMap());
    private static final double ORB_RANGE = 8;

    private final Map<Entity, PickupReach> remote = new IdentityHashMap<>();
    private final List<Entity> entries;

    public interface Orb {

        public void ipclassic$resetAttraction();
    }

    private static class Attempt {

        private final PickupReach path;
        private final Predicate<PickupReach> permission;
        private boolean invoking;
        private boolean entered;

        private Attempt(PickupReach path, Predicate<PickupReach> permission) {
            this.path = path;
            this.permission = permission;
        }

        private boolean authorized(boolean afterEvent) {
            return path.current(afterEvent, permission);
        }
    }

    /**
     * Inventory hooks can partially consume a stack even when the native pickup reports failure.
     */
    private static class Payload {

        private final WorldServer world;
        private final Entity entity;
        private final int networkId;
        private final UUID id;
        private ItemStack stack;
        private ItemStack before;
        private int experience;

        private Payload(WorldServer world, Entity entity) {
            this.world = world;
            this.entity = entity;
            networkId = entity.getEntityId();
            id = entity.getUniqueID();
            if (entity instanceof EntityItem item) {
                stack = item.getDataWatcher()
                    .getWatchableObjectItemStack(10);
                if (stack != null) before = stack.copy();
            } else if (entity instanceof EntityXPOrb orb) experience = orb.xpValue;
        }

        private void publish(boolean machine) {
            if (!PortalTravel.active(world) || entity.worldObj != world
                || entity.getEntityId() != networkId
                || !id.equals(entity.getUniqueID())) return;
            var tracked = world.getEntityByID(networkId);
            if (tracked != entity && (tracked != null || !entity.isDead)) return;
            if (!entity.isDead) {
                if (entity instanceof EntityItem item) {
                    var remaining = item.getDataWatcher()
                        .getWatchableObjectItemStack(10);
                    /*
                     * A full hopper writes back an unchanged copy every tick.
                     */
                    if ((machine || remaining == stack) && ItemStack.areItemStacksEqual(remaining, before)) return;
                    if (remaining != null) item.getDataWatcher()
                        .setObjectWatched(10);
                } else if (!(entity instanceof EntityXPOrb orb) || orb.xpValue == experience) return;
            }
            ImmersivePortals.instance.streaming()
                .crossing(world, networkId, entity);
        }
    }

    private PortalPickup(List<Entity> local, List<PickupReach> candidates) {
        entries = local == null ? new ArrayList<>() : new ArrayList<>(local);
        for (var candidate : candidates) {
            remote.put(candidate.entity(), candidate);
            entries.add(candidate.entity());
        }
    }

    public static void reset() {
        TRIED.clear();
        PULLED.clear();
        ACTIVE.remove();
        STAGING.remove();
        INSERTING.remove();
    }

    protected static void observe(EntityXPOrb orb) {
        if (!orb.isDead) ORBS.add(orb);
    }

    protected static void clearOrbs() {
        ORBS.clear();
    }

    /**
     * A negative hint avoids a projected world query per nearby player. Native lists still select every hit.
     */
    private static boolean hasOrbs() {
        for (var it = ORBS.iterator(); it.hasNext();) {
            var orb = it.next();
            if (orb.isDead || !(orb.worldObj instanceof WorldServer world)
                || world.getEntityByID(orb.getEntityId()) != orb) {
                it.remove();
            } else if (!PULLED.contains(orb)) return true;
        }
        return false;
    }

    public static void stage(Entity entity) {
        if (!(entity instanceof EntityItem || entity instanceof EntityXPOrb || entity instanceof EntityArrow)) return;
        var staging = STAGING.get();
        if (staging == null) {
            staging = Collections.newSetFromMap(new IdentityHashMap<>(2));
            STAGING.set(staging);
        }
        staging.add(entity);
    }

    public static void endTransfer() {
        var staging = STAGING.get();
        if (staging != null) staging.clear();
    }

    public static void unstage(Entity entity) {
        var staging = STAGING.get();
        if (staging != null) staging.remove(entity);
    }

    /**
     * The same collector and attraction limits apply to the committed replacement for the rest of the tick.
     */
    public static void transferred(Entity original, Entity replacement) {
        if (!(original instanceof EntityItem || original instanceof EntityXPOrb || original instanceof EntityArrow))
            return;
        if (PULLED.contains(original)) PULLED.add(replacement);
        if (TRIED.isEmpty()) return;
        for (var attempts : TRIED.values()) {
            if (attempts.containsKey(original)) attempts.put(replacement, true);
        }
    }

    public static void attracted(EntityXPOrb orb) {
        if (!orb.worldObj.isRemote && PortalTravel.trackingPickups(orb.dimension)) PULLED.add(orb);
    }

    public static boolean blocked(Entity entity) {
        return entity.isDead || PortalTravel.launching(entity) || reserved(entity);
    }

    public static boolean reserved(Entity entity) {
        var staging = STAGING.get();
        if (staging != null && staging.contains(entity)) return true;
        if (!(entity instanceof EntityItem item)) return false;
        var inserting = INSERTING.get();
        return inserting != null && inserting.contains(item);
    }

    /**
     * Protect the original stack from recursive pickups and merges until the hopper writes its remainder.
     */
    public static boolean insert(EntityItem item, BooleanSupplier nativeInsert) {
        if (item == null || !(item.worldObj instanceof WorldServer world)) return nativeInsert.getAsBoolean();
        var attempt = ACTIVE.get();
        if (blocked(item) || attempt != null && attempt.path.entity() == item) return false;
        if (!PortalTravel.trackingPickups(item.dimension)) return nativeInsert.getAsBoolean();
        var inserting = INSERTING.get();
        if (inserting == null) {
            inserting = Collections.newSetFromMap(new IdentityHashMap<>(2));
            INSERTING.set(inserting);
        }
        inserting.add(item);
        try {
            var payload = PortalTravel.nearItem(world, item) && world.getEntityByID(item.getEntityId()) == item
                ? new Payload(world, item)
                : null;
            try {
                return nativeInsert.getAsBoolean();
            } finally {
                if (payload != null) payload.publish(true);
            }
        } finally {
            inserting.remove(item);
        }
    }

    public static boolean canMerge(EntityItem first, EntityItem second) {
        if (first == second || first.worldObj == null || first.worldObj.isRemote) return true;
        var active = ACTIVE.get();
        if (active != null && (active.path.entity() == first || active.path.entity() == second)) return false;
        return !blocked(first) && !blocked(second);
    }

    public static boolean attempted(EntityPlayerMP player, Entity entity) {
        var tried = TRIED.get(player);
        return tried != null && tried.containsKey(entity);
    }

    public static boolean collecting() {
        return ACTIVE.get() != null;
    }

    public static boolean pull(PickupReach hit) {
        return pull(hit, null);
    }

    public static boolean pull(PickupReach hit, Predicate<PickupReach> permission) {
        var target = hit.entity();
        return !collecting() && !PULLED.contains(target)
            && !attempted(
                hit.search()
                    .player(),
                target)
            && hit.current(false, permission)
            && PULLED.add(target);
    }

    public static PortalPickup scan(EntityPlayerMP player, AxisAlignedBB area, List<Entity> local) {
        if (!(player.worldObj instanceof WorldServer world) || !PortalTravel.nearOpening(world, area)
            || ACTIVE.get() != null) return null;
        var origin = PickupReach.bounds(player.boundingBox)
            .center();
        var paths = PickupReach.find(
            player,
            area,
            origin,
            null,
            local,
            (target, box) -> target.getEntitiesWithinAABBExcludingEntity(player, box));
        return paths.isEmpty() ? null : new PortalPickup(local, paths);
    }

    public List<Entity> entries() {
        return entries;
    }

    public void collide(Entity candidate, Runnable original) {
        var path = remote.get(candidate);
        if (path == null) original.run();
        else collect(path, original, null);
    }

    public static void collect(PickupReach path) {
        collect(path, null);
    }

    public static void collect(PickupReach path, Predicate<PickupReach> permission) {
        collect(
            path,
            () -> path.entity()
                .onCollideWithPlayer(
                    path.search()
                        .player()),
            permission);
    }

    private static void collect(PickupReach path, Runnable original, Predicate<PickupReach> permission) {
        var player = path.search()
            .player();
        var entity = path.entity();
        if (collecting() || attempted(player, entity) || entity instanceof EntityXPOrb && player.xpCooldown != 0)
            return;
        var attempt = new Attempt(path, permission);
        ACTIVE.set(attempt);
        try {
            if (!attempt.authorized(false)) return;
            var payload = new Payload(path.world(), entity);
            TRIED.computeIfAbsent(player, key -> new IdentityHashMap<>(4))
                .put(entity, true);
            attempt.invoking = true;
            try {
                original.run();
            } finally {
                attempt.invoking = false;
                payload.publish(false);
            }
        } finally {
            ACTIVE.remove();
        }
    }

    public static boolean enter(Entity entity, EntityPlayer player) {
        if (player instanceof EntityPlayerMP && blocked(entity)) return false;
        var active = ACTIVE.get();
        if (active == null || entity != active.path.entity()) {
            if (!(player instanceof EntityPlayerMP serverPlayer)) return true;
            var previous = TRIED.get(serverPlayer);
            if (previous != null && Boolean.TRUE.equals(previous.get(entity))) return false;
            if (!PortalTravel.trackingPickups(player.dimension)) return true;
            // Keep native local callbacks unchanged. A portal attempt earlier this tick already ran this pair.
            var tried = TRIED.computeIfAbsent(serverPlayer, key -> new IdentityHashMap<>(4));
            return !Boolean.TRUE.equals(tried.putIfAbsent(entity, false));
        }
        if (!active.invoking || active.entered
            || player != active.path.search()
                .player())
            return false;
        active.entered = true;
        return true;
    }

    public static boolean collecting(Entity entity, Entity collector) {
        var active = ACTIVE.get();
        return active != null && active.invoking
            && entity == active.path.entity()
            && collector == active.path.search()
                .player();
    }

    public static boolean veto(Entity entity, EntityPlayer player, Event event) {
        var active = ACTIVE.get();
        if (active == null || entity != active.path.entity()) return false;
        if (event instanceof EntityItemPickupEvent item) {
            if (item.item != entity || item.entityPlayer != player) return true;
        } else if (event instanceof PlayerPickupXpEvent xp) {
            if (xp.orb != entity || xp.entityPlayer != player) return true;
        } else return false;
        return player != active.path.search()
            .player() || event.getResult() == Event.Result.DENY
            || entity instanceof EntityXPOrb && player.xpCooldown != 0
            || !active.authorized(true);
    }

    /**
     * Apply one native-strength acceleration toward the nearest reachable player. A local player already
     * attracts the orb during onUpdate, and a close collision must not trigger a second pickup here.
     */
    public static void attract(MinecraftServer server) {
        if (ORBS.isEmpty()) return;
        boolean checked = false;
        IdentityHashMap<EntityXPOrb, PickupReach> closest = null;
        for (var player : server.getConfigurationManager().playerEntityList) {
            if (!(player.worldObj instanceof WorldServer world)) continue;
            var eye = PortalRay.eye(player);
            var box = AxisAlignedBB.getBoundingBox(
                eye.x() - ORB_RANGE,
                eye.y() - ORB_RANGE,
                eye.z() - ORB_RANGE,
                eye.x() + ORB_RANGE,
                eye.y() + ORB_RANGE,
                eye.z() + ORB_RANGE);
            if (!PortalTravel.pickupNearby(world, box)) continue;
            if (!checked) {
                if (!hasOrbs()) return;
                checked = true;
            }
            for (var hit : PickupReach.find(
                player,
                box,
                eye,
                null,
                null,
                (target, bounds) -> target.getEntitiesWithinAABB(EntityXPOrb.class, bounds))) {
                if (!(hit.entity() instanceof EntityXPOrb orb) || hit.distance() >= ORB_RANGE
                    || PULLED.contains(orb)
                    || hit.world()
                        .getClosestPlayerToEntity(orb, ORB_RANGE) != null)
                    continue;
                if (closest == null) closest = new IdentityHashMap<>(4);
                var previous = closest.get(orb);
                if (previous == null || hit.distance() < previous.distance()) closest.put(orb, hit);
            }
        }
        if (closest == null) return;
        for (var entry : closest.entrySet()) {
            var orb = entry.getKey();
            var hit = entry.getValue();
            if (attempted(
                hit.search()
                    .player(),
                orb) || !hit.current()
                || hit.world()
                    .getClosestPlayerToEntity(orb, ORB_RANGE) != null
                || !PULLED.add(orb)) continue;
            double fraction = 1 - hit.distance() / ORB_RANGE;
            Vec3D pull = hit.face()
                .portal()
                .warp()
                .applyDirection(
                    hit.search()
                        .origin()
                        .sub(hit.projection())
                        .normalized())
                .mul(.1 * fraction * fraction);
            orb.addVelocity(pull.x(), pull.y(), pull.z());
        }
    }
}
