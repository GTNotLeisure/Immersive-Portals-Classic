package dev.immersiveportals.classic.compat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.util.MathHelper;
import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.storage.AnvilChunkLoader;

import com.gtnewhorizon.gtnhlib.util.ServerThreadUtil;
import com.mitchej123.hodgepodge.config.SpeedupsConfig;
import com.mitchej123.hodgepodge.mixins.hooks.ChunkGenScheduler;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.mixins.late.AccessorPortalChunkSnapshot;
import it.unimi.dsi.fastutil.longs.LongArrayList;

public class HodgepodgeChunks {

    private static final boolean DEBUG = Boolean.getBoolean("ipclassic.debugTransfer");
    private static final Set<EntityPlayerMP> SCHEDULED = Collections.newSetFromMap(new WeakHashMap<>());
    private static boolean scheduling;
    private static boolean snapshots;
    private static ArrivalBudget reading;
    private static Relocation relocation;

    private record Relocation(EntityPlayerMP player, Object scheduler, int x, int z, List<ChunkCoordIntPair> saved) {

        private boolean defer(EntityPlayerMP traveler, int chunkX, int chunkZ) {
            if (player != traveler || Math.abs(chunkX - x) <= 1 && Math.abs(chunkZ - z) <= 1) return false;
            var pair = new ChunkCoordIntPair(chunkX, chunkZ);
            if (player.getServerForPlayer()
                .getPersistentChunks()
                .containsKey(pair)) return false;
            saved.add(pair);
            return true;
        }

        private void finish() {
            if (saved.isEmpty()) return;
            reading = ArrivalBudget.start(scheduler, player, saved.size(), saved);
            if (DEBUG)
                ImmersivePortals.LOG.info("Portal relocation dimension={} saved={}", player.dimension, saved.size());
        }
    }

    private HodgepodgeChunks() {}

    public static void initialize() {
        SCHEDULED.clear();
        reading = null;
        relocation = null;
        scheduling = false;
        snapshots = Mods.hodgepodgeScheduler();
        if (!snapshots) return;
        try {
            scheduling = enabled();
        } catch (RuntimeException | LinkageError unavailable) {
            ImmersivePortals.LOG.warn("Keeping Forge chunk watches", unavailable);
        }
    }

    @Optional.Method(modid = Mods.Id.HODGEPODGE)
    private static boolean enabled() {
        return SpeedupsConfig.throttleChunkGeneration;
    }

    /**
     * Hodgepodge floors coordinates when moving or pruning watches. Forge truncates them towards zero.
     */
    public static double watchCoordinate(EntityPlayerMP player, double coordinate) {
        if (coordinate >= 0 || ((int) coordinate & 15) != 0) return coordinate;
        return SCHEDULED.contains(player) ? Math.floor(coordinate) : coordinate;
    }

    public static void updateWatches(EntityPlayerMP player) {
        var previous = relocation;
        var current = relocationFor(player);
        relocation = current;
        try {
            player.mcServer.getConfigurationManager()
                .updatePlayerPertinentChunks(player);
        } finally {
            relocation = previous;
        }
        if (current != null) current.finish();
        moved(player);
    }

    private static Relocation relocationFor(EntityPlayerMP player) {
        if (!scheduling || !PortalConfig.seamlessTravel || !PortalConfig.smoothArrivalGeneration) return null;
        try {
            return beginRelocation(player);
        } catch (RuntimeException | LinkageError error) {
            scheduling = false;
            ImmersivePortals.LOG.warn("Keeping native player movement watches", error);
            return null;
        }
    }

    @Optional.Method(modid = Mods.Id.HODGEPODGE)
    private static Relocation beginRelocation(EntityPlayerMP player) {
        if (!ChunkGenScheduler.hasTickingStarted()) return null;
        var scheduler = ChunkGenScheduler.forDimension(player.dimension);
        if (!ArrivalBudget.supported(scheduler, player)) return null;
        return new Relocation(
            player,
            scheduler,
            MathHelper.floor_double(player.posX) >> 4,
            MathHelper.floor_double(player.posZ) >> 4,
            new ArrayList<>());
    }

    public static boolean deferRead(EntityPlayerMP player, int chunkX, int chunkZ) {
        return relocation != null && relocation.defer(player, chunkX, chunkZ);
    }

    public static void moved(EntityPlayerMP player) {
        if (scheduling && player.managedPosX == player.posX && player.managedPosZ == player.posZ) SCHEDULED.add(player);
    }

    public static void removed(EntityPlayerMP player) {
        SCHEDULED.remove(player);
        if (reading != null && reading.belongsTo(player)) reading = null;
    }

    public static void prepareActive(WorldServer world, Set<ChunkCoordIntPair> active) {
        if (reading != null && !reading.retainPending(world, active)) reading = null;
    }

    /**
     * Integrated-server HUDs may query the destination map before the next server tick. Warm the native
     * snapshot on its owner thread and leave refresh and retirement to Hodgepodge.
     */
    public static void prepareSnapshot(EntityPlayerMP player, WorldServer world) {
        if (!snapshots || !PortalConfig.prepareDimensions
            || !PortalConfig.seamlessTravel
            || player.mcServer.isDedicatedServer()
            || !player.mcServer.isSinglePlayer()
            || !ServerThreadUtil.isCallingFromMinecraftThread()) return;
        try {
            prepare(world);
        } catch (RuntimeException | LinkageError error) {
            snapshots = false;
            if (DEBUG) ImmersivePortals.LOG.warn("Keeping demand-driven chunk map snapshots", error);
        }
    }

    @Optional.Method(modid = Mods.Id.HODGEPODGE)
    private static void prepare(WorldServer world) {
        if (world.theChunkProviderServer.loadedChunkHashMap instanceof AccessorPortalChunkSnapshot map)
            map.ipclassic$prepareSnapshot();
    }

    public static List<ChunkCoordIntPair> initialWatches(EntityPlayerMP player, List<ChunkCoordIntPair> ordered) {
        if (!scheduling) return ordered;
        try {
            return schedule(player, ordered);
        } catch (RuntimeException | LinkageError error) {
            scheduling = false;
            ImmersivePortals.LOG.warn("Could not schedule portal chunk generation, keeping Forge watches", error);
            return ordered;
        }
    }

    @Optional.Method(modid = Mods.Id.HODGEPODGE)
    private static List<ChunkCoordIntPair> schedule(EntityPlayerMP player, List<ChunkCoordIntPair> ordered) {
        // Only defer columns after the native tick hook is running, even if a mod overrides the config.
        if (!ChunkGenScheduler.hasTickingStarted()) return ordered;
        var world = player.getServerForPlayer();
        var provider = world.theChunkProviderServer;
        if (!(provider.currentChunkLoader instanceof AnvilChunkLoader loader)) return ordered;

        // Forge explicitly loads its truncated center after addPlayer. The actual feet column was loaded on entry.
        int centerX = (int) player.posX >> 4;
        int centerZ = (int) player.posZ >> 4;
        // Translate the sorted square to the scheduler's center so pruning cannot omit an entire edge at -16.5.
        int dx = (MathHelper.floor_double(player.posX) >> 4) - centerX;
        int dz = (MathHelper.floor_double(player.posZ) >> 4) - centerZ;
        boolean shifted = dx != 0 || dz != 0;
        var scheduler = ChunkGenScheduler.forDimension(world.provider.dimensionId);
        boolean paceReads = ArrivalBudget.supported(scheduler, player);
        var ready = new ArrayList<ChunkCoordIntPair>(ordered.size());
        var pending = new LongArrayList();
        var saved = new ArrayList<ChunkCoordIntPair>();
        for (var pos : ordered) {
            int x = pos.chunkXPos + dx;
            int z = pos.chunkZPos + dz;
            boolean near = Math.abs(pos.chunkXPos - centerX) <= 1 && Math.abs(pos.chunkZPos - centerZ) <= 1;
            var translated = shifted ? new ChunkCoordIntPair(x, z) : pos;
            if (x == centerX && z == centerZ || provider.chunkExists(x, z)) {
                ready.add(translated);
                continue;
            }
            if (loader.chunkExists(world, x, z)) {
                if (!paceReads || near) {
                    ready.add(translated);
                    continue;
                }
                saved.add(translated);
            }
            pending.add(ChunkCoordIntPair.chunkXZ2Int(x, z));
        }
        if (!pending.isEmpty()) {
            try {
                scheduler.enqueueForPlayer(player, pending);
                if (paceReads) reading = ArrivalBudget.start(scheduler, player, pending.size(), saved);
            } catch (RuntimeException | LinkageError error) {
                // No watchers have been registered yet. Discard a partial enqueue before the Forge fallback.
                try {
                    scheduler.removePlayer(player);
                } catch (RuntimeException | LinkageError cleanup) {
                    error.addSuppressed(cleanup);
                }
                throw error;
            }
        }
        if (DEBUG) ImmersivePortals.LOG.info(
            "Portal transfer dimension={} immediate={} deferred={} saved={}",
            world.provider.dimensionId,
            ready.size(),
            pending.size(),
            saved.size());
        SCHEDULED.add(player);
        // Forge's spiral filter would recreate the truncated square even if every shifted chunk was ready.
        return pending.isEmpty() && !shifted ? ordered : ready;
    }
}
