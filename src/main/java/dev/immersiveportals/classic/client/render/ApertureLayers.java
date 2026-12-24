package dev.immersiveportals.classic.client.render;

import static com.gtnewhorizon.gtnhlib.client.opengl.GLCaps.FBO;

import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.renderer.OpenGlHelper;

import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GLContext;

import dev.immersiveportals.classic.ImmersivePortals;

public class ApertureLayers implements AutoCloseable {

    private static final int HALO = 64;
    private static final int ROOT_PIXELS = 2 * 1024 * 1024;
    private static final int NESTED_PIXELS = 512 * 1024;
    private static final String FRAGMENT = """
        #version 120
        uniform sampler2D previous;
        uniform vec2 inverseSize;
        uniform bool peel;

        void main() {
            float depth = gl_FragCoord.z;
            if (peel && depth <= texture2D(previous, gl_FragCoord.xy * inverseSize).r + 0.0000002) discard;
            float direction = gl_FrontFacing ? 0.5 : -0.5;
            gl_FragColor = vec4(0.5 + direction * max(depth, 0.00000012), vec3(depth));
        }
        """;

    private final ApertureDepth aperture;
    private final ApertureDepth foreground;
    private final List<PortalSurface> visible = new ArrayList<>();
    private final float[] boundary = new float[PortalCurveShader.FLOATS];
    private final FloatBuffer clip = BufferUtils.createFloatBuffer(PortalCurveShader.FLOATS);
    private EffectProgram program;
    private int inverseSize;
    private int peel;
    private int curve;
    private int framebuffer;
    private int texture;
    private int capacityX;
    private int capacityY;
    private int x;
    private int y;
    private int right;
    private int top;
    private int width;
    private int height;
    private boolean folded;
    private boolean unsupported;

    public ApertureLayers(ApertureDepth aperture, ApertureDepth foreground) {
        this.aperture = aperture;
        this.foreground = foreground;
    }

    /**
     * Only pixels where an aperture or its halo can meet another opening need a joint depth pass.
     */
    public boolean region(List<PortalSurface> surfaces, int width, int height, boolean folded) {
        this.width = width;
        this.height = height;
        x = width;
        y = height;
        right = top = 0;
        this.folded = folded;
        for (int i = 0; i < surfaces.size(); i++) {
            var a = surfaces.get(i);
            if (folded && a.folded()) include(a, a);
            for (int j = 0; j < i; j++) include(a, surfaces.get(j));
        }
        return right > x && top > y;
    }

    private void include(PortalSurface a, PortalSurface b) {
        int x0 = (int) ((1 + Math.max(a.left(), b.left())) * .5f * width) - 1;
        int y0 = (int) ((1 + Math.max(a.bottom(), b.bottom())) * .5f * height) - 1;
        int x1 = (int) ((1 + Math.min(a.right(), b.right())) * .5f * width) + 2;
        int y1 = (int) ((1 + Math.min(a.top(), b.top())) * .5f * height) + 2;
        if (x0 - x1 > HALO || y0 - y1 > HALO) return;
        x = Math.min(x, Math.max(0, x0 - HALO));
        y = Math.min(y, Math.max(0, y0 - HALO));
        right = Math.max(right, Math.min(width, x1 + HALO));
        top = Math.max(top, Math.min(height, y1 + HALO));
    }

    public boolean project(PortalCamera camera, List<PortalSurface> surfaces, boolean nested, boolean deferred) {
        int limit = nested ? NESTED_PIXELS : ROOT_PIXELS;
        if (unsupported || (long) (right - x) * (top - y) > limit
            || !GLContext.getCapabilities().OpenGL30
            || PortalCurveClip.active()) return false;
        try {
            for (var surface : surfaces) {
                if ((1 + surface.right()) * .5f * width < x || (1 + surface.left()) * .5f * width > right
                    || (1 + surface.top()) * .5f * height < y
                    || (1 + surface.bottom()) * .5f * height > top) continue;
                visible.add(surface);
            }
            if (program == null) initialize();
            int first = aperture.texture(width, height);
            int second = foreground.texture(width, height);
            prepare(limit);
            camera.applyWinding();
            program.bind();
            if (camera.projectedBoundary(boundary, deferred) != null) {
                PortalCurveShader.viewport(boundary, 0, -x, -y, width, height);
                GL20.glUniform4(
                    curve,
                    clip.clear()
                        .put(boundary)
                        .flip());
            } else GL20.glUniform4f(curve, 0, 0, 0, 0);
            int passes = folded ? 4 : Math.min(4, visible.size());
            for (int layer = 0; layer < passes; layer++) {
                boolean even = (layer & 1) == 0;
                capture(layer, even ? first : second, even ? foreground : aperture);
            }
            return true;
        } catch (RuntimeException | LinkageError failure) {
            unsupported = true;
            close();
            ImmersivePortals.LOG.warn("Using nearest depth for overlapping portal rims", failure);
            return false;
        } finally {
            visible.clear();
        }
    }

    private void initialize() {
        program = new EffectProgram(PortalCurveShader.fragment(FRAGMENT));
        inverseSize = program.uniform("inverseSize");
        peel = program.uniform("peel");
        curve = program.uniform(PortalCurveShader.UNIFORM);
        program.bind();
        GL20.glUniform1i(program.uniform("previous"), OpenGlHelper.defaultTexUnit - GL13.GL_TEXTURE0);
    }

    private void prepare(int limit) {
        if (framebuffer == 0) {
            framebuffer = FBO.glGenFramebuffers();
            if (framebuffer == 0) throw new IllegalStateException("Cannot allocate portal layer framebuffer");
        }
        FBO.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
        int w = right - x, h = top - y;
        if (w > capacityX || h > capacityY) {
            if (texture != 0) GL11.glDeleteTextures(texture);
            capacityX = Math.min(width, Math.max(capacityX, (w + 127) & ~127));
            capacityY = Math.min(height, Math.max(capacityY, (h + 127) & ~127));
            if ((long) capacityX * capacityY > limit) {
                capacityX = w;
                capacityY = h;
            }
            texture = ApertureDepth.createTexture(GL30.GL_RGBA32F, capacityX, capacityY, GL11.GL_RGBA, GL11.GL_FLOAT);
            FBO.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, texture, 0);
            GL11.glDrawBuffer(GL30.GL_COLOR_ATTACHMENT0);
            GL11.glReadBuffer(GL11.GL_NONE);
        }
        GL11.glViewport(-x, -y, width, height);
        GL11.glEnable(GL11.GL_SCISSOR_TEST);
        GL11.glScissor(0, 0, capacityX, capacityY);
        GL11.glDepthMask(true);
        GL11.glDepthFunc(GL11.GL_LESS);
        GL11.glClearDepth(1);
    }

    /**
     * Reuse the two full-size depth targets. The four color channels retain the ordered crossings.
     */
    private void capture(int layer, int target, ApertureDepth previous) {
        previous.bind();
        if (layer > 0) GL20.glUniform2f(inverseSize, previous.texelWidth(), previous.texelHeight());
        FBO.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, target, 0);
        if (layer == 0) {
            if (FBO.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE)
                throw new IllegalStateException("Cannot attach portal rim layers");
            GL11.glColorMask(true, true, true, true);
            GL11.glClearColor(1, 1, 1, 1);
            GL11.glClear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
        } else GL11.glClear(GL11.GL_DEPTH_BUFFER_BIT);
        GL11.glColorMask(layer == 0, layer == 1, layer == 2, layer == 3);
        GL20.glUniform1i(peel, layer == 0 ? 0 : 1);
        for (int i = 0; i < visible.size(); i++) visible.get(i)
            .drawProjectedAperture();
    }

    public void bind(int bounds) {
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        GL20.glUniform4f(bounds, x, y, capacityX, capacityY);
    }

    public void releaseTargets() {
        if (framebuffer != 0) FBO.glDeleteFramebuffers(framebuffer);
        if (texture != 0) GL11.glDeleteTextures(texture);
        framebuffer = texture = capacityX = capacityY = 0;
    }

    @Override
    public void close() {
        releaseTargets();
        if (program != null) program.close();
        program = null;
    }
}
