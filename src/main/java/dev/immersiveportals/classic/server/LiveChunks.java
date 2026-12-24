package dev.immersiveportals.classic.server;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.network.play.server.S26PacketMapChunkBulk;
import net.minecraft.server.management.PlayerManager.PlayerInstance;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.world.ChunkWatchEvent;

import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.api.PortalTileVisuals;
import dev.immersiveportals.classic.compat.HodgepodgeChunks;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.net.ColumnPos;

public class LiveChunks {

    private static final int COLUMNS_PER_TICK = 2;
    private static final int MAX_LIVE = 25;
    private final Map<ColumnPos, PlayerInstance> watches = new HashMap<>();
    private EntityPlayerMP owner;
    private WorldServer world;
    private static EntityPlayerMP retiring;
    private static Relocation moving;
    private Relocation relocation;

    /*
     * Retain delivered watches only when the old view actually drops them.
     */
    private class Relocation {

        private final EntityPlayerMP player = owner;
        private final WorldServer server = world;
        private final Map<PlayerInstance, ColumnPos> offered = new IdentityHashMap<>();
        private final Map<ColumnPos, PlayerInstance> retained = new LinkedHashMap<>();

        private Relocation(int x, int z) {
            var manager = server.getPlayerManager();
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    var pos = new ColumnPos(player.dimension, x + dx, z + dz);
                    if (!inView(player, pos) || watches.containsKey(pos)) continue;
                    var watcher = manager.getOrCreateChunkWatcher(pos.x(), pos.z(), false);
                    if (watcher != null) offered.put(watcher, pos);
                }
            }
        }

        private boolean hold(PlayerInstance watcher, EntityPlayerMP traveler) {
            if (relocation != this || player != traveler || player.worldObj != server) return false;
            var pos = offered.remove(watcher);
            if (pos == null) return false;
            var chunk = Cell.loadedColumn(server, pos.x(), pos.z());
            if (chunk == null || !chunk.func_150802_k()
                || !server.getPlayerManager()
                    .isPlayerWatchingChunk(player, pos.x(), pos.z()))
                return false;
            retained.put(pos, watcher);
            return true;
        }

        private void finish(boolean complete) {
            if (retained.isEmpty() || !PortalStreaming.tickets()
                .isLive(server)) return;
            boolean admit = complete && relocation == this && player.worldObj == server && !player.isDead;
            if (admit) watches.keySet()
                .removeIf(pos -> inView(player, pos));
            for (var entry : retained.entrySet()) {
                var pos = entry.getKey();
                if (admit && relocation == this) {
                    if (inView(player, pos)) continue;
                    if (watches.size() < Math.min(MAX_LIVE, PortalConfig.maxChunks)) {
                        watches.put(pos, entry.getValue());
                        continue;
                    }
                }
                release(player, entry.getValue());
            }
        }
    }

    public static boolean holdWatch(PlayerInstance watcher, EntityPlayerMP player) {
        return moving != null && moving.hold(watcher, player);
    }

    protected boolean relocate(EntityPlayerMP player, Vec3D focus) {
        var previous = moving;
        var next = offer(player, focus);
        moving = next;
        boolean complete = false;
        try {
            HodgepodgeChunks.updateWatches(player);
            complete = true;
        } finally {
            moving = previous;
            if (next != null) {
                try {
                    next.finish(complete);
                } finally {
                    if (relocation == next) relocation = null;
                }
            }
        }
        return next != null && !next.retained.isEmpty();
    }

    private Relocation offer(EntityPlayerMP player, Vec3D focus) {
        if (focus == null || owner != player || player.worldObj != world || relocation != null) return null;
        int x = (int) Math.floor(focus.x()) >> 4;
        int z = (int) Math.floor(focus.z()) >> 4;
        int radius = player.mcServer.getConfigurationManager()
            .getViewDistance();
        int dx = Math.abs(x - ((int) Math.floor(player.posX) >> 4));
        int dz = Math.abs(z - ((int) Math.floor(player.posZ) >> 4));
        if (Math.max(dx, dz) + 2 <= radius) return null;
        relocation = new Relocation(x, z);
        return relocation;
    }

    public static boolean leavingWorld(EntityPlayerMP player, Chunk chunk) {
        return retiring == player && player.worldObj != chunk.worldObj;
    }

    public boolean owns(ColumnPos pos) {
        return watches.containsKey(pos);
    }

    public static boolean inView(EntityPlayerMP player, ColumnPos pos) {
        if (pos.dimension() != player.dimension) return false;
        int radius = player.mcServer.getConfigurationManager()
            .getViewDistance();
        int x = (int) HodgepodgeChunks.watchCoordinate(player, player.managedPosX) >> 4;
        int z = (int) HodgepodgeChunks.watchCoordinate(player, player.managedPosZ) >> 4;
        return Math.abs(x - pos.x()) <= radius && Math.abs(z - pos.z()) <= radius;
    }

    public boolean bind(EntityPlayerMP player) {
        var current = player.worldObj instanceof WorldServer server ? server : null;
        if (player == owner && current == world) return false;
        close();
        owner = player;
        world = current;
        return true;
    }

    public void retain(Set<ColumnPos> desired) {
        if (watches.isEmpty()) return;
        if (!PortalStreaming.tickets()
            .isLive(world)) {
            watches.clear();
            return;
        }
        List<PlayerInstance> removed = null;
        var iterator = watches.entrySet()
            .iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            var pos = entry.getKey();
            boolean nativeView = owner.worldObj == world && inView(owner, pos);
            if (!nativeView && desired.contains(pos) && owner.worldObj == world && owner.dimension == pos.dimension())
                continue;
            if (!nativeView) {
                if (removed == null) removed = new ArrayList<>();
                removed.add(entry.getValue());
            }
            iterator.remove();
        }
        /*
         * Forge listeners may close this viewer while handling an UnWatch event.
         */
        var player = owner;
        if (removed != null) for (var watcher : removed) release(player, watcher);
    }

    public void prepare(Iterable<ColumnPos> desired, Map<ColumnPos, SceneSubscription> subscriptions) {
        if (!PortalConfig.seamlessTravel || watches.size() >= MAX_LIVE) return;
        var world = owner.getServerForPlayer();
        var manager = world.getPlayerManager();
        List<Chunk> batch = null;
        for (var pos : desired) {
            if (pos.dimension() != owner.dimension || owns(pos) || inView(owner, pos)) continue;
            var subscription = subscriptions.get(pos);
            if (subscription == null || manager.isPlayerWatchingChunk(owner, pos.x(), pos.z())) continue;
            Chunk chunk = subscription.column()
                .chunk();
            if (chunk.worldObj != world || !chunk.func_150802_k()) continue;
            var position = chunk.getChunkCoordIntPair();
            if (owner.loadedChunks.contains(position)) continue;

            // The ticket already loaded this column, so the Forge loader callback completes synchronously.
            var watcher = manager.getOrCreateChunkWatcher(pos.x(), pos.z(), true);
            watcher.addPlayer(owner);
            watches.put(pos, watcher);
            if (owner.loadedChunks.remove(position)) {
                if (batch == null) batch = new ArrayList<>(COLUMNS_PER_TICK);
                batch.add(chunk);
            }
            if (watches.size() >= MAX_LIVE || batch != null && batch.size() >= COLUMNS_PER_TICK) break;
        }
        if (batch != null) send(owner, world, batch);
    }

    /**
     * The old column must keep its local player until the client can attach it to the new one.
     * Prepare just the feet column if a fast arrival beat the normal watch budget.
     */
    public static boolean prepareLanding(EntityPlayerMP player, WorldServer world, int x, int z) {
        if (!PortalConfig.seamlessTravel || !world.theChunkProviderServer.chunkExists(x, z)) return false;
        var manager = world.getPlayerManager();
        if (manager.isPlayerWatchingChunk(player, x, z)) return true;
        var chunk = world.getChunkFromChunkCoords(x, z);
        if (!chunk.func_150802_k()) return false;
        var pos = chunk.getChunkCoordIntPair();
        if (!player.loadedChunks.contains(pos)) {
            manager.getOrCreateChunkWatcher(x, z, true)
                .addPlayer(player);
        }
        if (!player.loadedChunks.remove(pos)) return false;
        send(player, world, List.of(chunk));
        return true;
    }

    public static void send(EntityPlayerMP player, WorldServer world, List<Chunk> chunks) {
        send(player, world, chunks, false);
    }

    public static void send(EntityPlayerMP player, WorldServer world, List<Chunk> chunks, boolean arriving) {
        if (chunks.isEmpty()) return;
        player.playerNetServerHandler.sendPacket(new S26PacketMapChunkBulk(chunks));
        for (var chunk : chunks) {
            int x = chunk.xPosition << 4;
            int z = chunk.zPosition << 4;
            for (var tile : world.func_147486_a(x, 0, z, x + 15, 256, z + 15)) {
                if (tile == null) continue;
                var description = tile.getDescriptionPacket();
                if (description == null && arriving) description = PortalTileVisuals.initialBlockEvent(tile);
                if (description != null) player.playerNetServerHandler.sendPacket(description);
            }
            world.getEntityTracker()
                .func_85172_a(player, chunk);
            MinecraftForge.EVENT_BUS.post(new ChunkWatchEvent.Watch(chunk.getChunkCoordIntPair(), player));
        }
    }

    private static void release(EntityPlayerMP player, PlayerInstance watcher) {
        var previous = retiring;
        retiring = player;
        try {
            watcher.removePlayer(player);
        } catch (RuntimeException | LinkageError failure) {
            /*
             * One failing listener must not strand the other watches or replace a movement failure.
             */
            ImmersivePortals.LOG.error("Failed to release a portal chunk watch for {}", player.getUniqueID(), failure);
        } finally {
            retiring = previous;
        }
    }

    public void close() {
        relocation = null;
        retain(Set.of());
        owner = null;
        world = null;
    }
}
