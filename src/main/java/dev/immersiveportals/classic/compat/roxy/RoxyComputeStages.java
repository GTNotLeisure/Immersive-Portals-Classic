package dev.immersiveportals.classic.compat.roxy;

import java.lang.invoke.MethodHandle;
import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;

import net.minecraft.client.Minecraft;

import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.GL20;

import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.travel.TravelMessage;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;

public class RoxyComputeStages {

    private static final boolean TRACE = Boolean.getBoolean("ipclassic.debugTransfer");
    private static final int LIMIT = 32;
    private static final int SOURCE_LIMIT = 128 * 1024;
    private static final int COMPLETION_STATUS = 0x91B1;
    private static final long CHAIN_BUDGET = 200_000L;
    private static RoxyComputeStages current;
    private static RoxyComputeStages retired;

    private final Thread owner = Thread.currentThread();
    private final Class<?> type;
    private final Object drawable;
    private final Object backend;
    private final WeakReference<Object> network;
    private final int dimension;
    private final Map<Enum<?>, Map<String, Stage>> stages = new IdentityHashMap<>();
    private final Int2ObjectOpenHashMap<Stage> compiled = new Int2ObjectOpenHashMap<>(LIMIT);
    private final ArrayDeque<Program> pending = new ArrayDeque<>(LIMIT);
    private final Map<Program, LinkedProgram> linked = new HashMap<>(LIMIT);
    private final ArrayDeque<LinkedProgram> checking = new ArrayDeque<>(LIMIT);
    private Object deferredBuilder;
    private WeakReference<Object> renderer;
    private int destination;
    private int reused;
    private int readyPrograms;
    private int skippedPrograms;
    private int skippedAttachments;
    private boolean approaching;
    private boolean chained;
    private boolean parallel;

    private record Program(Stage first, Stage second) {

        @Override
        public int hashCode() {
            return 31 * first.id() + (second == null ? 0 : second.id());
        }
    }

    private static class LinkedProgram {

        private final int id;
        private boolean ready;

        private LinkedProgram(int id) {
            this.id = id;
        }

        @Optional.Method(modid = Mods.Id.ANGELICA)
        private boolean poll(RenderBackend gl) {
            if (gl.getProgrami(id, COMPLETION_STATUS) == 0) return false;
            ready = gl.getProgrami(id, GL20.GL_LINK_STATUS) != 0;
            return true;
        }
    }

    private record Stage(int id, MethodHandle delete) {

        private void free() {
            try {
                delete.invokeExact(id);
            } catch (Throwable failure) {
                ImmersivePortals.LOG.warn("Unable to delete a detached Voxy shader", failure);
            }
        }
    }

    private RoxyComputeStages(Class<?> type, Object drawable, Object backend, Object network, int dimension) {
        this.type = type;
        this.drawable = drawable;
        this.backend = backend;
        this.network = new WeakReference<>(network);
        this.dimension = dimension;
    }

    private static boolean enabled() {
        return PortalConfig.seamlessTravel && PortalConfig.reuseTerrainStorage;
    }

    public static void begin(Class<?> type) {
        var client = Minecraft.getMinecraft();
        if (client == null || !client.func_152345_ab()) return;
        if (current != null) {
            current.clear();
            current = null;
        }
        if (!enabled() || client.theWorld == null || client.getNetHandler() == null || !Mods.angelicaRenderer()) return;
        try {
            var backend = RoxyResourceHandoff.currentBackend();
            if (backend == null) return;
            var drawable = Display.getDrawable();
            if (drawable != null) current = new RoxyComputeStages(
                type,
                drawable,
                backend,
                client.getNetHandler(),
                client.theWorld.provider.dimensionId);
        } catch (RuntimeException | LinkageError failure) {
            ImmersivePortals.LOG.debug("Keeping native Voxy compute shader lifetime", failure);
        }
    }

    public static void constructed(Object renderer) {
        var building = current;
        if (building == null || building.owner != Thread.currentThread()
            || building.type != renderer.getClass()
            || building.renderer != null) return;
        building.deferredBuilder = null;
        building.renderer = new WeakReference<>(renderer);
        if (TRACE) ImmersivePortals.LOG.info(
            "Roxy compute shaders dimension={} retained={} reused={} prelinked={} skippedPrograms={} skippedAttachments={}",
            building.dimension,
            building.compiled.size(),
            building.reused,
            building.readyPrograms,
            building.skippedPrograms,
            building.skippedAttachments);
    }

    public static void retire(Object renderer, boolean transfer) {
        var active = current;
        if (active == null || active.owner != Thread.currentThread()
            || active.renderer == null
            || active.renderer.get() != renderer) return;
        current = null;
        if (transfer && retired == null
            && !active.stages.isEmpty()
            && active.network.get() instanceof TravelMessage.Receiver receiver
            && receiver == Minecraft.getMinecraft()
                .getNetHandler()) {
            var message = receiver.ipclassic$portalRespawn();
            if (message != null && message.source() == active.dimension && message.destination() != active.dimension) {
                active.destination = message.destination();
                retired = active;
                return;
            }
        }
        active.clear();
    }

    public static int compile(Object type, String source, MethodHandle original, MethodHandle delete) throws Throwable {
        var building = current;
        if (building == null || building.owner != Thread.currentThread()
            || building.renderer != null
            || !(type instanceof Enum<?>stage)
            || stage.getDeclaringClass()
                .getClassLoader() != building.type.getClassLoader()
            || source == null
            || source.length() > SOURCE_LIMIT
            || source.contains("#define PATCHED_SHADER ")
            || !enabled()) return (int) original.invoke(type, source);
        var sources = building.stages.computeIfAbsent(stage, ignored -> new HashMap<>());
        var existing = sources.get(source);
        if (existing != null) return existing.id();
        if (building.compiled.size() >= LIMIT) return (int) original.invoke(type, source);
        var cached = building.take(stage, source);
        if (cached == null) {
            int id = (int) original.invoke(type, source);
            if (id == 0) return 0;
            cached = new Stage(id, delete);
        } else building.reused++;
        sources.put(source, cached);
        building.compiled.put(cached.id(), cached);
        return cached.id();
    }

    private RoxyComputeStages previous() {
        var previous = retired;
        return previous != null && previous.owner == owner
            && previous.type == type
            && previous.drawable == drawable
            && previous.backend == backend
            && previous.destination == dimension
            && previous.network.get() == network.get()
            && RoxyResourceHandoff.reusing() ? previous : null;
    }

    private Stage take(Enum<?> type, String source) {
        var previous = previous();
        if (previous == null) return null;
        var sources = previous.stages.get(type);
        if (sources == null) return null;
        var stage = sources.remove(source);
        if (stage == null) return null;
        /*
         * The builder already verified compilation. Detached shaders stay private to this owner and GL context.
         */
        previous.compiled.remove(stage.id());
        try {
            return GL20.glIsShader(stage.id()) ? stage : null;
        } catch (RuntimeException | LinkageError failure) {
            ImmersivePortals.LOG.debug("Falling back to native Voxy compute compilation", failure);
            stage.free();
            return null;
        }
    }

    public static void approach(boolean nearby) {
        var active = current;
        if (active == null) return;
        active.approaching = nearby;
        if (!nearby) active.chained = false;
    }

    public static void approachNext() {
        var active = current;
        if (active == null) return;
        active.approaching = active.chained = true;
    }

    /*
     * Link a fresh program off the transfer path. Its uniforms and resource bindings have never been changed.
     */
    public static void prepareFrame() {
        var active = current;
        if (active == null || !active.approaching
            || active.pending.isEmpty() && active.checking.isEmpty()
            || active.renderer == null
            || !PortalConfig.prepareDimensions
            || !PortalConfig.prepareTerrainShaders
            || active.owner != Thread.currentThread()
            || !enabled()) return;
        try {
            var client = Minecraft.getMinecraft();
            if (active.renderer.get() == null || client.theWorld == null
                || client.theWorld.provider.dimensionId != active.dimension
                || client.getNetHandler() == null
                || active.network.get() != client.getNetHandler()
                || active.drawable != Display.getDrawable()
                || !active.preparePrograms()) active.stopPreparing();
        } catch (RuntimeException | LinkageError failure) {
            active.stopPreparing();
            ImmersivePortals.LOG.debug("Keeping Voxy program linking on demand", failure);
        }
    }

    private void stopPreparing() {
        pending.clear();
        checking.clear();
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private boolean preparePrograms() {
        long deadline = chained ? System.nanoTime() + CHAIN_BUDGET : 0;
        var gl = BackendManager.RENDER_BACKEND;
        if (RoxyResourceHandoff.currentBackend() != backend) return false;
        if (!parallel) {
            if (!RoxyShaderWarmup.parallel(gl)) return false;
            parallel = true;
        }
        /*
         * Poll only programs submitted in earlier frames. Unfinished links keep their place in the rotation.
         */
        int checks = checking.size();
        int count = chained ? 4 : 1;
        for (int i = 0; i < count; i++) {
            if (i < checks) {
                var previous = checking.remove();
                if (!previous.poll(gl)) checking.add(previous);
            }
            if (!pending.isEmpty() && !prepareNext(gl)) return false;
            if (!chained || pending.isEmpty() && i + 1 >= checks || System.nanoTime() >= deadline) break;
        }
        return true;
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private boolean prepareNext(RenderBackend gl) {
        var pair = pending.remove();
        if (linked.containsKey(pair)) return true;
        int program = gl.createProgram();
        if (program == 0) return false;
        boolean stored = false;
        try {
            gl.attachShader(
                program,
                pair.first()
                    .id());
            if (pair.second() != null) gl.attachShader(
                program,
                pair.second()
                    .id());
            gl.linkProgram(program);
            var candidate = new LinkedProgram(program);
            linked.put(pair, candidate);
            stored = true;
            checking.add(candidate);
            return true;
        } finally {
            if (!stored) gl.deleteProgram(program);
        }
    }

    /*
     * Defer program allocation only if the previous renderer left a prelinked program.
     */
    public static int createProgram(Object builder, MethodHandle create) throws Throwable {
        var building = current;
        if (building != null && building.owner == Thread.currentThread()
            && building.renderer == null
            && building.deferredBuilder == null
            && PortalConfig.prepareDimensions
            && PortalConfig.prepareTerrainShaders
            && enabled()
            && builder.getClass()
                .getClassLoader() == building.type.getClassLoader()) {
            var previous = building.previous();
            if (previous != null && previous.parallel && !previous.linked.isEmpty()) {
                building.deferredBuilder = builder;
                return 0;
            }
        }
        return (int) create.invokeExact();
    }

    private static boolean deferred(Object builder) {
        var building = current;
        return building != null && building.owner == Thread.currentThread() && building.deferredBuilder == builder;
    }

    public static void attachShader(int program, int shader, Object builder, MethodHandle attach) throws Throwable {
        /*
         * A real zero from the driver belongs to the original error path.
         */
        if (program != 0 || !deferred(builder)) attach.invokeExact(program, shader);
    }

    public static int finishProgram(int program, int[] shaders, Object builder, MethodHandle create,
        MethodHandle attach, MethodHandle original) throws Throwable {
        if (program != 0 || !deferred(builder)) return link(program, shaders, original);
        current.deferredBuilder = null;
        int prepared = preparedProgram(0, shaders);
        if (prepared != 0) return prepared;
        int fallback = (int) create.invokeExact();
        for (int shader : shaders) attach.invokeExact(fallback, shader);
        RoxyShaderWarmup.link(fallback, original);
        return fallback;
    }

    public static int link(int program, int[] shaders, MethodHandle original) throws Throwable {
        int prepared = program == 0 ? 0 : preparedProgram(program, shaders);
        if (prepared != 0) return prepared;
        RoxyShaderWarmup.link(program, original);
        return program;
    }

    private static int preparedProgram(int program, int[] shaders) {
        var building = current;
        if (building != null && building.owner == Thread.currentThread()
            && building.renderer == null
            && shaders.length > 0
            && shaders.length <= 2
            && building.pending.size() < LIMIT
            && PortalConfig.prepareDimensions
            && PortalConfig.prepareTerrainShaders
            && enabled()) {
            var first = building.compiled.get(shaders[0]);
            var second = shaders.length == 1 ? null : building.compiled.get(shaders[1]);
            if (first != null && (shaders.length == 1 || second != null)) {
                var pair = new Program(first, second);
                building.pending.add(pair);
                var previous = building.previous();
                if (previous != null && previous.parallel) {
                    var replacement = previous.claim(pair, program);
                    if (replacement != 0) {
                        /*
                         * The builder detaches the same shaders from either program.
                         */
                        building.readyPrograms++;
                        if (program == 0) {
                            building.skippedPrograms++;
                            building.skippedAttachments += shaders.length;
                        }
                        return replacement;
                    }
                }
            }
        }
        return 0;
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private int claim(Program pair, int original) {
        var candidate = linked.get(pair);
        if (candidate == null) return 0;
        try {
            var gl = BackendManager.RENDER_BACKEND;
            if (gl != backend || !gl.isProgram(candidate.id)) return 0;
            if (!candidate.ready) candidate.poll(gl);
            if (!candidate.ready) return 0;
            if (original != 0) gl.deleteProgram(original);
            linked.remove(pair);
            return candidate.id;
        } catch (RuntimeException | LinkageError failure) {
            ImmersivePortals.LOG.debug("Keeping native Voxy link after a prelink query failed", failure);
            return 0;
        }
    }

    /**
     * Only the builder's delete immediately after a native detach is intercepted. Failed compiles delete normally.
     */
    public static void detached(int shader, MethodHandle original) throws Throwable {
        var building = current;
        if (building != null && building.owner == Thread.currentThread()
            && building.renderer == null
            && building.compiled.containsKey(shader)) return;
        original.invokeExact(shader);
    }

    public static void finish(boolean disconnect) {
        if (retired != null && retired.owner == Thread.currentThread()) {
            retired.clear();
            retired = null;
        }
        if (current != null && current.owner == Thread.currentThread()
            && (disconnect || current.renderer == null || current.renderer.get() == null || !enabled())) {
            current.clear();
            current = null;
        }
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private void discardPrograms() {
        var gl = BackendManager.RENDER_BACKEND;
        for (var candidate : linked.values()) {
            try {
                gl.deleteProgram(candidate.id);
            } catch (RuntimeException | LinkageError failure) {
                ImmersivePortals.LOG.debug("Unable to release a prepared Voxy program", failure);
            }
        }
    }

    private void clear() {
        try {
            /*
             * A replacement context may already use the same names for unrelated objects.
             */
            if (Display.getDrawable() == drawable && RoxyResourceHandoff.currentBackend() == backend) {
                try {
                    discardPrograms();
                } finally {
                    compiled.values()
                        .forEach(Stage::free);
                }
            }
        } catch (RuntimeException | LinkageError failure) {
            ImmersivePortals.LOG.debug("Voxy compute shader context is no longer available", failure);
        } finally {
            deferredBuilder = null;
            stages.clear();
            compiled.clear();
            stopPreparing();
            linked.clear();
        }
    }
}
