package dev.immersiveportals.classic.compat.roxy;

import java.lang.invoke.MethodHandle;
import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;

import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL44;

import com.gtnewhorizons.angelica.glsm.backend.BackendManager;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.client.render.PortalRenderer;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.travel.TravelMessage;

public class RoxyResourceHandoff {

    private static MethodHandle cleanup;
    private static WeakReference<Object> connection = new WeakReference<>(null);
    private static Thread owner;
    private static ClassLoader retiring;
    private static Object retiringRenderer;
    private static final MeshOwner ACTIVE = new MeshOwner(null, null);
    private static volatile MeshOwner stoppedMeshes = ACTIVE;
    private static ClassLoader geometryOwner;
    private static ModelIds modelIds;
    private static Storage returned;
    private static Object lastStream;
    private static Downloads rendering;
    private static Downloads sealed;
    private static Completion pending;
    private static Deferred deferred;
    private static boolean retainThroughTick;
    private static Object committedBuffer;
    private static long committedBytes;
    private static WeakReference<Object> clearedAtlas = new WeakReference<>(null);
    private static Object returnedAtlas;
    private static boolean preparedAtlas;
    private static int bakedModels = -1;

    public interface Downloads {

        boolean ipclassic$submit();

        void tick();
    }

    public static void downloads(Downloads stream) {
        sealed = null;
        rendering = retiring == null && PortalConfig.reuseTerrainStorage && RoxyWorldPreparation.approaching() ? stream
            : null;
    }

    /*
     * Fence the final readbacks before the display swap. The native tick remains the sole consumer.
     */
    public static void submitDownloads() {
        var stream = rendering;
        rendering = null;
        sealed = stream != null && currentBackend() != null && stream.ipclassic$submit() ? stream : null;
    }

    private static class ModelIds implements Runnable {

        private final ClassLoader loader;
        private final int[] values;
        private boolean initialized;

        private ModelIds(ClassLoader loader, int[] values) {
            this.loader = loader;
            this.values = values;
        }

        @Override
        public synchronized void run() {
            if (initialized) return;
            Arrays.fill(values, -1);
            initialized = true;
        }
    }

    private record Storage(Object drawable, Object backend, List<?> textures, List<?> buffers, boolean complete,
        MethodHandle textureId, MethodHandle clearTexture) {

        private boolean current() {
            return drawable != null && drawable == Display.getDrawable()
                && backend != null
                && backend == activeBackend();
        }

        private void abandon() {
            textures.clear();
            buffers.clear();
            RoxyViewportPool.abandon();
        }

        private boolean prepareAtlas(Object atlas) {
            try {
                return resetAtlas(atlas, (int) textureId.invoke(atlas), clearTexture) == atlas;
            } catch (Throwable failure) {
                ImmersivePortals.LOG.debug("Voxy will initialize the atlas during construction", failure);
                return false;
            }
        }
    }

    private record Completion(long fence, long submitted) {}

    private record MeshOwner(Object world, Object models) {}

    private record Deferred(WorldClient world, UUID face, int ticks) {

        private boolean matches(WorldClient current, UUID entrance) {
            return world == current && face.equals(entrance);
        }
    }

    private RoxyResourceHandoff() {}

    public static Class<?> dependency(int step) {
        return switch (step) {
            case 0 -> ModelIds.class;
            case 1 -> Storage.class;
            case 2 -> Completion.class;
            case 3 -> Deferred.class;
            default -> null;
        };
    }

    private static Object activeBackend() {
        if (Mods.angelicaRenderer()) return currentBackend();
        return mainContext() ? Display.getDrawable() : null;
    }

    private static boolean mainContext() {
        try {
            return Display.isCurrent();
        } catch (Exception failure) {
            return false;
        }
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    protected static Object currentBackend() {
        var gl = BackendManager.RENDER_BACKEND;
        return gl != null && !gl.isSDLGPU() && gl.hasContextOnThread() && mainContext() ? gl : null;
    }

    public static boolean transferring() {
        var client = Minecraft.getMinecraft();
        return client != null && client.func_152345_ab()
            && PortalHandoff.changingDimension()
            && client.getNetHandler() instanceof TravelMessage.Receiver receiver
            && receiver.ipclassic$seamlessRespawn();
    }

    private static boolean stage() {
        if (!PortalConfig.reuseTerrainStorage || cleanup != null || !transferring() || activeBackend() == null)
            return false;
        var network = Minecraft.getMinecraft()
            .getNetHandler();
        if (owner == null) {
            connection = new WeakReference<>(network);
            owner = Thread.currentThread();
        }
        return owner == Thread.currentThread() && network != null && connection.get() == network;
    }

    /**
     * Only the matched TerrainRuntime.close call can lend viewport buffers to the next renderer.
     */
    public static void shutdown(Object renderer, MethodHandle original) throws Throwable {
        /*
         * A second trip in the same tick may precede the previous end-of-tick cleanup.
         */
        if (retiring == null && cleanup != null && owner == Thread.currentThread()) finish();
        boolean eligible = retiring == null && stage();
        if (eligible) {
            retiring = renderer.getClass()
                .getClassLoader();
            retiringRenderer = renderer;
        }
        boolean completed = false;
        try {
            boolean released = false;
            try {
                original.invoke(renderer);
                released = true;
            } finally {
                RoxyComputeStages.retire(renderer, eligible && released);
            }
            completed = true;
        } finally {
            rendering = sealed = null;
            if (eligible) {
                stoppedMeshes = ACTIVE;
                retiringRenderer = null;
                retiring = null;
                lastStream = null;
                if (!completed) finish();
            }
        }
    }

    public static boolean retiring(Object resource) {
        return retiring != null && owner == Thread.currentThread()
            && resource.getClass()
                .getClassLoader() == retiring;
    }

    /*
     * The node thread has joined. No new mesh from this renderer can reach a live consumer.
     */
    public static void stopMeshes(Object renderer, Object world, Object models) {
        if (renderer != null && renderer == retiringRenderer
            && world != null
            && models != null
            && retiring(world)
            && retiring(models)
            && PortalConfig.fastTerrainShutdown
            && PortalConfig.seamlessTravel
            && PortalConfig.reuseTerrainStorage) stoppedMeshes = new MeshOwner(world, models);
    }

    public static boolean discardMesh(Object world, Object models) {
        var stopped = stoppedMeshes;
        return stopped != ACTIVE && stopped.world() == world && stopped.models() == models;
    }

    public static void geometryReturned() {
        geometryReturned(null);
    }

    public static void geometryReturned(int[] mappings) {
        geometryReturned(mappings, -1);
    }

    public static void geometryReturned(int[] mappings, int count) {
        if (owner != Thread.currentThread() || retiring == null) return;
        geometryOwner = retiring;
        modelIds = mappings == null ? null : new ModelIds(retiring, mappings);
        bakedModels = count;
    }

    public static void returnedStorage(Object geometry, List<?> textures, List<?> buffers, MethodHandle id,
        MethodHandle zero) {
        if (!retiring(geometry)) return;
        boolean complete = textures.size() == 1 && buffers.size() == 1 && buffers.get(0) == geometry;
        returned = new Storage(Display.getDrawable(), activeBackend(), textures, buffers, complete, id, zero);
        returnedAtlas = complete ? textures.get(0) : null;
        preparedAtlas = false;
    }

    /*
     * Voxy assigns dense model IDs. After one full native clear only the rows touched by this factory can be dirty.
     */
    public static Object clearAtlas(Object texture, int id, MethodHandle original) throws Throwable {
        if (returnedAtlas == null || texture != returnedAtlas
            || geometryOwner != null
            || !reusing()
            || !returned.current()
            || !PortalConfig.fastTerrainShutdown) return original.invoke(texture);
        returnedAtlas = null;
        return preparedAtlas ? texture : resetAtlas(texture, id, original);
    }

    private static Object resetAtlas(Object texture, int id, MethodHandle original) throws Throwable {
        if (texture == clearedAtlas.get() && id > 0 && bakedModels >= 0 && bakedModels < 65536) {
            int rows = (bakedModels + 255) >>> 8;
            try {
                for (int level = 0; rows != 0 && level < 4; level++) {
                    GL44.glClearTexSubImage(
                        id,
                        level,
                        0,
                        0,
                        0,
                        (48 * 256) >> level,
                        (32 * rows) >> level,
                        1,
                        GL11.GL_RGBA,
                        GL11.GL_UNSIGNED_BYTE,
                        (ByteBuffer) null);
                }
                if (Boolean.getBoolean("ipclassic.debugTransfer"))
                    ImmersivePortals.LOG.info("Roxy atlas cleared rows={} models={}", rows, bakedModels);
                return texture;
            } catch (RuntimeException | LinkageError unavailable) {
                ImmersivePortals.LOG.debug("Keeping Voxy's complete model atlas clear", unavailable);
            }
        }
        var result = original.invoke(texture);
        clearedAtlas = new WeakReference<>(result);
        return result;
    }

    /*
     * The external buffer reserves pages in 64 MiB steps. Never carry a large world's full allocation forward.
     */
    public static boolean retainPages(Object buffer, long bytes, long capacity) {
        if (bytes <= 0 || bytes > 128L << 20
            || bytes > capacity
            || (bytes & 65535L) != 0
            || committedBuffer != null
            || !retiring(buffer)
            || !PortalConfig.fastTerrainShutdown
            || !PortalConfig.reuseTerrainStorage) return false;
        committedBuffer = buffer;
        committedBytes = bytes;
        return true;
    }

    public static long takePages(Object buffer) {
        if (committedBuffer != buffer || owner != Thread.currentThread()
            || returned == null
            || !returned.complete()
            || returned.buffers()
                .contains(buffer)
            || !returned.current()) return 0;
        committedBuffer = null;
        long bytes = committedBytes;
        committedBytes = 0;
        if (Boolean.getBoolean("ipclassic.debugTransfer"))
            ImmersivePortals.LOG.info("Roxy sparse geometry reused bytes={}", bytes);
        return bytes;
    }

    /**
     * The first flush still has live download consumers. Fence only the second empty flush.
     */
    public static void afterRelease(Object stream) {
        if (retiring(stream) && geometryOwner == retiring
            && returned != null
            && returned.complete()
            && pending == null
            && PortalConfig.fastTerrainShutdown
            && PortalConfig.reuseTerrainStorage
            && PortalConfig.seamlessTravel
            && RoxyViewportPool.complete()
            && Mods.angelicaRenderer()) lastStream = stream;
    }

    public static boolean deferEmptyFlush(Object stream, Collection<?> frames, Collection<?> allocations,
        Collection<?> queued, Collection<?> submitted) {
        if (stream == sealed && sealed != null
            && retiring(stream)
            && geometryOwner == null
            && PortalConfig.fastTerrainShutdown
            && PortalConfig.reuseTerrainStorage
            && PortalConfig.seamlessTravel
            && !frames.isEmpty()
            && allocations.isEmpty()
            && queued.isEmpty()
            && submitted.isEmpty()) {
            var readbacks = sealed;
            sealed = null;
            readbacks.tick();
            boolean drained = frames.isEmpty() && allocations.isEmpty() && queued.isEmpty() && submitted.isEmpty();
            if (Boolean.getBoolean("ipclassic.debugTransfer"))
                ImmersivePortals.LOG.info("Roxy submitted downloads complete={}", drained);
            return drained;
        }
        if (stream != lastStream || owner != Thread.currentThread() || lastStream == null) return false;
        lastStream = null;
        if (!frames.isEmpty() || !allocations.isEmpty() || !queued.isEmpty() || !submitted.isEmpty()) return false;
        try {
            return submitFence();
        } catch (Exception | LinkageError failure) {
            ImmersivePortals.LOG.debug("Keeping Voxy's native resource synchronization", failure);
            return false;
        }
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private static boolean submitFence() throws Exception {
        var gl = BackendManager.RENDER_BACKEND;
        if (gl == null || gl != returned.backend() || !returned.current()) return false;
        RoxyViewportPool.prepareBuffers();
        if (returnedAtlas != null && bakedModels >= 0) preparedAtlas = returned.prepareAtlas(returnedAtlas);
        long fence = gl.fenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
        if (fence == 0) return false;
        try {
            gl.flush();
            pending = new Completion(fence, System.nanoTime());
            return true;
        } finally {
            if (pending == null) gl.deleteSync(fence);
        }
    }

    private static boolean awaitRelease(boolean gpuOnly) {
        var storage = returned;
        if (storage == null) return true;
        var completion = pending;
        if (owner != Thread.currentThread())
            throw new IllegalStateException("Roxy resources belong to the render thread");
        pending = null;
        boolean finished = false;
        try {
            finished = storage.current() && (completion == null || awaitFence(completion, gpuOnly));
        } catch (Exception | LinkageError failure) {
            ImmersivePortals.LOG.warn("Unable to synchronize the retiring Voxy context", failure);
        } finally {
            if (!finished) {
                /*
                 * A new context may reuse the same names for unrelated objects.
                 */
                storage.abandon();
                reset();
            }
        }
        return finished;
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private static boolean awaitFence(Completion completion, boolean gpuOnly) throws Exception {
        var gl = BackendManager.RENDER_BACKEND;
        long started = System.nanoTime();
        int status = GL32.GL_WAIT_FAILED;
        boolean queued = false;
        try {
            try {
                status = gl.clientWaitSync(completion.fence(), 0, gpuOnly ? 0 : 50_000_000L);
                if (gpuOnly && status == GL32.GL_TIMEOUT_EXPIRED) {
                    /*
                     * No CPU mappings survive. Order GPU writes on this context.
                     */
                    gl.waitSync(completion.fence(), 0, GL32.GL_TIMEOUT_IGNORED);
                    gl.memoryBarrier(GL42.GL_ALL_BARRIER_BITS);
                    queued = true;
                }
            } catch (RuntimeException | LinkageError failure) {
                ImmersivePortals.LOG.debug("Falling back to a full Voxy resource wait", failure);
            }
            if (!queued && status != GL32.GL_ALREADY_SIGNALED && status != GL32.GL_CONDITION_SATISFIED) gl.finish();
            return true;
        } finally {
            try {
                gl.deleteSync(completion.fence());
            } catch (RuntimeException | LinkageError failure) {
                ImmersivePortals.LOG.warn("Unable to delete the Voxy resource fence", failure);
            }
            if (Boolean.getBoolean("ipclassic.debugTransfer")) ImmersivePortals.LOG.info(
                "Roxy resource fence overlapMicros={} waitMicros={} status={} gpuWait={}",
                (started - completion.submitted()) / 1_000,
                (System.nanoTime() - started) / 1_000,
                status,
                queued);
        }
    }

    protected static Runnable retiredModelIds() {
        return owner == Thread.currentThread() ? modelIds : null;
    }

    /*
     * The retiring database thread can clear the mapping after both model workers stop. The first claimant finishes it.
     */
    public static int[] acquireModelIds(int length, Class<?> factory) {
        var stored = modelIds;
        if (stored == null || geometryOwner != null
            || stored.loader != factory.getClassLoader()
            || stored.values.length != length
            || !reusing()) {
            var fresh = new int[length];
            Arrays.fill(fresh, -1);
            return fresh;
        }
        modelIds = null;
        stored.run();
        if (Boolean.getBoolean("ipclassic.debugTransfer"))
            ImmersivePortals.LOG.info("Roxy model mapping reused entries={}", length);
        return stored.values;
    }

    /**
     * Only a matching renderer can reuse the complete GPU-only pool without waiting on the client thread.
     */
    public static void beforeAllocate(Class<?> renderer, MethodHandle finish) throws Throwable {
        if (geometryOwner != null && geometryOwner != renderer.getClassLoader()) finish();
        boolean reuse = geometryOwner != null && reusing();
        boolean complete = reuse && PortalConfig.fastTerrainShutdown
            && returned != null
            && returned.complete()
            && RoxyViewportPool.complete();
        awaitRelease(complete);
        RoxyComputeStages.begin(renderer);
        if (reuse && geometryOwner != null) {
            geometryOwner = null;
            if (complete) return;
        }
        finish.invokeExact();
        finish.invokeExact();
    }

    public static void release(MethodHandle nativeClear) throws Throwable {
        if (geometryOwner != null && returned != null && returned.complete() && stage()) {
            cleanup = nativeClear;
            return;
        }
        try {
            if (awaitRelease(false)) nativeClear.invokeExact();
        } finally {
            if (owner == Thread.currentThread()) finish();
        }
    }

    public static boolean ownsBuffers() {
        return cleanup != null && owner == Thread.currentThread();
    }

    public static boolean reusing() {
        if (!ownsBuffers() || !PortalConfig.reuseTerrainStorage || !PortalHandoff.changingDimension()) return false;
        var network = connection.get();
        var client = Minecraft.getMinecraft();
        return network != null && network == client.getNetHandler()
            && client.theWorld != null
            && PortalHandoff.destinationPoint(client.theWorld.provider.dimensionId) != null;
    }

    /*
     * Only a confirmed arrival with both mesh layers can present the first frame before the native renderer starts.
     */
    public static boolean deferStart() {
        if (!reusing() || !PortalConfig.prepareDimensions
            || !PortalConfig.fastTerrainShutdown
            || !PortalConfig.seamlessTravel
            || geometryOwner == null
            || returned == null
            || !returned.complete()
            || !RoxyViewportPool.complete()
            || !returned.current()) return false;
        var client = Minecraft.getMinecraft();
        var world = client.theWorld;
        int dimension = world.provider.dimensionId;
        var face = PortalHandoff.terrainFace();
        if (face == null || !PortalHandoff.firstDimensionFrame(world)
            || PortalHandoff.awaitingPosition(dimension)
            || !PortalRenderer.canPresentArrival(face, dimension)) return false;
        /*
         * Minecraft's timer runs up to ten client ticks before the first render event.
         */
        var previous = deferred;
        if (previous != null && (!previous.matches(world, face) || previous.ticks() >= 10)) return false;
        deferred = new Deferred(world, face, previous == null ? 1 : previous.ticks() + 1);
        retainThroughTick = true;
        if (previous == null && Boolean.getBoolean("ipclassic.debugTransfer"))
            ImmersivePortals.LOG.info("Roxy presenting cached arrival before start dimension={}", dimension);
        return true;
    }

    public static boolean resumeStart() {
        var next = deferred;
        if (next == null) return false;
        var client = Minecraft.getMinecraft();
        if (!reusing() || !next.matches(client.theWorld, PortalHandoff.terrainFace())) {
            finish();
            return false;
        }
        if (PortalHandoff.firstDimensionFrame(next.world())) return false;
        deferred = null;
        return true;
    }

    protected static boolean presentingCache(WorldClient world) {
        var next = deferred;
        return next != null && next.matches(world, PortalHandoff.terrainFace()) && reusing();
    }

    public static void cancelStart() {
        if (deferred != null) finish();
    }

    public static void endTick() {
        if (retainThroughTick) retainThroughTick = false;
        else finish();
    }

    public static void beforeOpen(Object network) {
        deferred = null;
        retainThroughTick = false;
        if (owner != null && (cleanup == null || network != connection.get() || !reusing())) finish();
    }

    /**
     * Roxy has run its client tick. Free anything its new renderer did not consume, even if it failed to start.
     */
    public static void finish() {
        if (owner != null && owner != Thread.currentThread()) return;
        awaitRelease(false);
        RoxyComputeStages.finish(false);
        var clear = cleanup;
        if (owner == null) return;
        reset();
        try {
            if (clear != null) clear.invokeExact();
        } catch (Throwable failure) {
            ImmersivePortals.LOG.warn("Unable to clear Voxy's unused render resources", failure);
        } finally {
            try {
                RoxyViewportPool.finish();
            } finally {
                if (!PortalConfig.computeTerrainClear || !PortalConfig.reuseTerrainStorage) RoxyBufferClear.release();
            }
        }
    }

    private static void reset() {
        returnedAtlas = null;
        preparedAtlas = false;
        bakedModels = -1;
        committedBuffer = null;
        committedBytes = 0;
        deferred = null;
        retainThroughTick = false;
        cleanup = null;
        returned = null;
        geometryOwner = null;
        modelIds = null;
        connection.clear();
        owner = null;
    }
}
