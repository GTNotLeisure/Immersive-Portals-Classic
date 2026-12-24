package dev.immersiveportals.classic.compat.roxy;

import java.io.IOException;
import java.lang.invoke.MethodHandle;
import java.lang.ref.WeakReference;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import net.minecraft.client.Minecraft;

import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.travel.TravelMessage;

public class RoxyWorldPreparation {

    private static final boolean TRACE = Boolean.getBoolean("ipclassic.debugTransfer");
    private static final Map<Integer, Visit> VISITED = new HashMap<>();
    private static final int MAX_SAVES = 3;
    private static final Map<Path, CompletableFuture<Void>> SAVES = new HashMap<>();
    private static final long EXPIRE_NANOS = TimeUnit.SECONDS.toNanos(15);
    private static final long TRAVEL_CAPTURE_NANOS = 2_000_000L;
    private static final int INGEST_QUEUE = 512;
    private static final int TRAVEL_QUEUE = 16;
    private static final long SAVE_STALL_NANOS = 20_000_000L;
    private static final long SAVE_RETRY_NANOS = 500_000_000L;
    private static int queuedSaves;
    private static long saveBacklogSince;
    private static long travelUntil = System.nanoTime();
    private static WeakReference<Object> connection = new WeakReference<>(null);
    private static Visit active;
    private static boolean deferFirstCapture;
    private static Pending pending;
    private static WeakReference<Object> loaded = new WeakReference<>(null);

    private RoxyWorldPreparation() {}

    public interface Sections {

        Object ipclassic$lruSecondaryCache();
    }

    /*
     * Only the detached engine has stopped its pool and verified zero active sections. Voxy bounds its own array pool.
     */
    public static void releaseSections(Object tracker, MethodHandle release) {
        if (!(Thread.currentThread() instanceof Retiring) || !(tracker instanceof Sections sections)
            || !(sections.ipclassic$lruSecondaryCache() instanceof Map<?, ?>inactive)) return;
        try {
            int count = inactive.size();
            for (var section : inactive.values()) release.invoke(section);
            inactive.clear();
            if (TRACE) ImmersivePortals.LOG.info("Roxy retired inactive sections={}", count);
        } catch (Throwable failure) {
            ImmersivePortals.LOG.warn("Unable to return inactive sections to Voxy", failure);
        }
    }

    private record Visit(MethodHandle factory, Path path) {

        private boolean sameSource(MethodHandle candidate, Path database) {
            return factory.type()
                .returnType()
                == candidate.type()
                    .returnType()
                && path.getParent()
                    .equals(database.getParent());
        }

        private boolean same(MethodHandle candidate, Path database) {
            return path.equals(database) && sameSource(candidate, database);
        }

        private Visit sibling(int dimension) {
            // The matched loader uses roxy/voxy-worlds/<world UUID>/dimN. Never probe another world root.
            var root = path.getParent();
            var worlds = root.getParent();
            if (worlds == null || !worlds.endsWith("voxy-worlds")
                || worlds.getParent() == null
                || !worlds.getParent()
                    .endsWith("roxy"))
                return null;
            return new Visit(factory, root.resolve("dim" + dimension));
        }

        private Object create() throws Throwable {
            return factory.invoke(path);
        }
    }

    private static class Pending extends Thread {

        private final int dimension;
        private final Visit visit;
        private final boolean arriving;
        private final CompletableFuture<Void> saving;
        private long deadline = System.nanoTime();
        private final CompletableFuture<Void> opened = new CompletableFuture<>();
        private final CompletableFuture<Boolean> handover = new CompletableFuture<>();
        private final CompletableFuture<Boolean> expired = new CompletableFuture<>();
        private AutoCloseable result;
        private volatile RoxyLodSource preview;
        private volatile boolean fresh;
        private boolean cancelled;

        private Pending(int dimension, Visit visit, boolean arriving, CompletableFuture<Void> saving) {
            super("Portal terrain preparation");
            this.dimension = dimension;
            this.visit = visit;
            this.arriving = arriving;
            this.saving = saving;
            setDaemon(true);
        }

        private synchronized void retainUntil(long until) {
            if (until - deadline > 0) deadline = until;
        }

        private boolean available() throws IOException {
            var path = visit.path();
            if (!Files.isDirectory(path.getParent(), LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(path))
                return false;
            if (arriving && Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) {
                Files.createDirectory(path);
                fresh = true;
                return true;
            }
            return Files.isRegularFile(path.resolve("CURRENT"), LinkOption.NOFOLLOW_LINKS)
                && Files.isRegularFile(path.resolve("IDENTITY"), LinkOption.NOFOLLOW_LINKS);
        }

        private boolean awaitExpiry() throws InterruptedException, ExecutionException {
            retainUntil(System.nanoTime() + EXPIRE_NANOS);
            while (true) {
                long remaining;
                synchronized (this) {
                    remaining = deadline - System.nanoTime();
                    if (remaining <= 0) return handover.complete(false);
                }
                try {
                    handover.get(remaining, TimeUnit.NANOSECONDS);
                    return false;
                } catch (TimeoutException elapsed) {}
            }
        }

        @Override
        public void run() {
            boolean timedOut = false;
            try {
                if (saving != null && !saving.isDone()) {
                    CompletableFuture.anyOf(saving, handover)
                        .join();
                    if (Boolean.FALSE.equals(handover.getNow(null))) return;
                    saving.join();
                }
                if (Boolean.FALSE.equals(handover.getNow(null)) || !available()) return;
                result = (AutoCloseable) visit.create();
                if (!arriving && !handover.isDone()) preview = RoxyLodSource.preview(dimension, result, handover);
                opened.complete(null);
                timedOut = awaitExpiry();
            } catch (Throwable failure) {
                ImmersivePortals.LOG.warn("Unable to prepare the destination terrain database", failure);
            } finally {
                preview = null;
                // A failed preview or timer setup must also relinquish any unclaimed database lock.
                handover.complete(false);
                try {
                    if (result != null && !handover.getNow(false)) {
                        var unused = result;
                        result = null;
                        unused.close();
                    }
                } catch (Throwable failure) {
                    timedOut = false;
                    ImmersivePortals.LOG.warn("Unable to release the destination terrain database", failure);
                } finally {
                    opened.complete(null);
                    expired.complete(timedOut);
                }
            }
        }

        private Object take() {
            if (handover.complete(true)) {
                opened.join();
                return result;
            }
            // The previous owner must relinquish the RocksDB lock before the original constructor runs.
            expired.join();
            return null;
        }

        private void cancel() {
            cancelled = true;
            handover.complete(false);
        }
    }

    /**
     * The preview borrows the pending database. Only the original job may close or transfer it.
     */
    public static RoxyLodSource preview(int dimension) {
        var job = pending;
        if (job == null || job.dimension != dimension
            || job.cancelled
            || active == null
            || !PortalConfig.prepareDimensions
            || !PortalConfig.seamlessTravel) return null;
        var client = Minecraft.getMinecraft();
        if (client.theWorld == null || client.getNetHandler() == null
            || connection.get() != client.getNetHandler()
            || VISITED.get(client.theWorld.provider.dimensionId) != active) return null;
        var preview = job.preview;
        return preview != null && preview.available() ? preview : null;
    }

    /*
     * Creating the directory proves there is no terrain history to wait for while RocksDB opens.
     */
    public static boolean freshDestination(int dimension) {
        var job = pending;
        return canClaim(job, dimension) && job.arriving && job.fresh;
    }

    public static boolean preparedPreview(int dimension, RoxyLodSource reader) {
        var job = pending;
        return reader != null && canClaim(job, dimension)
            && !job.arriving
            && job.opened.isDone()
            && job.result != null
            && job.preview == reader
            && reader.available();
    }

    private static boolean canClaim(Pending job, int dimension) {
        var network = connection.get();
        return job != null && job.dimension == dimension
            && !job.cancelled
            && !job.handover.isDone()
            && network != null
            && network == Minecraft.getMinecraft()
                .getNetHandler();
    }

    public static void retainPreview(RoxyLodSource reader) {
        var job = pending;
        if (reader == null || job == null || job.cancelled || job.preview != reader || !reader.available()) return;
        job.retainUntil(System.nanoTime() + EXPIRE_NANOS);
    }

    private static class Retiring extends Thread {

        private final Path path;
        private final CompletableFuture<Void> finished = new CompletableFuture<>();
        private AutoCloseable detached;
        private Runnable mappings = RoxyResourceHandoff.retiredModelIds();

        private Retiring(Path path, AutoCloseable detached) {
            super("Portal terrain save");
            this.path = path;
            this.detached = detached;
            setDaemon(false);
        }

        private static void await(Path path) {
            var saving = SAVES.remove(path);
            if (saving != null) saving.join();
        }

        @Override
        public void run() {
            try {
                try {
                    if (mappings != null) mappings.run();
                } finally {
                    mappings = null;
                    detached.close();
                }
            } catch (Exception | LinkageError failure) {
                ImmersivePortals.LOG.error("Unable to close the previous terrain database {}", path, failure);
            } finally {
                detached = null;
                finished.complete(null);
            }
        }
    }

    /**
     * A three-dimension route can leave multiple independent databases draining. Only a return waits for its own path.
     */
    public static void retire(AutoCloseable world) throws Exception {
        if (PortalConfig.fastTerrainShutdown && PortalConfig.prepareDimensions
            && PortalConfig.seamlessTravel
            && RoxyResourceHandoff.transferring()
            && loaded.get() == world
            && active != null
            && canRetire(active.path)) {
            try {
                var job = new Retiring(active.path, world);
                job.start();
                SAVES.put(job.path, job.finished);
                loaded.clear();
                active = null;
                return;
            } catch (RuntimeException failure) {
                ImmersivePortals.LOG.warn("Saving terrain on the game thread", failure);
            }
        }
        try {
            world.close();
        } finally {
            if (loaded.get() == world) {
                loaded.clear();
                active = null;
                // A normal resource reload has no destination constructor waiting for the preview.
                if (!PortalHandoff.changingDimension()) cancel(false);
            }
        }
    }

    private static boolean canRetire(Path path) {
        SAVES.values()
            .removeIf(CompletableFuture::isDone);
        return SAVES.size() < MAX_SAVES && !SAVES.containsKey(path);
    }

    public static boolean background() {
        var thread = Thread.currentThread();
        return thread instanceof Pending || thread instanceof Retiring;
    }

    /**
     * Cover the short wait for the travel packet without slowing capture at an idle doorway.
     */
    public static void prioritizeTravel() {
        travelUntil = System.nanoTime() + 1_500_000_000L;
    }

    protected static boolean approaching() {
        return travelUntil - System.nanoTime() > 0 && PortalConfig.prepareDimensions
            && PortalConfig.fastTerrainShutdown
            && PortalConfig.seamlessTravel;
    }

    public static long captureDeadline(long deadline) {
        return captureDeadline(deadline, 0);
    }

    /*
     * Pause new block IDs while writes to the same database stall.
     */
    public static int ingestCapacity(int remaining) {
        if (remaining <= INGEST_QUEUE - TRAVEL_QUEUE && approaching()) return 0;
        if (remaining == 0 || !PortalConfig.prepareDimensions
            || !PortalConfig.seamlessTravel
            || !(loaded.get() instanceof RoxyLodSource.World world)) return remaining;
        int queued = world.pendingSaves();
        if (queued < 2 || !PortalHandoff.receivingTerrain(Minecraft.getMinecraft().theWorld)) {
            queuedSaves = 0;
            return remaining;
        }
        long now = System.nanoTime();
        long elapsed = now - saveBacklogSince;
        int previous = queuedSaves;
        queuedSaves = queued;
        if (previous == 0 || queued < previous || elapsed >= SAVE_RETRY_NANOS) {
            saveBacklogSince = now;
            return remaining;
        }
        return elapsed >= SAVE_STALL_NANOS ? 0 : remaining;
    }

    public static class CaptureWindow {

        private static final long EXTRA_PER_FRAME = 1_000_000L;
        private static final long MAX_ADVANCE = TRAVEL_CAPTURE_NANOS - 500_000L;
        private static final long TICK_NANOS = 50_000_000L;
        private boolean ticking;
        private long advance;
        private long expires;
        private long baseline;
        private long offered;

        public void tick() {
            ticking = true;
        }

        public long deadline(long original, long capturedNanos) {
            offered = 0;
            return captureDeadline(original, capturedNanos, this);
        }

        private long allowance(long now, long available) {
            if (expires - now <= 0) advance = 0;
            if (ticking) return TRAVEL_CAPTURE_NANOS - advance;
            if (available <= TRAVEL_CAPTURE_NANOS) return TRAVEL_CAPTURE_NANOS;
            baseline = now + TRAVEL_CAPTURE_NANOS;
            offered = Math.min(available - TRAVEL_CAPTURE_NANOS, Math.min(EXTRA_PER_FRAME, MAX_ADVANCE - advance));
            return TRAVEL_CAPTURE_NANOS + offered;
        }

        public void captured() {
            if (offered == 0) return;
            long now = System.nanoTime();
            long extra = now - baseline;
            /*
             * Exclude long pauses from the time credited to the next tick.
             */
            if (extra > 0 && extra <= offered + 100_000L) {
                advance += Math.min(extra, offered);
                expires = now + TICK_NANOS;
            }
            offered = 0;
        }

        public void rendered() {
            if (ticking) reset();
        }

        public void reset() {
            ticking = false;
            advance = offered = 0;
        }
    }

    /*
     * Catch-up ticks share one allowance until Roxy resets its counter at render start.
     */
    public static long captureDeadline(long deadline, long capturedNanos) {
        return captureDeadline(deadline, capturedNanos, null);
    }

    private static long captureDeadline(long deadline, long capturedNanos, CaptureWindow window) {
        long now = System.nanoTime();
        boolean first = deferFirstCapture;
        deferFirstCapture = false;
        if (deadline - now <= 0 || !PortalConfig.prepareDimensions || !PortalConfig.seamlessTravel) return deadline;
        boolean arriving = PortalHandoff.changingDimension();
        if (travelUntil - now <= 0 && !arriving) return deadline;
        if (!RoxyTerrainHooks.supported()) return deadline;
        if ((first || capturedNanos > 0) && active != null) {
            var client = Minecraft.getMinecraft();
            var network = connection.get();
            if (network != null && client.func_152345_ab()
                && client.getNetHandler() == network
                && PortalHandoff.firstDimensionFrame(client.theWorld)
                && VISITED.get(client.theWorld.provider.dimensionId) == active) {
                if (TRACE && first) ImmersivePortals.LOG.info(
                    "Roxy deferred first terrain capture dimension={} allowanceMicros={}",
                    client.theWorld.provider.dimensionId,
                    (deadline - now) / 1_000);
                return now;
            }
        }
        long allowance = window != null && arriving ? window.allowance(now, deadline - now) : TRAVEL_CAPTURE_NANOS;
        long remaining = Math.max(0L, allowance - Math.max(0L, capturedNanos));
        return deadline - now <= remaining ? deadline : now + remaining;
    }

    /**
     * Invoked from the exact TerrainRuntime constructor using the original child loader's constructor handle.
     */
    public static Object open(MethodHandle factory, Path path) throws Throwable {
        var client = Minecraft.getMinecraft();
        if (client == null || !client.func_152345_ab()) return factory.invoke(path);
        long started = TRACE ? System.nanoTime() : 0;
        Object network = client.getNetHandler();
        RoxyResourceHandoff.beforeOpen(network);
        if (network != connection.get()) {
            disconnect();
            connection = new WeakReference<>(network);
        }
        Retiring.await(path);
        boolean connected = network != null && client.theWorld != null;
        int dimension = connected ? client.theWorld.provider.dimensionId : 0;
        boolean tracked = connected && path.getParent() != null && path.endsWith("dim" + dimension);
        boolean enabled = tracked && PortalConfig.prepareDimensions && PortalConfig.seamlessTravel;
        active = null;
        queuedSaves = 0;
        deferFirstCapture = false;
        loaded.clear();
        Object world = null;
        String source = "native";
        boolean ready = false;
        if (pending != null) {
            var job = pending;
            if (enabled && job.visit.same(factory, path) && PortalHandoff.changingDimension()) {
                pending = null;
                ready = job.opened.isDone();
                world = job.take();
                if (world == null) ready = false;
                else {
                    source = job.arriving ? "respawn" : "preview";
                    deferFirstCapture = true;
                }
            } else {
                cancel(job.visit.path.equals(path));
            }
        }
        if (world == null) world = factory.invoke(path);
        else ImmersivePortals.LOG.debug("Claimed a prepared Roxy terrain database for dimension {}", dimension);
        /*
         * Remember the native owner so enabling preparation in this world can warm the very next destination.
         */
        if (tracked) {
            if (!VISITED.isEmpty() && !VISITED.values()
                .iterator()
                .next()
                .sameSource(factory, path)) {
                VISITED.clear();
                RoxyModelCache.clear();
            }
            loaded = new WeakReference<>(world);
            active = new Visit(factory, path);
            VISITED.put(dimension, active);
        }
        if (enabled) RoxyModelCache.open(client, path);
        else if (tracked && PortalConfig.reuseTerrainAtlas && PortalConfig.prepareDimensions) RoxyModelCache.detach();
        else RoxyModelCache.clear();
        if (TRACE && tracked) ImmersivePortals.LOG.info(
            "Roxy terrain database dimension={} source={} ready={} clientMicros={}",
            dimension,
            source,
            ready,
            (System.nanoTime() - started) / 1_000);
        return world;
    }

    /**
     * Call on the client thread with the nearest visible portal's dimension, or the current dimension to cancel.
     */
    public static void approach(Minecraft client, int dimension) {
        if (!PortalConfig.computeTerrainClear || !PortalConfig.reuseTerrainStorage) RoxyBufferClear.release();
        /*
         * A client tick can scan for the next doorway between the first cached frame and the native start.
         */
        if (active == null && pending != null
            && client.theWorld != null
            && client.theWorld.provider.dimensionId == pending.dimension
            && connection.get() == client.getNetHandler()
            && PortalConfig.prepareDimensions
            && PortalConfig.seamlessTravel
            && PortalHandoff.changingDimension()
            && PortalHandoff.destinationPoint(pending.dimension) != null) return;
        var target = VISITED.get(dimension);
        if (target == null && active != null) target = active.sibling(dimension);
        if (target == null || active == null
            || active.path.equals(target.path)
            || active.factory.type()
                .returnType()
                != target.factory.type()
                    .returnType()
            || !active.path.getParent()
                .equals(target.path.getParent())
            || connection.get() != client.getNetHandler()
            || client.getNetHandler() == null
            || client.theWorld == null
            || VISITED.get(client.theWorld.provider.dimensionId) != active
            || !PortalConfig.prepareDimensions
            || !PortalConfig.seamlessTravel
            || RoxyLodSource.distanceChunks() == 0) {
            cancel(false);
            return;
        }
        RoxyBufferClear.prepare();
        schedule(dimension, target, false);
    }

    /**
     * A matching respawn allows the destination database to open while the old renderer shuts down.
     */
    public static void departing() {
        if (active == null || !PortalConfig.prepareDimensions
            || !PortalConfig.seamlessTravel
            || !RoxyResourceHandoff.transferring()) return;
        var network = Minecraft.getMinecraft()
            .getNetHandler();
        if (connection.get() != network || !(network instanceof TravelMessage.Receiver receiver)) return;
        var message = receiver.ipclassic$portalRespawn();
        if (message == null || VISITED.get(message.source()) != active
            || message.source() == message.destination()
            || PortalHandoff.destinationPoint(message.destination()) == null) return;
        var target = active.sibling(message.destination());
        if (target == null) return;
        schedule(message.destination(), target, true);
    }

    private static void schedule(int dimension, Visit target, boolean arriving) {
        if (pending != null && !pending.cancelled && pending.visit.same(target.factory, target.path)) {
            long now = System.nanoTime();
            if (arriving) {
                pending.retainUntil(now + EXPIRE_NANOS);
                if (!pending.handover.isDone()) return;
            } else {
                if (travelUntil - now <= 0) return;
                pending.retainUntil(travelUntil);
                if (!pending.expired.getNow(false)) return;
            }
        }
        cancel(false);
        if (pending != null) return;
        try {
            var next = new Pending(dimension, target, arriving, SAVES.get(target.path));
            next.start();
            pending = next;
        } catch (RuntimeException failure) {
            ImmersivePortals.LOG.warn("Unable to start destination terrain preparation", failure);
        }
    }

    public static void disconnect() {
        travelUntil = System.nanoTime();
        queuedSaves = 0;
        deferFirstCapture = false;
        try {
            RoxyResourceHandoff.finish();
        } finally {
            RoxyComputeStages.finish(true);
            RoxyBufferClear.release();
            RoxyShaderWarmup.stop(true);
            RoxyLodSource.disconnect();
            RoxyModelCache.clear();
            cancel(true);
            SAVES.values()
                .forEach(CompletableFuture::join);
            SAVES.clear();
            loaded.clear();
            VISITED.clear();
            active = null;
            connection.clear();
        }
    }

    private static void cancel(boolean wait) {
        var job = pending;
        if (job == null) return;
        job.cancel();
        if (wait) job.expired.join();
        if (job.expired.isDone()) pending = null;
    }
}
