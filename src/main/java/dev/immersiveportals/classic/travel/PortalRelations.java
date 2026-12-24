package dev.immersiveportals.classic.travel;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntityTrackerEntry;
import net.minecraft.entity.item.EntityBoat;
import net.minecraft.entity.item.EntityMinecart;
import net.minecraft.entity.item.EntityXPOrb;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.network.play.server.S1BPacketEntityAttach;
import net.minecraft.world.WorldServer;
import net.minecraftforge.event.entity.EntityJoinWorldEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.world.WorldEvent;

import com.google.common.collect.MapMaker;

import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalChangeEvent;
import dev.immersiveportals.classic.compat.EfrBoats;
import dev.immersiveportals.classic.core.geom.FramelessShape;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;
import dev.immersiveportals.classic.mixins.early.MixinPortalTracker;
import dev.immersiveportals.classic.server.PortalDispense;

public class PortalRelations {

    private static final Map<EntityPlayerMP, List<Attachment>> PENDING_LINKS = new MapMaker().weakKeys()
        .makeMap();
    private static final Map<EntityPlayerMP, Tracking> PENDING_GROUPS = new MapMaker().weakKeys()
        .makeMap();
    private static final Map<Entity, UUID> TRAVEL_SEATS = new MapMaker().weakKeys()
        .makeMap();
    private static final Map<WorldServer, Set<EntityLiving>> LEASHED = new MapMaker().weakKeys()
        .makeMap();
    private static final Map<WorldServer, Map<Entity, List<EntityLiving>>> LEADS = new IdentityHashMap<>();
    private static final Set<Class<?>> WARNED_RIDERS = ConcurrentHashMap.newKeySet();
    private static final boolean NEW_BOATS = EfrBoats.available();
    private static List<Link> crossing = List.of();

    private record Reference(int dimension, int id, UUID uuid) {

        private Reference(Entity entity) {
            this(entity.dimension, entity.getEntityId(), entity.getUniqueID());
        }

        private boolean matches(Entity entity) {
            return entity != null && !entity.isDead
                && entity.dimension == dimension
                && entity.getEntityId() == id
                && uuid.equals(entity.getUniqueID());
        }
    }

    private record Attachment(Reference rider, Reference endpoint, int kind, int started) {}

    private record Tracking(int dimension, List<Reference> order, int started) {}

    public PortalRelations() {}

    public static void reset() {
        PENDING_LINKS.clear();
        PENDING_GROUPS.clear();
        TRAVEL_SEATS.clear();
        LEASHED.clear();
        finish();
    }

    public static void finish() {
        crossing = List.of();
        LEADS.clear();
    }

    public static void leashChanged(EntityLiving mob) {
        if (!(mob.worldObj instanceof WorldServer world)) return;
        var known = LEASHED.get(world);
        if (known != null) {
            if (mob.getLeashedToEntity() == null) known.remove(mob);
            else known.add(mob);
        }
        if (PortalTravel.processing()) LEADS.remove(world);
    }

    /**
     * A modded mob may restore a lead without using the vanilla setter.
     */
    public static void observeLeash(WorldServer world, EntityLiving mob) {
        if (mob.getLeashedToEntity() == null) return;
        var known = LEASHED.get(world);
        if (known != null) known.add(mob);
        if (PortalTravel.processing()) LEADS.remove(world);
    }

    @SubscribeEvent
    public void load(WorldEvent.Load event) {
        if (event.world instanceof WorldServer world) LEASHED.computeIfAbsent(world, PortalRelations::initialLeashes);
    }

    @SubscribeEvent
    public void unload(WorldEvent.Unload event) {
        if (event.world instanceof WorldServer world) LEASHED.remove(world);
    }

    @SubscribeEvent
    public void gateChanged(PortalChangeEvent event) {
        PortalTravel.changed(event.registry, event.previous, event.current);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void joining(EntityJoinWorldEvent event) {
        if (!(event.world instanceof WorldServer world)) return;
        PortalDispense.joined(event.entity);
        if (event.entity instanceof EntityLiving mob) observeLeash(world, mob);
        else if (event.entity instanceof EntityXPOrb orb) PortalPickup.observe(orb);
    }

    public static void forget(EntityPlayerMP player) {
        PENDING_GROUPS.remove(player);
        PENDING_LINKS.remove(player);
    }

    public static void crossing(List<Link> followers) {
        crossing = followers;
    }

    /** Vanilla saves the complete mount in player NBT and then removes it from the world on logout. */
    public static void loggingOut(EntityPlayerMP player) {
        forget(player);
        var vehicle = player.ridingEntity;
        if (vehicle == null) return;
        var passengerSeat = NEW_BOATS && EfrBoats.seat(vehicle) ? vehicle : seat(vehicle);
        boolean sharedBoat = passengerSeat != null && passengerSeat.getUniqueID()
            .equals(TRAVEL_SEATS.get(passengerSeat));
        if (!sharedBoat) {
            boolean transferring = false;
            for (var link : crossing) {
                if (link.entity() == player && link.vehicle() != null
                    && link.vehicle()
                        .getUniqueID()
                        .equals(vehicle.getUniqueID())) {
                    transferring = true;
                    break;
                }
            }
            if (!transferring) return;
        }
        // The channel may be closed. Leave the live hull and other riders in their world without sending S08.
        player.ridingEntity = null;
        if (vehicle.riddenByEntity == player) vehicle.riddenByEntity = null;
    }

    public static void queueTracking(EntityPlayerMP player, WorldServer destination, List<Entity> order) {
        forget(player);
        if (order.isEmpty()) return;
        var ids = new ArrayList<Reference>(order.size());
        for (var member : order) ids.add(new Reference(member));
        PENDING_GROUPS.put(player, new Tracking(destination.provider.dimensionId, ids, player.ticksExisted));
    }

    public static void arrivalMembers(EntityPlayerMP player, Consumer<Entity> include) {
        if (player.ridingEntity != null && player.ridingEntity.worldObj == player.worldObj) {
            var vehicle = carrier(player.ridingEntity);
            if (vehicle != null && present(vehicle)) include.accept(vehicle);
            include.accept(player.ridingEntity);
        }
        var group = PENDING_GROUPS.get(player);
        if (group == null || group.dimension() != player.dimension || player.ticksExisted - group.started() > 100)
            return;
        var world = player.getServerForPlayer();
        for (var id : group.order()) {
            var entity = world.getEntityByID(id.id());
            if (id.matches(entity) && entity.worldObj == world) include.accept(entity);
        }
    }

    /**
     * Forge walks a set of trackers in arbitrary order. A seat ticking before its hull removes itself in
     * Et Futurum, and an attachment sent before its mount is ignored. Let the usual tracker emit each
     * spawn once, in the same parent-first order as the server joins, when its chunk is actually watched.
     */
    public static void startGroupTracking(EntityPlayerMP player) {
        if (PENDING_GROUPS.isEmpty()) return;
        var group = PENDING_GROUPS.get(player);
        if (group == null) return;
        var world = player.getServerForPlayer();
        if (player.dimension != group.dimension() || player.ticksExisted - group.started() > 100
            || !(world.getEntityTracker() instanceof MixinPortalTracker access)) {
            PENDING_GROUPS.remove(player);
            return;
        }
        var entries = access.ipclassic$trackedEntities();
        for (var id : group.order()) {
            if (!(entries.lookup(id.id()) instanceof EntityTrackerEntry entry) || !id.matches(entry.myEntity)
                || entry.trackingPlayers.contains(player)) continue;
            var entity = entry.myEntity;
            if (!world.getPlayerManager()
                .isPlayerWatchingChunk(player, entity.chunkCoordX, entity.chunkCoordZ)) return;
            entry.tryStartWachingThis(player);
        }
        PENDING_GROUPS.remove(player);
    }

    private static boolean watches(EntityPlayerMP player, Entity entity) {
        if (entity.isDead || player.worldObj != entity.worldObj) return false;
        if (player == entity) return true;
        var tracker = player.getServerForPlayer()
            .getEntityTracker();
        if (tracker instanceof MixinPortalTracker access) {
            return access.ipclassic$trackedEntities()
                .lookup(entity.getEntityId()) instanceof EntityTrackerEntry entry && entry.myEntity == entity
                && entry.trackingPlayers.contains(player);
        }
        return tracker.getTrackingPlayers(entity)
            .contains(player);
    }

    public static void markSeats(List<Link> followers) {
        if (!NEW_BOATS) return;
        for (var link : followers) {
            var entity = link.entity();
            if (EfrBoats.seat(entity)) TRAVEL_SEATS.put(entity, entity.getUniqueID());
        }
    }

    /** A client seat removes itself on its first tick without the hull, even across a chunk boundary. */
    public static boolean deferSeat(EntityPlayerMP player, EntityTrackerEntry entry) {
        var passengerSeat = entry.myEntity;
        if (!NEW_BOATS || !EfrBoats.seat(passengerSeat)
            || entry.trackingPlayers.contains(player)
            || !passengerSeat.getUniqueID()
                .equals(TRAVEL_SEATS.get(passengerSeat)))
            return false;
        var hull = EfrBoats.hull(passengerSeat);
        return hull == null || hull.worldObj != passengerSeat.worldObj
            || seat(hull) != passengerSeat
            || !watches(player, hull);
    }

    private static void trackSeat(EntityPlayerMP player, WorldServer world, Entity hull) {
        var passengerSeat = seat(hull);
        if (passengerSeat == null || passengerSeat.isDead
            || passengerSeat.worldObj != world
            || !passengerSeat.getUniqueID()
                .equals(TRAVEL_SEATS.get(passengerSeat))
            || !(world.getEntityTracker() instanceof MixinPortalTracker access)) return;
        var entry = access.ipclassic$trackedEntities()
            .lookup(passengerSeat.getEntityId());
        if (entry instanceof EntityTrackerEntry tracker && tracker.myEntity == passengerSeat
            && !tracker.trackingPlayers.contains(player)) tracker.tryStartWachingThis(player);
    }

    private static Entity endpoint(Entity entity, int kind) {
        if (kind == 0) return entity.ridingEntity;
        return entity instanceof EntityLiving mob ? mob.getLeashedToEntity() : null;
    }

    private static void delay(EntityPlayerMP viewer, Entity entity, Entity endpoint, int kind) {
        if (viewer.worldObj != endpoint.worldObj || endpoint.isDead || viewer.worldObj != entity.worldObj) return;
        var pending = PENDING_LINKS.computeIfAbsent(viewer, ignored -> new ArrayList<>());
        pending.removeIf(
            link -> link.kind() == kind && link.rider()
                .matches(entity));
        pending.add(new Attachment(new Reference(entity), new Reference(endpoint), kind, viewer.ticksExisted));
    }

    /** The local rider receives its native mount packet before it necessarily knows the vehicle. */
    public static void syncMount(EntityPlayerMP player) {
        var vehicle = player.ridingEntity;
        if (vehicle != null && !watches(player, vehicle)) delay(player, player, vehicle, 0);
    }

    private static void sendLink(EntityPlayerMP player, Entity entity, Entity endpoint, int kind) {
        if (watches(player, endpoint)) {
            player.playerNetServerHandler.sendPacket(new S1BPacketEntityAttach(kind, entity, endpoint));
        } else delay(player, entity, endpoint, kind);
    }

    private static void publishMount(Entity rider, Entity vehicle) {
        if (rider.ridingEntity != vehicle || vehicle.riddenByEntity != rider
            || !(rider.worldObj instanceof WorldServer world)) return;
        for (var watcher : world.getEntityTracker()
            .getTrackingPlayers(rider)) {
            if (watcher instanceof EntityPlayerMP player && player.worldObj == world && player != rider)
                sendLink(player, rider, vehicle, 0);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void death(LivingDeathEvent event) {
        if (event.entityLiving instanceof EntityPlayerMP player) {
            PortalPearls.invalidate(player);
            forget(player);
        }
    }

    @SubscribeEvent
    public void startTracking(PlayerEvent.StartTracking event) {
        if (!(event.entityPlayer instanceof EntityPlayerMP player) || event.target.isDead
            || event.target.worldObj != player.worldObj
            || !(player.worldObj instanceof WorldServer world)) return;
        EntityArrivalMessage.startTracking(player, event.target);
        if (newBoat(event.target)) trackSeat(player, world, event.target);
        var pending = PENDING_LINKS.get(player);
        if (pending != null) {
            List<Attachment> ready = null;
            for (var iterator = pending.iterator(); iterator.hasNext();) {
                var link = iterator.next();
                if (link.rider()
                    .dimension() != player.dimension || player.ticksExisted - link.started() > 100) {
                    iterator.remove();
                    continue;
                }
                if (!link.endpoint()
                    .matches(event.target)) continue;
                iterator.remove();
                if (ready == null) ready = new ArrayList<>();
                ready.add(link);
            }
            if (pending.isEmpty()) PENDING_LINKS.remove(player);
            if (ready != null) for (var link : ready) {
                var rider = link.rider()
                    .matches(player) ? player
                        : world.getEntityByID(
                            link.rider()
                                .id());
                if (link.rider()
                    .matches(rider) && endpoint(rider, link.kind()) == event.target
                    && watches(player, rider)
                    && watches(player, event.target))
                    player.playerNetServerHandler
                        .sendPacket(new S1BPacketEntityAttach(link.kind(), rider, event.target));
            }
        }
        // Vanilla sends attachment packets along with the rider. Save only links whose other end has no spawn yet.
        for (int kind = 0; kind <= 1; kind++) {
            var other = endpoint(event.target, kind);
            if (other != null && !watches(player, other)) delay(player, event.target, other, kind);
        }
    }

    public record Link(Entity entity, Entity vehicle, Entity holder) {}

    public interface LeashState {

        public void ipclassic$resolveLeash();
    }

    /**
     * Verifies that every entity in the riding/leash group is still the exact same live instance,
     * avoiding false matches when a callback replaces an entity using the same numeric ID.
     */
    public static boolean unchanged(WorldServer world, Entity root, List<Link> expected) {
        var current = followers(world, root);
        if (current == null || current.size() != expected.size()) return false;
        for (int i = 0; i < current.size(); i++) {
            var before = expected.get(i);
            var after = current.get(i);
            if (before.entity() != after.entity() || before.vehicle() != after.vehicle()
                || before.holder() != after.holder()) return false;
        }
        return true;
    }

    public static boolean independent(Entity entity) {
        return entity.ridingEntity == null && !(NEW_BOATS && EfrBoats.seat(entity))
            && !(entity instanceof EntityLiving mob && (mob.getLeashed() || mob.getLeashedToEntity() != null));
    }

    /**
     * Only a visible, reciprocal pair of unleashed mobs may share a movement sample.
     */
    public static EntityLiving motionPassenger(Entity entity) {
        if (!(entity instanceof EntityLiving mount) || !(mount.riddenByEntity instanceof EntityLiving rider)
            || rider == mount
            || mount.ridingEntity != null
            || rider.ridingEntity != mount
            || rider.riddenByEntity != null
            || mount.worldObj == null
            || mount.worldObj != rider.worldObj
            || mount.dimension != rider.dimension
            || mount.isDead
            || rider.isDead
            || mount.deathTime > 0
            || rider.deathTime > 0) return null;
        double x = rider.posX - mount.posX, y = rider.posY - mount.posY, z = rider.posZ - mount.posZ;
        if (!(x * x + y * y + z * z <= 16)) return null;
        if (mount.worldObj instanceof WorldServer world
            && (world.getEntityByID(mount.getEntityId()) != mount || world.getEntityByID(rider.getEntityId()) != rider))
            return null;
        try {
            if (!independent(mount) || rider.getLeashed()
                || rider.getLeashedToEntity() != null
                || !mount.isEntityAlive()
                || !rider.isEntityAlive()
                || mount.isInvisible()
                || rider.isInvisible()) return null;
        } catch (RuntimeException | LinkageError incompatible) {
            if (WARNED_RIDERS.add(rider.getClass())) ImmersivePortals.LOG.warn(
                "Unable to share portal movement for {} riding {}",
                rider.getClass(),
                mount.getClass(),
                incompatible);
            return null;
        }
        return rider;
    }

    public static boolean newBoat(Entity entity) {
        return NEW_BOATS && EfrBoats.boat(entity);
    }

    private static Entity carrier(Entity vehicle) {
        return NEW_BOATS && EfrBoats.seat(vehicle) ? EfrBoats.hull(vehicle) : vehicle;
    }

    /**
     * A pending mount acknowledgement can restore the player's pre-mount position after the vehicle tick.
     */
    public static void positionRiders(List<Link> followers) {
        for (var link : followers) {
            if (link.vehicle() == null || !(link.entity() instanceof EntityPlayerMP player)) continue;
            var vehicle = carrier(link.vehicle());
            // Et Futurum applies steering on every passenger update. Avoid turning a seated player twice.
            if (newBoat(vehicle) && vehicle.boundingBox.intersectsWith(player.boundingBox)) continue;
            link.vehicle()
                .updateRiderPosition();
        }
    }

    /**
     * The vanilla sitting pose lowers the player's feet by half a block into a boat or cart.
     */
    public static double seatDepth(Entity entity) {
        if (!(entity instanceof EntityPlayerMP) || entity.ridingEntity == null) return 0;
        var vehicle = carrier(entity.ridingEntity);
        if (!(vehicle instanceof EntityMinecart || vehicle instanceof EntityBoat || newBoat(vehicle))) return 0;
        double below = vehicle.boundingBox.minY - entity.boundingBox.minY;
        return Math.max(0, Math.min(below, -entity.getYOffset()));
    }

    private static Entity seat(Entity entity) {
        return NEW_BOATS ? EfrBoats.passengerSeat(entity) : null;
    }

    private static Set<EntityLiving> initialLeashes(WorldServer world) {
        var known = Collections.newSetFromMap(
            new MapMaker().weakKeys()
                .<EntityLiving, Boolean>makeMap());
        for (var candidate : world.loadedEntityList) {
            if (candidate instanceof EntityLiving mob && !mob.isDead && mob.getLeashedToEntity() != null)
                known.add(mob);
            else if (candidate instanceof EntityXPOrb orb) PortalPickup.observe(orb);
        }
        return known;
    }

    /*
     * Consult the leash index during movement and order followers only during the crossing pass.
     */
    protected static boolean holdsLead(Entity holder) {
        if (!(holder.worldObj instanceof WorldServer world)) return false;
        if (PortalTravel.processing()) return leads(world).containsKey(holder);
        var candidates = LEASHED.get(world);
        if (candidates == null || candidates.isEmpty()) return false;
        for (var mob : candidates) {
            if (!mob.isDead && mob.worldObj == world
                && mob.getLeashedToEntity() == holder
                && world.getEntityByID(mob.getEntityId()) == mob) return true;
        }
        return false;
    }

    /**
     * Keep weak candidates across ticks and resolve holders from live instances once per crossing pass.
     */
    private static Map<Entity, List<EntityLiving>> leads(WorldServer world) {
        boolean processing = PortalTravel.processing();
        if (processing) {
            var known = LEADS.get(world);
            if (known != null) return known;
        }
        var candidates = LEASHED.computeIfAbsent(world, PortalRelations::initialLeashes);
        if (candidates.isEmpty()) {
            if (processing) LEADS.put(world, Map.of());
            return Map.of();
        }
        var leads = new IdentityHashMap<Entity, List<EntityLiving>>(candidates.size());
        for (var mob : candidates) {
            if (mob.isDead || mob.worldObj != world || world.getEntityByID(mob.getEntityId()) != mob) continue;
            var holder = mob.getLeashedToEntity();
            if (holder != null) leads.computeIfAbsent(holder, ignored -> new ArrayList<>())
                .add(mob);
        }
        for (var group : leads.values()) {
            if (group.size() > 1) group.sort(Comparator.comparingInt(Entity::getEntityId));
        }
        if (processing) LEADS.put(world, leads);
        return leads;
    }

    /**
     * Collects all passengers and leashed followers attached to {@code root},
     * returning {@code null} if any part of the group cannot be resolved.
     */
    public static List<Link> followers(WorldServer world, Entity root) {
        if (!independent(root)) return null;
        var leads = leads(world);
        if (root.riddenByEntity == null && !leads.containsKey(root) && seat(root) == null) return List.of();
        var seen = Collections.newSetFromMap(new IdentityHashMap<Entity, Boolean>(4));
        seen.add(root);
        var result = new ArrayList<Link>(4);
        for (int i = -1; i < result.size(); i++) {
            var leader = i < 0 ? root
                : result.get(i)
                    .entity();
            var rider = leader.riddenByEntity;
            if (rider != null && rider.ridingEntity != leader) return null;
            if (rider != null) append(result, seen, rider);
            var passengerSeat = seat(leader);
            if (passengerSeat != null) {
                if (EfrBoats.hull(passengerSeat) != leader) return null;
                append(result, seen, passengerSeat);
            }
            for (var mob : leads.getOrDefault(leader, List.of())) {
                if (!mob.isDead && mob.getLeashedToEntity() == leader) append(result, seen, mob);
            }
        }
        for (var link : result) {
            var entity = link.entity();
            if (entity.worldObj != world
                || entity instanceof EntityLiving mob && mob.getLeashed() != (link.holder() != null)
                || link.vehicle() != null && (link.vehicle().riddenByEntity != entity || !seen.contains(link.vehicle()))
                || link.holder() != null && !seen.contains(link.holder())) return null;
        }
        // A held mob can also ride another member of the herd. Its holder and its vehicle must both arrive first.
        seen.clear();
        seen.add(root);
        int ready = 0;
        for (var link : result) {
            if (!parentsReady(link, seen)) break;
            seen.add(link.entity());
            ready++;
        }
        if (ready == result.size()) return result;
        var ordered = new ArrayList<Link>(result.size());
        for (int i = 0; i < ready; i++) ordered.add(result.get(i));
        while (ordered.size() < result.size()) {
            int before = ordered.size();
            for (var link : result) {
                var entity = link.entity();
                if (seen.contains(entity) || !parentsReady(link, seen)) continue;
                ordered.add(link);
                seen.add(entity);
            }
            if (ordered.size() == before) return null;
        }
        return ordered;
    }

    private static boolean parentsReady(Link link, Set<Entity> seen) {
        return (link.vehicle() == null || seen.contains(link.vehicle()))
            && (link.holder() == null || seen.contains(link.holder()))
            && (!NEW_BOATS || !EfrBoats.seat(link.entity()) || seen.contains(EfrBoats.hull(link.entity())));
    }

    private static void append(List<Link> result, Set<Entity> seen, Entity entity) {
        if (seen.add(entity)) {
            var holder = entity instanceof EntityLiving mob ? mob.getLeashedToEntity() : null;
            result.add(new Link(entity, entity.ridingEntity, holder));
        }
    }

    public static boolean upright(PortalSnapshot portal) {
        return !portal.hasFlag(PortalFlags.PLAYER_SPECIFIC) && portal.warp()
            .applyDirection(Vec3D.UNIT_Y)
            .approxEquals(Vec3D.UNIT_Y, 1.0e-6);
    }

    public static boolean attach(List<Link> followers, Map<Entity, Entity> copies) {
        for (var link : followers) {
            var copy = copies.get(link.entity());
            if (copy == null) continue;
            if (NEW_BOATS && EfrBoats.seat(copy)) {
                var hull = copies.get(EfrBoats.hull(link.entity()));
                if (!newBoat(hull)) return false;
                EfrBoats.attach(hull, copy);
                TRAVEL_SEATS.put(copy, copy.getUniqueID());
            }
            var vehicle = copies.get(link.vehicle());
            if (vehicle != null) copy.mountEntity(vehicle);
            // The group owns this lead. Do not let the next update overwrite a join callback's new holder.
            if (link.holder() != null && copy instanceof LeashState leash) leash.ipclassic$resolveLeash();
            var holder = copies.get(link.holder());
            if (holder != null) {
                if (!(copy instanceof EntityLiving mob)) return false;
                mob.setLeashedToEntity(holder, false);
            }
        }
        return connected(followers, copies);
    }

    public static boolean connected(List<Link> followers, Map<Entity, Entity> copies) {
        for (var entry : copies.entrySet()) {
            var original = entry.getKey();
            var copy = entry.getValue();
            if (copy.ridingEntity != copies.get(original.ridingEntity)
                || copy.riddenByEntity != copies.get(original.riddenByEntity)
                || seat(copy) != copies.get(seat(original))
                || NEW_BOATS && EfrBoats.hull(copy) != copies.get(EfrBoats.hull(original))) return false;
            // A player remains in the source world until every cancellable join has succeeded.
            if (original instanceof EntityLiving before && copy instanceof EntityLiving after
                && (before.getLeashed() != after.getLeashed()
                    || after.getLeashedToEntity() != copies.get(before.getLeashedToEntity())))
                return false;
        }
        for (var link : followers) {
            var copy = copies.get(link.entity());
            if (copy == null) continue;
            if (copy instanceof EntityLiving mob && (mob.getLeashed() != (link.holder() != null)
                || mob.getLeashedToEntity() != copies.get(link.holder()))) return false;
        }
        return true;
    }

    public static boolean present(Entity entity) {
        if (entity == null || entity.isDead
            || !(entity.worldObj instanceof WorldServer world)
            || entity.dimension != world.provider.dimensionId
            || world.getEntityByID(entity.getEntityId()) != entity) return false;
        return !(entity instanceof EntityPlayerMP player)
            || player.playerNetServerHandler != null && player.playerNetServerHandler.playerEntity == player
                && player.playerNetServerHandler.netManager != null
                && player.playerNetServerHandler.netManager.isChannelOpen();
    }

    /** Verify the upcoming passenger after earlier players' dimension-change callbacks. */
    public static boolean ready(EntityPlayerMP player, List<Link> followers, Map<Entity, Entity> copies,
        WorldServer destination) {
        for (var link : followers) {
            if (link.entity() != player) continue;
            var vehicle = link.vehicle();
            if (vehicle == null) return player.ridingEntity == null;
            var target = copies.getOrDefault(vehicle, vehicle);
            if (!present(target) || target.worldObj != destination || target.riddenByEntity != null) return false;
            if (NEW_BOATS && EfrBoats.seat(vehicle)) {
                var original = EfrBoats.hull(vehicle);
                var hull = copies.get(original);
                if (!present(hull) || hull.worldObj != destination
                    || seat(original) != vehicle
                    || seat(hull) != target
                    || EfrBoats.hull(target) != hull) return false;
            }
            if (target == vehicle) return player.ridingEntity == null;
            return present(vehicle) && vehicle.worldObj == player.worldObj
                && player.ridingEntity == vehicle
                && vehicle.riddenByEntity == player;
        }
        return player.ridingEntity == null;
    }

    /** Keep vanilla dismount positioning out of the interval between the two worlds. */
    public static void detach(Entity entity) {
        var vehicle = entity.ridingEntity;
        if (vehicle != null) {
            if (vehicle.riddenByEntity == entity) vehicle.riddenByEntity = null;
            entity.ridingEntity = null;
        }
        var passenger = entity.riddenByEntity;
        if (passenger != null) {
            if (passenger.ridingEntity == entity) passenger.ridingEntity = null;
            entity.riddenByEntity = null;
        }
    }

    private static void mount(Entity rider, Entity vehicle) {
        if (!present(rider) || !present(vehicle)
            || rider.worldObj != vehicle.worldObj
            || rider.ridingEntity != null
            || vehicle.riddenByEntity != null) return;
        try {
            rider.mountEntity(vehicle);
            if (rider instanceof EntityPlayerMP player) syncMount(player);
            publishMount(rider, vehicle);
        } catch (RuntimeException | LinkageError failure) {
            // The respawn packet is already in flight. A modded mount must not interrupt native placement.
            ImmersivePortals.LOG.warn("Could not restore portal passenger {}", rider.getUniqueID(), failure);
        } finally {
            if (rider.ridingEntity == vehicle && vehicle.riddenByEntity != rider) rider.ridingEntity = null;
            if (vehicle.riddenByEntity == rider && rider.ridingEntity != vehicle) vehicle.riddenByEntity = null;
        }
    }

    public static void restore(EntityPlayerMP player, List<Link> followers, Map<Entity, Entity> copies) {
        if (!present(player)) return;
        for (var link : followers) {
            if (link.entity() == player && link.vehicle() != null) {
                mount(player, copies.getOrDefault(link.vehicle(), link.vehicle()));
            } else if (link.vehicle() == player) {
                mount(copies.getOrDefault(link.entity(), link.entity()), player);
            }
            if (link.holder() == player && copies.get(link.entity()) instanceof EntityLiving mob
                && present(mob)
                && mob.worldObj == player.worldObj
                && mob.getLeashed()
                && mob.getLeashedToEntity() == null) {
                try {
                    mob.setLeashedToEntity(player, true);
                    if (mob.getLeashedToEntity() == player && mob.worldObj instanceof WorldServer world) {
                        for (var viewer : world.getEntityTracker()
                            .getTrackingPlayers(mob)) {
                            if (viewer instanceof EntityPlayerMP watcher && !watches(watcher, player))
                                delay(watcher, mob, player, 1);
                        }
                    }
                } catch (RuntimeException | LinkageError failure) {
                    ImmersivePortals.LOG.warn("Could not restore a lead for {}", mob.getUniqueID(), failure);
                }
            }
        }
    }

    /** A player who did not make the irreversible respawn must not stay on a retiring hull. */
    private static void dismount(EntityPlayerMP player, Entity vehicle) {
        if (player.ridingEntity != vehicle) {
            if (vehicle.riddenByEntity == player) vehicle.riddenByEntity = null;
            return;
        }
        try {
            if (present(player)) {
                if (player.worldObj == vehicle.worldObj && vehicle.riddenByEntity == player) player.mountEntity(null);
                else {
                    // A listener replaced this rider. Vanilla dismount would also clear the replacement's seat.
                    player.ridingEntity = null;
                    player.playerNetServerHandler.sendPacket(new S1BPacketEntityAttach(0, player, null));
                }
            }
        } catch (RuntimeException | LinkageError failure) {
            ImmersivePortals.LOG.warn("Could not dismount portal passenger {}", player.getUniqueID(), failure);
        } finally {
            if (player.ridingEntity == vehicle) player.ridingEntity = null;
            if (vehicle.riddenByEntity == player) vehicle.riddenByEntity = null;
            forget(player);
        }
    }

    public static void settlePlayers(List<Link> followers, Map<Entity, Entity> copies, WorldServer destination) {
        for (var link : followers) {
            if (link.entity() instanceof EntityPlayerMP player && link.vehicle() != null) {
                var old = link.vehicle();
                var moved = copies.getOrDefault(old, old);
                if (old != moved) dismount(player, old);
                if (player.worldObj != moved.worldObj || !present(player)
                    || !present(moved)
                    || (player.ridingEntity == moved) != (moved.riddenByEntity == player)) dismount(player, moved);
            }
            if (link.vehicle() instanceof EntityPlayerMP vehicle) {
                var rider = copies.getOrDefault(link.entity(), link.entity());
                if (!present(vehicle) || !present(rider)
                    || rider.worldObj != vehicle.worldObj
                    || (rider.ridingEntity == vehicle) != (vehicle.riddenByEntity == rider)) {
                    if (rider.ridingEntity == vehicle) rider.ridingEntity = null;
                    if (vehicle.riddenByEntity == rider) vehicle.riddenByEntity = null;
                }
            }
            if (!(link.holder() instanceof EntityPlayerMP holder)
                || !(copies.getOrDefault(link.entity(), link.entity()) instanceof EntityLiving mob)
                || mob.worldObj != destination
                || !present(mob)
                || !mob.getLeashed()
                || mob.getLeashedToEntity() != null && mob.getLeashedToEntity() != holder) continue;
            if (mob == link.entity() && mob.getLeashedToEntity() != holder) continue;
            // A callback may already have dropped the original lead. Only one side can release it.
            boolean drop = link.entity() instanceof EntityLiving original && original.getLeashedToEntity() == holder;
            if (drop && mob.getLeashedToEntity() == holder && holder.worldObj == destination && present(holder))
                continue;
            try {
                mob.clearLeashed(true, drop);
            } catch (RuntimeException | LinkageError failure) {
                ImmersivePortals.LOG.warn("Could not release a transferred lead for {}", mob.getUniqueID(), failure);
            }
        }
    }

    public static void retire(Entity entity) {
        if (entity.riddenByEntity instanceof EntityPlayerMP passenger) dismount(passenger, entity);
        detach(entity);
        // setDead/removeEntity can empty inventories, break seats and drop the transferred lead a second time.
        entity.isDead = true;
        if (entity instanceof EntityLiving mob && mob.getLeashed()) {
            try {
                mob.clearLeashed(false, false);
            } catch (RuntimeException | LinkageError failure) {
                ImmersivePortals.LOG.warn("Could not detach a retired lead for {}", mob.getUniqueID(), failure);
            }
        }
    }

    public static boolean spawn(WorldServer world, Entity copy) {
        // Vanilla ignores cancellation for forceSpawn entities. Every companion needs a cancellable join.
        boolean force = copy.forceSpawn;
        copy.forceSpawn = false;
        try {
            return world.spawnEntityInWorld(copy);
        } finally {
            copy.forceSpawn = force;
        }
    }

    public static Entity vehicle(Link link) {
        return link.vehicle() != null ? carrier(link.vehicle())
            : NEW_BOATS && EfrBoats.seat(link.entity()) ? EfrBoats.hull(link.entity()) : null;
    }

    public static PortalMotion follow(PortalSnapshot portal, Map<Entity, PortalMotion> placed, Link link) {
        var entity = link.entity();
        var vehicle = vehicle(link);
        var leader = vehicle != null ? vehicle : link.holder();
        var parent = placed.get(leader);
        if (parent == null) return null;
        var arrival = follow(portal, parent, leader, entity);
        if (arrival != null && vehicle != null && link.holder() != null) {
            // A second constraint must not pull a tether taut or break it during the next entity update.
            var holder = placed.get(link.holder());
            if (holder == null || Math.abs(
                holder.position()
                    .distanceTo(arrival.position())
                    - link.holder()
                        .getDistanceToEntity(entity))
                > 1e-5) return null;
        }
        return arrival;
    }

    /**
     * Computes a follower's arrival transform from the group root's arrival so exit
     * clearance is applied once and leashed mobs do not collapse onto their holder.
     */
    public static PortalMotion follow(PortalSnapshot portal, PortalMotion rootArrival, Entity root, Entity entity) {
        var velocity = new Vec3D(entity.motionX, entity.motionY, entity.motionZ);
        var eye = new Vec3D(entity.posX, entity.posY + entity.getEyeHeight(), entity.posZ);
        if (!velocity.isFinite() || !eye.isFinite()
            || !portal.projectsInside(eye)
            || !Float.isFinite(entity.rotationYaw)
            || !Float.isFinite(entity.rotationPitch)) return null;
        if (portal.shape() instanceof FramelessShape shape && shape.mounted()
            && !PortalContact.fitsEntry(
                entity,
                portal,
                new Vec3D(entity.posX, entity.posY + entity.height * .5 - entity.yOffset, entity.posZ)))
            return null;
        // Vanilla seats and leash lengths remain in blocks, even when the opening changes scale.
        var offset = new Vec3D(entity.posX - root.posX, entity.posY - root.posY, entity.posZ - root.posZ);
        boolean vertical = upright(portal);
        if (!vertical && (entity.ridingEntity != null || NEW_BOATS && EfrBoats.seat(entity))) {
            // Vanilla vehicles remain upright after a pitched or inverted crossing. Seats turn with the hull yaw.
            double turn = Math.toRadians(rootArrival.yaw() - root.rotationYaw);
            double cos = Math.cos(turn), sin = Math.sin(turn);
            offset = new Vec3D(offset.x() * cos - offset.z() * sin, offset.y(), offset.x() * sin + offset.z() * cos);
        } else offset = portal.warp()
            .applyDirection(offset);
        var position = rootArrival.position()
            .add(offset);
        // A mounted destination checks the final upright silhouette after the whole group clears the backing.
        if (!(portal.shape() instanceof FramelessShape shape && shape.exitMounted())
            && (!vertical || portal.curved()
                || Math.abs(
                    portal.warp()
                        .scale() - 1)
                    > 1.0e-6)
            && !portal.projectsInside(
                portal.warp()
                    .inverse()
                    .applyPoint(position.add(0, entity.getEyeHeight(), 0))))
            return null;
        return PortalMotion.follow(entity, portal, eye, velocity, position);
    }
}
