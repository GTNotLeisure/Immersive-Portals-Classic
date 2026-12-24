package dev.immersiveportals.classic.client.render;

import static com.gtnewhorizon.gtnhlib.client.opengl.GLCaps.FBO;

import java.nio.ByteBuffer;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL30;

public class ApertureDepth implements AutoCloseable {

    private int buffer;
    private int texture;
    private int width;
    private int height;

    public void project(PortalSurface surface, int width, int height, boolean aggregate, boolean reset) {
        texture(width, height);
        // The freshly allocated texture and the previous read pass can both leave this target bound.
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        FBO.glBindFramebuffer(GL30.GL_FRAMEBUFFER, buffer);
        GL11.glViewport(0, 0, width, height);
        GL11.glDepthMask(true);
        GL11.glDepthFunc(GL11.GL_LEQUAL);
        GL11.glClearDepth(1);
        if (aggregate && reset) {
            GL11.glEnable(GL11.GL_SCISSOR_TEST);
            GL11.glScissor(0, 0, width, height);
        } else surface.scissor(width, height, aggregate ? 0 : 128, 0, 0);
        if (!aggregate || reset) GL11.glClear(GL11.GL_DEPTH_BUFFER_BIT);
        surface.drawAperture();
    }

    public void bind() {
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
    }

    public static int createTexture(int format, int width, int height, int components, int type) {
        int texture = GL11.glGenTextures();
        if (texture == 0) throw new IllegalStateException("Cannot allocate aperture texture");
        try {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, format, width, height, 0, components, type, (ByteBuffer) null);
            return texture;
        } catch (RuntimeException | LinkageError failure) {
            GL11.glDeleteTextures(texture);
            throw failure;
        }
    }

    public float texelWidth() {
        return width == 0 ? 0 : 1f / width;
    }

    public float texelHeight() {
        return height == 0 ? 0 : 1f / height;
    }

    /**
     * Nested views can alternate full and reduced viewports within one frame. Retain the larger allocation.
     */
    public int texture(int width, int height) {
        if (texture != 0 && width <= this.width && height <= this.height) return texture;
        close();
        buffer = FBO.glGenFramebuffers();
        if (buffer == 0) throw new IllegalStateException("Cannot allocate aperture framebuffer");
        FBO.glBindFramebuffer(GL30.GL_FRAMEBUFFER, buffer);
        texture = createTexture(
            GL14.GL_DEPTH_COMPONENT24,
            width,
            height,
            GL11.GL_DEPTH_COMPONENT,
            GL11.GL_UNSIGNED_INT);
        FBO.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, texture, 0);
        GL11.glDrawBuffer(GL11.GL_NONE);
        GL11.glReadBuffer(GL11.GL_NONE);
        int status = FBO.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER);
        if (status != GL30.GL_FRAMEBUFFER_COMPLETE) {
            close();
            throw new IllegalStateException("Cannot allocate aperture depth attachment " + Integer.toHexString(status));
        }
        this.width = width;
        this.height = height;
        return texture;
    }

    @Override
    public void close() {
        if (buffer != 0) FBO.glDeleteFramebuffers(buffer);
        if (texture != 0) GL11.glDeleteTextures(texture);
        buffer = texture = width = height = 0;
    }
}
