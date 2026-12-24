package dev.immersiveportals.classic.compat.roxy;

import net.minecraft.client.Minecraft;

import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.compat.roxy.RoxyViewportPool.Buffer;
import dev.immersiveportals.classic.config.PortalConfig;

public class RoxyBufferClear {

    private static final int SLOT = 31;
    private static final int STORAGE = GL43.GL_SHADER_STORAGE_BUFFER;
    private static final int BINDING = GL43.GL_SHADER_STORAGE_BUFFER_BINDING;
    private static final String SOURCE = """
        #version 450 core
        layout(local_size_x = 256) in;
        layout(std430, binding = 31) writeonly buffer Target { uint words[]; };
        void main() {
            uint index = gl_GlobalInvocationID.x;
            if (index < words.length()) words[index] = 0u;
        }
        """;
    private static boolean disabled;
    private static ClearProgram handoffProgram;
    private static boolean prepared;

    private record ClearProgram(Object backend, Object drawable, int id) {

        private boolean matches(Object currentBackend, Object currentDrawable) {
            return backend == currentBackend && drawable == currentDrawable;
        }
    }

    private RoxyBufferClear() {}

    public static void prepare() {
        if (prepared || disabled
            || !PortalConfig.computeTerrainClear
            || !PortalConfig.reuseTerrainStorage
            || !Mods.angelicaRenderer()
            || !Minecraft.getMinecraft()
                .func_152345_ab())
            return;
        try {
            prepareBackend();
        } catch (RuntimeException | LinkageError failure) {
            disabled = true;
            ImmersivePortals.LOG.warn("Keeping Voxy's native buffer clear after preparation failed", failure);
        }
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private static void prepareBackend() {
        var gl = BackendManager.RENDER_BACKEND;
        var drawable = Display.getDrawable();
        if (drawable == null || gl == null || RoxyResourceHandoff.currentBackend() != gl) return;
        prepared = true;
        if (handoffProgram != null || !supported(gl)) return;
        int program = compile(gl);
        if (program != 0) handoffProgram = new ClearProgram(gl, drawable, program);
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private static boolean supported(RenderBackend gl) {
        return !gl.isSDLGPU() && "NVIDIA Corporation".equals(gl.getString(GL11.GL_VENDOR))
            && gl.getInteger(GL30.GL_MAJOR_VERSION) == 4
            && gl.getInteger(GL30.GL_MINOR_VERSION) >= 5
            && gl.getInteger(GL43.GL_MAX_SHADER_STORAGE_BUFFER_BINDINGS) > SLOT;
    }

    public static boolean initialize(int id, long bytes, int flags, long data) {
        if (id == 0 || flags != 0
            || data != 0
            || bytes < 4L << 20
            || bytes > 32L << 20
            || (bytes & 3) != 0
            || disabled
            || !PortalConfig.computeTerrainClear
            || !PortalHandoff.changingDimension()
            || !Mods.angelicaRenderer()) return false;
        return initializeBackend(id, (int) bytes, null);
    }

    protected static boolean prepareBuffers(Buffer[] buffers) {
        if (handoffProgram == null || disabled || !PortalConfig.computeTerrainClear || !Mods.angelicaRenderer())
            return false;
        for (var entry : buffers) {
            long bytes = entry.bytes();
            if (entry.id() <= 0 || bytes <= 0 || bytes > 32L << 20 || (bytes & 3) != 0) return false;
        }
        return initializeBackend(0, 0, buffers);
    }

    /*
     * The retiring renderer owns these immutable buffers. Its named clears avoid a synchronous binding query.
     */
    private static boolean clearNamed(Buffer[] buffers) {
        try {
            for (var entry : buffers) {
                if (entry.zero() == null || entry.zero()
                    .invoke(entry.value()) != entry.value()) return false;
            }
            return true;
        } catch (Throwable failure) {
            ImmersivePortals.LOG.debug("Voxy buffer batch will use the compute program", failure);
            return false;
        }
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private static boolean initializeBackend(int id, int bytes, Buffer[] buffers) {
        try {
            if (!Minecraft.getMinecraft()
                .func_152345_ab()) return false;
            var gl = BackendManager.RENDER_BACKEND;
            if (gl == null || RoxyResourceHandoff.currentBackend() != gl) return false;
            var drawable = Display.getDrawable();
            if (handoffProgram != null && !handoffProgram.matches(gl, drawable)) {
                /*
                 * The new context may have reassigned the old program name.
                 */
                handoffProgram = null;
                prepared = false;
            }
            if (buffers != null && handoffProgram != null && clearNamed(buffers)) return true;
            if (handoffProgram == null && (buffers != null || !supported(gl))
                || gl.getIntegerIndexed(BINDING, SLOT) != 0
                || gl.getInteger(GL40.GL_TRANSFORM_FEEDBACK_BUFFER_ACTIVE) != 0) return false;
            return clear(gl, drawable, id, bytes, buffers);
        } catch (RuntimeException | LinkageError failure) {
            disabled = true;
            ImmersivePortals.LOG
                .warn("Keeping Voxy's native buffer clear after compute initialization failed", failure);
            return false;
        }
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private static boolean clear(RenderBackend gl, Object drawable, int id, int bytes, Buffer[] buffers) {
        // Use the raw backend just as Roxy does. Leave Angelica's cached bindings unchanged.
        int previous = gl.getInteger(GL20.GL_CURRENT_PROGRAM);
        if (previous != 0 && gl.getProgrami(previous, GL20.GL_DELETE_STATUS) != 0) return false;
        int buffer = gl.getInteger(BINDING);
        boolean reuse = buffers != null || drawable != null && RoxyResourceHandoff.reusing();
        int program = reuse && handoffProgram != null ? handoffProgram.id() : 0;
        if (program == 0) {
            program = compile(gl);
            if (program == 0) return false;
            if (reuse) {
                handoffProgram = new ClearProgram(gl, drawable, program);
                prepared = true;
            }
        }
        try {
            gl.useProgram(program);
            if (gl.getInteger(GL20.GL_CURRENT_PROGRAM) != program) return false;
            if (buffers == null) return dispatch(gl, id, bytes);
            for (var entry : buffers) {
                if (!dispatch(gl, entry.id(), (int) entry.bytes())) return false;
            }
            return true;
        } finally {
            try {
                try {
                    gl.memoryBarrier(GL42.GL_ALL_BARRIER_BITS);
                } finally {
                    gl.useProgram(previous);
                    gl.bindBufferBase(STORAGE, SLOT, 0);
                    gl.bindBuffer(STORAGE, buffer);
                }
            } finally {
                if (!reuse) gl.deleteProgram(program);
            }
        }
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private static boolean dispatch(RenderBackend gl, int id, int bytes) {
        gl.bindBufferBase(STORAGE, SLOT, id);
        if (gl.getIntegerIndexed(BINDING, SLOT) != id || gl.getBufferParameteri(STORAGE, GL15.GL_BUFFER_SIZE) != bytes)
            return false;
        gl.dispatchCompute((bytes + 1023) / 1024, 1, 1);
        return true;
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private static int compile(RenderBackend gl) {
        int shader = gl.createShader(GL43.GL_COMPUTE_SHADER);
        if (shader == 0) return 0;
        int program = 0;
        boolean ready = false;
        try {
            gl.shaderSource(shader, SOURCE);
            gl.compileShader(shader);
            if (gl.getShaderi(shader, GL20.GL_COMPILE_STATUS) == 0)
                throw new IllegalStateException(gl.getShaderInfoLog(shader));
            program = gl.createProgram();
            if (program == 0) return 0;
            gl.attachShader(program, shader);
            gl.linkProgram(program);
            if (gl.getProgrami(program, GL20.GL_LINK_STATUS) == 0)
                throw new IllegalStateException(gl.getProgramInfoLog(program));
            gl.detachShader(program, shader);
            ready = true;
            return program;
        } finally {
            if (!ready && program != 0) gl.deleteProgram(program);
            gl.deleteShader(shader);
        }
    }

    public static void release() {
        prepared = false;
        var program = handoffProgram;
        if (program == null) return;
        handoffProgram = null;
        if (Mods.angelicaRenderer()) releaseProgram(program);
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private static void releaseProgram(ClearProgram program) {
        try {
            var gl = BackendManager.RENDER_BACKEND;
            if (program.matches(gl, Display.getDrawable()) && RoxyResourceHandoff.currentBackend() == gl)
                gl.deleteProgram(program.id());
        } catch (RuntimeException | LinkageError failure) {
            disabled = true;
            ImmersivePortals.LOG.warn("Unable to release the terrain initialization program", failure);
        }
    }
}
