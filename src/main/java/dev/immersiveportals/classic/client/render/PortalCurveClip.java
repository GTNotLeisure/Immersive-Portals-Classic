package dev.immersiveportals.classic.client.render;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.HashMap;
import java.util.Map;

import org.joml.Matrix4f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;

import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.core.geom.AnnulusShape;
import dev.immersiveportals.classic.core.geom.FramelessShape;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.math.Warp;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;

public class PortalCurveClip implements AutoCloseable {

    private static PortalCurveClip current;
    private static boolean reported;
    private final PortalCurveClip parent;
    private final boolean managed;
    private final Thread owner = Thread.currentThread();
    private final float[] values;
    private float[] shadowAxes;
    private final Map<Integer, Integer> programs = new HashMap<>();
    private int lastProgram;

    public static void install(PortalSnapshot portal, Vec3D eye, boolean foreground) {
        // A stencil foreground replay already owns both the parent and child boundaries.
        if (current == null) enter(portal, eye, foreground);
    }

    public static PortalCurveClip enter(PortalSnapshot portal, Vec3D eye, boolean foreground) {
        if (!portal.curved() && !(foreground && portal.shape() instanceof AnnulusShape)) return null;
        return enter(portal, eye, foreground, false);
    }

    public static boolean clipBody(PortalSnapshot portal, Vec3D eye) {
        return current == null
            && (portal.curved() || portal.shape() instanceof AnnulusShape || portal.shape() instanceof FramelessShape)
            && enter(portal, eye, true, true) != null;
    }

    public static boolean active() {
        return current != null && current.owner == Thread.currentThread();
    }

    public static PortalCurveClip outline(PortalSnapshot portal, PortalBodyClip.Part part, Vec3D eye) {
        return actor(portal, part, eye, false, false);
    }

    /**
     * Establish shared color and shadow axes before applying the model pose.
     */
    protected static PortalCurveClip actor(PortalSnapshot portal, PortalBodyClip.Part part, Vec3D eye, boolean target,
        boolean subtract) {
        return actor(portal, part, eye, eye, target, subtract);
    }

    protected static PortalCurveClip actor(PortalSnapshot portal, PortalBodyClip.Part part, Vec3D eye, Vec3D origin,
        boolean target, boolean subtract) {
        if (current != null
            && (part != null || !portal.curved() || current.parent != null || Math.abs(current.values[0]) > 3))
            return null;
        var scope = begin();
        if (scope == null) return null;
        var viewport = viewport();
        int x = viewport.get(0), y = viewport.get(1), width = viewport.get(2), height = viewport.get(3);
        if (width <= 0 || height <= 0) return null;
        var model = read(GL11.GL_MODELVIEW_MATRIX);
        if (eye != origin) {
            var delta = eye.sub(origin);
            model.translate((float) delta.x(), (float) delta.y(), (float) delta.z());
        }
        var matrix = read(GL11.GL_PROJECTION_MATRIX).mul(model);
        int first = scope.parent == null ? 0 : PortalCurveShader.STRIDE;
        var warp = target ? portal.warp() : Warp.IDENTITY;
        if (part != null) {
            PortalCurveShader
                .outline(scope.values, portal, part, eye, warp, PortalCurveShader.inverse(matrix, x, y, width, height));
        } else {
            PortalCurveShader.encode(scope.values, first, portal, eye, !target, matrix, x, y, width, height, false);
            PortalCurveShader.body(scope.values, first, portal);
        }
        float mode = Math.abs(scope.values[first]) + (subtract ? 16 : 0);
        scope.values[first] = target != subtract ? mode : -mode;
        if (scope.managed && PortalCompatibility.renderingShadows())
            scope.shadowAxes = PortalCurveShader.shadowAxes(portal, warp, model);
        return scope.activate(true, true);
    }

    private static PortalCurveClip enter(PortalSnapshot portal, Vec3D eye, boolean foreground, boolean body) {
        var scope = begin();
        if (scope == null) return null;
        var viewport = viewport();
        var matrix = read(GL11.GL_PROJECTION_MATRIX).mul(read(GL11.GL_MODELVIEW_MATRIX));
        int first = scope.parent == null ? 0 : PortalCurveShader.STRIDE;
        PortalCurveShader.encode(
            scope.values,
            first,
            portal,
            eye,
            foreground,
            matrix,
            viewport.get(0),
            viewport.get(1),
            viewport.get(2),
            viewport.get(3),
            false);
        if (body) PortalCurveShader.body(scope.values, first, portal);
        return scope.activate(true, true);
    }

    public static PortalCurveClip surface(float[] normalized, boolean textured) {
        var scope = begin();
        if (scope == null) return null;
        var viewport = viewport();
        var values = scope.values;
        int first = scope.parent == null ? 0 : PortalCurveShader.STRIDE;
        System.arraycopy(normalized, 0, values, first, PortalCurveShader.STRIDE);
        PortalCurveShader.viewport(values, first, viewport.get(0), viewport.get(1), viewport.get(2), viewport.get(3));
        return scope.activate(textured, false);
    }

    private static PortalCurveClip begin() {
        boolean managed = Mods.Angelica.isModLoaded();
        if (managed) {
            if (!Buffers.SUPPORTED) return null;
            Managed.flush();
        }
        return new PortalCurveClip(managed);
    }

    private PortalCurveClip(boolean managed) {
        this.managed = managed;
        parent = current;
        values = parent == null ? new float[PortalCurveShader.FLOATS] : parent.values.clone();
    }

    private PortalCurveClip activate(boolean textured, boolean lit) {
        if (!managed) {
            if (parent == null) {
                if (!PortalLegacyCurve.bind(uniform(), textured, lit)) return null;
            } else if (!PortalLegacyCurve.replace(uniform())) return null;
        }
        current = this;
        return this;
    }

    private static IntBuffer viewport() {
        var viewport = Buffers.VIEWPORT.clear();
        GL11.glGetInteger(GL11.GL_VIEWPORT, viewport);
        return viewport;
    }

    private static class Buffers {

        private static final boolean SUPPORTED = Mods.angelicaRenderer() && Mods.angelicaFfp();
        private static final IntBuffer VIEWPORT = BufferUtils.createIntBuffer(16);
        private static final FloatBuffer MATRIX = BufferUtils.createFloatBuffer(16);
        private static final FloatBuffer UNIFORM = BufferUtils.createFloatBuffer(PortalCurveShader.FLOATS);
    }

    private static Matrix4f read(int key) {
        var buffer = Buffers.MATRIX.clear();
        GL11.glGetFloat(key, buffer);
        return new Matrix4f(buffer);
    }

    private FloatBuffer uniform() {
        return Buffers.UNIFORM.clear()
            .put(values)
            .flip();
    }

    /**
     * Angelica resolves its final Iris or emulated fixed-function program immediately before each draw.
     */
    public static void beforeDraw(int program) {
        var scope = current;
        if (scope == null || !scope.managed
            || scope.lastProgram == program
            || program <= 0
            || scope.owner != Thread.currentThread()) return;
        scope.lastProgram = program;
        if (scope.programs.containsKey(program)) return;
        Managed.upload(scope, program);
    }

    public static void finishLayer() {
        if (current != null) current.close();
    }

    @Override
    public void close() {
        if (current != this) return;
        if (!managed) {
            current = parent;
            if (parent == null) PortalLegacyCurve.unbind();
            else PortalLegacyCurve.replace(parent.uniform());
            return;
        }
        try {
            Managed.flush();
        } finally {
            current = parent;
            if (parent != null) parent.lastProgram = 0;
            if (!programs.isEmpty()) Managed.reset(this);
        }
    }

    private static class Managed {

        @Optional.Method(modid = Mods.Id.ANGELICA)
        private static void flush() {
            BatchStateGuard.beforeChange();
        }

        @Optional.Method(modid = Mods.Id.ANGELICA)
        private static void upload(PortalCurveClip scope, int program) {
            var driver = BackendManager.RENDER_BACKEND;
            int location = driver.getUniformLocation(program, PortalCurveShader.UNIFORM);
            scope.programs.put(program, location);
            if (location < 0) return;
            driver.uniform4(location, scope.uniform());
            if (scope.shadowAxes != null) {
                int axes = driver.getUniformLocation(program, PortalCurveShader.SHADOW_AXES);
                if (axes >= 0) driver.uniform4(
                    axes,
                    Buffers.UNIFORM.clear()
                        .put(scope.shadowAxes)
                        .flip());
            }
            if (!reported) {
                reported = true;
                ImmersivePortals.LOG.info("Curved portal fragment clipping active on program {}", program);
            }
        }

        @Optional.Method(modid = Mods.Id.ANGELICA)
        private static void reset(PortalCurveClip scope) {
            var driver = BackendManager.RENDER_BACKEND;
            // FFP reports a logical program of zero through GLSM. Save and restore the actual driver program.
            int saved = driver.getInteger(GL20.GL_CURRENT_PROGRAM);
            int bound = saved;
            try {
                for (var entry : scope.programs.entrySet()) {
                    if (entry.getValue() < 0 || !driver.isProgram(entry.getKey())) continue;
                    if (bound != entry.getKey()) {
                        bound = entry.getKey();
                        driver.useProgram(bound);
                    }
                    var parent = scope.parent;
                    if (parent != null && parent.programs.containsKey(bound))
                        driver.uniform4(entry.getValue(), parent.uniform());
                    else driver.uniform4f(entry.getValue(), 0, 0, 0, 0);
                }
            } finally {
                if (bound != saved) driver.useProgram(saved);
            }
        }
    }
}
