package dev.immersiveportals.classic.server;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.ForgeChunkManager;
import net.minecraftforge.common.ForgeChunkManager.Ticket;
import net.minecraftforge.common.ForgeChunkManager.Type;
import net.minecraftforge.common.chunkio.ChunkIOExecutor;

import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.plan.LoadPlan;
import dev.immersiveportals.classic.net.ColumnPos;
import dev.immersiveportals.classic.net.TerrainMessage;
import dev.immersiveportals.classic.net.TileEventMessage;
import dev.immersiveportals.classic.net.TileEventMessage.Change;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

public class SceneTickets implements ForgeChunkManager.LoadingCallback {

    private static class Pool {

        private final Ticket ticket;
        private int size;

        private Pool(Ticket ticket) {
            this.ticket = ticket;
        }

        private boolean available() {
            int depth = ticket.getChunkListDepth();
            return depth <= 0 || size < depth;
        }
    }

    public static class Column {

        private final ColumnPos pos;
        private final Chunk chunk;
        private final Pool pool;
        private boolean populated;
        private boolean ready;
        private final TerrainMessage[] sections = new TerrainMessage[16];
        private final long[] changes = new long[16];
        private int references;
        private long revision;

        private Column(ColumnPos pos, Chunk chunk, Pool pool) {
            this.pos = pos;
            this.chunk = chunk;
            this.pool = pool;
            populated = chunk.isTerrainPopulated;
            ready = chunk.func_150802_k();
        }

        public Chunk chunk() {
            return chunk;
        }

        public long revision() {
            return revision;
        }

        public int changes(long previous) {
            int mask = 0;
            for (int y = 0; y < 16; y++) {
                if (changes[y] > previous) mask |= 1 << y;
            }
            return mask;
        }

        private void invalidate(int y) {
            sections[y] = null;
            changes[y] = ++revision;
        }

        // World.markAndNotifyBlock skips updates while a generated chunk is waiting for its neighbors or light.
        // Capture the early terrain immediately, then refresh it when each stage completes.
        private void refreshPopulation() {
            boolean terrain = chunk.isTerrainPopulated;
            boolean complete = chunk.func_150802_k();
            if (terrain && !populated || complete && !ready) {
                for (int y = 0; y < sections.length; y++) invalidate(y);
            }
            populated = terrain;
            ready = complete;
        }

        public TerrainMessage section(int y) {
            var message = sections[y];
            if (message == null) {
                message = TerrainMessage.capture(pos, chunk, y);
                sections[y] = message;
            }
            return message;
        }
    }

    private static class Loading implements Runnable {

        private final WorldServer world;
        private final Pool pool;
        private final ChunkCoordIntPair pair;
        private final int started;
        private int searchUntil;
        private volatile boolean ready;

        private Loading(WorldServer world, Pool pool, ChunkCoordIntPair pair, int tick, boolean search) {
            started = tick;
            searchUntil = search ? tick + SEARCH_GRACE : tick - 1;
            this.world = world;
            this.pool = pool;
            this.pair = pair;
        }

        @Override
        public void run() {
            ready = true;
        }

        private void cancel() {
            if (ready) return;
            try {
                ChunkIOExecutor.dropQueuedChunkLoad(world, pair.chunkXPos, pair.chunkZPos, this);
            } catch (IllegalStateException completed) {
                // A synchronous caller or a replacement loader may already have drained Forge's callback list.
                ImmersivePortals.LOG.debug("Column callback was already retired for {}", pair, completed);
            }
        }
    }

    private static final int SEARCH_GRACE = 10;
    private static final int IO_TIMEOUT = 300;
    private static final int RELEASES_PER_TICK = 24;
    private static final int MAX_RETIRING = 2048;
    private static final long LOAD_BUDGET_NS = 5_000_000L;
    private static final long RELEASE_BUDGET_NS = 2_000_000L;
    private static final int ARRIVAL_TICKS = 5;
    private static final int TERRAIN_TICKS = 60;
    private static final int PENDING_TICKS = 140;
    private static final long TERRAIN_CUTOFF_NS = 40_000_000L;

    private record Landing(EntityPlayerMP player, WorldServer world, int started) {

        private int age() {
            var server = player.mcServer;
            if (!PortalConfig.smoothArrivalGeneration || !PortalConfig.seamlessTravel
                || player.worldObj != world
                || player.isDead
                || server.getCurrentPlayerCount() != 1
                || server.getConfigurationManager().playerEntityList.get(0) != player) return PENDING_TICKS;
            int elapsed = server.getTickCounter() - started;
            if (elapsed < 0 || elapsed >= TERRAIN_TICKS && player.loadedChunks.isEmpty()) return PENDING_TICKS;
            return elapsed;
        }
    }

    private record QueuedEvent(WorldServer world, Change change) {}

    private final Set<Class<?>> invalidEvents = new HashSet<>();
    private final Map<ColumnPos, Loading> loading = new LinkedHashMap<>();
    private final Set<ColumnPos> starting = new HashSet<>();
    private final Int2ObjectOpenHashMap<Long2ObjectOpenHashMap<Column>> columns = new Int2ObjectOpenHashMap<>();
    private final Map<ColumnPos, Column> retiring = new LinkedHashMap<>();
    private final Map<World, List<Pool>> pools = new HashMap<>();
    private final Set<World> detached = Collections.newSetFromMap(new WeakHashMap<>());
    private final Map<Integer, Integer> retryAfter = new HashMap<>();
    private final Map<Integer, Integer> synchronousUntil = new HashMap<>();
    private final List<ColumnPos> completed = new ArrayList<>();
    private List<QueuedEvent> pendingEvents = new ArrayList<>();
    private List<QueuedEvent> events = new ArrayList<>();
    private List<Change> eventView = List.of();
    private final List<ColumnPos> completedView = Collections.unmodifiableList(completed);
    private long changes;
    private long worldRevision;
    private int immediateReleases;
    private int tick;
    private int loads;
    private long loadDeadline;
    private long streamRemaining;
    private long streamElapsed;
    private Landing landing;
    private int workTick;
    private long workDeadline;
    private long tickStarted;

    @Override
    public void ticketsLoaded(List<Ticket> tickets, World world) {
        // Viewers are ephemeral. A restart must not leave unattended machines ticking.
        tickets.forEach(ForgeChunkManager::releaseTicket);
    }

    public int size() {
        int count = loading.size();
        for (var index : columns.values()) count += index.size();
        return count;
    }

    public int pendingLoads() {
        return loading.size();
    }

    public int retiringChunks() {
        return retiring.size();
    }

    public long changes() {
        return changes;
    }

    public long worldRevision() {
        return worldRevision;
    }

    /*
     * Forge may keep the old instance in its dimension table throughout the unload event.
     */
    public WorldServer liveWorld(int dimension) {
        var world = DimensionManager.getWorld(dimension);
        return world == null || world.provider == null
            || world.provider.dimensionId != dimension
            || detached.contains(world) ? null : world;
    }

    public boolean isLive(World world) {
        return world != null && world.provider != null && liveWorld(world.provider.dimensionId) == world;
    }

    /** Forge removes a world's forced chunk table during unload. Drop all state by world instance. */
    public void detachWorld(World world) {
        if (world == null || world.isRemote) return;
        detached.add(world);
        int dimension = world.provider.dimensionId;
        pools.remove(world);
        loading.values()
            .removeIf(read -> {
                if (read.world != world) return false;
                read.cancel();
                return true;
            });
        var index = columns.get(dimension);
        if (index != null) {
            index.values()
                .removeIf(column -> column.chunk.worldObj == world);
            if (index.isEmpty()) columns.remove(dimension);
        }
        retiring.values()
            .removeIf(column -> column.chunk.worldObj == world);
        pendingEvents.removeIf(event -> event.world() == world);
        if (events.removeIf(event -> event.world() == world)) {
            rebuildEventView();
        }
        var current = DimensionManager.getWorld(dimension);
        if (current == null || current == world) {
            completed.removeIf(pos -> pos.dimension() == dimension);
            retryAfter.remove(dimension);
            synchronousUntil.remove(dimension);
        }
        worldRevision++;
        changes++;
    }

    private void detachWorlds() {
        List<World> stale = null;
        for (var world : pools.keySet()) {
            if (isLive(world)) continue;
            if (stale == null) stale = new ArrayList<>();
            stale.add(world);
        }
        if (stale != null) stale.forEach(this::detachWorld);
    }

    private void rebuildEventView() {
        if (events.isEmpty()) {
            eventView = List.of();
            return;
        }
        var view = new ArrayList<Change>(events.size());
        for (var queued : events) view.add(queued.change());
        eventView = Collections.unmodifiableList(view);
    }

    public List<ColumnPos> completed() {
        return completedView;
    }

    public boolean canStartLoad() {
        return loads > 0 && loading.size() < PortalConfig.loadsPerTick * 3
            && (loadDeadline == 0 || System.nanoTime() < loadDeadline);
    }

    public long streamingTime() {
        return streamRemaining;
    }

    public void chargeStreaming(long nanos) {
        if (nanos <= 0) return;
        streamElapsed += nanos;
        if (streamRemaining != Long.MAX_VALUE) streamRemaining = Math.max(0, streamRemaining - nanos);
    }

    public long streamingElapsed() {
        return streamElapsed;
    }

    public void arrived(EntityPlayerMP player) {
        var server = player.mcServer;
        if (!PortalConfig.seamlessTravel || !PortalConfig.smoothArrivalGeneration
            || server.isDedicatedServer()
            || !server.isSinglePlayer()
            || server.getCurrentPlayerCount() != 1) return;
        landing = new Landing(player, player.getServerForPlayer(), server.getTickCounter());
        workTick = -1;
        immediateReleases = 0;
    }

    /*
     * The sole watcher remains excluded from dirty sends until the initial bulk packet is ready.
     */
    public boolean pendingUpdate(Chunk chunk, ChunkCoordIntPair column, List<EntityPlayerMP> watchers) {
        var target = landing;
        if (target == null || watchers.size() != 1
            || watchers.get(0) != target.player()
            || chunk.worldObj != target.world()
            || chunk.xPosition != column.chunkXPos
            || chunk.zPosition != column.chunkZPos
            || target.age() >= PENDING_TICKS
            || ImmersivePortals.proxy == null
            || !ImmersivePortals.proxy.isLocalSinglePlayer(target.player())) return false;
        return target.player().loadedChunks.contains(column);
    }

    public void startServerTick() {
        tickStarted = System.nanoTime();
    }

    /*
     * Native watches get the arrival tick. Admit a distant job after two missed turns on busy ticks.
     */
    public boolean allowTerrainWork() {
        if (landing == null) return true;
        int age = landing.age();
        if (age >= TERRAIN_TICKS) return true;
        if (age == 0) return false;
        if (age >= ARRIVAL_TICKS && landing.player().loadedChunks.isEmpty()) return true;
        long now = System.nanoTime();
        boolean late = now - tickStarted >= TERRAIN_CUTOFF_NS;
        if (age == workTick) return !late && now - workDeadline < 0;
        if (late && age - workTick < 3) return false;
        workTick = age;
        workDeadline = now + (750_000L << Math.min(age - 1, 3));
        return true;
    }

    public void beginTick(int now) {
        tick = now;
        int age = landing == null ? PENDING_TICKS : landing.age();
        if (age >= PENDING_TICKS) landing = null;
        detachWorlds();
        var previous = events;
        events = pendingEvents;
        pendingEvents = previous;
        pendingEvents.clear();
        rebuildEventView();
        loads = PortalConfig.loadsPerTick;
        loadDeadline = 0;
        streamElapsed = 0;
        streamRemaining = PortalConfig.streamBudgetMs > 0
            ? Math.max(100_000L, (long) (PortalConfig.streamBudgetMs * 1_000_000))
            : Long.MAX_VALUE;
        immediateReleases = age >= ARRIVAL_TICKS && retiring.isEmpty() ? 2 : 0;
        if (!retiring.isEmpty()) drainRetired(age < ARRIVAL_TICKS);
        completed.clear();
        for (var entry : loading.entrySet()) {
            var task = entry.getValue();
            if (task.ready || task.world.theChunkProviderServer.chunkExists(
                entry.getKey()
                    .x(),
                entry.getKey()
                    .z()))
                completed.add(entry.getKey());
        }
        for (var index : columns.values()) {
            for (var column : index.values()) {
                long revision = column.revision;
                column.refreshPopulation();
                if (column.revision != revision) changes++;
            }
        }
    }

    /** Remove this mod's callback only. Other watchers may share the same Forge read. */
    public void finishTick(Collection<Viewer> viewers) {
        if (loading.isEmpty()) return;
        Map<ColumnPos, Loading> expired = null;
        for (var iterator = loading.entrySet()
            .iterator(); iterator.hasNext();) {
            var entry = iterator.next();
            var pos = entry.getKey();
            var pending = entry.getValue();
            boolean needed = false;
            if (isLive(pending.world)) {
                needed = pending.searchUntil >= tick;
                if (!needed) for (var viewer : viewers) if (viewer.wants(pos)) {
                    needed = true;
                    break;
                }
            }
            if (needed) {
                if (pending.ready || tick - pending.started < IO_TIMEOUT) continue;
                // A custom provider may accept a callback without invoking it. Retry through its synchronous entry.
                if (synchronousUntil.getOrDefault(pos.dimension(), 0) <= tick) ImmersivePortals.LOG
                    .warn("Portal column {} timed out. Using the provider's synchronous loader", pos);
                synchronousUntil.put(pos.dimension(), tick + 1200);
            }
            iterator.remove();
            if (expired == null) expired = new LinkedHashMap<>();
            expired.put(pos, pending);
        }
        if (expired == null) return;
        starting.addAll(expired.keySet());
        try {
            expired.forEach((pos, pending) -> {
                pending.cancel();
                relinquish(pos, pending.world, pending.pool);
            });
        } finally {
            starting.removeAll(expired.keySet());
        }
    }

    /** Snapshot events once per tick, independent of how many clients subscribe to the same chunk. */
    public void tileEvent(WorldServer world, int x, int y, int z, int event, int value) {
        if (columns.isEmpty() || y < 0 || y > 255 || world == null) return;
        var column = column(world.provider.dimensionId, LoadPlan.key(x >> 4, z >> 4));
        if (column == null || column.chunk.worldObj != world || !isLive(world)) return;
        int cellX = x & 15, cellZ = z & 15;
        var block = column.chunk.getBlock(cellX, y, cellZ);
        int metadata = column.chunk.getBlockMetadata(cellX, y, cellZ);
        try {
            if (!block.hasTileEntity(metadata)) return;
        } catch (RuntimeException | LinkageError failure) {
            if (invalidEvents.add(block.getClass())) ImmersivePortals.LOG.warn(
                "Cannot query tile events for {}. Refreshing affected sections.",
                block.getClass()
                    .getName(),
                failure);
            column.invalidate(y >> 4);
            changes++;
            return;
        }
        int index = y << 8 | cellZ << 4 | cellX;
        var change = new Change(column.pos, index, Block.getIdFromBlock(block), metadata, event, value);
        if (pendingEvents.size() >= TileEventMessage.LIMIT || !change.valid()) {
            column.invalidate(y >> 4);
            changes++;
            return;
        }
        // Future viewers need a fresh description. Current viewers can apply the small event directly.
        column.sections[y >> 4] = null;
        pendingEvents.add(new QueuedEvent(world, change));
    }

    public List<Change> tileEvents() {
        return eventView;
    }

    public void changed(WorldServer world, int x, int y, int z) {
        if (columns.isEmpty() || y < 0 || y > 255 || world == null) return;
        var column = column(world.provider.dimensionId, LoadPlan.key(x >> 4, z >> 4));
        if (column != null && column.chunk.worldObj == world && isLive(world)) {
            column.invalidate(y >> 4);
            changes++;
        }
    }

    /*
     * Light propagation can report every changed cell in a column. Look up both coordinates without allocating.
     */
    private Column column(int dimension, long key) {
        var index = columns.get(dimension);
        return index == null ? null : index.get(key);
    }

    /** Placement can be waiting on a column before there is a visible portal or a watching player. */
    public Column acquire(ColumnPos pos) {
        return acquire(pos, true);
    }

    public Column acquireForView(ColumnPos pos) {
        return acquire(pos, false);
    }

    /** Share the load budget with placement requests that need the destination provider before choosing a column. */
    public WorldServer prepareWorld(int dimension) {
        if (!DimensionManager.isDimensionRegistered(dimension)) return null;
        var world = DimensionManager.getWorld(dimension);
        if (world != null) return detached.contains(world) ? null : world;
        if (tick < retryAfter.getOrDefault(dimension, 0) || !reserveLoad()) return null;
        try {
            DimensionManager.initDimension(dimension);
            world = liveWorld(dimension);
        } catch (RuntimeException | LinkageError failure) {
            if (!retryAfter.containsKey(dimension))
                ImmersivePortals.LOG.warn("Unable to initialize portal destination {}", dimension, failure);
        }
        if (world == null) retryAfter.put(dimension, tick + 100);
        else retryAfter.remove(dimension);
        return world;
    }

    private Column acquire(ColumnPos pos, boolean search) {
        if (!starting.isEmpty() && starting.contains(pos)) return null;
        var existing = column(pos.dimension(), pos.key());
        if (existing != null) {
            if (!isLive(existing.chunk.worldObj)) {
                detachWorld(existing.chunk.worldObj);
            } else {
                existing.references++;
                return existing;
            }
        }
        var pending = loading.get(pos);
        if (pending != null) {
            if (!isLive(pending.world)) {
                detachWorld(pending.world);
            } else {
                if (search) pending.searchUntil = tick + SEARCH_GRACE;
                var provider = pending.world.theChunkProviderServer;
                if (!pending.ready && !provider.chunkExists(pos.x(), pos.z())) return null;
                loading.remove(pos);
                starting.add(pos);
                try {
                    pending.cancel();
                    if (provider.chunkExists(pos.x(), pos.z())) {
                        var chunk = provider.loadChunk(pos.x(), pos.z());
                        if (isLive(pending.world) && usable(chunk, pending.world, pos))
                            return install(pos, chunk, pending.pool);
                    }
                    return null;
                } finally {
                    starting.remove(pos);
                    if (column(pos.dimension(), pos.key()) == null) relinquish(pos, pending.world, pending.pool);
                }
            }
        }
        var returning = retiring.get(pos);
        if (returning != null) {
            if (!isLive(returning.chunk.worldObj)) {
                detachWorld(returning.chunk.worldObj);
            } else {
                retiring.remove(pos);
                // The Forge ticket still owns this chunk. The snapshot may have changed without a viewer.
                return install(pos, returning.chunk, returning.pool);
            }
        }
        int dim = pos.dimension();
        if (tick < retryAfter.getOrDefault(dim, 0)) return null;
        var world = prepareWorld(dim);
        if (world == null) return null;
        var provider = world.theChunkProviderServer;
        boolean needsLoad = !provider.chunkExists(pos.x(), pos.z());
        if (needsLoad && !reserveLoad()) return null;
        var pool = pool(world);
        if (pool == null) {
            retryAfter.put(dim, tick + 100);
            return null;
        }
        var pair = new ChunkCoordIntPair(pos.x(), pos.z());
        starting.add(pos);
        pool.size++;
        boolean success = false;
        try {
            try {
                ForgeChunkManager.forceChunk(pool.ticket, pair);
            } catch (RuntimeException | LinkageError failure) {
                if (isLive(world)) retryAfter.put(dim, tick + 100);
                ImmersivePortals.LOG.warn("Unable to retain portal column {}", pos, failure);
                return null;
            }
            if (!isLive(world) || !world.getPersistentChunks()
                .containsEntry(pair, pool.ticket)) return null;
            // The provider generates new terrain on the server thread and queues existing Anvil data.
            var callback = needsLoad && synchronousUntil.getOrDefault(dim, 0) <= tick
                ? new Loading(world, pool, pair, tick, search)
                : null;
            var chunk = callback == null ? provider.loadChunk(pos.x(), pos.z())
                : provider.loadChunk(pos.x(), pos.z(), callback);
            if (!isLive(world)) {
                if (callback != null) callback.cancel();
                return null;
            }
            if (chunk == null && callback != null && !callback.ready) {
                loading.put(pos, callback);
                success = true;
                return null;
            }
            if (chunk == null && provider.chunkExists(pos.x(), pos.z())) chunk = provider.loadChunk(pos.x(), pos.z());
            if (!isLive(world) || !usable(chunk, world, pos)) return null;
            var installed = install(pos, chunk, pool);
            success = true;
            return installed;
        } finally {
            starting.remove(pos);
            if (!success) unforce(world, pool, pair);
        }
    }

    private boolean reserveLoad() {
        if (!canStartLoad()) return false;
        if (loadDeadline == 0) loadDeadline = System.nanoTime() + LOAD_BUDGET_NS;
        loads--;
        return true;
    }

    private static boolean usable(Chunk chunk, WorldServer world, ColumnPos pos) {
        return chunk != null && !chunk.isEmpty()
            && chunk.worldObj == world
            && chunk.xPosition == pos.x()
            && chunk.zPosition == pos.z();
    }

    private Column install(ColumnPos pos, Chunk chunk, Pool pool) {
        var column = new Column(pos, chunk, pool);
        column.references = 1;
        var index = columns.get(pos.dimension());
        if (index == null) {
            index = new Long2ObjectOpenHashMap<>();
            columns.put(pos.dimension(), index);
        }
        index.put(pos.key(), column);
        return column;
    }

    private Pool pool(WorldServer world) {
        var available = pools.computeIfAbsent(world, ignored -> new ArrayList<>());
        for (var pool : available) {
            if (pool.available()) return pool;
        }
        var ticket = ForgeChunkManager.requestTicket(ImmersivePortals.instance, world, Type.NORMAL);
        if (ticket == null) {
            if (available.isEmpty()) pools.remove(world);
            return null;
        }
        var pool = new Pool(ticket);
        available.add(pool);
        return pool;
    }

    public void release(Column column) {
        release(column, false);
    }

    /**
     * Drop observations immediately. Spread Forge's immutable map rebuilds across server ticks.
     * Newly local columns never spend the limited immediate release budget.
     */
    public void release(Column column, boolean inArrivalView) {
        if (--column.references > 0) return;
        int dimension = column.pos.dimension();
        var index = columns.get(dimension);
        if (index == null || !index.remove(column.pos.key(), column)) return;
        if (index.isEmpty()) columns.remove(dimension);
        if (!isLive(column.chunk.worldObj)) return;
        if (!inArrivalView && immediateReleases > 0) {
            immediateReleases--;
            relinquish(column);
        } else if (retiring.size() < MAX_RETIRING) {
            Arrays.fill(column.sections, null);
            retiring.put(column.pos, column);
        } else relinquish(column);
    }

    private void drainRetired(boolean arriving) {
        // Forge 1.7.10 rebuilds the world's full immutable ticket map for each unforce call.
        long until = System.nanoTime() + (arriving ? RELEASE_BUDGET_NS / 2 : RELEASE_BUDGET_NS);
        for (int i = 0; i < RELEASES_PER_TICK && !retiring.isEmpty(); i++) {
            var next = retiring.values()
                .iterator();
            var column = next.next();
            next.remove();
            relinquish(column);
            if (System.nanoTime() >= until) break;
        }
    }

    private void relinquish(Column column) {
        relinquish(column.pos, (WorldServer) column.chunk.worldObj, column.pool);
    }

    private void relinquish(ColumnPos pos, WorldServer world, Pool pool) {
        if (!isLive(world)) return;
        var pair = new ChunkCoordIntPair(pos.x(), pos.z());
        unforce(world, pool, pair);
        // Forge also removed unload requests made by players who left while the ticket was active.
        if (isLive(world) && world.theChunkProviderServer.chunkExists(pos.x(), pos.z())
            && !world.getPlayerManager()
                .func_152621_a(pos.x(), pos.z())
            && !world.getPersistentChunks()
                .containsKey(pair)) {
            world.theChunkProviderServer.unloadChunksIfNotNearSpawn(pos.x(), pos.z());
        }
    }

    private void unforce(World world, Pool pool, ChunkCoordIntPair pair) {
        var active = pools.get(world);
        if (active == null || !isLive(world)) return;
        ForgeChunkManager.unforceChunk(pool.ticket, pair);
        if (--pool.size == 0) {
            ForgeChunkManager.releaseTicket(pool.ticket);
            active.remove(pool);
            if (active.isEmpty()) pools.remove(world);
        }
    }

    public void clear() {
        landing = null;
        starting.clear();
        loading.values()
            .forEach(Loading::cancel);
        loading.clear();
        pools.forEach(
            (world, list) -> {
                if (isLive(world)) list.forEach(pool -> ForgeChunkManager.releaseTicket(pool.ticket));
            });
        columns.clear();
        retiring.clear();
        pools.clear();
        detached.clear();
        retryAfter.clear();
        synchronousUntil.clear();
        completed.clear();
        events.clear();
        eventView = List.of();
        pendingEvents.clear();
        invalidEvents.clear();
        changes = 0;
        worldRevision = 0;
        streamElapsed = streamRemaining = 0;
    }
}
