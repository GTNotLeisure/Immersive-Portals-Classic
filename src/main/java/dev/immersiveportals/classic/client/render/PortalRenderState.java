package dev.immersiveportals.classic.client.render;

import static com.gtnewhorizon.gtnhlib.client.opengl.GLCaps.FBO;

import java.nio.DoubleBuffer;

import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraftforge.client.ForgeHooksClient;
import net.minecraftforge.client.MinecraftForgeClient;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GLContext;

import dev.immersiveportals.classic.mixins.early.AccessorWorldRenderPass;

public class PortalRenderState implements AutoCloseable {

    public static class Bindings {

        private final int draw = GL11.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING);
        private final int read = GLContext.getCapabilities().OpenGL30
            || GLContext.getCapabilities().GL_ARB_framebuffer_object
                ? GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING)
                : draw;
        private final int program = OpenGlHelper.openGL21 ? GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM) : 0;

        public void restoreFramebuffers() {
            FBO.glBindFramebuffer(GL30.GL_FRAMEBUFFER, draw);
            restoreReadFramebuffer();
        }

        private void restoreReadFramebuffer() {
            if (read != draw) FBO.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
        }

        public void restoreProgram() {
            if (OpenGlHelper.openGL21) GL20.glUseProgram(program);
        }
    }

    private final Bindings bindings = new Bindings();
    private final int textureUnit = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
    private final int matrixMode = GL11.glGetInteger(GL11.GL_MATRIX_MODE);
    private final float brightnessX = OpenGlHelper.lastBrightnessX;
    private final float brightnessY = OpenGlHelper.lastBrightnessY;
    private final int renderPass = MinecraftForgeClient.getRenderPass();
    private final int worldPass = ForgeHooksClient.getWorldRenderPass();
    private final DoubleBuffer clipPlane;
    private final DoubleBuffer sidePlanes;
    private boolean attributes;
    private boolean clientAttributes;
    private boolean projection;
    private boolean model;
    private boolean lightmap;
    private boolean texture;
    private int attributeDepth = -1;
    private int clientDepth = -1;
    private int projectionDepth = -1;
    private int modelDepth = -1;
    private int lightmapDepth = -1;
    private int textureDepth = -1;

    public PortalRenderState() {
        this(null, null);
    }

    /**
     * Save only the clip equations replaced by this draw, using caller-owned buffers.
     */
    public PortalRenderState(DoubleBuffer clipPlane, DoubleBuffer sidePlanes) {
        this(clipPlane, sidePlanes, false);
    }

    /** Isolate a self-drawing mod renderer without disturbing the current shader or stencil selection. */
    public static PortalRenderState preservePass() {
        return new PortalRenderState(null, null, true);
    }

    private PortalRenderState(DoubleBuffer clipPlane, DoubleBuffer sidePlanes, boolean preservePass) {
        this.clipPlane = clipPlane;
        this.sidePlanes = sidePlanes;
        // A self-drawing mod renderer may leave extra pushes behind after a failed draw. The ordinary
        // portal path owns its balanced pushes and does not need these additional GL queries.
        if (preservePass) {
            attributeDepth = GL11.glGetInteger(GL11.GL_ATTRIB_STACK_DEPTH);
            clientDepth = GL11.glGetInteger(GL11.GL_CLIENT_ATTRIB_STACK_DEPTH);
            projectionDepth = GL11.glGetInteger(GL11.GL_PROJECTION_STACK_DEPTH);
            modelDepth = GL11.glGetInteger(GL11.GL_MODELVIEW_STACK_DEPTH);
        }
        if (clipPlane != null) {
            clipPlane.clear();
            GL11.glGetClipPlane(GL11.GL_CLIP_PLANE0, clipPlane);
        }
        if (sidePlanes != null) {
            sidePlanes.clear();
            for (int i = 0; i < sidePlanes.capacity() / 4; i++) {
                GL11.glGetClipPlane(GL11.GL_CLIP_PLANE1 + i, sidePlanes.position(i * 4));
            }
        }
        try {
            GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
            attributes = true;
            GL11.glPushClientAttrib(GL11.GL_CLIENT_VERTEX_ARRAY_BIT | GL11.GL_CLIENT_PIXEL_STORE_BIT);
            clientAttributes = true;
            GL11.glMatrixMode(GL11.GL_PROJECTION);
            GL11.glPushMatrix();
            projection = true;
            GL11.glMatrixMode(GL11.GL_MODELVIEW);
            GL11.glPushMatrix();
            model = true;
            GL11.glMatrixMode(GL11.GL_TEXTURE);
            OpenGlHelper.setActiveTexture(OpenGlHelper.lightmapTexUnit);
            if (preservePass) lightmapDepth = GL11.glGetInteger(GL11.GL_TEXTURE_STACK_DEPTH);
            GL11.glPushMatrix();
            lightmap = true;
            OpenGlHelper.setActiveTexture(OpenGlHelper.defaultTexUnit);
            if (preservePass) textureDepth = GL11.glGetInteger(GL11.GL_TEXTURE_STACK_DEPTH);
            GL11.glPushMatrix();
            texture = true;
            if (!preservePass) GL11.glLoadIdentity();
            GL11.glMatrixMode(GL11.GL_MODELVIEW);
            if (!preservePass) {
                GL11.glDisable(GL11.GL_STENCIL_TEST);
                GL11.glDisable(GL11.GL_POLYGON_OFFSET_FILL);
                if (bindings.program != 0) GL20.glUseProgram(0);
            }
        } catch (RuntimeException | Error failure) {
            try {
                close();
            } catch (RuntimeException | Error cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    public int framebuffer() {
        return bindings.draw;
    }

    /**
     * Iris rebinds both targets when it restores its own pass. Preserve a separate caller read target.
     */
    public void restoreReadFramebuffer() {
        bindings.restoreReadFramebuffer();
    }

    public static void popMatrices(int stack, int baseline) {
        int count = baseline < 0 ? 1 : GL11.glGetInteger(stack) - baseline;
        while (count-- > 0) GL11.glPopMatrix();
    }

    public static void popAttributes(boolean clients, int clientDepth, int attributeDepth) {
        if (clients) {
            int count = clientDepth < 0 ? 1 : GL11.glGetInteger(GL11.GL_CLIENT_ATTRIB_STACK_DEPTH) - clientDepth;
            while (count-- > 0) GL11.glPopClientAttrib();
        }
        int count = attributeDepth < 0 ? 1 : GL11.glGetInteger(GL11.GL_ATTRIB_STACK_DEPTH) - attributeDepth;
        while (count-- > 0) GL11.glPopAttrib();
    }

    private void restoreMatrices() {
        GL11.glMatrixMode(GL11.GL_TEXTURE);
        if (texture) {
            OpenGlHelper.setActiveTexture(OpenGlHelper.defaultTexUnit);
            popMatrices(GL11.GL_TEXTURE_STACK_DEPTH, textureDepth);
        }
        if (lightmap) {
            OpenGlHelper.setActiveTexture(OpenGlHelper.lightmapTexUnit);
            popMatrices(GL11.GL_TEXTURE_STACK_DEPTH, lightmapDepth);
        }
        if (model) {
            GL11.glMatrixMode(GL11.GL_MODELVIEW);
            try {
                // Angelica stacks the enable bit separately. glGetClipPlane returns eye-space coefficients.
                if (clipPlane != null || sidePlanes != null) GL11.glLoadIdentity();
                if (clipPlane != null) {
                    clipPlane.rewind();
                    GL11.glClipPlane(GL11.GL_CLIP_PLANE0, clipPlane);
                }
                if (sidePlanes != null) {
                    for (int i = 0; i < sidePlanes.capacity() / 4; i++) {
                        GL11.glClipPlane(GL11.GL_CLIP_PLANE1 + i, sidePlanes.position(i * 4));
                    }
                }
            } finally {
                popMatrices(GL11.GL_MODELVIEW_STACK_DEPTH, modelDepth);
            }
        }
    }

    @Override
    public void close() {
        if (!attributes) return;
        attributes = false;
        try {
            try {
                bindings.restoreFramebuffers();
            } finally {
                restoreMatrices();
            }
        } finally {
            if (projection) {
                GL11.glMatrixMode(GL11.GL_PROJECTION);
                popMatrices(GL11.GL_PROJECTION_STACK_DEPTH, projectionDepth);
            }
            popAttributes(clientAttributes, clientDepth, attributeDepth);
            GL11.glMatrixMode(matrixMode);
            bindings.restoreProgram();
            OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, brightnessX, brightnessY);
            OpenGlHelper.setActiveTexture(textureUnit);
            ForgeHooksClient.setRenderPass(renderPass);
            if (ForgeHooksClient.getWorldRenderPass() != worldPass)
                AccessorWorldRenderPass.ipclassic$setWorldRenderPass(worldPass);
        }
    }
}
