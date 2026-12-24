package dev.immersiveportals.classic.client;

import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.client.multiplayer.ChunkProviderClient;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.entity.Entity;
import net.minecraft.util.MathHelper;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.client.render.PortalBlockAtlas;
import dev.immersiveportals.classic.client.render.PortalCameraExit;
import dev.immersiveportals.classic.client.render.PortalCameraTrace;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.compat.PortalMapImages;
import dev.immersiveportals.classic.compat.PortalMapView;
import dev.immersiveportals.classic.compat.roxy.RoxyWorldPreparation;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.plan.TimingWindow;
import dev.immersiveportals.classic.core.plan.TimingWindow.Summary;
import dev.immersiveportals.classic.net.ColumnPos;
import dev.immersiveportals.classic.net.SceneMessage;
import dev.immersiveportals.classic.travel.TravelMessage;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;

public class PortalHandoff {

    private static final long RECEIPT_LIMIT = 30_000_000_000L;
    private static final long DRAW_LIMIT = 3_000_000_000L;
    private static final long HORIZON_LIMIT = 12_000_000_000L;
    private static final long ACTOR_LIMIT = 850_000_000L;
    private static final long EXTENSION_LIMIT = 12_000_000_000L;
    private static final int TERRAIN_FRAMES = 24;
    private static final int ACTOR_FRAMES = 8;
    private static final long DENIAL_LIMIT = 150_000_000L;
    private static final TimingWindow FIRST_FRAME = new TimingWindow();
    private static final Int2ObjectOpenHashMap<Entity> LANDING_ACTORS = new Int2ObjectOpenHashMap<>();
    private static long receivedAt;
    private static long confirmedAt;
    private static long lastConfirmation;
    private static volatile Arrival arrival;
    private static volatile Arrival horizon;
    private static volatile UUID revoked;
    private static volatile Denial denial;
    private static volatile int correction;
    private static volatile long hudRevision;
    private static int checkTicks;
    private static volatile int destinationFrames;

    private record Denial(UUID face, WorldClient world, int playerId, long deadline) {

        private boolean valid(Minecraft client) {
            var player = client.thePlayer;
            return world == client.theWorld && player != null
                && player.worldObj == world
                && player.getEntityId() == playerId
                && player.isEntityAlive()
                && deadline - System.nanoTime() > 0;
        }
    }

    private record Arrival(int dimension, Vec3D point, long deadline, boolean acknowledged, boolean changedWorld,
        int radius, UUID face) {

        private Arrival(TravelMessage message, boolean confirmed) {
            this(
                message.destination(),
                message.position(),
                System.nanoTime() + (confirmed ? DRAW_LIMIT : RECEIPT_LIMIT),
                confirmed,
                message.source() != message.destination(),
                Math.min(PortalConfig.remoteRadius, Minecraft.getMinecraft().gameSettings.renderDistanceChunks),
                message.face());
        }

        private boolean valid() {
            return valid(deadline - System.nanoTime());
        }

        private boolean valid(long remaining) {
            // Pipeline compilation and world listeners can consume the whole wall-clock grace period
            // before a single destination frame is presented. Bound retention by both frames and time.
            return remaining > 0 || acknowledged && remaining > -EXTENSION_LIMIT && destinationFrames < TERRAIN_FRAMES;
        }
    }

    private PortalHandoff() {}

    public static void deny(int dimension, UUID face) {
        var client = Minecraft.getMinecraft();
        var player = client.thePlayer;
        if (client.theWorld == null || player == null
            || player.worldObj != client.theWorld
            || player.dimension != dimension
            || !player.isEntityAlive()) return;
        // On an integrated server the reply can arrive before interpolation first crosses the plane.
        denial = new Denial(face, client.theWorld, player.getEntityId(), System.nanoTime() + DENIAL_LIMIT);
    }

    public static boolean denied(UUID face) {
        var current = denial;
        return current != null && current.face()
            .equals(face) && current.valid(Minecraft.getMinecraft());
    }

    public static void corrected() {
        denial = null;
        correction++;
    }

    public static int correction() {
        return correction;
    }

    public static long hudRevision() {
        return hudRevision;
    }

    public static void refreshHud() {
        hudRevision++;
    }

    public static void prepare(TravelMessage message) {
        PortalCameraExit.prepare(Minecraft.getMinecraft(), message);
        LANDING_ACTORS.clear();
        denial = null;
        revoked = null;
        horizon = null;
        arrival = message.seamless() ? new Arrival(message, false) : null;
        receivedAt = arrival != null && arrival.changedWorld() ? System.nanoTime() : 0;
        confirmedAt = 0;
        if (arrival != null) refreshHud();
        PortalBlockAtlas.prepare();
    }

    public static boolean awaitingPosition(int dimension) {
        var current = arrival;
        return current != null && !current.acknowledged() && current.dimension() == dimension && current.valid();
    }

    public static void depart(Minecraft client, TravelMessage message) {
        if (message.seamless() && PortalConfig.renderEntities && message.source() != message.destination())
            ClientPortals.terrain()
                .depart(client, message.source(), message.destination());
        if (message.seamless() && Mods.roxyTerrain()) RoxyWorldPreparation.departing();
        if (message.seamless() && PortalConfig.prepareDimensions && Mods.journeyMapMonitor())
            PortalMapImages.departing();
        PortalCameraTrace.depart(client, message);
    }

    public static UUID pendingFace() {
        var current = arrival;
        return current != null && !current.acknowledged() && current.valid() ? current.face() : null;
    }

    public static UUID terrainFace() {
        var current = arrival;
        return current != null && current.valid() && !revoked(current) ? current.face() : null;
    }

    public static Vec3D pendingLanding(UUID face) {
        var current = arrival;
        return current != null && !current.acknowledged() && face.equals(current.face()) && current.valid()
            ? current.point()
            : null;
    }

    public static void confirm(TravelMessage message) {
        if (message.seamless()) {
            confirmedAt = receivedAt != 0 && awaitingPosition(message.destination()) ? System.nanoTime() : 0;
            refreshHud();
            destinationFrames = 0;
            arrival = new Arrival(message, true);
            horizon = arrival.changedWorld() && !revoked(arrival) ? arrival : null;
            checkTicks = 3;
        }
    }

    public static void finishFrame(Minecraft client) {
        PortalCameraTrace.finishFrame();
        if (confirmedAt == 0 || destinationFrames == 0) return;
        var current = arrival;
        if (current != null && current.acknowledged()
            && current.changedWorld()
            && current.valid()
            && client.theWorld != null
            && client.theWorld.provider.dimensionId == current.dimension()
            && client.thePlayer != null
            && client.thePlayer.worldObj == client.theWorld) {
            FIRST_FRAME.add(System.nanoTime() - receivedAt);
            lastConfirmation = confirmedAt - receivedAt;
        }
        receivedAt = confirmedAt = 0;
    }

    public static Summary frameTimes() {
        return FIRST_FRAME.summary();
    }

    public static long lastConfirmationNanos() {
        return lastConfirmation;
    }

    public static void clearTimings() {
        FIRST_FRAME.clear();
        receivedAt = confirmedAt = lastConfirmation = 0;
    }

    /**
     * The stock client provider reports even its shared EmptyChunk as present.
     */
    public static boolean landingReady(EntityClientPlayerMP player) {
        if (player == null) return false;
        var world = player.worldObj;
        int x = MathHelper.floor_double(player.posX);
        int z = MathHelper.floor_double(player.posZ);
        if (world == null || !world.blockExists(x, 0, z)) return false;
        var provider = world.getChunkProvider();
        if (provider == null || provider.getClass() != ChunkProviderClient.class) return true;
        var column = world.getChunkFromChunkCoords(x >> 4, z >> 4);
        return column != null && column.worldObj == world
            && column.xPosition == (x >> 4)
            && column.zPosition == (z >> 4)
            && !column.isEmpty()
            && column.isChunkLoaded
            && (column.getClass() != Chunk.class || column.isTerrainPopulated);
    }

    /**
     * EmptyChunk can leave addedToChunk set when a real column replaces it at the same coordinates.
     */
    private static void repairIndex(WorldClient world, EntityClientPlayerMP player) {
        var provider = world.getChunkProvider();
        if (!player.addedToChunk || provider == null || provider.getClass() != ChunkProviderClient.class) return;
        int x = MathHelper.floor_double(player.posX) >> 4;
        int z = MathHelper.floor_double(player.posZ) >> 4;
        if (x != player.chunkCoordX || z != player.chunkCoordZ) return;
        var column = world.getChunkFromChunkCoords(x, z);
        if (column == null || column.getClass() != Chunk.class
            || column.entityLists == null
            || column.entityLists.length == 0) return;
        int y = MathHelper.clamp_int(MathHelper.floor_double(player.posY) >> 4, 0, column.entityLists.length - 1);
        if (y == player.chunkCoordY && column.entityLists[y] != null && !column.entityLists[y].contains(player))
            column.addEntity(player);
    }

    private static boolean present(WorldClient world, EntityClientPlayerMP player) {
        /*
         * Entity.equals uses the numeric ID, which the departing player can still share for one tick.
         */
        for (var entity : world.loadedEntityList) if (entity == player) return true;
        return false;
    }

    public static void tick(Minecraft client) {
        var rejected = denial;
        if (rejected != null && !rejected.valid(client)) denial = null;
        var current = arrival;
        if (current == null) return;
        if (!current.valid()) {
            expire();
            return;
        }
        if (!LANDING_ACTORS.isEmpty() && !showActors(current, current.dimension())) LANDING_ACTORS.clear();
        var player = client.thePlayer;
        var world = client.theWorld;
        if (player == null || world == null
            || player.worldObj != world
            || player.dimension != current.dimension()
            || player.isDead) return;
        /*
         * S07 can present the destination HUD before S08 confirms motion and permits the entity repair.
         */
        if (current.changedWorld() && (!current.acknowledged() || checkTicks == 3)
            && PortalConfig.prepareDimensions
            && Mods.journeyMapMonitor()) resumeMap(client);
        if (!current.acknowledged() || checkTicks == 0) return;
        if (!landingReady(player)) {
            /*
             * Reserve a retry for the real landing column until the current handoff expires.
             */
            checkTicks = Math.min(checkTicks, 2);
            return;
        }
        checkTicks--;
        // S21 can enqueue removal a tick before S08. Vanilla retries this only every 30 ticks.
        if (!present(world, player)) {
            if (world.loadedEntityList.contains(player)) return;
            world.joinEntityInSurroundings(player);
            checkTicks = 0;
            if (client.theWorld != world || client.thePlayer != player
                || player.isDead
                || !present(world, player)
                || !landingReady(player)) return;
        }
        repairIndex(world, player);
    }

    @Optional.Method(modid = Mods.Id.JOURNEY_MAP)
    private static void resumeMap(Minecraft client) {
        PortalMapView.arrive(client);
    }

    public static void reset() {
        if (arrival != null || horizon != null) refreshHud();
        revoked = null;
        invalidateHorizon();
        expire();
    }

    private static void expire() {
        LANDING_ACTORS.clear();
        PortalBlockAtlas.release();
        denial = null;
        arrival = null;
        receivedAt = confirmedAt = 0;
        checkTicks = 0;
    }

    public static boolean pending() {
        var current = arrival;
        return current != null && current.valid();
    }

    public static boolean changingDimension() {
        var current = arrival;
        return current != null && current.changedWorld() && current.valid();
    }

    /*
     * A portal S07 replaces the client world while retaining the connection and its negotiated registries.
     */
    public static boolean reusesRegistries(World world) {
        if (!PortalConfig.prepareDimensions || !(world instanceof WorldClient)) return false;
        if (!(Minecraft.getMinecraft()
            .getNetHandler() instanceof TravelMessage.Receiver network)) return false;
        var message = network.ipclassic$portalRespawn();
        return message != null && message.seamless() && message.destination() == world.provider.dimensionId;
    }

    public static boolean transferringView() {
        var current = arrival;
        return current != null && current.changedWorld() && current.valid() && !revoked(current);
    }

    /**
     * Match a rendered destination eye to the server's landing point before vanilla applies the position packet.
     */
    public static Vec3D destinationPoint(int dimension) {
        var current = arrival;
        return current != null && current.dimension() == dimension && current.valid() ? current.point() : null;
    }

    /**
     * The shader's first clear runs before vanilla sets up fog for the new world.
     */
    public static boolean firstDimensionFrame(WorldClient world) {
        var current = arrival;
        return current != null && current.changedWorld()
            && world != null
            && world.provider.dimensionId == current.dimension()
            && (!current.acknowledged() || destinationFrames == 0)
            && current.valid();
    }

    public static boolean showActors(int dimension) {
        return showActors(arrival, dimension);
    }

    private static boolean showActors(Arrival current, int dimension) {
        if (current == null || current.dimension() != dimension || revoked(current)) return false;
        long remaining = current.deadline() - System.nanoTime();
        return current.valid(remaining)
            && (!current.acknowledged() || remaining > DRAW_LIMIT - ACTOR_LIMIT || destinationFrames < ACTOR_FRAMES);
    }

    protected static boolean retainActor(int dimension, double x, double z) {
        var current = arrival;
        return showActors(current, dimension)
            && inside(current, MathHelper.floor_double(x) >> 4, MathHelper.floor_double(z) >> 4);
    }

    protected static void trackActor(Entity live) {
        var current = arrival;
        if (current == null || !current.changedWorld() || live == Minecraft.getMinecraft().thePlayer) return;
        int id = live.getEntityId();
        var known = LANDING_ACTORS.get(id);
        if (known != live && (known != null || LANDING_ACTORS.size() < SceneMessage.LIMIT)
            && nearLanding(current, live)
            && Mods.angelicaRenderer()) LANDING_ACTORS.put(id, live);
    }

    private static boolean nearLanding(Arrival current, Entity live) {
        if (!retainActor(live.dimension, live.posX, live.posZ)) return false;
        var point = current.point();
        int reach = 16 * (current.radius() + 1);
        return Math.abs(live.posX - point.x()) < reach && Math.abs(live.posY - point.y()) < reach
            && Math.abs(live.posZ - point.z()) < reach;
    }

    protected static boolean trackingActor(Entity live) {
        if (LANDING_ACTORS.isEmpty() || LANDING_ACTORS.get(live.getEntityId()) != live) return false;
        var current = arrival;
        return current != null && current.changedWorld() && nearLanding(current, live);
    }

    public static boolean retain(ColumnPos column) {
        var current = arrival;
        if (current == null || current.dimension() != column.dimension() || !current.valid() || revoked(current))
            return false;
        return inside(current, column.x(), column.z());
    }

    private static boolean inside(Arrival current, int columnX, int columnZ) {
        int x = (int) Math.floor(
            current.point()
                .x())
            >> 4;
        int z = (int) Math.floor(
            current.point()
                .z())
            >> 4;
        // Keep the full set of streamed columns for a short handoff. The mesh cache draws only
        // geometry already visible at the entrance, except for a small area around the landing.
        int radius = current.radius();
        return Math.abs(x - columnX) <= radius && Math.abs(z - columnZ) <= radius;
    }

    /**
     * A distant mesh can outlive the snapshot. It never prolongs actor, inventory or shader state.
     */
    public static boolean terrainPending() {
        return pending() || retainsTerrain(horizon);
    }

    /**
     * Native bulk delivery can continue after the short actor and camera handoff has expired.
     */
    public static boolean receivingTerrain(World world) {
        if (world == null || world.provider == null) return false;
        var current = arrival;
        if (current != null && current.valid()) {
            return current.changedWorld() && world.provider.dimensionId == current.dimension() && !revoked(current);
        }
        var remaining = horizon;
        return retainsTerrain(remaining) && world.provider.dimensionId == remaining.dimension();
    }

    private static boolean retainsTerrain(Arrival current) {
        return current != null && current.deadline() - System.nanoTime() > DRAW_LIMIT - HORIZON_LIMIT
            && PortalConfig.seamlessTravel
            && PortalConfig.renderPortals;
    }

    public static void invalidateHorizon() {
        horizon = null;
    }

    public static void revoke(UUID face) {
        PortalCameraExit.revoke(face);
        var current = arrival;
        if (current != null && face.equals(current.face())) {
            revoked = face;
            LANDING_ACTORS.clear();
        }
        var remaining = horizon;
        if (remaining != null && face.equals(remaining.face())) invalidateHorizon();
    }

    private static boolean revoked(Arrival current) {
        var face = revoked;
        return face != null && face.equals(current.face());
    }

    /**
     * Called once for the destination's main terrain stage, never from a shadow or portal pass.
     */
    public static Vec3D beginFrame(WorldClient world) {
        var current = arrival;
        if (world == null) return null;
        if (current == null || !current.valid()) {
            var remaining = horizon;
            return remaining != null && world.provider.dimensionId == remaining.dimension() && terrainPending()
                ? remaining.point()
                : null;
        }
        if (world.provider.dimensionId != current.dimension()) return null;
        if (current.acknowledged() && destinationFrames < TERRAIN_FRAMES) destinationFrames++;
        // Keep advancing the real transfer and its frame limit without retaining a withdrawn view.
        return revoked(current) ? null : current.point();
    }
}
