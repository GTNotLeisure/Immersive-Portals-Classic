package dev.immersiveportals.classic.compat.roxy;

import java.lang.ref.WeakReference;
import java.util.IdentityHashMap;
import java.util.Map;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.shader.Framebuffer;

import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;

import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.client.render.PortalCompatibility;
import dev.immersiveportals.classic.compat.Mods;

public class RoxyPortalDepth {

    private record Depth(int width, int height, int id) {}

    // One entry per resident portal target. Equal sizes share storage until the last owner leaves.
    private static final Map<Framebuffer, Depth> TARGETS = new IdentityHashMap<>();
    private static final Map<Framebuffer, ViewMatrices> VIEWS = new IdentityHashMap<>();
    private static WeakReference<WorldClient> landingFrame;
    private static boolean failed;

    private RoxyPortalDepth() {}

    /*
     * Deferred and composite programs read their uniforms after opaque terrain advances the handoff counter.
     */
    public static void markPrimaryFrame(WorldClient world) {
        landingFrame = world != null && PortalHandoff.firstDimensionFrame(world) ? new WeakReference<>(world) : null;
    }

    public static boolean firstPrimaryFrame(WorldClient world) {
        var first = landingFrame;
        return world != null && (first != null && first.get() == world || PortalHandoff.firstDimensionFrame(world));
    }

    private static class MatrixSample {

        private float[] current = new float[16];
        private float[] previous = new float[16];
        private final float[] inverse = new float[16];

        private void capture(Matrix4fc value, Matrix4f scratch, boolean reset) {
            var next = previous;
            previous = current;
            current = value.get(next);
            if (reset) System.arraycopy(current, 0, previous, 0, 16);
            value.invert(scratch)
                .get(inverse);
        }
    }

    private static class ViewMatrices {

        private final MatrixSample projection = new MatrixSample();
        private final MatrixSample model = new MatrixSample();
        private final MatrixSample combined = new MatrixSample();
        private final Matrix4f product = new Matrix4f();
        private final Matrix4f scratch = new Matrix4f();
        private boolean initialized;

        private void capture(Matrix4fc lens, Matrix4fc view, boolean reset) {
            boolean first = reset || !initialized;
            projection.capture(lens, scratch, first);
            model.capture(view, scratch, first);
            combined.capture(lens.mul(view, product), scratch, first);
            initialized = true;
        }

        private float[] matrix(String name, float[] original) {
            return switch (name) {
                case "vxProj" -> projection.current;
                case "vxProjInv" -> projection.inverse;
                case "vxProjPrev" -> projection.previous;
                case "vxModelView" -> model.current;
                case "vxModelViewInv" -> model.inverse;
                case "vxModelViewPrev" -> model.previous;
                case "vxViewProj" -> combined.current;
                case "vxViewProjInv" -> combined.inverse;
                case "vxViewProjPrev" -> combined.previous;
                default -> original;
            };
        }
    }

    /**
     * Same-sized views can share an empty depth texture while each keeps its own G-buffer camera history.
     */
    public static void capture(Framebuffer target, Matrix4fc projection, Matrix4fc model, boolean reset) {
        VIEWS.computeIfAbsent(target, ignored -> new ViewMatrices())
            .capture(projection, model, reset);
    }

    public static float[] matrix(Framebuffer target, String name, float[] original) {
        var view = VIEWS.get(target);
        return view == null ? original : view.matrix(name, original);
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    public static int texture(Framebuffer target) {
        if (failed || target == null) return 0;
        try {
            var cached = TARGETS.get(target);
            int width = target.framebufferWidth, height = target.framebufferHeight;
            if (cached != null) {
                if (cached.width() == width && cached.height() == height) return cached.id();
                releaseTexture(target);
                if (failed) return 0;
            }
            if (width < 1 || height < 1 || !RoxyTerrainHooks.supported()) return 0;
            var shared = find(width, height);
            if (shared != null) {
                TARGETS.put(target, shared);
                return shared.id();
            }
            if (!PortalCompatibility.angelicaOpenGl()) return 0;
            var gl = BackendManager.RENDER_BACKEND;
            if (gl.getInteger(GL30.GL_MAJOR_VERSION) != 4 || gl.getInteger(GL30.GL_MINOR_VERSION) < 5) return 0;
            int texture = create(gl, width, height);
            if (texture != 0) TARGETS.put(target, new Depth(width, height, texture));
            return texture;
        } catch (RuntimeException | LinkageError error) {
            failed = true;
            ImmersivePortals.LOG.warn("Using Roxy's default empty depth for portal views", error);
            return 0;
        }
    }

    private static Depth find(int width, int height) {
        for (var depth : TARGETS.values()) {
            if (depth.width() == width && depth.height() == height) return depth;
        }
        return null;
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private static int create(RenderBackend gl, int width, int height) {
        int previous = gl.getInteger(GL11.GL_TEXTURE_BINDING_2D);
        int id = GL11.glGenTextures();
        if (id == 0) return 0;
        try {
            gl.bindTexture(GL11.GL_TEXTURE_2D, id);
            gl.texStorage2D(GL11.GL_TEXTURE_2D, 1, GL14.GL_DEPTH_COMPONENT16, width, height);
            if (gl.getTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH) != width)
                throw new IllegalStateException("Could not allocate the portal depth texture");
            gl.texParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            gl.texParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            // Return the far plane for every depth lookup without a CPU upload or a framebuffer clear.
            gl.texParameteri(GL11.GL_TEXTURE_2D, GL33.GL_TEXTURE_SWIZZLE_R, GL11.GL_ONE);
            return id;
        } catch (RuntimeException | LinkageError error) {
            GL11.glDeleteTextures(id);
            throw error;
        } finally {
            gl.bindTexture(GL11.GL_TEXTURE_2D, previous);
        }
    }

    public static void release(Framebuffer target) {
        VIEWS.remove(target);
        releaseTexture(target);
    }

    private static void releaseTexture(Framebuffer target) {
        var depth = TARGETS.remove(target);
        if (depth == null || TARGETS.containsValue(depth)) return;
        try {
            GL11.glDeleteTextures(depth.id());
        } catch (RuntimeException | LinkageError error) {
            failed = true;
            ImmersivePortals.LOG.warn("Could not release a portal depth texture", error);
        }
    }

    public static void release() {
        var client = Minecraft.getMinecraft();
        if (client == null || !client.func_152345_ab()) return;
        failed = false;
        VIEWS.clear();
        while (!TARGETS.isEmpty()) releaseTexture(
            TARGETS.keySet()
                .iterator()
                .next());
    }
}
