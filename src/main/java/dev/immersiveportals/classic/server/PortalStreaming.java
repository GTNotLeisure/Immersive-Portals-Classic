package dev.immersiveportals.classic.server;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.MathHelper;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.event.world.WorldEvent;

import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.PlayerEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.api.PortalGroup;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.api.PortalStats;
import dev.immersiveportals.classic.api.remote.RemoteEntry;
import dev.immersiveportals.classic.api.remote.RemoteSide;
import dev.immersiveportals.classic.compat.HodgepodgeChunks;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;
import dev.immersiveportals.classic.editor.EditorAccess;
import dev.immersiveportals.classic.frameless.DoorServer;
import dev.immersiveportals.classic.net.BlastMessage;
import dev.immersiveportals.classic.net.BlockEffectMessage;
import dev.immersiveportals.classic.net.BlockEffectMessage.Effect;
import dev.immersiveportals.classic.net.BlockEffectMessage.Kind;
import dev.immersiveportals.classic.net.ColumnPos;
import dev.immersiveportals.classic.net.InspectRequest;
import dev.immersiveportals.classic.net.PortalNetwork;
import dev.immersiveportals.classic.net.SceneEffectMessage;
import dev.immersiveportals.classic.net.SceneEffectMessage.Emission;
import dev.immersiveportals.classic.net.SceneMessage.Actor;
import dev.immersiveportals.classic.net.SceneSoundMessage;
import dev.immersiveportals.classic.net.SceneSoundMessage.Sound;
import dev.immersiveportals.classic.net.SectionData;
import dev.immersiveportals.classic.net.StatsMessage;
import dev.immersiveportals.classic.travel.EntityArrivalMessage;
import dev.immersiveportals.classic.travel.PortalPearls;
import dev.immersiveportals.classic.travel.PortalTravel;

public class PortalStreaming {

    public static final String CAMERA = "ipclassic:camera/source";
    private static final SceneTickets TICKETS = new SceneTickets();
    private final Map<UUID, Viewer> viewers = new HashMap<>();
    private final Set<UUID> connected = new HashSet<>();
    private final List<Motion> motions = new ArrayList<>();
    private Map<Entity, Motion> moving = new IdentityHashMap<>(4);
    private Map<Entity, Motion> unsettled = new IdentityHashMap<>(4);
    private final PortalTileLinks links = new PortalTileLinks();
    private int firstPlayer;
    private Thread serverThread;

    private static class Motion implements Supplier<EntityArrivalMessage> {

        private static final Comparator<Motion> ORDER = Comparator.comparingDouble(Motion::priority)
            .thenComparingInt(m -> m.entity.getEntityId());
        private final PortalGroup group;
        private final Entity entity;
        private final ColumnPos column;
        private final int id;
        private final double x;
        private final double y;
        private final double z;
        private final Vec3D start;
        private final double proximity;
        private EntityArrivalMessage packet;
        private boolean sampled;
        private boolean stopped;

        private Motion(PortalGroup group, Entity entity, ColumnPos column, Vec3D start, double proximity,
            EntityArrivalMessage packet) {
            this.group = group;
            this.entity = entity;
            this.column = column;
            this.start = start;
            this.proximity = proximity;
            this.packet = packet;
            sampled = packet != null;
            id = entity.getEntityId();
            x = entity.posX;
            y = entity.posY;
            z = entity.posZ;
        }

        private boolean stationary() {
            return entity.getEntityId() == id && entity.dimension == column.dimension()
                && entity.posX == x
                && entity.posY == y
                && entity.posZ == z
                && !entity.isDead;
        }

        private void stop() {
            stopped = true;
            sampled = false;
        }

        @Override
        public EntityArrivalMessage get() {
            if (!sampled) {
                sampled = true;
                if (!stationary()) packet = null;
                else if (stopped) packet = packet.stopped(entity);
                else packet = EntityArrivalMessage.motion(entity, start, proximity);
            }
            return packet;
        }

        private double priority() {
            return entity instanceof EntityLivingBase ? proximity : proximity + .5;
        }
    }

    public static class WorldLifecycle {

        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public void unload(WorldEvent.Unload event) {
            if (event.world instanceof WorldServer world) {
                TICKETS.detachWorld(world);
            }
        }
    }

    public PortalTileLinks links() {
        return links;
    }

    public static boolean canOpenTile(EntityPlayerMP player, int chunkX, int chunkZ) {
        var world = player.getServerForPlayer();
        return world.theChunkProviderServer.chunkExists(chunkX, chunkZ) && world.getPlayerManager()
            .isPlayerWatchingChunk(player, chunkX, chunkZ);
    }

    public static SceneTickets tickets() {
        return TICKETS;
    }

    public static void changed(WorldServer world, int x, int y, int z) {
        TICKETS.changed(world, x, y, z);
        PortalNeighbors.changed(world, x, y, z);
    }

    public static void tileEvent(WorldServer world, int x, int y, int z, int event, int value) {
        if (observers() != null) TICKETS.tileEvent(world, x, y, z, event, value);
    }

    public PortalMelee melee(EntityPlayerMP player) {
        var viewer = viewers.get(player.getUniqueID());
        return viewer == null ? null : viewer.melee();
    }

    public List<ColumnPos> exits(EntityPlayerMP player) {
        var viewer = viewers.get(player.getUniqueID());
        return viewer == null ? List.of() : viewer.exits();
    }

    public boolean watches(EntityPlayerMP player, ColumnPos column) {
        var viewer = viewers.get(player.getUniqueID());
        return viewer != null && viewer.active() && viewer.watches(column);
    }

    public boolean prepared(EntityPlayerMP player, ColumnPos column, int section) {
        var viewer = viewers.get(player.getUniqueID());
        return viewer != null && viewer.active() && viewer.prepared(column, section);
    }

    public PortalGroup previewGroup(EntityPlayerMP player, PortalSnapshot portal) {
        var viewer = viewers.get(player.getUniqueID());
        var face = viewer == null ? null : viewer.previewFace(player, portal);
        return face == null ? null : face.group();
    }

    public void arrived(EntityPlayerMP player, PortalSnapshot portal) {
        if (portal != null && !portal.dimension()
            .equals(portal.targetDimension())) TICKETS.arrived(player);
        var viewer = viewers.get(player.getUniqueID());
        if (viewer != null) viewer.arrived(player, portal);
    }

    @RemoteEntry(value = RemoteSide.SERVER, name = CAMERA)
    public static void camera(EntityPlayerMP player, UUID entrance, boolean observing) {
        var viewer = ImmersivePortals.instance.streaming().viewers.get(player.getUniqueID());
        if (viewer != null) viewer.camera(player, entrance, observing);
    }

    public void relocate(EntityPlayerMP player, PortalGroup group) {
        var viewer = viewers.get(player.getUniqueID());
        if (viewer == null || !viewer.active()) HodgepodgeChunks.updateWatches(player);
        else viewer.relocate(player, group);
    }

    public void leaveWorld(EntityPlayerMP player) {
        PortalPearls.invalidate(player);
        var viewer = viewers.get(player.getUniqueID());
        if (viewer != null) viewer.leaveWorld();
    }

    public void sendEffect(EntityPlayerMP actor, ColumnPos column, Effect effect) {
        sendEffect(actor, column, effect, true);
    }

    public void sendEffect(EntityPlayerMP actor, ColumnPos column, Effect effect, boolean shared) {
        var world = DimensionManager.getWorld(column.dimension());
        if (world == null || effect.dimension() != column.dimension()) return;
        boolean part = effect.kind() == Kind.BREAK && effect.contact() != null;
        for (var player : actor.mcServer.getConfigurationManager().playerEntityList) {
            if (player == actor) continue;
            var viewer = viewers.get(player.getUniqueID());
            boolean local = player.worldObj == world && world.getPlayerManager()
                .isPlayerWatchingChunk(player, column.x(), column.z());
            boolean nearby = part && local
                && player.getDistanceSq(effect.x() + .5, effect.y() + .5, effect.z() + .5) < 4096;
            if (!nearby && !(shared && viewer != null && viewer.active() && (local || viewer.watches(column))))
                continue;
            if (viewer != null && !viewer.acceptEffect(actor.mcServer.getTickCounter())) continue;
            /*
             * Observers receive only the destination, including local multipart effects from a private route.
             */
            var observed = new Effect(
                effect.kind(),
                player.dimension,
                effect.dimension(),
                effect.x(),
                effect.y(),
                effect.z(),
                effect.blockId(),
                effect.metadata(),
                effect.side(),
                effect.impact(),
                null,
                effect.contact());
            PortalNetwork.send(new BlockEffectMessage(observed), player);
        }
    }

    public boolean onServerThread() {
        return serverThread == Thread.currentThread();
    }

    public static PortalStreaming observers() {
        var instance = ImmersivePortals.instance;
        if (instance == null) return null;
        var streaming = instance.streaming();
        return streaming.onServerThread() && !streaming.viewers.isEmpty() ? streaming : null;
    }

    public void sound(WorldServer world, EntityPlayer excluded, String name, double x, double y, double z, float volume,
        float pitch) {
        if (viewers.isEmpty() || name == null || world.captureBlockSnapshots || world.restoringBlockSnapshots) return;
        var column = new ColumnPos(
            world.provider.dimensionId,
            MathHelper.floor_double(x) >> 4,
            MathHelper.floor_double(z) >> 4);
        var server = world.func_73046_m();
        Sound sound = null;
        for (var player : server.getConfigurationManager().playerEntityList) {
            if (player == excluded) continue;
            var viewer = viewers.get(player.getUniqueID());
            if (viewer == null || !viewer.active()) continue;
            boolean local = player.worldObj == world;
            if (local) {
                double radius = 16.0 * Math.max(1, volume);
                if (player.getDistanceSq(x, y, z) < radius * radius) continue;
            }
            if (!viewer.watches(column) && !(local && world.getPlayerManager()
                .isPlayerWatchingChunk(player, column.x(), column.z()))) continue;
            if (sound == null) {
                sound = new Sound(column.dimension(), new Vec3D(x, y, z), name, volume, pitch);
                if (!sound.valid()
                    || PortalInteraction.activeBlock(world) && PortalBlockFeedback.handlesSound(world, x, y, z, name))
                    return;
            }
            if (viewer.acceptSound(server.getTickCounter()))
                PortalNetwork.send(new SceneSoundMessage(player.dimension, sound), player);
        }
    }

    public void auxiliary(WorldServer world, EntityPlayer excluded, int event, int x, int y, int z, int data) {
        if (viewers.isEmpty()) return;
        relay(
            world,
            excluded,
            new Emission(world.provider.dimensionId, new Vec3D(x, y, z), event, data, null, 0, Vec3D.ZERO, 0));
    }

    public void particles(WorldServer world, String name, double x, double y, double z, int count, double dx, double dy,
        double dz, double speed) {
        if (viewers.isEmpty()) return;
        relay(
            world,
            null,
            new Emission(
                world.provider.dimensionId,
                new Vec3D(x, y, z),
                0,
                0,
                name,
                Math.min(1024, count),
                new Vec3D(dx, dy, dz),
                speed));
    }

    private void relay(WorldServer world, EntityPlayer excluded, Emission emission) {
        if (!emission.valid()) return;
        var server = world.func_73046_m();
        var column = emission.column();
        var point = emission.point();
        for (var player : server.getConfigurationManager().playerEntityList) {
            if (player == excluded) continue;
            var viewer = viewers.get(player.getUniqueID());
            if (viewer == null || !viewer.active()) continue;
            boolean local = player.worldObj == world;
            if (local) {
                if (emission.event() != 0) {
                    if (player.getDistanceSq(point.x(), point.y(), point.z()) < 4096) continue;
                } else {
                    var p = player.getPlayerCoordinates();
                    double x = p.posX - point.x(), y = p.posY - point.y(), z = p.posZ - point.z();
                    if (x * x + y * y + z * z <= 256) continue;
                }
            }
            if (!viewer.watches(column) && !(local && world.getPlayerManager()
                .isPlayerWatchingChunk(player, column.x(), column.z()))) continue;
            if (viewer.acceptEffect(server.getTickCounter())) {
                PortalNetwork.send(new SceneEffectMessage(player.dimension, emission), player);
            }
        }
    }

    public void blast(WorldServer world, Vec3D origin, boolean huge, Set<EntityPlayerMP> heard) {
        if (viewers.isEmpty()) return;
        var pos = new ColumnPos(
            world.provider.dimensionId,
            MathHelper.floor_double(origin.x()) >> 4,
            MathHelper.floor_double(origin.z()) >> 4);
        for (var player : world.func_73046_m()
            .getConfigurationManager().playerEntityList) {
            var viewer = viewers.get(player.getUniqueID());
            if (viewer == null || !viewer.active()) continue;
            // Nearby same-world openings use vanilla chunks instead of remote subscriptions.
            boolean local = player.worldObj == world;
            if (!viewer.watches(pos) && !(local && world.getPlayerManager()
                .isPlayerWatchingChunk(player, pos.x(), pos.z()))) continue;
            // The native S27 already produces both the full-sized flash and the sound in this radius.
            if (local && player.getDistanceSq(origin.x(), origin.y(), origin.z()) < 4096) continue;
            PortalNetwork.send(
                new BlastMessage(player.dimension, pos.dimension(), origin, huge, !heard.contains(player)),
                player);
        }
    }

    public void crossing(WorldServer source, int previous, Entity entity) {
        crossing(source, previous, entity, null, null, null, Vec3D.ZERO, 0);
    }

    public void crossing(WorldServer source, Entity original, Entity entity, PortalFace face, Vec3D start,
        Vec3D basis) {
        crossing(source, original, entity, face, start, basis, 0);
    }

    public void crossing(WorldServer source, Entity original, Entity entity, PortalFace face, Vec3D start, Vec3D basis,
        float approachStep) {
        crossing(source, original.getEntityId(), entity, original, face, start, basis, approachStep);
    }

    private void crossing(WorldServer source, int previous, Entity entity, Entity original, PortalFace face,
        Vec3D start, Vec3D basis, float approachStep) {
        if (viewers.isEmpty()) return;
        var group = face == null ? null : face.group();
        if (original != null) unsettled.remove(original);
        var target = new ColumnPos(
            entity.dimension,
            MathHelper.floor_double(entity.posX) >> 4,
            MathHelper.floor_double(entity.posZ) >> 4);
        var packet = start == null ? null
            : EntityArrivalMessage.crossing(entity, start, face, previous, basis, approachStep);
        var actor = packet != null ? packet.actor() : entity.isDead ? null : Actor.visible(entity);
        boolean replacement = original != null && original != entity
            && original.worldObj == source
            && entity.dimension != source.provider.dimensionId
            && original.getUniqueID()
                .equals(entity.getUniqueID());
        var crossing = new Viewer.Crossing(source.provider.dimensionId, previous, target, entity, actor, group, packet);
        boolean sent = false;
        for (var player : source.func_73046_m()
            .getConfigurationManager().playerEntityList) {
            if (player == entity) continue;
            var viewer = viewers.get(player.getUniqueID());
            if (viewer == null) continue;
            boolean nativeSource = replacement && EntityArrivalMessage.tracks(player, original);
            if (viewer.crossing(player, crossing, nativeSource)) sent = true;
        }
        if (sent) moving.put(entity, new Motion(group, entity, target, start, 0, packet));
    }

    public void motion(PortalGroup group, Entity entity, Vec3D previous, double proximity) {
        if (viewers.isEmpty()) return;
        unsettled.remove(entity);
        var column = new ColumnPos(
            entity.dimension,
            MathHelper.floor_double(entity.posX) >> 4,
            MathHelper.floor_double(entity.posZ) >> 4);
        motions.add(new Motion(group, entity, column, previous, proximity, null));
    }

    private void beginMotions() {
        motions.clear();
        var reusable = unsettled;
        unsettled = moving;
        moving = reusable;
        moving.clear();
    }

    private void finishMotions() {
        if (!unsettled.isEmpty()) {
            if (PortalConfig.entityTravel && PortalConfig.seamlessTravel && !viewers.isEmpty()) {
                for (var last : unsettled.values()) {
                    if (!last.stationary()) continue;
                    last.stop();
                    motions.add(last);
                }
            }
            unsettled.clear();
        }
        if (motions.size() + moving.size() > Viewer.MOTIONS_PER_TICK) motions.sort(Motion.ORDER);
    }

    /**
     * Deliver confirmed steps after spawn and scene traffic so a new actor can use its first step.
     */
    private void sendMotions(EntityPlayerMP player, Viewer viewer) {
        EntityArrivalMessage.MotionBatch batch = null;
        int remaining = viewer.remainingMotions(player.mcServer.getTickCounter());
        if (remaining <= 0) return;
        for (var motion : motions) {
            if (!viewer.acceptSample(player, motion.group, motion.entity, motion.column, motion)) continue;
            if (batch == null) batch = new EntityArrivalMessage.MotionBatch();
            if (!motion.stopped) moving.put(motion.entity, motion);
            if (batch.add(motion.packet) || --remaining <= 0) break;
        }
        if (batch != null) PortalNetwork.send(batch, player);
    }

    @SubscribeEvent
    public void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.player instanceof EntityPlayerMP player) {
            EditorAccess.forget(player);
            EditorAccess.publish(player, PortalRegistry.get(player.worldObj), null);
        }
    }

    @SubscribeEvent
    public void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.player instanceof EntityPlayerMP player) {
            EditorAccess.forget(player);
            PortalContainerSession.disconnect(player);
            PortalInteraction.forget(player);
            InspectRequest.forget(player);
            PortalNetwork.forget(player);
            PortalPearls.invalidate(player);
        }
        DoorServer.logout(event.player.getUniqueID());
        var viewer = viewers.remove(event.player.getUniqueID());
        if (viewer != null) viewer.close();
    }

    @SubscribeEvent
    public void dimensionChanged(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.player instanceof EntityPlayerMP player) {
            PortalSigns.forget(player);
            PortalPearls.invalidate(player);
        }
    }

    @SubscribeEvent
    public void respawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.player instanceof EntityPlayerMP player) {
            PortalSigns.forget(player);
            PortalPearls.invalidate(player);
        }
    }

    @SubscribeEvent
    public void tick(TickEvent.ServerTickEvent event) {
        if (event.phase == TickEvent.Phase.START) {
            serverThread = Thread.currentThread();
            TICKETS.startServerTick();
            PortalNetwork.process();
            return;
        }
        var server = MinecraftServer.getServer();
        var overworld = DimensionManager.getWorld(0);
        if (server == null || overworld == null) return;
        int tick = server.getTickCounter();
        ChunkUpdateTrace.flush(tick);
        TICKETS.beginTick(tick);
        boolean toolsActive = PortalStats.toolsActive();
        DoorServer.tick(overworld, tick);
        beginMotions();
        PortalTravel.tick(server);
        finishMotions();
        var registry = PortalRegistry.get(overworld);
        PortalNeighbors.tick(registry, tick);
        links.tick(registry, tick);
        boolean changed = toolsActive != PortalStats.toolsActive();
        if (registry.groups()
            .isEmpty() && viewers.isEmpty()) {
            TICKETS.finishTick(viewers.values());
            boolean idle = updateStatistics(0);
            if (changed || idle || tick % 20 == 0) {
                boolean update = changed || idle
                    || PortalStats.toolsActive()
                    || TICKETS.size() != 0
                    || TICKETS.retiringChunks() != 0;
                sendStatistics(server, registry, update);
            }
            return;
        }

        int active = 0;
        connected.clear();
        var players = server.getConfigurationManager().playerEntityList;
        // The global generation budget can be one chunk. Rotate who gets the first chance to spend it.
        int count = players.size();
        for (int index = 0; index < count; index++) {
            var player = players.get((firstPlayer + index) % count);
            var id = player.getUniqueID();
            connected.add(id);
            var viewer = viewers.computeIfAbsent(id, ignored -> new Viewer(TICKETS));
            viewer.tick(player, registry, tick, server.getAllowNether());
            if (viewer.active()) {
                if (!motions.isEmpty()) sendMotions(player, viewer);
                active++;
            }
        }
        motions.clear();
        firstPlayer = count == 0 ? 0 : (firstPlayer + 1) % count;
        viewers.entrySet()
            .removeIf(entry -> {
                if (connected.contains(entry.getKey()) && !registry.groups()
                    .isEmpty()) return false;
                entry.getValue()
                    .close();
                return true;
            });
        TICKETS.finishTick(viewers.values());
        boolean idle = updateStatistics(active);
        if (changed || idle
            || tick % 20 == 0
            || registry.groups()
                .isEmpty())
            sendStatistics(server, registry, true);
    }

    private static boolean updateStatistics(int active) {
        PortalStats.streamed(TICKETS.streamingElapsed());
        return PortalStats.watching(TICKETS.size(), active, TICKETS.pendingLoads(), TICKETS.retiringChunks());
    }

    private static void sendStatistics(MinecraftServer server, PortalRegistry registry, boolean update) {
        var message = update ? new StatsMessage(PortalStats.stats()) : null;
        for (EntityPlayerMP player : server.getConfigurationManager().playerEntityList) {
            EditorAccess.publish(player, registry, message);
        }
    }

    public void stop() {
        serverThread = null;
        motions.clear();
        moving.clear();
        unsettled.clear();
        links.clear();
        PortalNeighbors.clear();
        PortalTravel.reset();
        viewers.values()
            .forEach(Viewer::close);
        viewers.clear();
        connected.clear();
        firstPlayer = 0;
        DoorServer.reset();
        TICKETS.clear();
        SectionData.releaseEncoder();
        SectionData.releaseDecoder();
        PortalMining.clear();
        PortalInteraction.clear();
        PortalSigns.clear();
        InspectRequest.clear();
        EditorAccess.clear();
        PortalNetwork.reset();
        PortalStats.reset();
    }
}
