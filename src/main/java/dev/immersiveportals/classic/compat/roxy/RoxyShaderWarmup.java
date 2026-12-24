package dev.immersiveportals.classic.compat.roxy;

import java.lang.invoke.MethodHandle;
import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Objects;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Function;

import net.coderbot.iris.shaderpack.include.AbsolutePackPath;
import net.minecraft.client.Minecraft;

import org.lwjgl.BufferUtils;
import org.lwjgl.LWJGLException;
import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL41;
import org.lwjgl.opengl.SharedDrawable;

import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.config.PortalConfig;

public class RoxyShaderWarmup {

    private static final boolean TRACE = Boolean.getBoolean("ipclassic.debugTransfer");
    private static final int MAX_THREADS = 0x91B0;
    private static final int COMPLETION_STATUS = 0x91B1;
    private static final int SOURCE_LIMIT = 1024 * 1024;
    private static final int BINARY_LIMIT = 2 * 1024 * 1024;
    /*
     * A live destination pipeline owns its prepared programs even if the player pauses before entering.
     */
    private static final WeakHashMap<Object[], Transfer> PREPARED = new WeakHashMap<>();
    private static Session active;
    private static volatile Worker worker;
    private static volatile boolean disabled;

    private RoxyShaderWarmup() {}

    private record Patch(String layout, String jitter, String opaque, String translucent) {

        private boolean compatible(Patch other) {
            return other != null && layout.equals(other.layout) && Objects.equals(jitter, other.jitter);
        }
    }

    private record Program(String vertex, String fragment, boolean vertexFirst) {

        private Program replace(String original, String replacement) {
            if (original == null || original.isBlank()
                || replacement == null
                || replacement.isBlank()
                || !fragment.endsWith(original)) return null;
            if (original.equals(replacement)) return this;
            int prefix = fragment.length() - original.length();
            if (prefix == 0 || replacement.length() > SOURCE_LIMIT - prefix) return null;
            return new Program(vertex, fragment.substring(0, prefix) + replacement, vertexFirst);
        }
    }

    private static class Session {

        private final Thread owner = Thread.currentThread();
        private final Object[] sources;
        private final MethodHandle lookup;
        private final Program[] programs = new Program[2];
        private final WeakHashMap<Object[], Integer> attempted = new WeakHashMap<>();
        private Transfer transfer;
        private int consumed;
        private String vertex;
        private String fragment;
        private int stages;
        private boolean vertexFirst;
        private boolean prepared;
        private boolean restored;
        private long started;

        private Session(Object[] sources, MethodHandle lookup) {
            this.sources = sources;
            this.lookup = lookup;
            /*
             * Retain successful binaries for the reverse trip but forget failed predictions.
             */
            transfer = PREPARED.get(sources);
            if (transfer != null && (!transfer.current(owner) || transfer.job().result == null)) {
                PREPARED.remove(sources);
                transfer = null;
            }
        }

        private boolean complete() {
            return stages == 2 && vertex != null && fragment != null;
        }

        private int pass() {
            return fragment.contains("#define TRANSLUCENT \n") ? 1 : 0;
        }
    }

    private record Binary(Program source, int format, ByteBuffer bytes) {}

    private record Transfer(Thread owner, Worker origin, WeakReference<Object> network, int dimension,
        Compilation job) {

        private boolean current(Thread caller) {
            if (owner != caller || origin != worker || job.cancelled || !origin.ready || origin.closing) return false;
            var connection = network.get();
            return connection != null && Minecraft.getMinecraft()
                .getNetHandler() == connection && origin.currentDisplay();
        }

        private boolean matches(Session session) {
            if (!current(session.owner)) return false;
            var client = Minecraft.getMinecraft();
            return client.theWorld != null && client.theWorld.provider.dimensionId == dimension
                && PortalHandoff.changingDimension()
                && PortalHandoff.destinationPoint(dimension) != null;
        }

        private boolean exact(Program opaque, Program translucent) {
            var binaries = job.result;
            return binaries != null && exact(binaries[0], opaque) && exact(binaries[1], translucent);
        }

        private static boolean exact(Binary binary, Program program) {
            return binary == null ? program == null
                : binary.source()
                    .equals(program);
        }
    }

    private static class Worker implements Runnable {

        private final Thread thread = new Thread(this, "IPC terrain shaders");
        private final AtomicReference<Compilation> current = new AtomicReference<>();
        private final Object backend;
        private final Object drawable;
        private volatile boolean closing;
        private volatile boolean ready;

        private Worker(Object backend, Object drawable) {
            this.backend = backend;
            this.drawable = drawable;
            thread.setDaemon(true);
        }

        private boolean currentDisplay() {
            try {
                return drawable == Display.getDrawable() && Display.isCurrent();
            } catch (Exception | LinkageError unavailable) {
                return false;
            }
        }

        private boolean offer(Compilation job) {
            if (!ready || closing || !current.compareAndSet(null, job)) return false;
            LockSupport.unpark(thread);
            return true;
        }

        private void close() {
            closing = true;
            var job = current.get();
            if (job != null) job.cancelled = true;
            LockSupport.unpark(thread);
        }

        @Override
        public void run() {
            try {
                serve();
            } catch (Exception | LinkageError failure) {
                if (!closing && worker == this) {
                    disabled = true;
                    ImmersivePortals.LOG.warn("Keeping native terrain shaders after shared context failure", failure);
                }
            } finally {
                ready = false;
                current.set(null);
                if (TRACE) ImmersivePortals.LOG.info("Roxy shader worker stopped");
            }
        }

        @Optional.Method(modid = Mods.Id.ANGELICA)
        private void serve() throws LWJGLException {
            var gl = (RenderBackend) backend;
            long started = System.nanoTime();
            var parent = Display.getDrawable();
            if (parent == null || parent != drawable) return;
            var shared = new SharedDrawable(parent);
            try {
                shared.makeCurrent();
                try {
                    if (!gl.hasContextOnThread() || !parallel(gl) || !gl.supportsProgramBinary())
                        throw new IllegalStateException("Unsupported shared terrain shader context");
                } finally {
                    shared.releaseContext();
                }
                ready = true;
                if (TRACE) ImmersivePortals.LOG
                    .info("Roxy shader worker ready contextMicros={}", (System.nanoTime() - started) / 1_000);
                while (!closing && !Thread.currentThread()
                    .isInterrupted()) {
                    var job = current.get();
                    if (job == null) {
                        LockSupport.park(this);
                        continue;
                    }
                    try {
                        if (!job.cancelled) {
                            shared.makeCurrent();
                            try {
                                job.compile(gl);
                            } finally {
                                shared.releaseContext();
                            }
                            if (!job.cancelled && (job.binaries[0] != null || job.binaries[1] != null))
                                job.result = job.binaries;
                        }
                    } finally {
                        /*
                         * Only published binaries need their complete sources after compilation.
                         */
                        Arrays.fill(job.programs, null);
                        if (job.result == null) Arrays.fill(job.binaries, null);
                        current.set(null);
                    }
                }
            } finally {
                shared.destroy();
            }
        }
    }

    private static class Compilation {

        private final int dimension;
        private final Program[] programs;
        private final Binary[] binaries = new Binary[2];
        private volatile Binary[] result;
        private volatile boolean cancelled;
        private int pass;
        private long started;
        private long submitted;
        private long linked;
        private int vertex;
        private int fragment;
        private int program;
        private boolean complete;

        private Compilation(int dimension, Program[] programs) {
            this.dimension = dimension;
            this.programs = programs;
        }

        @Optional.Method(modid = Mods.Id.ANGELICA)
        private void compile(RenderBackend gl) {
            try {
                while (!cancelled && !Thread.currentThread()
                    .isInterrupted()) {
                    if (advance(gl)) return;
                    LockSupport.parkNanos(1_000_000L);
                }
            } finally {
                if (vertex != 0 || fragment != 0 || program != 0) {
                    report("cancelled");
                    release(gl);
                }
            }
        }

        @Optional.Method(modid = Mods.Id.ANGELICA)
        private boolean advance(RenderBackend gl) {
            if (vertex == 0) {
                while (pass < programs.length && programs[pass] == null) pass++;
                if (pass == programs.length) return true;
                var pair = programs[pass];
                started = System.nanoTime();
                vertex = gl.createShader(GL20.GL_VERTEX_SHADER);
                fragment = gl.createShader(GL20.GL_FRAGMENT_SHADER);
                if (vertex == 0 || fragment == 0) throw new IllegalStateException("Shader allocation failed");
                gl.shaderSource(vertex, pair.vertex());
                gl.shaderSource(fragment, pair.fragment());
                gl.compileShader(vertex);
                gl.compileShader(fragment);
                submitted = System.nanoTime() - started;
            } else if (System.nanoTime() - started > 5_000_000_000L) {
                report("timeout");
                release(gl);
                return true;
            } else if (program == 0) {
                if (gl.getShaderi(vertex, COMPLETION_STATUS) == 0 || gl.getShaderi(fragment, COMPLETION_STATUS) == 0)
                    return false;
                if (gl.getShaderi(vertex, GL20.GL_COMPILE_STATUS) == 0
                    || gl.getShaderi(fragment, GL20.GL_COMPILE_STATUS) == 0) {
                    report("compile-failed");
                    release(gl);
                    return true;
                }
                long start = System.nanoTime();
                program = gl.createProgram();
                if (program == 0) throw new IllegalStateException("Program allocation failed");
                gl.programParameteri(program, GL41.GL_PROGRAM_BINARY_RETRIEVABLE_HINT, GL11.GL_TRUE);
                boolean vertexFirst = programs[pass].vertexFirst();
                gl.attachShader(program, vertexFirst ? vertex : fragment);
                gl.attachShader(program, vertexFirst ? fragment : vertex);
                gl.linkProgram(program);
                linked = System.nanoTime() - start;
            } else if (complete) {
                long start = TRACE ? System.nanoTime() : 0;
                var binary = capture(gl);
                binaries[pass] = binary;
                if (TRACE) ImmersivePortals.LOG.info(
                    "Roxy shader binary dimension={} pass={} bytes={} readMicros={}",
                    dimension,
                    pass,
                    binary == null ? 0
                        : binary.bytes()
                            .remaining(),
                    (System.nanoTime() - start) / 1_000);
                report(binary != null ? "ready" : "unavailable");
                release(gl);
                return ++pass == programs.length;
            } else if (gl.getProgrami(program, COMPLETION_STATUS) != 0) {
                if (gl.getProgrami(program, GL20.GL_LINK_STATUS) == 0) {
                    report("link-failed");
                    release(gl);
                    return true;
                }
                complete = true;
            }
            return false;
        }

        @Optional.Method(modid = Mods.Id.ANGELICA)
        private Binary capture(RenderBackend gl) {
            var pair = programs[pass];
            int length = gl.getProgrami(program, GL41.GL_PROGRAM_BINARY_LENGTH);
            if (length <= 0 || length > BINARY_LIMIT
                || !matches(gl, vertex, pair.vertex())
                || !matches(gl, fragment, pair.fragment())) return null;
            var bytes = BufferUtils.createByteBuffer(length);
            var written = BufferUtils.createIntBuffer(1);
            var format = BufferUtils.createIntBuffer(1);
            gl.getProgramBinary(program, written, format, bytes);
            if (written.get(0) <= 0 || written.get(0) > length || format.get(0) == 0) return null;
            bytes.limit(written.get(0));
            return new Binary(pair, format.get(0), bytes.asReadOnlyBuffer());
        }

        @Optional.Method(modid = Mods.Id.ANGELICA)
        private static boolean matches(RenderBackend gl, int shader, String expected) {
            int length = gl.getShaderi(shader, GL20.GL_SHADER_SOURCE_LENGTH);
            return length > 1 && length <= 3 * SOURCE_LIMIT + 1
                && expected.indexOf('\0') < 0
                && expected.equals(gl.getShaderSource(shader, length));
        }

        private void report(String status) {
            if (TRACE) ImmersivePortals.LOG.info(
                "Roxy shader preparation dimension={} pass={} result={} submitMicros={} linkMicros={} elapsedMicros={}",
                dimension,
                pass,
                status,
                submitted / 1_000,
                linked / 1_000,
                (System.nanoTime() - started) / 1_000);
        }

        @Optional.Method(modid = Mods.Id.ANGELICA)
        private void release(RenderBackend gl) {
            int linkedProgram = program, vs = vertex, fs = fragment;
            program = vertex = fragment = 0;
            submitted = linked = 0;
            complete = false;
            try {
                if (linkedProgram != 0) gl.deleteProgram(linkedProgram);
            } finally {
                try {
                    if (vs != 0) gl.deleteShader(vs);
                } finally {
                    if (fs != 0) gl.deleteShader(fs);
                }
            }
        }
    }

    private static boolean enabled() {
        return !disabled && PortalConfig.seamlessTravel
            && PortalConfig.prepareDimensions
            && PortalConfig.prepareTerrainShaders
            && Mods.Lwjgl3ify.isVersion("3.1.0")
            && PortalConfig.reuseDimensionShaders
            && PortalConfig.dimensionShaders
            && PortalConfig.shaderPortals
            && Mods.angelicaRenderer()
            && Mods.roxyTerrain();
    }

    public static void start() {
        if (worker != null || !enabled()
            || PortalHandoff.changingDimension()
            || !Minecraft.getMinecraft()
                .func_152345_ab())
            return;
        try {
            startWorker();
        } catch (RuntimeException | LinkageError failure) {
            disable(failure);
        }
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private static void startWorker() {
        var gl = BackendManager.RENDER_BACKEND;
        var drawable = Display.getDrawable();
        if (gl == null || drawable == null || !gl.hasContextOnThread() || !parallel(gl) || !gl.supportsProgramBinary())
            return;
        worker = new Worker(gl, drawable);
        worker.thread.start();
    }

    public static void primary(Object[] sources, MethodHandle lookup) {
        if (worker == null || !Minecraft.getMinecraft()
            .func_152345_ab()) return;
        stop(false);
        if (sources == null || sources.length != 3 || sources[0] == null || !enabled()) return;
        active = new Session(sources, lookup);
    }

    public static void begin() {
        var session = active;
        if (session == null || session.owner != Thread.currentThread()) return;
        session.vertex = session.fragment = null;
        session.stages = 0;
        session.prepared = session.restored = false;
        if (TRACE) session.started = System.nanoTime();
    }

    public static void source(Object stage, String text) {
        var session = active;
        if (session == null || session.owner != Thread.currentThread()) return;
        session.stages++;
        if (!(stage instanceof Enum<?>type) || text == null
            || text.length() > SOURCE_LIMIT
            || !text.contains("#define PATCHED_SHADER \n")) return;
        switch (type.name()) {
            case "VERTEX" -> {
                session.vertex = text;
                session.vertexFirst = session.stages == 1;
            }
            case "FRAGMENT" -> session.fragment = text;
        }
    }

    public static void link(int program, MethodHandle original) throws Throwable {
        var session = active;
        var candidate = session == null ? null : session.transfer;
        if (candidate != null && session.owner == Thread.currentThread()
            && session.complete()
            && candidate.matches(session)
            && enabled()) {
            int pass = session.pass();
            var binaries = candidate.job().result;
            var binary = binaries == null ? null : binaries[pass];
            if (binary != null && (session.consumed & (1 << pass)) == 0) {
                if (binary.source()
                    .equals(new Program(session.vertex, session.fragment, session.vertexFirst))) {
                    session.consumed |= 1 << pass;
                    session.prepared = true;
                    try {
                        session.restored = restore(candidate, program, binary);
                        if (session.restored) return;
                    } catch (RuntimeException | LinkageError failure) {
                        disable(failure);
                    }
                }
                /*
                 * The other pass can still be valid for this renderer. A later visit may prepare a fresh pair.
                 */
                PREPARED.remove(session.sources, candidate);
            }
        }
        original.invokeExact(program);
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private static boolean restore(Transfer candidate, int program, Binary binary) {
        var gl = BackendManager.RENDER_BACKEND;
        if (candidate.origin().backend != gl || !gl.hasContextOnThread()
            || !gl.isProgram(program)
            || gl.getProgrami(program, GL20.GL_ATTACHED_SHADERS) != 2) return false;
        gl.programBinary(
            program,
            binary.format(),
            binary.bytes()
                .duplicate());
        return gl.getProgrami(program, GL20.GL_LINK_STATUS) == GL11.GL_TRUE;
    }

    public static void linked() {
        var session = active;
        if (session == null || session.owner != Thread.currentThread() || !session.complete()) return;
        int pass = session.pass();
        session.programs[pass] = new Program(session.vertex, session.fragment, session.vertexFirst);
        if (TRACE) ImmersivePortals.LOG.info(
            "Roxy native shader pass={} prepared={} compileMicros={} binary={}",
            pass,
            session.prepared,
            (System.nanoTime() - session.started) / 1_000,
            session.restored);
        if (pass == 1) session.transfer = null;
    }

    public static void prepare(int dimension, Object pipeline) {
        var session = active;
        if (session == null || session.owner != Thread.currentThread()
            || worker == null
            || !worker.ready
            || worker.current.get() != null
            || session.programs[0] == null
            || pipeline == null
            || !enabled()) return;
        try {
            var target = (Object[]) session.lookup.invokeExact(pipeline);
            if (target == null || target.length != 3 || session.sources[0] != target[0]) return;
            var world = Minecraft.getMinecraft().theWorld;
            if (world == null || world.provider.dimensionId == dimension) return;
            var previous = session.attempted.get(target);
            if (previous != null && previous == dimension) return;
            session.attempted.put(target, dimension);
            submit(session, target, dimension);
        } catch (Throwable failure) {
            if (failure instanceof Error error && !(failure instanceof LinkageError)) throw error;
            disable(failure);
        }
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private static void submit(Session session, Object[] target, int dimension) {
        var gl = BackendManager.RENDER_BACKEND;
        var network = Minecraft.getMinecraft()
            .getNetHandler();
        if (network == null || worker.backend != gl || !worker.currentDisplay() || !gl.hasContextOnThread()) return;
        var previous = PREPARED.get(target);
        if (previous != null && (!previous.current(session.owner) || previous.job().result == null)) {
            PREPARED.remove(target);
            previous = null;
        }
        if (previous != null && previous.dimension() == dimension) return;
        var current = patch(session.sources);
        var next = patch(target);
        if (current == null || !current.compatible(next)) return;
        var opaque = session.programs[0].replace(current.opaque(), next.opaque());
        var translucent = session.programs[1] == null ? null
            : session.programs[1].replace(current.translucent(), next.translucent());
        if (opaque == null && translucent == null) return;
        /*
         * Dimensions can share a ProgramSet. Verify the destination sources before each reuse.
         */
        if (previous != null && previous.exact(opaque, translucent)) {
            PREPARED.put(target, new Transfer(session.owner, worker, previous.network(), dimension, previous.job()));
            return;
        }
        var job = new Compilation(dimension, new Program[] { opaque, translucent });
        if (!worker.offer(job)) return;
        PREPARED.put(target, new Transfer(session.owner, worker, new WeakReference<>(network), dimension, job));
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    protected static boolean parallel(RenderBackend gl) {
        if (gl.isSDLGPU() || !"NVIDIA Corporation".equals(gl.getString(GL11.GL_VENDOR))
            || gl.getInteger(GL30.GL_MAJOR_VERSION) != 4
            || gl.getInteger(GL30.GL_MINOR_VERSION) < 5) return false;
        int count = gl.getInteger(GL30.GL_NUM_EXTENSIONS);
        for (int i = 0; i < count; i++) {
            var name = gl.getStringi(GL11.GL_EXTENSIONS, i);
            if ("GL_KHR_parallel_shader_compile".equals(name) || "GL_ARB_parallel_shader_compile".equals(name))
                return gl.getInteger(MAX_THREADS) != 0;
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    @Optional.Method(modid = Mods.Id.ANGELICA)
    private static Patch patch(Object[] sources) {
        if (!(sources[1] instanceof AbsolutePackPath folder) || !(sources[2] instanceof Function<?, ?>function))
            return null;
        var provider = (Function<AbsolutePackPath, String>) function;
        var layout = provider.apply(folder.resolve("voxy.json"));
        if (layout == null || layout.isBlank()) return null;
        var jitter = provider.apply(folder.resolve("voxy_taa.glsl"));
        var opaque = provider.apply(folder.resolve("voxy_opaque.glsl"));
        var translucent = provider.apply(folder.resolve("voxy_translucent.glsl"));
        return new Patch(layout, jitter, opaque, RoxyTerrainHooks.endReflection(translucent));
    }

    public static void tick() {
        if (worker == null) return;
        if (disabled || !sameContext()) shutdown();
        else if ((active != null || !PREPARED.isEmpty()) && !enabled()) stop(true);
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private static boolean sameContext() {
        return worker.backend == BackendManager.RENDER_BACKEND && worker.drawable == Display.getDrawable();
    }

    private static void disable(Throwable failure) {
        disabled = true;
        shutdown();
        ImmersivePortals.LOG.warn("Keeping native terrain shader compilation after preparation failed", failure);
    }

    public static void stop(boolean reset) {
        if (active != null && active.owner != Thread.currentThread()) return;
        active = null;
        if (reset) PREPARED.clear();
        var job = worker == null ? null : worker.current.get();
        if (job != null && (reset || job.result == null)) job.cancelled = true;
    }

    public static void shutdown() {
        stop(true);
        var running = worker;
        worker = null;
        if (running != null) running.close();
    }
}
