package dev.immersiveportals.classic.compat;

import java.lang.ref.WeakReference;
import java.util.List;
import java.util.Set;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.util.MathHelper;
import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.WorldServer;

import com.mitchej123.hodgepodge.config.SpeedupsConfig;
import com.mitchej123.hodgepodge.config.SpeedupsConfig.AmortizeMode;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.config.PortalConfig;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

public class ArrivalBudget {

    public interface Receiver {

        public void ipclassic$beginArrival(ArrivalBudget arrival);
    }

    private static final boolean DEBUG = Boolean.getBoolean("ipclassic.debugTransfer");
    // The scheduler also retains unpopulated chunks outside the player's reach.
    private static final int MAX_IDLE_PASSES = 4;
    private static final int MAX_POPULATION_TICKS = 200;
    private static final int ADJACENT_TICKS = 20;
    private static final int MAX_READ_TICKS = 60;

    private final WeakReference<WorldServer> destination;
    private final WeakReference<EntityPlayerMP> traveler;
    private final int dimension;
    private final int x;
    private final int z;
    private final int requested;
    private final int started;
    private int focusX;
    private int focusZ;
    private int lastForcedRead;
    private Long2ObjectOpenHashMap<ChunkCoordIntPair> pendingReads;
    private int remaining;
    private int queued;
    private int terrain;
    private int ticks;
    private int phase = -1;
    private long deadlineNanos;
    private boolean filledNeighbors;
    private boolean skippedFill;
    private boolean fillOverrun;
    private boolean yieldFill;
    private int fillDeferrals;
    private boolean agedDeferred;
    private int agedDeferrals;
    private int agedFillStops;
    private int deferredTicks;
    private boolean terrainDeferred;
    private int terrainDeferrals;
    private boolean populationDeferred;
    private int populationDeferrals;
    private int neighborDeferrals;
    private int populationTicks;
    private int idlePasses;
    private long totalNanos;
    private long peakNanos;
    private long populationNanos;
    private long populationPeak;

    private ArrivalBudget(EntityPlayerMP player, int requested) {
        destination = new WeakReference<>(player.getServerForPlayer());
        traveler = new WeakReference<>(player);
        this.dimension = player.dimension;
        this.x = MathHelper.floor_double(player.posX) >> 4;
        this.z = MathHelper.floor_double(player.posZ) >> 4;
        focusX = x;
        focusZ = z;
        this.requested = requested;
        started = player.mcServer.getTickCounter();
        lastForcedRead = started - 1;
        this.remaining = requested;
    }

    public static boolean supported(Object scheduler, EntityPlayerMP player) {
        return scheduler instanceof Receiver && Mods.Hodgepodge.isModLoaded()
            && PortalConfig.smoothArrivalGeneration
            && !player.mcServer.isDedicatedServer()
            && player.mcServer.isSinglePlayer()
            && player.mcServer.getCurrentPlayerCount() == 1
            && singlePlayerBudget();
    }

    public static void start(Object scheduler, EntityPlayerMP player, int requested) {
        start(scheduler, player, requested, List.of());
    }

    public static ArrivalBudget start(Object scheduler, EntityPlayerMP player, int requested,
        List<ChunkCoordIntPair> saved) {
        if (!supported(scheduler, player)) return null;
        var budget = new ArrivalBudget(player, requested);
        ((Receiver) scheduler).ipclassic$beginArrival(budget);
        if (DEBUG) ImmersivePortals.LOG.info("Portal budget dimension={} requested={}", player.dimension, requested);
        if (saved.isEmpty()) return null;
        budget.pendingReads = new Long2ObjectOpenHashMap<>(saved.size());
        for (var pair : saved)
            budget.pendingReads.put(ChunkCoordIntPair.chunkXZ2Int(pair.chunkXPos, pair.chunkZPos), pair);
        return budget;
    }

    /**
     * The random tick loop otherwise calls provideChunk synchronously before Forge drains the saved reads.
     */
    public boolean retainPending(WorldServer world, Set<ChunkCoordIntPair> activeChunks) {
        if (world.provider.dimensionId != dimension) return true;
        if (!reading(world)) {
            pendingReads = null;
            return false;
        }
        var provider = world.theChunkProviderServer;
        var forced = world.getPersistentChunks();
        var iterator = pendingReads.values()
            .iterator();
        while (iterator.hasNext()) {
            var pair = iterator.next();
            /*
             * Never suppress the player's current 3x3, explicit tickets or columns outside the active view.
             */
            if (Math.abs(pair.chunkXPos - focusX) <= 1 && Math.abs(pair.chunkZPos - focusZ) <= 1
                || provider.chunkExists(pair.chunkXPos, pair.chunkZPos)
                || forced.containsKey(pair)
                || !activeChunks.remove(pair)) iterator.remove();
        }
        if (pendingReads.isEmpty()) pendingReads = null;
        return pendingReads != null;
    }

    /**
     * Grow the disk fast path by area. The scheduler still prioritizes closer requests outside this radius.
     */
    public boolean immediateRead(WorldServer world, int chunkX, int chunkZ) {
        if (pendingReads == null || destination.get() != world) return true;
        int age = world.func_73046_m()
            .getTickCounter() - started;
        long dx = (long) chunkX - focusX, dz = (long) chunkZ - focusZ;
        return age < 0 || age > MAX_READ_TICKS
            || dx * dx + dz * dz <= Math.max(2L, (age - 1L) * 8)
            || !pendingReads.containsKey(ChunkCoordIntPair.chunkXZ2Int(chunkX, chunkZ));
    }

    @Optional.Method(modid = Mods.Id.HODGEPODGE)
    private static boolean singlePlayerBudget() {
        return SpeedupsConfig.amortizeChunkGenOverruns == AmortizeMode.DedicatedServerOnly;
    }

    public boolean belongsTo(EntityPlayerMP player) {
        return player != null && traveler.get() == player;
    }

    /*
     * Do not add a guaranteed population to a fill that has already spent the entire phase budget.
     */
    public boolean deferPopulation(long available) {
        if (fillOverrun) {
            populationDeferrals++;
            return true;
        }
        populationDeferred = available <= 0 && !populationDeferred;
        if (populationDeferred) {
            populationDeferrals++;
            terrainDeferred = true;
        }
        return populationDeferred;
    }

    /*
     * Amortization runs twice per pass. Debt repayment can skip the fill call entirely.
     */
    public void beginPhase() {
        if (phase == ticks) return;
        phase = ticks;
        fillOverrun = false;
        deadlineNanos = System.nanoTime();
    }

    public long shareBudget(long availableNanos) {
        deadlineNanos += availableNanos;
        return availableNanos / 2;
    }

    /*
     * Keep the next productive turn for population and terrain. Debt-only passes never consume this turn.
     */
    public boolean deferFill() {
        if (!yieldFill) return false;
        yieldFill = false;
        skippedFill = true;
        fillDeferrals++;
        return true;
    }

    public void filled(int count) {
        if (count <= 0) return;
        filledNeighbors = true;
        if (!exhausted()) return;
        fillOverrun = true;
        yieldFill = true;
        populationDeferred = true;
        terrainDeferred = true;
    }

    /*
     * Alternate exhausted rescue passes unless a regular fill has already overrun this phase.
     */
    public boolean deferAged() {
        agedDeferred = fillOverrun || !agedDeferred && exhausted();
        if (agedDeferred) agedDeferrals++;
        return agedDeferred;
    }

    private boolean exhausted() {
        return phase == ticks && System.nanoTime() - deadlineNanos >= 0;
    }

    /*
     * An overdue rescue has already advanced by loading a neighbor. Keep population queued after an overrun.
     */
    public boolean stopAfterAgedFill() {
        filledNeighbors = true;
        if (!exhausted()) return false;
        agedFillStops++;
        return true;
    }

    /*
     * Keep the first missing neighbour on each allowed rescue pass.
     */
    public boolean deferNeighbor(WorldServer world) {
        int now = world.func_73046_m()
            .getTickCounter();
        if (lastForcedRead == now) {
            neighborDeferrals++;
            return true;
        }
        lastForcedRead = now;
        return false;
    }

    /*
     * After a costly population pass, give up the guaranteed terrain load at most once in a row.
     */
    public boolean deferTerrain(long available) {
        if (fillOverrun) {
            terrainDeferrals++;
            return true;
        }
        terrainDeferred = available <= 0 && !terrainDeferred;
        if (terrainDeferred) terrainDeferrals++;
        return terrainDeferred;
    }

    public boolean reading(WorldServer world) {
        if (pendingReads == null) return false;
        int age = world.func_73046_m()
            .getTickCounter() - started;
        return age >= 0 && age <= MAX_READ_TICKS && active(world, MAX_READ_TICKS);
    }

    public boolean active(WorldServer world) {
        return active(world, ADJACENT_TICKS);
    }

    private boolean active(WorldServer world, int adjacentTicks) {
        if (!PortalConfig.smoothArrivalGeneration || !PortalConfig.seamlessTravel
            || world.provider.dimensionId != dimension
            || destination.get() != world
            || world.playerEntities.size() != 1
            || world.func_73046_m()
                .getCurrentPlayerCount() != 1)
            return false;
        var player = traveler.get();
        if (player == null || player != world.playerEntities.get(0)
            || player.worldObj != world
            || player.dimension != dimension
            || !player.isEntityAlive()) return false;
        focusX = MathHelper.floor_double(player.posX) >> 4;
        focusZ = MathHelper.floor_double(player.posZ) >> 4;
        if (focusX == x && focusZ == z) return true;
        /*
         * Keep only the original pending reads paced after the normal adjacent-column grace period.
         */
        int age = world.func_73046_m()
            .getTickCounter() - started;
        return age >= 0 && age <= adjacentTicks && Math.abs(focusX - x) <= 1 && Math.abs(focusZ - z) <= 1;
    }

    /**
     * Terrain generation can finish several seconds before the last 3x3 neighbourhood is ready.
     */
    public boolean finished(int pending, int population, int backlog, int populated, long nanos, long available,
        boolean inDebt) {
        boolean filling = remaining == 0;
        /*
         * A supplied neighbor can advance the 3x3 requirement without changing either queue size.
         */
        boolean progressed = filledNeighbors || populated > 0 || queued != population || terrain != backlog;
        remaining = pending;
        queued = population;
        terrain = backlog;
        ticks++;
        if (inDebt) deferredTicks++;
        totalNanos += nanos;
        peakNanos = Math.max(peakNanos, nanos);
        if (filling) {
            populationTicks++;
            populationNanos += nanos;
            populationPeak = Math.max(populationPeak, nanos);
            /*
             * Debt repayment and a deliberately skipped fill are not idle attempts.
             */
            if (progressed) idlePasses = 0;
            else if (!inDebt && !skippedFill && nanos < available) idlePasses++;
        }
        filledNeighbors = false;
        skippedFill = false;
        if (remaining > 0 && !filling) return false;
        if (remaining > 0) finish("new-watches");
        else if (queued == 0 || terrain == 0) finish("drained");
        else if (idlePasses >= MAX_IDLE_PASSES) finish("idle");
        else if (populationTicks >= MAX_POPULATION_TICKS) finish("timeout");
        else return false;
        return true;
    }

    public void finish(String reason) {
        if (DEBUG) ImmersivePortals.LOG.info(
            "Portal budget dimension={} reason={} requested={} remaining={} ticks={} deferredTicks={} total={}us"
                + " peak={}us population={} terrain={} tailTicks={} tail={}us tailPeak={}us terrainDeferrals={}"
                + " populationDeferrals={} neighborDeferrals={} agedDeferrals={} agedFillStops={} fillDeferrals={}",
            dimension,
            reason,
            requested,
            remaining,
            ticks,
            deferredTicks,
            totalNanos / 1000,
            peakNanos / 1000,
            queued,
            terrain,
            populationTicks,
            populationNanos / 1000,
            populationPeak / 1000,
            terrainDeferrals,
            populationDeferrals,
            neighborDeferrals,
            agedDeferrals,
            agedFillStops,
            fillDeferrals);
    }
}
