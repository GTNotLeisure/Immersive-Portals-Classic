package dev.immersiveportals.classic.client.render;

import static com.gtnewhorizon.gtnhlib.client.opengl.GLCaps.FBO;

import java.nio.ByteBuffer;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL30;

public class PortalTarget implements AutoCloseable {

    private int width;
    private int height;
    private int framebuffer;
    private int depth;
    private int color;

    public int framebuffer() {
        return framebuffer;
    }

    public int texture() {
        return color;
    }

    public void bind(int width, int height) {
        if (width != this.width || height != this.height) {
            allocate(width, height);
        }
        FBO.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
        GL11.glViewport(0, 0, width, height);
    }

    private void allocate(int width, int height) {
        close();
        int previous = GL11.glGetInteger(GL30.GL_RENDERBUFFER_BINDING);
        try {
            framebuffer = FBO.glGenFramebuffers();
            FBO.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
            color = GL11.glGenTextures();
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, color);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexImage2D(
                GL11.GL_TEXTURE_2D,
                0,
                GL11.GL_RGBA8,
                width,
                height,
                0,
                GL11.GL_RGBA,
                GL11.GL_UNSIGNED_BYTE,
                (ByteBuffer) null);
            FBO.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, color, 0);
            depth = FBO.glGenRenderbuffers();
            FBO.glBindRenderbuffer(GL30.GL_RENDERBUFFER, depth);
            FBO.glRenderbufferStorage(GL30.GL_RENDERBUFFER, GL14.GL_DEPTH_COMPONENT24, width, height);
            FBO.glFramebufferRenderbuffer(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL30.GL_RENDERBUFFER, depth);
            int status = FBO.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER);
            if (status != GL30.GL_FRAMEBUFFER_COMPLETE) {
                throw new IllegalStateException("Incomplete portal framebuffer " + Integer.toHexString(status));
            }
            this.width = width;
            this.height = height;
        } finally {
            FBO.glBindRenderbuffer(GL30.GL_RENDERBUFFER, previous);
            if (this.width == 0) {
                close();
            }
        }
    }

    @Override
    public void close() {
        if (framebuffer != 0) {
            FBO.glDeleteFramebuffers(framebuffer);
            framebuffer = 0;
        }
        if (depth != 0) {
            FBO.glDeleteRenderbuffers(depth);
            depth = 0;
        }
        if (color != 0) {
            GL11.glDeleteTextures(color);
            color = 0;
        }
        width = height = 0;
    }
}
