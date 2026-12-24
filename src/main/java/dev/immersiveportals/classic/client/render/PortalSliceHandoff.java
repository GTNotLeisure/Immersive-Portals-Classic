package dev.immersiveportals.classic.client.render;

import java.util.Arrays;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.init.Blocks;
import net.minecraftforge.fluids.Fluid;

import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.travel.TravelMessage;

public class PortalSliceHandoff implements AutoCloseable {

    public interface Storage {

        public void ipclassic$retireRows(WorldClient source);
    }

    public interface Upload {

        public boolean ipclassic$flushed();

        public void ipclassic$releaseUpload();
    }

    public interface Programs {

        public int install();

        public void release();
    }

    private static final boolean TRACE = Boolean.getBoolean("ipclassic.debugTransfer");
    private static final int TABLE_SIZE = 64;
    private static final int SECTION_SIZE = 4096;
    private static final int MAX_SLICES = 16;
    private static volatile PortalSliceHandoff active;

    private final Thread owner = Thread.currentThread();
    private final WorldClient source;
    private final WorldClient destination;
    private final TravelMessage.Receiver network;
    private final TravelMessage travel;
    private final Block[] air = new Block[SECTION_SIZE];
    private final Rows[] ready = new Rows[MAX_SLICES];
    private final Thread[] exiting = new Thread[MAX_SLICES];
    private int reserved;
    private int available;
    private int reused;
    private Upload upload;
    private Programs programs;
    private int installed;
    private boolean transferred;

    /**
     * Resolve the row type without opening a transfer or retaining a world.
     */
    protected static Class<?> rowType() {
        return Rows.class;
    }

    private PortalSliceHandoff(WorldClient source, WorldClient destination, TravelMessage.Receiver network,
        TravelMessage travel) {
        this.source = source;
        this.destination = destination;
        this.network = network;
        this.travel = travel;
        Arrays.fill(air, Blocks.air);
    }

    public static PortalSliceHandoff open(WorldClient source, WorldClient destination) {
        if (active != null || !PortalConfig.reuseChunkSlices
            || source == null
            || destination == null
            || source == destination
            || !PortalHandoff.firstDimensionFrame(destination)) return null;
        var client = Minecraft.getMinecraft();
        if (!client.func_152345_ab() || client.theWorld != destination
            || !(client.getNetHandler() instanceof TravelMessage.Receiver network)) return null;
        var travel = network.ipclassic$portalRespawn();
        if (travel == null || !travel.seamless()
            || travel.source() != source.provider.dimensionId
            || travel.destination() != destination.provider.dimensionId
            || travel.face() == null
            || !travel.face()
                .equals(PortalHandoff.terrainFace()))
            return null;
        var scope = new PortalSliceHandoff(source, destination, network, travel);
        active = scope;
        return scope;
    }

    public static void retire(WorldClient source, Block[][] blocks, int[][] metadata, Fluid[][] fluids) {
        var scope = active;
        if (scope == null || scope.source != source) return;
        var rows = new Rows(blocks, metadata, fluids);
        if (!rows.compatible()) return;
        synchronized (scope) {
            if (active != scope || scope.reserved >= MAX_SLICES) return;
            scope.reserved++;
        }
        /*
         * Each context clears its own rows outside the shared lock.
         */
        var detached = rows.detach(scope.air);
        synchronized (scope) {
            if (active != scope) return;
            if (Thread.currentThread() != scope.owner) scope.exiting[scope.available] = Thread.currentThread();
            scope.ready[scope.available++] = detached;
        }
        /*
         * Wake a parked renderer to recheck worker termination and service its normal task queues.
         */
        if (Thread.currentThread() != scope.owner && LockSupport.getBlocker(scope.owner) != null)
            LockSupport.unpark(scope.owner);
    }

    public static BooleanSupplier exitCondition(BooleanSupplier stopped, Thread worker) {
        var scope = active;
        if (scope == null || scope.owner != Thread.currentThread() || stopped.getAsBoolean()) return stopped;
        return () -> scope.checkExit(stopped, worker);
    }

    /*
     * Only a worker returning from its run method can signal termination without another render task.
     */
    private boolean checkExit(BooleanSupplier stopped, Thread worker) {
        if (stopped.getAsBoolean()) return true;
        if (!exiting(worker)) return false;
        try {
            worker.join(1);
        } catch (InterruptedException interrupted) {
            Thread.currentThread()
                .interrupt();
        }
        return stopped.getAsBoolean();
    }

    private synchronized boolean exiting(Thread worker) {
        for (int i = available - 1; i >= 0; i--) if (exiting[i] == worker) return true;
        return false;
    }

    private boolean current() {
        if (Thread.currentThread() != owner || !PortalConfig.reuseChunkSlices
            || !PortalHandoff.firstDimensionFrame(destination)) return false;
        var client = Minecraft.getMinecraft();
        return client.theWorld == destination && client.getNetHandler() == network
            && network.ipclassic$portalRespawn() == travel
            && travel.seamless()
            && travel.face()
                .equals(PortalHandoff.terrainFace());
    }

    public static boolean offer(Upload buffer) {
        var scope = active;
        if (scope == null || scope.upload != null
            || scope.transferred
            || !scope.current()
            || !buffer.ipclassic$flushed()) return false;
        scope.upload = buffer;
        return true;
    }

    public static Upload takeUpload() {
        var scope = active;
        if (scope == null || scope.upload == null || !scope.current()) return null;
        var buffer = scope.upload;
        scope.upload = null;
        scope.transferred = true;
        return buffer;
    }

    public static boolean offer(Programs programs) {
        var scope = active;
        if (scope == null || scope.programs != null || !scope.current()) return false;
        scope.programs = programs;
        return true;
    }

    public static Programs programs() {
        var scope = active;
        return scope == null || scope.programs == null || !scope.current() ? null : scope.programs;
    }

    public void rendererReady() {
        if (programs != null && current()) installed = programs.install();
    }

    public static boolean initialize(WorldClient destination, Block[][] blocks, int[][] metadata, Fluid[][] fluids) {
        var scope = active;
        if (scope == null || scope.destination != destination || !scope.current()) return false;
        synchronized (scope) {
            if (scope.available == 0) return false;
            var rows = scope.ready[scope.available - 1];
            if (!rows.install(blocks, metadata, fluids)) return false;
            scope.ready[--scope.available] = null;
            scope.reused++;
            return true;
        }
    }

    @Override
    public synchronized void close() {
        if (active != this || Thread.currentThread() != owner) return;
        active = null;
        Arrays.fill(ready, null);
        Arrays.fill(exiting, null);
        if (programs != null) programs.release();
        if (upload != null) upload.ipclassic$releaseUpload();
        if (TRACE) ImmersivePortals.LOG.info(
            "Angelica section storage {} -> {} retired={} reused={} upload={} programs={}",
            travel.source(),
            travel.destination(),
            reserved,
            reused,
            transferred,
            installed);
    }

    private record Rows(Block[][] blocks, int[][] metadata, Fluid[][] fluids) {

        private boolean compatible() {
            if (blocks == null || metadata == null
                || blocks.length != TABLE_SIZE
                || metadata.length != TABLE_SIZE
                || fluids != null && fluids.length != TABLE_SIZE) return false;
            /*
             * Angelica indexes its 3x3x3 neighborhood as (y << 4) | (z << 2) | x.
             */
            for (int i = 0; i < TABLE_SIZE; i++) {
                if ((i & 3) == 3 || (i >> 2 & 3) == 3 || (i >> 4) == 3) {
                    if (blocks[i] != null || metadata[i] != null || fluids != null && fluids[i] != null) return false;
                } else if (blocks[i] == null || blocks[i].getClass() != Block[].class
                    || blocks[i].length != SECTION_SIZE
                    || metadata[i] == null
                    || metadata[i].length != SECTION_SIZE
                    || fluids != null && (fluids[i] == null || fluids[i].getClass() != Fluid[].class
                        || fluids[i].length != SECTION_SIZE))
                    return false;
            }
            return true;
        }

        private Rows detach(Block[] air) {
            var detached = new Rows(blocks.clone(), metadata.clone(), fluids == null ? null : fluids.clone());
            for (int i = 0; i < TABLE_SIZE; i++) {
                if (blocks[i] == null) continue;
                System.arraycopy(air, 0, blocks[i], 0, SECTION_SIZE);
                Arrays.fill(metadata[i], 0);
                if (fluids != null) Arrays.fill(fluids[i], null);
            }
            Arrays.fill(blocks, null);
            Arrays.fill(metadata, null);
            if (fluids != null) Arrays.fill(fluids, null);
            return detached;
        }

        private boolean install(Block[][] target, int[][] values, Fluid[][] liquids) {
            if (target == null || values == null
                || target.getClass() != Block[][].class
                || target.length != TABLE_SIZE
                || values.length != TABLE_SIZE
                || (liquids == null) != (fluids == null)
                || liquids != null && (liquids.getClass() != Fluid[][].class || liquids.length != TABLE_SIZE))
                return false;
            for (int i = 0; i < TABLE_SIZE; i++) {
                if (target[i] != null || values[i] != null || liquids != null && liquids[i] != null) return false;
            }
            System.arraycopy(blocks, 0, target, 0, TABLE_SIZE);
            System.arraycopy(metadata, 0, values, 0, TABLE_SIZE);
            if (fluids != null) System.arraycopy(fluids, 0, liquids, 0, TABLE_SIZE);
            return true;
        }
    }
}
