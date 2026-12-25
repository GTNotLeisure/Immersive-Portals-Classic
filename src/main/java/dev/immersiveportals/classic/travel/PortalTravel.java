package dev.immersiveportals.classic.travel;

import static dev.immersiveportals.classic.travel.EntityArrivalMessage.MOTION_RANGE;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityCreature;
import net.minecraft.entity.EntityHanging;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.item.EntityEnderPearl;
import net.minecraft.entity.item.EntityFallingBlock;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.item.EntityMinecart;
import net.minecraft.entity.item.EntityXPOrb;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.entity.projectile.EntityEgg;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.MathHelper;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.FakePlayer;

import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.api.PortalGroup;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.api.PortalStats;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.compat.CollectibleItems;
import dev.immersiveportals.classic.compat.EfrBoats;
import dev.immersiveportals.classic.compat.GtnlPortals.NativePortal;
import dev.immersiveportals.classic.compat.LivePortalLinks;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.geom.FramelessShape;
import dev.immersiveportals.classic.core.math.Box3D;
import dev.immersiveportals.classic.core.math.Frame3D;
import dev.immersiveportals.classic.core.math.Plane3D;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.plan.LoadPlan;
import dev.immersiveportals.classic.core.portal.GroupRole;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;
import dev.immersiveportals.classic.core.portal.Traversal;
import dev.immersiveportals.classic.server.PortalDispense.Launch;
import dev.immersiveportals.classic.server.PortalMenuTravel;
import dev.immersiveportals.classic.server.PortalStreaming;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

public class PortalTravel {

    public interface PlayerMoves {

        public PlayerPath ipclassic$acceptedMoves(int tick);

        public boolean ipclassic$awaitingPortal();
    }

    private static final int COOLDOWN_TICKS = 2;
    private static final double MAX_STEP = 32;
    private static final int FLOOR_GUARD_TICKS = 3;
    private static final Map<UUID, ArrayDeque<LastCrossing>> LAST_CROSSING = new HashMap<>();
    private static final Map<UUID, Sample> PLAYER_EYES = new HashMap<>();
    private static final int CACHED_MOVEMENTS = 1024;
    private static final List<Movement> MOVEMENTS = new ArrayList<>();
    private static final Map<EntityFallingBlock, Movement> FALLING = new IdentityHashMap<>();
    private static final Map<Entity, Movement> VISIBLE_STEPS = new IdentityHashMap<>(4);
    private static final Attempts PENDING = new Attempts();
    private static final PortalApproach APPROACH = new PortalApproach();
    private static int movementCount;
    private static final Attempts PROJECTILES = new Attempts();
    private static final Int2ObjectOpenHashMap<Long2ObjectOpenHashMap<Surface>> SURFACES = new Int2ObjectOpenHashMap<>();
    private static final Int2ObjectOpenHashMap<Long2ObjectOpenHashMap<Surface>> EXIT_VIEWS = new Int2ObjectOpenHashMap<>();
    private static final IntOpenHashSet PICKUP_WORLDS = new IntOpenHashSet();
    private static Map<PortalGroup, Long> opened = new IdentityHashMap<>();
    private static PortalRegistry indexedRegistry;
    private static long indexedRevision = -1;
    private static int motionRound = 1;
    private static boolean committing;
    private static volatile Thread serverThread;

    private record Sample(int entityId, int dimension, int tick, Vec3D eye, double motionX, double motionY,
        double motionZ) {}

    private record Attempt(PortalFace face, PortalContact contact, Vec3D eye, Vec3D motion, Vec3D start, Launch launch,
        long openedAt, boolean centered, List<Vec3D> following) {

        private Attempt(PortalFace face, PortalContact contact, Vec3D eye, Vec3D motion, Vec3D start, Launch launch) {
            this(
                face,
                contact,
                eye,
                motion,
                start,
                launch,
                opened.getOrDefault(face.group(), Long.MAX_VALUE),
                false,
                List.of());
        }

        private Attempt(PortalFace face, PortalContact contact, Vec3D eye, Vec3D motion, Vec3D start) {
            this(face, contact, eye, motion, start, null);
        }

        private boolean current(PortalRegistry registry) {
            var group = face.group();
            return registry.find(group.id()) == group && registry.revision(group.id()) == openedAt;
        }

        private Attempt finish(PlayerPath path, int index, Vec3D end) {
            List<Vec3D> steps = !contact.boundary() && contact.anchor()
                .equals(eye) ? path.following(
                    index,
                    face.portal()
                        .warp())
                    : List.of();
            return new Attempt(face, contact, end, motion, start, launch, openedAt, centered, steps);
        }
    }

    private static class Attempts {

        private final List<Entity> order = new ArrayList<>();
        private final Map<Entity, Attempt> entries = new IdentityHashMap<>(4);

        private Attempt get(Entity entity) {
            return entries.get(entity);
        }

        private void put(Entity entity, Attempt attempt) {
            if (entries.put(entity, attempt) == null) order.add(entity);
        }

        private void clear() {
            if (order.isEmpty()) return;
            order.clear();
            entries.clear();
        }
    }

    private record Arrival(Entity entity, Vec3D eye, PortalMotion motion, Vec3D exit, Vec3D clearanceStart,
        Vec3D recoveryStart, Plane3D exitPlane, boolean sharedWall, UUID uuid, int id, NetHandlerPlayServer connection,
        List<Vec3D> turns) {

        private Arrival(Entity entity, Vec3D eye, PortalMotion motion, Vec3D delta, Plane3D exitPlane,
            boolean sharedWall) {
            this(
                entity,
                eye,
                motion,
                motion.position()
                    .sub(delta),
                null,
                null,
                exitPlane,
                sharedWall,
                entity.getUniqueID(),
                entity.getEntityId(),
                entity instanceof EntityPlayerMP player ? player.playerNetServerHandler : null,
                List.of());
        }

        private Arrival limited(PortalSweep sweep) {
            var limited = sweep.limit(motion);
            return limited == motion ? this
                : new Arrival(
                    entity,
                    eye,
                    limited,
                    exit,
                    clearanceStart,
                    recoveryStart,
                    exitPlane,
                    sharedWall,
                    uuid,
                    id,
                    connection,
                    turns);
        }

        private Arrival shifted(Vec3D offset, Vec3D clearanceStart, Vec3D recoveryStart) {
            return new Arrival(
                entity,
                eye,
                motion.stopped(
                    motion.position()
                        .add(offset),
                    0),
                exit.add(offset),
                clearanceStart,
                recoveryStart,
                exitPlane,
                sharedWall,
                uuid,
                id,
                connection,
                turns);
        }

        /*
         * Preserve the accepted bends beyond the first crossing without cutting across their inside corners.
         */
        private Arrival follow(WorldServer destination, PortalRegistry registry, List<Vec3D> steps) {
            var bends = new ArrayList<Vec3D>(steps.size());
            var current = motion;
            double remaining = MAX_STEP - exit.distanceTo(current.position());
            for (var accepted : steps) {
                if (!(remaining > 0)) break;
                var step = PortalMotion.limit(accepted, remaining);
                var start = current.position();
                var end = start.add(step);
                if (exitPlane.signedDistance(end.add(0, entity.getEyeHeight(), 0)) <= 0) break;
                var sweep = new PortalSweep(destination, step, sharedWall ? exitPlane : null);
                sweep.trace(entity, start, Map.of());
                sweep.entrances(registry, entity, start);
                if (!sweep.safe()) break;
                var proposed = current.stopped(end, 0);
                bends.add(start);
                current = sweep.limit(proposed);
                if (current != proposed || step != accepted) break;
                remaining -= step.length();
            }
            return bends.isEmpty() ? this
                : new Arrival(
                    entity,
                    eye,
                    current,
                    exit,
                    clearanceStart,
                    recoveryStart,
                    exitPlane,
                    sharedWall,
                    uuid,
                    id,
                    connection,
                    bends);
        }

        private boolean safe(Entity mover, WorldServer world, PortalSnapshot portal, PortalMotion proposed,
            Map<Entity, Entity> companions) {
            return safeExit(mover, world, portal, proposed, exit, exitPlane, companions, sharedWall, turns)
                && (clearanceStart == null
                    || PortalSweep.clear(mover, world, clearanceStart, exit, companions, true, exitPlane))
                && (recoveryStart == null
                    || PortalSweep.adjust(mover, world, recoveryStart, exit.sub(recoveryStart), companions, exitPlane));
        }

        private boolean clearAtExit(WorldServer world, PortalSnapshot portal, Map<Entity, Entity> companions) {
            return safe(entity, world, portal, motion.stopped(exit, 0), companions);
        }

        private boolean unchanged(WorldServer world) {
            return unchanged(world, true);
        }

        private boolean unchanged(WorldServer world, boolean menuClosed) {
            return entity.worldObj == world && id == entity.getEntityId()
                && uuid.equals(entity.getUniqueID())
                && (!(entity instanceof EntityPlayerMP player)
                    || (!menuClosed || player.openContainer == player.inventoryContainer)
                        && player.playerNetServerHandler == connection)
                && available(entity)
                && PortalTravel.eye(entity)
                    .approxEquals(eye, 1.0e-6);
        }
    }

    private record LastCrossing(UUID group, GroupRole role, int tick, int entityId, long opening) {

        private boolean returnsThrough(PortalFace face, Entity entity, int now) {
            if (opening < 0 || role == null
                || tick == now
                || now - tick > COOLDOWN_TICKS
                || entityId != entity.getEntityId()
                || !group.equals(
                    face.group()
                        .id())
                || opening != openedAt(face.group())) return false;
            return switch (role) {
                case PRIMARY -> face.role() == GroupRole.REVERSE;
                case REVERSE -> face.role() == GroupRole.PRIMARY;
                case BACKFACE -> face.role() == GroupRole.REVERSE_BACKFACE && !face.portal()
                    .hasFlag(PortalFlags.FLIP_BACKFACE);
                case REVERSE_BACKFACE -> face.role() == GroupRole.BACKFACE && !face.portal()
                    .hasFlag(PortalFlags.FLIP_BACKFACE);
            };
        }
    }

    private record Surface(PortalFace front, PortalFace back, AxisAlignedBB area, Surface next) {}

    private static class Movement {

        private WorldServer world;
        private Entity entity;
        private Surface surface;
        private Surface exits;
        private PortalGroup opening;
        private Vec3D playerStart;
        private double startY, proximity;
        private double x, y, z, motionX, motionY, motionZ;
        private long revision;
        private boolean accepted;

        private void capture(WorldServer source, Entity mover, Surface first) {
            world = source;
            entity = mover;
            surface = first;
            startY = mover.posY;
            x = mover.posX;
            y = startY + PortalProjectiles.referenceHeight(mover);
            z = mover.posZ;
            motionX = mover.motionX;
            motionY = mover.motionY;
            motionZ = mover.motionZ;
            revision = indexedRevision;
        }

        private Vec3D start() {
            return playerStart == null ? new Vec3D(x, startY, z) : playerStart;
        }

        /**
         * Rotate earlier poses about the renderer's eye pivot before applying clearance to the new step.
         */
        private Vec3D crossingBasis(PortalSnapshot portal) {
            if (!(entity instanceof EntityLivingBase) || portal.warp()
                .mirrored()) return Vec3D.ZERO;
            var pivot = new Vec3D(0, y - startY, 0);
            var basis = portal.warp()
                .applyVector(pivot)
                .sub(pivot);
            return basis.maxAbsComponent() < 1e-8 ? Vec3D.ZERO : basis;
        }

        /**
         * Measure the step before clearance. A corrected landing or fast approach keeps native timing.
         */
        private float walkingApproach(Attempt attempt, Arrival arrival, Entity moved, Vec3D start) {
            if (entity instanceof EntityPlayer || EntityArrivalMessage.motionRange(entity) == 0
                || arrival.sharedWall()
                || arrival.clearanceStart() != null
                || arrival.recoveryStart() != null
                || arrival.motion()
                    .stoppedAxes() != 0)
                return 0;
            double limit = EntityArrivalMessage.MAX_WALK_STEP * EntityArrivalMessage.MAX_WALK_STEP;
            var end = arrival.motion()
                .position();
            if (start.distanceSquaredTo(end) <= limit || end.x() != moved.posX
                || end.y() != moved.posY
                || end.z() != moved.posZ) return 0;
            double step = attempt.start()
                .distanceSquaredTo(attempt.eye());
            double scale = attempt.face()
                .portal()
                .warp()
                .scale();
            if (!(step > 0 && step <= limit
                && step * scale * scale <= limit
                && motionX * motionX + motionY * motionY + motionZ * motionZ <= limit
                && attempt.motion()
                    .lengthSquared() <= limit
                && arrival.motion()
                    .velocity()
                    .lengthSquared() <= limit))
                return 0;
            return (float) Math.sqrt(step);
        }

        private void observe(PortalFace face, Vec3D from, Vec3D to, int range) {
            if (opening != null && proximity == 0) return;
            var portal = face.portal();
            double gap = Math.min(portal.distanceTo(from), portal.distanceTo(to));
            if (gap <= range && (opening == null || gap < proximity)) {
                opening = face.group();
                proximity = gap;
            }
        }
    }

    private static void releaseMovements() {
        if (!VISIBLE_STEPS.isEmpty()) VISIBLE_STEPS.clear();
        if (movementCount == 0) return;
        FALLING.clear();
        if (movementCount > CACHED_MOVEMENTS) MOVEMENTS.subList(CACHED_MOVEMENTS, movementCount)
            .clear();
        for (int i = 0, count = Math.min(movementCount, CACHED_MOVEMENTS); i < count; i++) {
            var movement = MOVEMENTS.get(i);
            movement.world = null;
            movement.entity = null;
            movement.surface = null;
            movement.exits = null;
            movement.opening = null;
        }
        movementCount = 0;
    }

    private PortalTravel() {}

    public static void reset() {
        serverThread = null;
        LAST_CROSSING.clear();
        PLAYER_EYES.clear();
        PortalProjectiles.reset();
        PortalFollowing.reset();
        PortalWall.reset();
        PortalFalls.reset();
        PortalPickup.reset();
        PortalPickup.clearOrbs();
        PortalPearls.reset();
        EntityArrivalMessage.reset();
        PortalRelations.reset();
        APPROACH.close();
        MOVEMENTS.clear();
        movementCount = 0;
        FALLING.clear();
        VISIBLE_STEPS.clear();
        PENDING.clear();
        PROJECTILES.clear();
        motionRound++;
        SURFACES.clear();
        EXIT_VIEWS.clear();
        PICKUP_WORLDS.clear();
        indexedRegistry = null;
        opened.clear();
        indexedRevision = -1;
        NetherPortals.reset();
        EndPortals.reset();
        LivePortalLinks.reset();
    }

    public static void resetPosition(EntityPlayerMP player) {
        if (player != null) {
            PLAYER_EYES.remove(player.getUniqueID());
        }
    }

    /**
     * Passenger updates can run the native chunk sender several times in one server tick.
     */
    public static boolean ridingNearOpening(EntityPlayerMP player) {
        if (player == null || player.mcServer == null) return false;
        var mount = player.ridingEntity;
        if (!collecting() || !PortalConfig.entityTravel
            || indexedRegistry == null
            || indexedRevision != indexedRegistry.revision()
            || !(player.worldObj instanceof WorldServer world)
            || mount == null
            || mount.worldObj != world
            || mount.riddenByEntity != player
            || mount.boundingBox == null) return false;
        var first = regionAt(world, region(mount.posX), region(mount.posZ));
        if (first == null || !active(world) || !PortalRelations.present(player) || !PortalRelations.present(mount))
            return false;
        var neighborhood = mount.boundingBox.expand(1, 1, 1);
        for (var surface = first; surface != null; surface = surface.next()) {
            if (!intersects(surface, neighborhood, 0)) continue;
            var face = surface.front();
            var portal = face.portal();
            if (portal.dimension()
                .equals(portal.targetDimension()) || !portal.hasFlag(PortalFlags.VISIBLE)
                || portal.hasFlag(PortalFlags.PLAYER_SPECIFIC)
                || !face.group()
                    .visibleTo(player.getUniqueID())
                || !face.group()
                    .visibleTo(mount.getUniqueID()))
                continue;
            int target = Integer.parseInt(portal.targetDimension());
            if (target == -1 && !player.mcServer.getAllowNether()) continue;
            if (DimensionManager.isDimensionRegistered(target) && active(DimensionManager.getWorld(target)))
                return true;
        }
        return false;
    }

    /**
     * Predict one accepted step for scheduling only. Actual travel still requires the end-of-tick checks.
     */
    public static PortalFace departureAhead(EntityPlayerMP player, int tick) {
        if (!collecting() || indexedRegistry == null
            || indexedRevision != indexedRegistry.revision()
            || !(player.worldObj instanceof WorldServer world)
            || !(player.playerNetServerHandler instanceof PlayerMoves moves)
            || moves.ipclassic$awaitingPortal()
            || player.riddenByEntity != null
            || player.ridingEntity != null) return null;
        var first = regionAt(world, region(player.posX), region(player.posZ));
        if (first == null) return null;
        var path = moves.ipclassic$acceptedMoves(tick - 1);
        if (path == null || !path.within(1)
            || !path.accepted(path.size() - 1)
            || path.revision(path.size() - 1) != indexedRevision) return null;
        var step = path.velocity();
        if (!(step.lengthSquared() > 1e-6)) return null;
        var previous = PLAYER_EYES.get(player.getUniqueID());
        if (previous == null || previous.tick() != tick - 1
            || previous.dimension() != player.dimension
            || previous.entityId() != player.getEntityId()) return null;

        var from = previous.eye();
        var to = from.add(step);
        var swept = player.boundingBox.addCoord(step.x(), step.y(), step.z());
        PortalFace chosen = null;
        double nearest = Double.POSITIVE_INFINITY;
        for (var surface = first; surface != null; surface = surface.next()) {
            if (!intersects(surface, swept, 0)) continue;
            var front = surface.front();
            var face = front.portal()
                .isInFront(from) ? front : surface.back();
            if (face == null || !face.group()
                .visibleTo(player.getUniqueID())) continue;
            double fraction = face.portal()
                .crossingFraction(from, to, 0);
            if (!PortalContact.precedes(face, fraction, chosen, nearest)) continue;
            chosen = face;
            nearest = fraction;
        }
        if (chosen == null) return null;
        var portal = chosen.portal();
        if (portal.dimension()
            .equals(portal.targetDimension()) || !portal.hasFlag(PortalFlags.VISIBLE | PortalFlags.TELEPORTABLE)
            || portal.hasFlag(PortalFlags.CLOSING)
            || portal.hasFlag(PortalFlags.MIRROR)
            || repeated(
                player,
                chosen.group()
                    .id(),
                chosen.role(),
                tick,
                false)
            || !active(world)
            || !eligible(player)) return null;
        int target = Integer.parseInt(portal.targetDimension());
        if (target == -1 && !player.mcServer.getAllowNether() || !DimensionManager.isDimensionRegistered(target)
            || !active(DimensionManager.getWorld(target))) return null;
        var hit = from.lerp(to, nearest);
        var middle = hit.add(0, player.height * .5 - player.yOffset - player.getEyeHeight(), 0);
        return loaded(world, hit) && PortalContact.fitsEntry(player, portal, middle) ? chosen : null;
    }

    /**
     * Successive different openings are allowed. Re-entering the same entry face on a later tick
     * (such as an infinite floor-to-ceiling fall loop) is allowed, while bouncing straight back
     * into the exit face stays guarded during cooldown.
     */
    private static boolean repeated(Entity entity, UUID group, GroupRole role, int tick, boolean floor) {
        var history = LAST_CROSSING.get(entity.getUniqueID());
        if (history == null) return false;
        for (var crossing : history) {
            if (tick - crossing.tick() > (floor ? FLOOR_GUARD_TICKS : COOLDOWN_TICKS)) break;
            if (crossing.tick() == tick) return true;
            if (crossing.group()
                .equals(group)) {
                if (role != null && crossing.role() == role) continue;
                return true;
            }
        }
        return false;
    }

    private static void remember(Entity entity, UUID group, GroupRole role, int tick, long opening) {
        var history = LAST_CROSSING.computeIfAbsent(entity.getUniqueID(), key -> new ArrayDeque<>());
        while (!history.isEmpty() && tick - history.getLast()
            .tick() > FLOOR_GUARD_TICKS) history.removeLast();
        history.addFirst(new LastCrossing(group, role, tick, entity.getEntityId(), opening));
        if (entity instanceof EntityPlayerMP player) {
            PLAYER_EYES.put(
                player.getUniqueID(),
                new Sample(
                    player.getEntityId(),
                    player.dimension,
                    tick,
                    eye(player),
                    player.motionX,
                    player.motionY,
                    player.motionZ));
        }
    }

    public static void tick(MinecraftServer server) {
        // Forge travel and join callbacks can cause nested world updates.
        if (committing) return;
        serverThread = Thread.currentThread();
        committing = true;
        try {
            try {
                process(server);
            } finally {
                PortalFalls.finish();
            }
            PortalPearls.finish(server);
            if (!SURFACES.isEmpty() && PortalConfig.entityTravel && PortalConfig.useThroughPortals)
                PortalPickup.attract(server);
        } finally {
            try {
                PortalProjectiles.finish(server.getTickCounter() % 200 == 0);
            } finally {
                releaseMovements();
                PENDING.clear();
                PROJECTILES.clear();
                PortalPickup.reset();
                PortalRelations.finish();
                motionRound++;
                committing = false;
            }
        }
    }

    private static void process(MinecraftServer server) {
        WorldServer overworld = DimensionManager.getWorld(0);
        if (overworld == null) return;
        PortalRegistry registry = PortalRegistry.get(overworld);
        int tick = server.getTickCounter();
        NetherPortals.tick(server, registry, tick);
        EndPortals.tick(server, registry);
        if (registry != indexedRegistry || registry.revision() != indexedRevision) {
            indexSurfaces(registry);
        }
        if (tick % 200 == 0) {
            LAST_CROSSING.values()
                .removeIf(
                    history -> tick - history.getFirst()
                        .tick() > FLOOR_GUARD_TICKS);
            PLAYER_EYES.values()
                .removeIf(previous -> tick - previous.tick() > 1);
        }
        APPROACH.begin(registry, tick);
        if (SURFACES.isEmpty()) {
            PortalFollowing.reset();
            PortalWall.finish(registry);
            return;
        }

        // Multiple dimensions can tick in the same server tick. Collect first, then move exactly once.
        var pending = PENDING;
        PortalFollowing.begin(tick);
        for (EntityPlayerMP player : server.getConfigurationManager().playerEntityList) {
            samplePlayer(registry, player, tick, pending);
        }
        if (PortalConfig.entityTravel) {
            for (int i = 0; i < movementCount; i++) sampleEntity(MOVEMENTS.get(i), tick, pending);
            for (var entity : PROJECTILES.order) pending.put(entity, PROJECTILES.get(entity));
        }
        for (var entity : pending.order) {
            var attempt = pending.get(entity);
            var history = LAST_CROSSING.get(entity.getUniqueID());
            if (history != null && history.getFirst()
                .tick() == tick) continue;
            PortalFalls.before(entity, attempt.face());
            if (!attempt.current(registry) || !eligible(entity) || !eye(entity).approxEquals(attempt.eye(), 1.0e-6)) {
                TravelDeniedMessage.send(
                    entity,
                    attempt.face()
                        .portal());
                continue;
            }
            var portal = attempt.face()
                .portal();
            boolean interdimensional = !portal.dimension()
                .equals(portal.targetDimension());
            long start = interdimensional ? System.nanoTime() : 0;
            boolean success = cross(server, registry, entity, attempt, tick);
            if (success && interdimensional)
                PortalStats.dimensionTransfer(entity instanceof EntityPlayerMP, System.nanoTime() - start);
            if (!success) {
                PortalFollowing.stop(entity);
                TravelDeniedMessage.send(
                    entity,
                    attempt.face()
                        .portal());
            }
            PortalStats.crossing(success);
        }
        PortalWall.finish(registry);
        if (!VISIBLE_STEPS.isEmpty()) {
            var streaming = ImmersivePortals.instance.streaming();
            for (var movement : VISIBLE_STEPS.values()) {
                if (movement.opening != null && movement.entity.worldObj == movement.world)
                    streaming.motion(movement.opening, movement.entity, movement.start(), movement.proximity);
            }
        }
        APPROACH.finish(registry);
    }

    public static void changed(PortalRegistry registry, PortalGroup previous, PortalGroup current) {
        if (Thread.currentThread() != serverThread || indexedRegistry != registry) return;
        if (previous != null) opened.remove(previous);
        if (current != null && registry.find(current.id()) == current)
            opened.put(current, registry.revision(current.id()));
    }

    private static void updateSurfaces() {
        if (indexedRegistry != null && indexedRevision != indexedRegistry.revision()) indexSurfaces(indexedRegistry);
    }

    private static void indexSurfaces(PortalRegistry registry) {
        var versions = new IdentityHashMap<PortalGroup, Long>();
        SURFACES.clear();
        EXIT_VIEWS.clear();
        PICKUP_WORLDS.clear();
        for (PortalGroup group : registry.groups()) {
            if (!group.primary()
                .hasFlag(PortalFlags.TELEPORTABLE) || group.primary()
                    .hasFlag(PortalFlags.MIRROR)
                || group.primary()
                    .hasFlag(PortalFlags.CLOSING)) {
                continue;
            }
            versions.put(group, registry.revision(group.id()));
            if (group.primary()
                .hasFlag(PortalFlags.VISIBLE | PortalFlags.INTERACTABLE)) {
                PICKUP_WORLDS.add(group.dimension());
                PICKUP_WORLDS.add(
                    Integer.parseInt(
                        group.primary()
                            .targetDimension()));
            }
            var faces = registry.faces(group);
            for (PortalFace face : faces) {
                if (face.role() != GroupRole.PRIMARY && face.role() != GroupRole.REVERSE) {
                    continue;
                }
                GroupRole other = face.role() == GroupRole.PRIMARY ? GroupRole.BACKFACE : GroupRole.REVERSE_BACKFACE;
                PortalFace back = null;
                for (PortalFace candidate : faces) {
                    if (candidate.role() == other) {
                        back = candidate;
                        break;
                    }
                }
                index(SURFACES, face, back, MAX_STEP);
                var portal = face.portal();
                if (!group.twoWay() && portal.hasFlag(PortalFlags.VISIBLE)
                    && !portal.hasFlag(PortalFlags.PLAYER_SPECIFIC)) {
                    /**
                     * A one-way exit supplies geometry for visual steps only, never collision or reverse travel.
                     */
                    var view = portal.reverse(group.id())
                        .withFlags(PortalFlags.VISIBLE);
                    index(EXIT_VIEWS, new PortalFace(group, GroupRole.REVERSE, view), null, MOTION_RANGE + 4);
                }
            }
        }
        indexedRegistry = registry;
        indexedRevision = registry.revision();
        opened = versions;
    }

    private static void index(Int2ObjectOpenHashMap<Long2ObjectOpenHashMap<Surface>> regions, PortalFace face,
        PortalFace back, double margin) {
        Box3D box = face.portal()
            .bounds()
            .inflate(margin);
        AxisAlignedBB area = AxisAlignedBB
            .getBoundingBox(box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ());
        int dimension = Integer.parseInt(
            face.portal()
                .dimension());
        var columns = regions.get(dimension);
        if (columns == null) {
            columns = new Long2ObjectOpenHashMap<>();
            regions.put(dimension, columns);
        }
        for (int x = region(box.minX()); x <= region(box.maxX()); x++) {
            for (int z = region(box.minZ()); z <= region(box.maxZ()); z++) {
                long key = LoadPlan.key(x, z);
                var next = columns.get(key);
                columns.put(key, new Surface(face, back, area, next));
            }
        }
    }

    private static void samplePlayer(PortalRegistry registry, EntityPlayerMP player, int tick, Attempts pending) {
        if (!eligible(player)) {
            resetPosition(player);
            return;
        }
        var end = eye(player);
        var id = player.getUniqueID();
        var previous = PLAYER_EYES.get(id);
        boolean consecutive = previous != null && previous.entityId() == player.getEntityId()
            && previous.dimension() == player.dimension
            && tick - previous.tick() == 1;
        var path = player.playerNetServerHandler instanceof PlayerMoves moves ? moves.ipclassic$acceptedMoves(tick)
            : null;
        var from = consecutive ? previous.eye() : path == null ? end : path.point(0);
        boolean accepted = path != null && path.size() > 1;
        var step = accepted ? path.velocity() : end.sub(from);
        boolean within = step.isFinite() && from.distanceSquaredTo(end) <= MAX_STEP * MAX_STEP
            && (path == null || path.within(MAX_STEP - from.distanceTo(path.point(0))));
        if (!within) step = Vec3D.ZERO;
        PLAYER_EYES
            .put(id, new Sample(player.getEntityId(), player.dimension, tick, end, step.x(), step.y(), step.z()));
        if (!within) return;
        boolean observed = accepted && PortalConfig.seamlessTravel
            && player.riddenByEntity == null
            && player.mcServer.getCurrentPlayerCount() > 1
            && !player.isInvisible();
        boolean exits = observed && EXIT_VIEWS.containsKey(player.dimension);
        if (!SURFACES.containsKey(player.dimension) && !exits) return;
        double mx = consecutive ? previous.motionX() : player.motionX;
        double my = consecutive ? previous.motionY() : player.motionY;
        double mz = consecutive ? previous.motionZ() : player.motionZ;
        int count = path == null ? 1 : path.size();
        Movement movement = null;
        Vec3D playerStart = null;
        for (int i = 0; i < count; i++) {
            var to = i + 1 == count ? end : path.point(i);
            double distance = from.distanceSquaredTo(to);
            if (!(distance > 0)) continue;
            var world = player.getServerForPlayer();
            if (observed) {
                /*
                 * A server correction or an unaccepted gap must not be joined to the preceding C03 samples.
                 */
                if (!path.accepted(i)) {
                    playerStart = null;
                    if (movement != null) {
                        movement.opening = null;
                        VISIBLE_STEPS.remove(player);
                    }
                } else if (playerStart == null) playerStart = from.add(0, -player.getEyeHeight(), 0);
            }
            int x = region(from.x()), z = region(from.z());
            var surfaces = regionAt(world, x, z);
            var views = exits ? regionAt(EXIT_VIEWS, world, x, z) : null;
            if (surfaces != null || views != null) {
                if (movement == null) movement = new Movement();
                movement.world = world;
                movement.entity = player;
                movement.surface = surfaces;
                movement.exits = views;
                movement.playerStart = playerStart;
                if (playerStart != null) movement.startY = from.y() - player.getEyeHeight();
                movement.x = from.x();
                movement.y = from.y();
                movement.z = from.z();
                var incoming = path == null ? null : path.mergedIncoming(i);
                movement.motionX = incoming == null ? mx : incoming.x();
                movement.motionY = incoming == null ? my : incoming.y();
                movement.motionZ = incoming == null ? mz : incoming.z();
                movement.revision = path == null ? registry.revision() : path.revision(i);
                movement.accepted = path != null && path.accepted(i);
                sampleStep(movement, to.x(), to.y(), to.z(), step, tick, pending);
                var found = pending.get(player);
                if (found != null) {
                    if (i + 1 < count) pending.put(player, found.finish(path, i, end));
                    return;
                }
            }
            mx = to.x() - from.x();
            my = to.y() - from.y();
            mz = to.z() - from.z();
            from = to;
        }
    }

    private static int region(double coordinate) {
        return MathHelper.floor_double(coordinate) >> 6;
    }

    public static boolean needsMotionSample(int lastRound) {
        return lastRound != motionRound && Thread.currentThread() == serverThread
            && (!SURFACES.isEmpty() || indexedRegistry != null && indexedRevision != indexedRegistry.revision());
    }

    public static boolean processing() {
        return Thread.currentThread() == serverThread && committing;
    }

    public static boolean collecting() {
        return Thread.currentThread() == serverThread && !committing;
    }

    public static int motionRound() {
        return motionRound;
    }

    public static boolean active(WorldServer world) {
        return world != null && !world.captureBlockSnapshots
            && !world.restoringBlockSnapshots
            && PortalStreaming.tickets()
                .isLive(world);
    }

    public static long openedAt(PortalGroup group) {
        if (Thread.currentThread() != serverThread || indexedRegistry == null) return 0;
        return indexedRegistry.find(group.id()) == group ? indexedRegistry.revision(group.id()) : -1;
    }

    /** A mod may represent an immovable portal anchor with an ordinary entity, including while unpaired. */
    public static boolean fixed(Entity entity) {
        return !(entity instanceof EntityPlayer) && (entity instanceof NativePortal
            || Thread.currentThread() == serverThread && LivePortalLinks.find(entity) != null);
    }

    public static boolean launching(Entity entity) {
        if (Thread.currentThread() != serverThread || PROJECTILES.order.isEmpty()) return false;
        var pending = PROJECTILES.get(entity);
        return pending != null && pending.launch() != null;
    }

    public static void launch(Entity entity, Launch launch, PortalContact contact) {
        if (Thread.currentThread() != serverThread || committing || !eligible(entity)) return;
        var velocity = new Vec3D(entity.motionX, entity.motionY, entity.motionZ);
        if (PROJECTILES.get(entity) == null)
            PROJECTILES.put(entity, new Attempt(launch.face(), contact, eye(entity), velocity, launch.start(), launch));
    }

    public static boolean nearOpening(WorldServer world, AxisAlignedBB box) {
        return !committing && pickupNearby(world, box);
    }

    public static boolean trackingPickups(int dimension) {
        if (Thread.currentThread() != serverThread || committing
            || !PortalConfig.entityTravel
            || !PortalConfig.useThroughPortals
            || PortalConfig.maxDepth <= 0) return false;
        updateSurfaces();
        return PICKUP_WORLDS.contains(dimension);
    }

    public static boolean pickupNearby(WorldServer world, AxisAlignedBB box) {
        if (Thread.currentThread() != serverThread || box == null) return false;
        updateSurfaces();
        if (SURFACES.isEmpty()) return false;
        // A surface is indexed with MAX_STEP padding. Large magnets can reach past the center region's padding.
        if (box.maxX - box.minX <= MAX_STEP * 2 && box.maxZ - box.minZ <= MAX_STEP * 2) {
            return overlaps(world, box, region((box.minX + box.maxX) * .5), region((box.minZ + box.maxZ) * .5));
        }
        if (box.maxX - box.minX > 128 || box.maxZ - box.minZ > 128) return false;
        int maxX = region(box.maxX), maxZ = region(box.maxZ);
        for (int x = region(box.minX); x <= maxX; x++) {
            for (int z = region(box.minZ); z <= maxZ; z++) {
                if (overlaps(world, box, x, z)) return true;
            }
        }
        return false;
    }

    private static Surface regionAt(WorldServer world, int x, int z) {
        return regionAt(SURFACES, world, x, z);
    }

    private static Surface regionAt(Int2ObjectOpenHashMap<Long2ObjectOpenHashMap<Surface>> regions, WorldServer world,
        int x, int z) {
        var columns = regions.get(world.provider.dimensionId);
        return columns == null ? null : columns.get(LoadPlan.key(x, z));
    }

    private static Surface candidate(Surface first, AxisAlignedBB box) {
        for (var surface = first; surface != null; surface = surface.next()) {
            if (surface.area()
                .intersectsWith(box)
                && !surface.front()
                    .portal()
                    .hasFlag(PortalFlags.PLAYER_SPECIFIC))
                return surface;
        }
        return null;
    }

    public static boolean nearItem(WorldServer world, EntityItem item) {
        if (Thread.currentThread() != serverThread || !PortalConfig.entityTravel || world != item.worldObj)
            return false;
        updateSurfaces();
        var first = regionAt(world, region(item.posX), region(item.posZ));
        if (first == null) return false;
        double step = Math.max(Math.abs(item.motionX), Math.max(Math.abs(item.motionY), Math.abs(item.motionZ)));
        double margin = Math.min(MAX_STEP, 8 + step);
        for (var surface = first; surface != null; surface = surface.next()) {
            var portal = surface.front()
                .portal();
            if (portal.hasFlag(PortalFlags.PLAYER_SPECIFIC)) continue;
            var bounds = portal.bounds();
            if (item.posX >= bounds.minX() - margin && item.posX <= bounds.maxX() + margin
                && item.posY >= bounds.minY() - margin
                && item.posY <= bounds.maxY() + margin
                && item.posZ >= bounds.minZ() - margin
                && item.posZ <= bounds.maxZ() + margin) return true;
        }
        return false;
    }

    private static boolean overlaps(WorldServer world, AxisAlignedBB box, int regionX, int regionZ) {
        for (var surface = regionAt(world, regionX, regionZ); surface != null; surface = surface.next()) {
            if (intersects(surface, box, 0)) return true;
        }
        return false;
    }

    private static boolean intersects(Surface surface, AxisAlignedBB box, double verticalMargin) {
        return intersects(surface, box, verticalMargin, 0);
    }

    private static boolean intersects(Surface surface, AxisAlignedBB box, double verticalMargin, double wallMargin) {
        var area = surface.front()
            .portal()
            .bounds();
        return area.minX() < box.maxX + wallMargin && area.maxX() > box.minX - wallMargin
            && area.minY() < box.maxY + verticalMargin
            && area.maxY() > box.minY - verticalMargin
            && area.minZ() < box.maxZ + wallMargin
            && area.maxZ() > box.minZ - wallMargin;
    }

    /** Reuse the movement index for native step and collision calls, including both sides of each face. */
    public static List<PortalFace> collisionFaces(WorldServer world, AxisAlignedBB box) {
        return collisionFaces(world, box, 0);
    }

    public static List<PortalFace> collisionFaces(WorldServer world, AxisAlignedBB box, double verticalMargin) {
        if (!collecting() || box.maxX - box.minX > MAX_STEP * 2 || box.maxZ - box.minZ > MAX_STEP * 2) return List.of();
        updateSurfaces();
        if (SURFACES.isEmpty()) return List.of();
        var first = regionAt(world, region((box.minX + box.maxX) * .5), region((box.minZ + box.maxZ) * .5));
        List<PortalFace> faces = null;
        for (var surface = first; surface != null; surface = surface.next()) {
            if (!intersects(surface, box, verticalMargin, PortalSnapshot.WALL_INSET)) continue;
            if (faces == null) faces = new ArrayList<>(2);
            faces.add(surface.front());
            if (surface.back() != null) faces.add(surface.back());
        }
        return faces == null ? List.of() : faces;
    }

    /**
     * Records an entity's starting position for the current tick before any movement
     * or external pushes overwrite {@code lastTickPos}.
     */
    public static void captureMotion(WorldServer world, Entity entity) {
        if (Thread.currentThread() != serverThread || committing || entity.isDead || entity.worldObj != world) return;
        PortalWall.beforeUpdate(entity, indexedRegistry);
        if (!PortalConfig.entityTravel || entity instanceof EntityPlayer) return;
        updateSurfaces();
        if (SURFACES.isEmpty()
            || entity instanceof PortalMotion.VanillaPortalState state && !state.ipclassic$beginMotion(motionRound))
            return;
        int x = region(entity.posX), z = region(entity.posZ);
        var first = candidate(regionAt(world, x, z), entity.boundingBox);
        var exits = !EXIT_VIEWS.isEmpty() && PortalConfig.seamlessTravel
            ? candidate(regionAt(EXIT_VIEWS, world, x, z), entity.boundingBox)
            : null;
        if (exits != null && EntityArrivalMessage.motionRange(entity) == 0) exits = null;
        if (first == null && exits == null || fixed(entity)) return;
        if (entity instanceof EntityLiving mob) PortalRelations.observeLeash(world, mob);
        if (entity instanceof EntityCreature creature) PortalFollowing.update(world, creature);
        if (movementCount == MOVEMENTS.size()) MOVEMENTS.add(new Movement());
        var movement = MOVEMENTS.get(movementCount++);
        movement.capture(world, entity, first);
        movement.exits = exits;
        if (entity instanceof EntityFallingBlock falling) FALLING.put(falling, movement);
        if (entity instanceof EntityItem item && item instanceof ItemPhase.Holder phase
            && !phase.ipclassic$phaseKnown()
            && nearItem(world, item)) EntityArrivalMessage.approaching(world, item, phase);
    }

    /**
     * Postpones landing a falling block that is about to cross a portal so it transfers
     * instead of turning into a block before the end-of-tick crossing pass runs.
     */
    public static boolean deferLanding(EntityFallingBlock entity) {
        if (Thread.currentThread() != serverThread || committing || !PortalConfig.entityTravel || FALLING.isEmpty())
            return false;
        var movement = FALLING.get(entity);
        if (movement == null || movement.world != entity.worldObj) return false;
        var pending = new Attempts();
        sampleEntity(
            movement,
            movement.world.func_73046_m()
                .getTickCounter(),
            pending);
        return pending.get(entity) != null;
    }

    /**
     * Postpones a local projectile impact when a portal lies at or ahead of the hit point,
     * leaving unobstructed flight to vanilla movement.
     */
    public static boolean deferProjectile(Entity entity, MovingObjectPosition terrain) {
        if (!(entity.worldObj instanceof WorldServer world) || !collecting()
            || !PortalConfig.entityTravel
            || SURFACES.isEmpty()
            || regionAt(world, region(entity.posX), region(entity.posZ)) == null
            || !eligible(entity)
            || PortalProjectiles.embedded(entity)) return false;
        var velocity = new Vec3D(entity.motionX, entity.motionY, entity.motionZ);
        double length = velocity.length();
        if (!(length > 0 && length <= MAX_STEP)) return false;
        var from = eye(entity);
        var to = from.add(velocity);
        var faces = PortalRegistry.get(world)
            .nearby(entity.dimension, from.lerp(to, .5), length * .5 + 1e-5);
        var selected = PortalProjectiles.beforeImpact(entity, terrain, faces, from, to);
        if (selected == null || repeated(
            entity,
            selected.group()
                .id(),
            selected.role(),
            world.func_73046_m()
                .getTickCounter(),
            false)) return false;
        double nearest = selected.portal()
            .crossingFraction(from, to, 0);
        var hit = from.lerp(to, nearest);
        // Remain in the source world until the usual group and Forge checks run at the end of the server tick.
        PROJECTILES
            .put(entity, new Attempt(selected, new PortalContact(nearest, to, false, hit), from, velocity, from));
        return true;
    }

    private static void sampleEntity(Movement movement, int tick, Attempts pending) {
        var entity = movement.entity;
        if (entity.isDead || entity.worldObj != movement.world
            || entity.dimension != movement.world.provider.dimensionId
            || PortalProjectiles.embedded(entity)) return;
        sampleStep(
            movement,
            entity.posX,
            entity.posY + PortalProjectiles.referenceHeight(entity),
            entity.posZ,
            null,
            tick,
            pending);
    }

    /**
     * Sweep each accepted player segment and each entity step against the same indexed apertures.
     */
    private static void sampleStep(Movement movement, double x, double y, double z, Vec3D step, int tick,
        Attempts pending) {
        double dx = x - movement.x, dy = y - movement.y, dz = z - movement.z;
        double distance = dx * dx + dy * dy + dz * dz;
        if (!(distance > 0 && distance <= MAX_STEP * MAX_STEP)) return;
        var entity = movement.entity;
        double half = entity.width * .5 + PortalSnapshot.WALL_INSET + 1e-4;
        double feet = (step == null ? y - entity.posY : entity.getEyeHeight()) + entity.yOffset;
        double x0 = Math.min(movement.x, x) - half, x1 = Math.max(movement.x, x) + half;
        double y0 = Math.min(movement.y, y) - Math.max(0, feet) - .251;
        double y1 = Math.max(movement.y, y) + Math.max(0, entity.height - feet) + .251;
        double z0 = Math.min(movement.z, z) - half, z1 = Math.max(movement.z, z) + half;
        double ahead = pending == PENDING && APPROACH.available() ? PortalApproach.lookahead(distance) : 0;
        int range = (step == null || movement.playerStart != null) && pending == PENDING
            && PortalConfig.seamlessTravel
            && (dx != 0 || dz != 0 || entity.posY != movement.startY) ? EntityArrivalMessage.motionRange(entity) : 0;
        Vec3D from = null, to = null;
        for (var surface = movement.surface; surface != null; surface = surface.next()) {
            var front = surface.front();
            var portal = front.portal();
            var bounds = portal.bounds();
            boolean near = x1 >= bounds.minX() && x0 <= bounds.maxX()
                && y1 >= bounds.minY()
                && y0 <= bounds.maxY()
                && z1 >= bounds.minZ()
                && z0 <= bounds.maxZ();
            boolean visible = range > 0 && x1 + range >= bounds.minX()
                && x0 - range <= bounds.maxX()
                && y1 + range >= bounds.minY()
                && y0 - range <= bounds.maxY()
                && z1 + range >= bounds.minZ()
                && z0 - range <= bounds.maxZ()
                && portal.hasFlag(PortalFlags.VISIBLE);
            boolean preparing = ahead > 0 && !portal.dimension()
                .equals(portal.targetDimension())
                && (near
                    || x1 + Math.max(0, dx) * ahead >= bounds.minX() && x0 + Math.min(0, dx) * ahead <= bounds.maxX()
                        && y1 + Math.max(0, dy) * ahead >= bounds.minY()
                        && y0 + Math.min(0, dy) * ahead <= bounds.maxY()
                        && z1 + Math.max(0, dz) * ahead >= bounds.minZ()
                        && z0 + Math.min(0, dz) * ahead <= bounds.maxZ());
            if (!near && !visible && !preparing) continue;
            if (portal.hasFlag(PortalFlags.PLAYER_SPECIFIC) && (step == null || !front.group()
                .visibleTo(entity.getUniqueID()))) continue;
            var openedAt = opened.get(front.group());
            if (openedAt == null || openedAt > movement.revision) continue;
            if (from == null) {
                if (!active(movement.world) || step == null && !eligible(entity)) return;
                from = new Vec3D(movement.x, movement.y, movement.z);
                to = new Vec3D(x, y, z);
            }
            if (visible) movement.observe(front, from, to, range);
            if (preparing && APPROACH.available() && pending.get(entity) == null) {
                var approach = portal.isInFront(to) ? front : surface.back();
                if (approach != null) APPROACH.predict(entity, approach, to, dx * ahead, dy * ahead, dz * ahead, feet);
            }
            if (!near) continue;
            if (portal.curved()) {
                // A chord can pass through an arc gap and reach the far face in the same tick.
                considerMovement(movement, front, from, to, step, tick, pending);
                if (surface.back() != null) considerMovement(movement, surface.back(), from, to, step, tick, pending);
            } else {
                boolean centered = PortalWall.floor(entity, front) && PortalWall.ready(entity, front, from);
                double offset = centered ? entity.height * .5 - feet : 0;
                var start = centered ? from.add(0, offset, 0) : from;
                var end = centered ? to.add(0, offset, 0) : to;
                double side = portal.signedDistance(start);
                if (Math.abs(side) <= 1e-9 && (centered || !PortalContact.horizontal(
                    portal.plane()
                        .normal())))
                    side = -portal.signedDistance(end);
                var face = side > 0 ? front : surface.back();
                if (face != null) {
                    if (centered) {
                        var contact = PortalContact.floorCenter(entity, face.portal(), start, end);
                        if (contact != null)
                            considerMovement(movement, face, from, to, step, tick, pending, contact, true);
                    } else considerMovement(movement, face, from, to, step, tick, pending);
                }
            }
        }
        if (range == 0) return;
        for (var view = movement.exits; view != null; view = view.next()) {
            var area = view.area();
            if (x1 < area.minX || x0 > area.maxX
                || y1 < area.minY
                || y0 > area.maxY
                || z1 < area.minZ
                || z0 > area.maxZ) continue;
            var openedAt = opened.get(
                view.front()
                    .group());
            if (openedAt == null || openedAt > movement.revision) continue;
            if (from == null) {
                if (!active(movement.world) || !eligible(entity)) return;
                from = new Vec3D(movement.x, movement.y, movement.z);
                to = new Vec3D(x, y, z);
            }
            movement.observe(view.front(), from, to, range);
        }
        if (movement.opening != null || pending.get(entity) != null) VISIBLE_STEPS.put(entity, movement);
    }

    /**
     * A position acknowledgement can adjust height, but only a real horizontal step can turn back through a wall.
     */
    private static boolean returning(Movement movement, PortalFace face, PortalContact contact, Vec3D normal,
        Vec3D from, Vec3D to, int tick) {
        var entity = movement.entity;
        if (!(entity instanceof EntityLivingBase || entity instanceof EntityItem || entity instanceof EntityXPOrb)
            || entity.riddenByEntity != null
            || entity instanceof EntityPlayer && !movement.accepted
            || PortalContact.horizontal(normal)
            || contact.boundary() && !PortalContact.axialWall(normal)) return false;
        var history = LAST_CROSSING.get(entity.getUniqueID());
        if (history == null || !history.getFirst()
            .returnsThrough(face, entity, tick)) return false;
        double approach = (from.x() - to.x()) * normal.x() + (from.z() - to.z()) * normal.z();
        return approach > Traversal.SURFACE_TOLERANCE
            && approach + (from.y() - to.y()) * normal.y() > Traversal.SURFACE_TOLERANCE;
    }

    private static boolean loaded(WorldServer world, Vec3D hit) {
        return Cell.loadedColumn(world, MathHelper.floor_double(hit.x()) >> 4, MathHelper.floor_double(hit.z()) >> 4)
            != null;
    }

    private static void considerMovement(Movement movement, PortalFace face, Vec3D from, Vec3D to, Vec3D playerStep,
        int tick, Attempts pending) {
        var contact = PortalContact.first(movement.entity, face.portal(), from, to);
        considerMovement(movement, face, from, to, playerStep, tick, pending, contact, false);
    }

    private static void considerMovement(Movement movement, PortalFace face, Vec3D from, Vec3D to, Vec3D playerStep,
        int tick, Attempts pending, PortalContact contact, boolean centered) {
        var entity = movement.entity;
        if (contact == null || !(entity.worldObj instanceof WorldServer world) || !loaded(world, contact.hit())) {
            return;
        }
        var normal = face.portal()
            .normalAt(contact.hit());
        boolean floor = contact.boundary() && PortalContact.horizontal(normal);
        if (contact.boundary() && !floor
            && PortalWall.supported(entity, face)
            && PortalWall.ready(entity, face, contact.hit())) return;
        if (repeated(
            entity,
            face.group()
                .id(),
            face.role(),
            tick,
            floor && face.portal()
                .projectsInside(from))
            && !returning(movement, face, contact, normal, from, to, tick)) {
            if (!contact.boundary()) TravelDeniedMessage.send(entity, face.portal());
            return;
        }
        Attempt previous = pending.get(entity);
        if (previous == null || PortalContact.precedes(
            face,
            contact.fraction(),
            previous.face(),
            previous.contact()
                .fraction())) {
            Vec3D motion = playerStep != null ? playerStep
                : entity instanceof EntityPlayer ? to.sub(from)
                    : new Vec3D(entity.motionX, entity.motionY, entity.motionZ);
            if (contact.boundary() && !floor) {
                // Use the accepted step or pre-collision velocity. Vanilla zeros the wall-normal component.
                double step = (playerStep != null ? playerStep : to.sub(from)).dot(normal);
                double previousNormal = movement.motionX * normal.x() + movement.motionY * normal.y()
                    + movement.motionZ * normal.z();
                double incoming = Math.min(step, previousNormal);
                if (incoming < motion.dot(normal)) motion = motion.addScaled(normal, incoming - motion.dot(normal));
            } else if (floor && (entity instanceof EntityPlayer || entity.isCollidedVertically)) {
                // A solid floor or ceiling has already zeroed the incoming normal component in moveEntity.
                double sign = Math.signum(normal.y());
                double step = (playerStep != null ? playerStep.y() : to.y() - from.y()) * sign;
                double approaching = step < 0 ? Math.min(movement.motionY * sign, step)
                    : Math.min(movement.motionY * sign, 0);
                if (approaching < 0 && approaching < motion.y() * sign) motion = motion.with(1, approaching * sign);
            }
            pending.put(
                entity,
                new Attempt(
                    face,
                    contact,
                    to,
                    motion,
                    from,
                    null,
                    opened.getOrDefault(face.group(), Long.MAX_VALUE),
                    centered,
                    List.of()));
        }
    }

    public static boolean eligible(Entity entity) {
        return PortalRelations.independent(entity) && available(entity);
    }

    private static boolean available(Entity entity) {
        if (entity.isDead || !entity.isEntityAlive()
            || entity.worldObj == null
            || entity.dimension != entity.worldObj.provider.dimensionId
            || entity.worldObj.getEntityByID(entity.getEntityId()) != entity) {
            return false;
        }
        if (entity instanceof EntityPlayerMP player) {
            if (player instanceof FakePlayer || player.isPlayerSleeping()
                || player.playerConqueredTheEnd
                || player.playerNetServerHandler == null
                || player.playerNetServerHandler.playerEntity != player
                || player.playerNetServerHandler.netManager == null
                || !player.playerNetServerHandler.netManager.isChannelOpen()) {
                return false;
            }
        } else if (entity instanceof EntityPlayer || entity instanceof EntityHanging
            || fixed(entity)
            || entity.getParts() != null) {
                return false;
            }
        if (entity instanceof EntityFallingBlock falling) return PortalFallingBlocks.movable(falling);
        if (entity instanceof EntityItem item) {
            var stack = CollectibleItems.stack(item);
            return stack != null && stack.stackSize > 0;
        }
        return true;
    }

    private static Vec3D eye(Entity entity) {
        return new Vec3D(entity.posX, entity.posY + PortalProjectiles.referenceHeight(entity), entity.posZ);
    }

    private static boolean cross(MinecraftServer server, PortalRegistry registry, Entity entity, Attempt attempt,
        int tick) {
        PortalFace face = attempt.face();
        PortalSnapshot portal = face.portal();
        int destinationId = Integer.parseInt(portal.targetDimension());
        if (!(entity.worldObj instanceof WorldServer source)
            || source.provider.dimensionId != Integer.parseInt(portal.dimension())
            || !loaded(
                source,
                attempt.contact()
                    .hit())
            || !active(source)
            || !face.group()
                .visibleTo(entity.getUniqueID())
            || !portal.hasFlag(PortalFlags.TELEPORTABLE)
            || portal.hasFlag(PortalFlags.MIRROR)
            || portal.hasFlag(PortalFlags.CLOSING)
            || !DimensionManager.isDimensionRegistered(destinationId)
            || destinationId == -1 && !server.getAllowNether()
            || !attempt.motion()
                .isFinite()
            || !Float.isFinite(entity.rotationYaw)
            || !Float.isFinite(entity.rotationPitch)) {
            return false;
        }
        var followers = PortalRelations.followers(source, entity);
        if (followers == null
            || !followers.isEmpty() && (!PortalConfig.entityTravel || portal.hasFlag(PortalFlags.PLAYER_SPECIFIC)))
            return false;
        WorldServer destination = entity.getClass() == EntityEnderPearl.class || attempt.launch() != null
            ? DimensionManager.getWorld(destinationId)
            : server.worldServerForDimension(destinationId);
        if (!active(destination) || destination.provider.dimensionId != destinationId
            || !active(source)
            || !attempt.current(registry)) {
            return false;
        }

        var contact = attempt.contact();
        if (PortalProjectiles.flight(entity) && PortalProjectiles.blockedExit(destination, entity, portal, contact))
            contact = new PortalContact(contact.fraction(), contact.hit(), false, contact.hit());
        if (!NetherPortals.intact(face.group())) return false;
        if (attempt.centered() && (!followers.isEmpty() || !PortalWall.floor(entity, face))) return false;
        boolean sharedWall = attempt.centered() || followers.isEmpty() && !contact.boundary()
            && PortalWall.supported(entity, face)
            && PortalContact.fitsEntry(
                entity,
                portal,
                contact.hit()
                    .add(0, entity.height * .5 - entity.yOffset - PortalProjectiles.referenceHeight(entity), 0));
        PortalMotion arrival = PortalMotion.through(entity, portal, contact, attempt.motion(), sharedWall);
        Vec3D delta = Vec3D.ZERO;
        if (!PortalProjectiles.flight(entity)) {
            var exit = PortalMotion.atExit(entity, portal, contact, sharedWall);
            var residual = arrival.position()
                .sub(exit);
            delta = PortalMotion.limit(residual, MAX_STEP);
            if (!delta.isFinite()) return false;
            if (delta != residual) arrival = arrival.stopped(exit.add(delta), 0);
        }
        // Even a lone traveller needs its exit rechecked after Forge callbacks can change the world or the copy.
        PortalRelations.crossing(followers);
        try {
            return crossTogether(
                server,
                registry,
                entity,
                attempt,
                tick,
                source,
                destination,
                arrival,
                followers,
                delta,
                sharedWall);
        } finally {
            // A cancellation or a dimension listener may also have logged out a rider. Leave replacement links alone.
            try {
                if (!followers.isEmpty()) PortalRelations.settlePlayers(followers, Map.of(), source);
            } finally {
                PortalRelations.crossing(List.of());
            }
        }
    }

    private static boolean crossTogether(MinecraftServer server, PortalRegistry registry, Entity root, Attempt attempt,
        int tick, WorldServer world, WorldServer destination, PortalMotion first, List<PortalRelations.Link> followers,
        Vec3D delta, boolean sharedWall) {
        var face = attempt.face();
        var group = face.group();
        if (!PortalPearls.permits(
            root,
            face,
            world,
            destination,
            attempt.start(),
            attempt.contact()
                .hit(),
            first.position())) return false;
        var tangent = face.portal()
            .tangentAt(
                attempt.contact()
                    .hit());
        var warp = face.portal()
            .warp();
        var exitPlane = new Plane3D(
            warp.applyPoint(tangent.origin()),
            warp.applyDirection(tangent.normal())
                .negate());
        var arrivals = new ArrayList<Arrival>(followers.size() + 1);
        arrivals.add(new Arrival(root, attempt.eye(), first, delta, exitPlane, sharedWall));
        var tracked = face.portal()
            .hasFlag(PortalFlags.VISIBLE) ? VISIBLE_STEPS.get(root) : null;
        var basis = tracked == null ? Vec3D.ZERO : tracked.crossingBasis(face.portal());
        for (var link : followers) PortalFalls.before(link.entity(), face);
        PortalRelations.positionRiders(followers);
        Map<Entity, PortalMotion> placed = followers.isEmpty() ? Map.of() : new IdentityHashMap<>(followers.size() + 1);
        if (!followers.isEmpty()) placed.put(root, first);
        for (var link : followers) {
            var entity = link.entity();
            if (!available(entity) || repeated(entity, group.id(), face.role(), tick, false)
                || !group.visibleTo(entity.getUniqueID())) return false;
            var motion = PortalRelations.follow(face.portal(), placed, link);
            if (motion == null) return false;
            placed.put(entity, motion);
            arrivals.add(new Arrival(entity, eye(entity), motion, delta, exitPlane, false));
        }
        if (!alignGroup(face.portal(), arrivals, followers)) return false;
        // Nearby same-world openings can overlap the source hull. Exclude only the exact boxes moving with it.
        Map<Entity, Entity> localGroup = Map.of();
        if (world == destination && !followers.isEmpty()) {
            localGroup = new IdentityHashMap<>(arrivals.size());
            for (var member : arrivals) localGroup.put(member.entity(), member.entity());
        }
        for (var member : arrivals) {
            if (member.clearAtExit(destination, face.portal(), localGroup)) continue;
            /**
             * A split body already swept the exit. A late obstruction must not add a recovery step.
             */
            if (member.sharedWall()) return false;
            if (!recoverExit(destination, face.portal(), tangent, member, arrivals, localGroup)) return false;
            break;
        }
        var sweep = new PortalSweep(destination, delta, exitPlane);
        for (var member : arrivals) {
            sweep.trace(member.entity(), member.exit(), localGroup);
            sweep.entrances(registry, member.entity(), member.exit());
        }
        if (!sweep.safe()) return false;
        arrivals.replaceAll(member -> member.limited(sweep));
        if (followers.isEmpty() && !attempt.following()
            .isEmpty()
            && arrivals.get(0)
                .motion() == first) {
            arrivals.set(
                0,
                arrivals.get(0)
                    .follow(destination, registry, attempt.following()));
        }
        first = arrivals.get(0)
            .motion();
        if (attempt.launch() != null && !attempt.launch()
            .permits(destination, first.position())) return false;
        for (var member : arrivals) {
            if (!member.exit()
                .approxEquals(
                    member.motion()
                        .position(),
                    1e-6)
                && !member.safe(member.entity(), destination, face.portal(), member.motion(), localGroup)) return false;
        }
        for (var member : arrivals) {
            if (!routeOpen(registry, attempt, world, destination, root, followers) || !member.unchanged(world, false))
                return false;
            var event = new PortalTravelEvent.Pre(member.entity(), face, world, destination, member.motion());
            try {
                if (MinecraftForge.EVENT_BUS.post(event)) return false;
            } catch (RuntimeException | LinkageError incompatible) {
                ImmersivePortals.LOG.warn("Could not authorize portal travel for {}", member.uuid(), incompatible);
                return false;
            }
        }
        /*
         * Settle unsupported menus before staging any copies. A surviving window belongs to a single traveller.
         */
        PortalMenuTravel window = null;
        for (var member : arrivals) {
            if (!(member.entity() instanceof EntityPlayerMP player)
                || player.openContainer == player.inventoryContainer) continue;
            if (!routeOpen(registry, attempt, world, destination, root, followers) || player.worldObj != world
                || !available(player)) return false;
            try {
                if (root == player && followers.isEmpty()) {
                    window = PortalMenuTravel.prepare(player, face, destination);
                    if (window != null) continue;
                }
                player.closeScreen();
            } catch (RuntimeException | LinkageError incompatible) {
                ImmersivePortals.LOG
                    .warn("Could not close portal traveller's container {}", member.uuid(), incompatible);
                return false;
            }
        }
        if (!intact(registry, attempt, world, destination, root, followers)
            || attempt.launch() != null && !attempt.launch()
                .permits(destination, first.position())
            || !PortalPearls.permits(
                root,
                face,
                world,
                destination,
                attempt.start(),
                attempt.contact()
                    .hit(),
                first.position()))
            return false;
        for (var member : arrivals) {
            var entity = member.entity();
            if (!member.unchanged(world, window == null)
                || !member.safe(entity, destination, face.portal(), member.motion(), localGroup)) return false;
        }
        if (!intact(registry, attempt, world, destination, root, followers)) return false;
        Map<Entity, Entity> copies = Map.of();
        Map<Entity, Set<EntityPlayerMP>> informed = localGroup.isEmpty() ? Map.of()
            : new IdentityHashMap<>(arrivals.size());
        if (followers.isEmpty() && root instanceof EntityPlayerMP player) {
            if (!PortalTeleporter.move(server, player, destination, face.portal(), first, null, window)) return false;
        } else if (world == destination) {
            PortalRelations.markSeats(followers);
            for (var member : arrivals) {
                if (!(member.entity() instanceof EntityPlayerMP))
                    moveLocal(world, member.entity(), face.portal(), member.motion());
            }
            for (var member : arrivals) {
                if (member.entity() instanceof EntityPlayerMP player) {
                    if (player.playerNetServerHandler != member.connection() || player.worldObj != world) continue;
                    if (!PortalTeleporter.move(
                        server,
                        player,
                        world,
                        face.portal(),
                        member.motion(),
                        () -> sendLocalGroup(player, arrivals, informed))) continue;
                    resetPosition(player);
                    PortalRelations.syncMount(player);
                }
            }
            arrivals.removeIf(
                member -> member.entity() instanceof EntityPlayerMP player
                    && (player.playerNetServerHandler != member.connection() || player.worldObj != world
                        || !available(player)));
        } else {
            copies = transferGroup(registry, attempt, world, destination, arrivals, followers);
            if (copies == null) return false;
        }
        PortalWall.arrived(root, copies.getOrDefault(root, root), destination, face, sharedWall);
        PortalFollowing.crossed(
            root,
            copies.getOrDefault(root, root),
            world,
            destination,
            face,
            attempt.openedAt(),
            attempt.contact()
                .hit(),
            tick);
        for (var member : arrivals) {
            PortalFalls.crossed(member.entity());
            long opening = followers.isEmpty() ? attempt.openedAt() : -1;
            remember(copies.getOrDefault(member.entity(), member.entity()), group.id(), face.role(), tick, opening);
        }
        for (var member : arrivals) {
            var moved = copies.getOrDefault(member.entity(), member.entity());
            PortalProjectiles.crossed(moved);
            if (member.entity() == root && root instanceof EntityEnderPearl before
                && moved instanceof EntityEnderPearl pearl)
                PortalPearls.crossed(
                    before,
                    pearl,
                    face,
                    world,
                    destination,
                    attempt.start(),
                    attempt.contact()
                        .hit());
            var original = member.entity();
            if (original == moved) EntityArrivalMessage.updateTracking(world, original, moved);
            if (!(moved instanceof EntityPlayerMP) && (moved == original || EntityArrivalMessage.needsPhase(moved)))
                EntityArrivalMessage
                    .afterSpawn(destination, moved, member.motion(), informed.getOrDefault(moved, Set.of()));
            var movement = VISIBLE_STEPS.remove(original);
            var start = movement != null && movement == tracked ? warp.applyPoint(movement.start())
                .add(basis) : null;
            float approachStep = start == null ? 0 : movement.walkingApproach(attempt, member, moved, start);
            /**
             * Publish the replacement and its exact first step before vanilla removes the tracked source.
             */
            ImmersivePortals.instance.streaming()
                .crossing(world, original, moved, face, start, basis, approachStep);
            if (original != moved) EntityArrivalMessage.updateTracking(world, original, moved);
        }
        // A post listener cannot undo a transfer. Synchronize every member before exposing any of them to it.
        for (var member : arrivals) {
            var moved = copies.getOrDefault(member.entity(), member.entity());
            try {
                MinecraftForge.EVENT_BUS
                    .post(new PortalTravelEvent.Post(moved, face, world, destination, member.motion()));
            } catch (RuntimeException | LinkageError incompatible) {
                ImmersivePortals.LOG
                    .warn("Portal travel listener failed after arrival of {}", member.uuid(), incompatible);
            }
        }
        return true;
    }

    /**
     * A vehicle clearing a ceiling does not imply its upright passenger has cleared it. Keep the seat offsets
     * intact and sweep the extra distance each member travels after its own body has emerged from the backing.
     */
    private static boolean alignGroup(PortalSnapshot portal, List<Arrival> arrivals,
        List<PortalRelations.Link> followers) {
        if (followers.isEmpty() || !portal.hasFlag(PortalFlags.CROSS_COLLISION) || portal.curved()) return true;
        boolean mounted = portal.shape() instanceof FramelessShape shape && shape.exitMounted();
        var outward = portal.warp()
            .applyDirection(
                portal.frame()
                    .normal())
            .negate();
        if (!PortalContact.axialWall(outward) && !(mounted && PortalContact.horizontal(outward))) return true;
        var seated = new IdentityHashMap<Entity, Boolean>();
        double depth = 0, height = 0;
        double[] clearance = new double[arrivals.size()];
        for (int i = 0; i < arrivals.size(); i++) {
            var member = arrivals.get(i);
            var entity = member.entity();
            var exit = member.exit();
            if (mounted) clearance[i] = PortalContact.clearance(entity, portal, exit, outward);
            else {
                var cleared = PortalContact.clearBacking(entity, portal, exit, member.exitPlane());
                clearance[i] = Math.max(
                    0,
                    cleared.sub(exit)
                        .dot(outward));
                if (clearance[i] > 0 && !PortalContact.fitsWallExit(entity, portal, exit, outward)) return false;
            }
            // A trailing lead cannot pull its holder several blocks forward to accommodate a tether.
            if (i > 0 && !seated.containsKey(PortalRelations.vehicle(followers.get(i - 1)))) continue;
            seated.put(entity, true);
            depth = Math.max(depth, clearance[i]);
            // Each upright silhouette admits an interval. The most restrictive correction is the closest
            // possible common shift. The full body checks below reject disjoint intervals.
            double shift = PortalContact.alignWall(entity, portal, exit, outward)
                .y() - exit.y();
            if (Math.abs(shift) > Math.abs(height)) height = shift;
        }
        var offset = outward.mul(depth)
            .add(0, height, 0);
        if (!offset.isFinite() || offset.lengthSquared() > MAX_STEP * MAX_STEP) return false;
        for (int i = 0; i < arrivals.size(); i++) {
            if (clearance[i] > depth + 1e-6) return false;
            if (depth == 0 && height == 0) continue;
            var member = arrivals.get(i);
            var start = member.exit()
                .add(0, height, 0)
                .addScaled(outward, clearance[i]);
            arrivals.set(i, member.shifted(offset, start, null));
        }
        return true;
    }

    private static boolean intact(PortalRegistry registry, Attempt attempt, WorldServer source, WorldServer destination,
        Entity root, List<PortalRelations.Link> followers) {
        return routeOpen(registry, attempt, source, destination, root, followers)
            && PortalRelations.unchanged(source, root, followers);
    }

    private static boolean routeOpen(PortalRegistry registry, Attempt attempt, WorldServer source,
        WorldServer destination, Entity root, List<PortalRelations.Link> followers) {
        var face = attempt.face();
        return active(source) && active(destination)
            && loaded(
                source,
                attempt.contact()
                    .hit())
            && (destination.provider.dimensionId != -1 || source.func_73046_m()
                .getAllowNether())
            && (PortalConfig.entityTravel || root instanceof EntityPlayerMP && followers.isEmpty())
            && attempt.current(registry)
            && NetherPortals.intact(face.group());
    }

    private static Map<Entity, Entity> transferGroup(PortalRegistry registry, Attempt attempt, WorldServer source,
        WorldServer destination, List<Arrival> arrivals, List<PortalRelations.Link> followers) {
        var face = attempt.face();
        var copies = new IdentityHashMap<Entity, Entity>(arrivals.size());
        var players = new ArrayList<Arrival>();
        boolean committed = false;
        boolean movingPlayer = false;
        try {
            for (var member : arrivals) PortalPickup.stage(member.entity());
            for (var member : arrivals) {
                if (!member.unchanged(source) || !routeOpen(
                    registry,
                    attempt,
                    source,
                    destination,
                    arrivals.get(0)
                        .entity(),
                    followers)) return null;
                var entity = member.entity();
                if (entity instanceof EntityPlayerMP) {
                    players.add(member);
                    continue;
                }
                var copy = copyEntity(entity, destination, face.portal(), member.motion());
                if (copy == null || copy == entity
                    || copy.isDead
                    || !entity.getUniqueID()
                        .equals(copy.getUniqueID()))
                    return null;
                copies.put(entity, copy);
            }
            // Only copies reference one another. The source group stays attached through all cancellable joins.
            if (!PortalRelations.attach(followers, copies)) return null;
            for (var member : arrivals) {
                if (member.entity() instanceof EntityPlayerMP) continue;
                var copy = copies.get(member.entity());
                if (copy.isDead || !member.unchanged(source)
                    || !routeOpen(
                        registry,
                        attempt,
                        source,
                        destination,
                        arrivals.get(0)
                            .entity(),
                        followers)
                    || !PortalItemJoin.spawn(destination, member.entity(), copy, member.motion(), copies)) return null;
            }
            var root = arrivals.get(0)
                .entity();
            if (!intact(registry, attempt, source, destination, root, followers)
                || attempt.launch() != null && !attempt.launch()
                    .permits(
                        destination,
                        arrivals.get(0)
                            .motion()
                            .position())
                || !PortalPearls.permits(
                    root,
                    face,
                    source,
                    destination,
                    attempt.start(),
                    attempt.contact()
                        .hit(),
                    arrivals.get(0)
                        .motion()
                        .position())
                || !PortalRelations.connected(followers, copies)) return null;
            for (var member : arrivals) {
                var original = member.entity();
                if (!member.unchanged(source)) return null;
                if (original instanceof EntityFallingBlock falling && !PortalFallingBlocks.crossing(
                    falling,
                    destination,
                    member.motion()
                        .position()))
                    return null;
                var target = copies.getOrDefault(original, original);
                if (!(original instanceof EntityPlayerMP) && (!available(target) || target.worldObj != destination
                    || !original.getUniqueID()
                        .equals(target.getUniqueID())
                    || !PortalCargo.matches(original, target, false)
                    || !PortalVehicles.matches(original, target, face.portal())
                    || !PortalProjectiles.matchesFlight(original, target, face.portal())
                    || !member.motion()
                        .velocity()
                        .approxEquals(new Vec3D(target.motionX, target.motionY, target.motionZ), 1e-6)
                    || !member.motion()
                        .position()
                        .approxEquals(new Vec3D(target.posX, target.posY, target.posZ), 1.0e-6)))
                    return null;
                if (!member.safe(target, destination, face.portal(), member.motion(), copies)) return null;
            }
            if (!intact(registry, attempt, source, destination, root, followers)
                || !PortalRelations.connected(followers, copies)) return null;
            if (players.isEmpty()) {
                committed = true;
            } else {
                // All joins and cancellable callbacks succeeded. Forge respawns a player immediately and cannot
                // roll back an earlier S07, so keep the committed group if a later passenger disconnects.
                var order = new ArrayList<Entity>(copies.size());
                for (var member : arrivals) {
                    var copy = copies.get(member.entity());
                    if (copy != null) order.add(copy);
                }
                var present = new IdentityHashMap<>(copies);
                for (var member : players) {
                    var player = (EntityPlayerMP) member.entity();
                    boolean ready;
                    try {
                        ready = member.unchanged(source)
                            && routeOpen(registry, attempt, source, destination, root, followers)
                            && PortalRelations.ready(player, followers, copies, destination)
                            && (!committed || seatsStable(destination, arrivals, copies)
                                && member.safe(player, destination, face.portal(), member.motion(), present));
                    } catch (RuntimeException | LinkageError incompatible) {
                        ImmersivePortals.LOG.warn("Could not check portal passenger {}", member.uuid(), incompatible);
                        ready = false;
                    }
                    if (!ready) {
                        if (!committed) return null;
                        continue;
                    }
                    PortalRelations.queueTracking(player, destination, order);
                    movingPlayer = true;
                    PortalRelations.detach(player);
                    try {
                        PortalTeleporter.move(
                            source.func_73046_m(),
                            player,
                            destination,
                            face.portal(),
                            member.motion(),
                            () -> PortalRelations.restore(player, followers, copies));
                    } finally {
                        // A dimension-change listener can throw after the native transfer is already irreversible.
                        resetPosition(player);
                        if (player.worldObj == destination) {
                            committed = true;
                            if (player.playerNetServerHandler == member.connection() && available(player))
                                present.put(player, player);
                            else PortalRelations.forget(player);
                        } else {
                            PortalRelations.forget(player);
                            if (!committed && player.worldObj == source)
                                PortalRelations.restore(player, followers, Map.of());
                            if (player != root) TravelDeniedMessage.send(player, face.portal());
                        }
                    }
                    if (!committed) return null;
                }
                arrivals.removeIf(
                    member -> member.entity() instanceof EntityPlayerMP player
                        && (!present.containsKey(player) || player.playerNetServerHandler != member.connection()
                            || player.worldObj != destination
                            || !available(player)));
            }
            return committed ? copies : null;
        } catch (RuntimeException | LinkageError incompatible) {
            if (movingPlayer) throw incompatible;
            ImmersivePortals.LOG.warn(
                "Could not stage portal group {}",
                face.group()
                    .id(),
                incompatible);
            return null;
        } finally {
            // Reserve both sets of entities through relationship cleanup. A synchronous inventory or leash callback
            // must never see two collectible copies, even if a different mod fails while detaching a passenger.
            try {
                if (committed) {
                    for (var entry : copies.entrySet()) {
                        entry.getKey().isDead = true;
                        PortalPickup.transferred(entry.getKey(), entry.getValue());
                        PortalCargo.commit(entry.getKey(), entry.getValue());
                    }
                    try {
                        PortalRelations.settlePlayers(followers, copies, destination);
                    } finally {
                        for (var entry : copies.entrySet()) {
                            PortalRelations.retire(entry.getKey());
                            PortalProjectiles.moved(entry.getKey(), entry.getValue());
                        }
                        source.resetUpdateEntityTick();
                        destination.resetUpdateEntityTick();
                    }
                } else {
                    for (var copy : copies.values()) copy.isDead = true;
                    for (var copy : copies.values()) PortalRelations.retire(copy);
                }
            } finally {
                PortalPickup.endTransfer();
            }
        }
    }

    private static boolean seatsStable(WorldServer destination, List<Arrival> arrivals, Map<Entity, Entity> copies) {
        for (var member : arrivals) {
            var copy = copies.get(member.entity());
            if (copy != null && (copy.worldObj != destination || !available(copy)
                || !member.uuid()
                    .equals(copy.getUniqueID())
                || !member.motion()
                    .position()
                    .approxEquals(new Vec3D(copy.posX, copy.posY, copy.posZ), 1e-6)))
                return false;
        }
        return true;
    }

    /*
     * The rider can resume steering at S08 while the chunk watch changes still span several client ticks.
     */
    private static void sendLocalGroup(EntityPlayerMP player, List<Arrival> arrivals,
        Map<Entity, Set<EntityPlayerMP>> informed) {
        for (var member : arrivals) {
            var entity = member.entity();
            if (EntityArrivalMessage.beforeWatchChange(player, entity))
                informed.computeIfAbsent(entity, ignored -> new HashSet<>())
                    .add(player);
        }
    }

    private static void moveLocal(WorldServer world, Entity entity, PortalSnapshot portal, PortalMotion arrival) {
        applyEntity(entity, entity, portal, arrival);
        entity.isAirBorne = true;
        entity.velocityChanged = true;
        world.updateEntityWithOptionalForce(entity, false);
        EntityArrivalMessage.publish(world, entity);
    }

    private static Entity createCopy(Entity source, String name, WorldServer destination, Vec3D position) {
        /*
         * Vanilla throws eggs with an object-spawn packet but has no EntityList name for the class.
         */
        if (source.getClass() == EntityEgg.class) return new EntityEgg(destination);
        /**
         * Fresh vanilla orbs are twice as wide as orbs constructed for loading from disk.
         */
        if (source.getClass() == EntityXPOrb.class && source.width == .5F) return new EntityXPOrb(
            destination,
            position.x(),
            position.y(),
            position.z(),
            ((EntityXPOrb) source).xpValue);
        /**
         * A mod can take over a vanilla cart's registry name while dispensers still create the original class.
         */
        if (source instanceof EntityMinecart cart
            && (name == null || EntityList.stringToClassMapping.get(name) != cart.getClass()))
            return EntityMinecart
                .createMinecart(destination, position.x(), position.y(), position.z(), cart.getMinecartType());
        return name == null || EfrBoats.unsupported(name) ? null : EntityList.createEntityByName(name, destination);
    }

    private static Entity copyEntity(Entity entity, WorldServer destination, PortalSnapshot portal,
        PortalMotion arrival) {
        String name = EntityList.getEntityString(entity);
        // Recreate in the target world so AI tasks, navigation and mod properties bind to the right world.
        // Leave the source untouched if construction, serialization or a Forge join handler rejects the copy.
        Entity copy;
        try {
            copy = createCopy(entity, name, destination, arrival.position());
            if (copy == null || copy.getClass() != entity.getClass()) return null;
            PortalPickup.stage(copy);
            /**
             * A join listener can call setDead on the provisional vehicle while the source still owns its cargo.
             */
            PortalCargo.reserve(copy);
            if (entity instanceof EntityItem item && copy instanceof EntityItem moved) {
                if (!PortalCargo.copyItem(item, moved)) return null;
            } else if (PortalRelations.newBoat(entity)) {
                EfrBoats.copyHull(entity, copy);
            } else {
                if (!((PortalMotion.VanillaPortalState) copy).ipclassic$copyDetached(entity)) return null;
                if (entity instanceof EntityFallingBlock falling && copy instanceof EntityFallingBlock moved
                    && !PortalFallingBlocks.copy(falling, moved)) return null;
                if (entity instanceof EntityXPOrb orb && copy instanceof EntityXPOrb moved) {
                    moved.xpValue = orb.xpValue;
                    moved.xpOrbAge = orb.xpOrbAge;
                    moved.xpColor = orb.xpColor;
                    moved.field_70532_c = orb.field_70532_c;
                }
            }
            if (!PortalProjectiles.copyExplosive(entity, copy) || !PortalProjectiles.copyFlight(entity, copy)
                || !PortalCargo.matches(entity, copy, true)) return null;
            copy.dimension = destination.provider.dimensionId;
            applyEntity(entity, copy, portal, arrival);
            if (!PortalProjectiles.matchesExplosive(entity, copy) || !PortalVehicles.matches(entity, copy, portal)
                || !PortalProjectiles.matchesFlight(entity, copy, portal)) return null;
        } catch (RuntimeException | LinkageError ex) {
            ImmersivePortals.LOG.warn("Could not copy {} for portal travel", name, ex);
            return null;
        }
        return copy;
    }

    private static void applyEntity(Entity source, Entity target, PortalSnapshot portal, PortalMotion arrival) {
        if (target instanceof PortalFallingBlocks.State falling) falling.ipclassic$crossed();
        if (target instanceof PortalPickup.Orb orb) orb.ipclassic$resetAttraction();
        if (source instanceof EntityLivingBase living && target instanceof EntityLivingBase moved) {
            PortalLiving.transfer(living, moved, portal, arrival);
        } else {
            arrival.apply(target);
            PortalVehicles.transfer(source, target, portal);
            PortalProjectiles.transfer(source, target, portal);
        }
    }

    public static boolean pearlTraveller(EntityPlayerMP player, WorldServer source) {
        var previous = LAST_CROSSING.get(player.getUniqueID());
        if (player.worldObj != source || !eligible(player)
            || previous != null && previous.getFirst()
                .tick()
                == source.func_73046_m()
                    .getTickCounter()
            || source.func_73046_m()
                .getConfigurationManager().playerEntityList.stream()
                    .noneMatch(candidate -> candidate == player))
            return false;
        var companions = PortalRelations.followers(source, player);
        return companions != null && companions.isEmpty();
    }

    public static boolean pearlExit(EntityPlayerMP player, WorldServer destination, PortalMotion arrival) {
        // A pearl lands on its impact side, which may be many blocks away from the aperture.
        return safeExit(player, destination, null, arrival, arrival.position(), null, Map.of(), false, List.of());
    }

    public static void pearlArrived(EntityPlayerMP player, UUID group, int tick) {
        remember(player, group, null, tick, -1);
    }

    private static double sillRise(WorldServer world, PortalSnapshot portal, Arrival blocked,
        Map<Entity, Entity> companions) {
        if (!(portal.shape() instanceof FramelessShape shape) || !shape.exitMounted()
            || !PortalContact.horizontal(
                portal.frame()
                    .normal())
            || !PortalContact.axialWall(
                blocked.exitPlane()
                    .normal()))
            return 0;
        var entity = blocked.entity();
        var body = PortalSweep.body(entity, blocked.exit());
        double feet = blocked.exit()
            .y() - entity.yOffset
            + PortalRelations.seatDepth(entity);
        double top = feet;
        for (var box : world.getCollidingBoundingBoxes(entity, body)) {
            if (box.minY > body.minY || !box.intersectsWith(body)
                || PortalSweep.companionBox(companions, box)
                || !PortalSweep.blocks(body, box, blocked.exitPlane())) continue;
            top = Math.max(top, box.maxY);
        }
        return top <= (body.minY + body.maxY) * .5 ? top - feet : 0;
    }

    /**
     * When part of a portal exit is obstructed by a slab, corner block, or flush wall, tries small
     * aperture-bounded nudges (outward clearance, step-up, and lateral slide) so entities cross
     * smoothly through the unobstructed portion instead of getting rejected or stuck inside walls.
     */
    private static boolean recoverExit(WorldServer world, PortalSnapshot portal, Frame3D tangent, Arrival blocked,
        List<Arrival> arrivals, Map<Entity, Entity> companions) {
        if (PortalProjectiles.flight(blocked.entity())) return false;
        var warp = portal.warp();
        Vec3D outward = blocked.exitPlane()
            .normal();
        Vec3D uAxis = warp.applyDirection(tangent.axisU());
        Vec3D vAxis = warp.applyDirection(tangent.axisV());
        double halfW = Math.max(0.2, blocked.entity().width * 0.5);
        double rise = sillRise(world, portal, blocked, companions);
        double[] nudges = { 0, 0, 0, rise,
            // 1. Outward clearance along exit normal
            0.08, 0, 0, 0, 0.22, 0, 0, 0, 0.40, 0, 0, 0, 0.60, 0, 0, 0,
            // 2. Step-up for slabs/sills at the bottom of the exit
            0.05, 0, 0, 0.25, 0.05, 0, 0, 0.52, 0.25, 0, 0, 0.52,
            // 3. Lateral slide along portal U/V to clear partial wall/pillar obstructions
            0.10, halfW * 0.6, 0, 0, 0.10, -halfW * 0.6, 0, 0, 0.10, halfW * 1.1, 0, 0, 0.10, -halfW * 1.1, 0, 0, 0.10,
            0, halfW * 0.6, 0, 0.10, 0, -halfW * 0.6, 0, 0.25, halfW * 0.9, 0, 0.25, 0.25, -halfW * 0.9, 0, 0.25 };
        var reverse = warp.inverse();
        var recovered = new ArrayList<Arrival>(arrivals.size());
        for (int i = rise > 0 ? 0 : 4; i < nudges.length; i += 4) {
            Vec3D shift = outward.mul(nudges[i])
                .addScaled(uAxis, nudges[i + 1])
                .addScaled(vAxis, nudges[i + 2])
                .add(0, nudges[i + 3], 0);
            boolean sliding = nudges[i + 1] != 0 || nudges[i + 2] != 0 || nudges[i + 3] != 0;
            recovered.clear();
            for (var member : arrivals) {
                var entity = member.entity();
                var center = member.exit()
                    .add(shift)
                    .add(0, entity.height * 0.5 - entity.yOffset, 0);
                if (member.exitPlane()
                    .signedDistance(center) < -0.05 || sliding && !portal.projectsInside(reverse.applyPoint(center)))
                    break;
                // Every seat and lead must be displaced by exactly the same vector, including its clearance sweep.
                var start = member.clearanceStart();
                var shifted = member.shifted(shift, start == null ? null : start.add(shift), member.exit());
                if (!shifted.clearAtExit(world, portal, companions)) break;
                recovered.add(shifted);
            }
            if (recovered.size() != arrivals.size()) continue;
            for (int j = 0; j < recovered.size(); j++) arrivals.set(j, recovered.get(j));
            return true;
        }
        return false;
    }

    private static boolean safeExit(Entity entity, WorldServer world, PortalSnapshot portal, PortalMotion arrival,
        Vec3D exit, Plane3D exitPlane, Map<Entity, Entity> companions, boolean sharedWall, List<Vec3D> turns) {
        if (!active(world)) return false;
        Vec3D position = arrival.position();
        double half = entity.width * 0.5;
        double floor = position.y() - entity.yOffset;
        if (!position.isFinite() || !arrival.velocity()
            .isFinite()
            || !Float.isFinite(arrival.yaw())
            || !Float.isFinite(arrival.pitch())
            || !(half >= 0 && half <= 16)
            || !(entity.height >= 0 && entity.height <= 64)
            || !(floor >= 0 && floor + entity.height <= world.getHeight())
            || Math.abs(position.x()) + half >= 29999984
            || Math.abs(position.z()) + half >= 29999984
            || portal != null && !PortalContact.fitsExit(entity, portal, exit)) {
            return false;
        }
        var box = PortalSweep.body(entity, position);
        int minX = MathHelper.floor_double(box.minX);
        int minY = MathHelper.floor_double(box.minY);
        int minZ = MathHelper.floor_double(box.minZ);
        int maxX = Math.max(minX, MathHelper.floor_double(Math.nextDown(box.maxX)));
        int maxY = Math.max(minY, MathHelper.floor_double(Math.nextDown(box.maxY)));
        int maxZ = Math.max(minZ, MathHelper.floor_double(Math.nextDown(box.maxZ)));
        for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
            for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
                if (Cell.loadedColumn(world, cx, cz) != null) continue;
                if (!active(world) || portal == null
                    || entity.getClass() == EntityEnderPearl.class
                    || launching(entity)) return false;
                world.theChunkProviderServer.loadChunk(cx, cz);
                if (Cell.loadedColumn(world, cx, cz) == null) return false;
            }
        }
        if (entity instanceof EntityFallingBlock falling && !PortalFallingBlocks.crossing(falling, world, position))
            return false;
        boolean backed = false;
        for (var collision : world.getCollidingBoundingBoxes(entity, box)) {
            // Boats and minecarts may overlap their own passenger when rechecking after Forge joins.
            if (PortalSweep.companionBox(companions, collision) || !box.intersectsWith(collision)) continue;
            if (PortalSweep.blocks(box, collision, exitPlane)) return false;
            backed = true;
        }
        if (backed && !PortalProjectiles.flight(entity)
            && (!sharedWall || !PortalContact.fitsWallExit(entity, portal, position, exitPlane.normal()))) return false;
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    if (PortalSweep.dangerous(world.getBlock(x, y, z), world, x, y, z)) {
                        return false;
                    }
                }
            }
        }
        var start = exit;
        var backing = exitPlane;
        for (var turn : turns) {
            if (!active(world) || !PortalSweep.clear(entity, world, start, turn, companions, true, backing))
                return false;
            start = turn;
            if (!sharedWall) backing = null;
        }
        return active(world) && PortalSweep.clear(entity, world, start, position, companions, portal != null, backing)
            && active(world);
    }
}
