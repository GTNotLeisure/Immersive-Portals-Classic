package dev.immersiveportals.classic.client.render;

import static com.gtnewhorizon.gtnhlib.client.opengl.GLCaps.FBO;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.renderer.OpenGlHelper;

import org.joml.Vector4f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;

import dev.immersiveportals.classic.core.geom.FramelessShape;
import dev.immersiveportals.classic.core.plan.ViewPlanner;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;

public class PortalDisturbance implements AutoCloseable {

    private static final int[] HEIGHTS = { 2, 3, 4, 6 };
    private static final int[] WIDTHS = { 4, 8, 12, 20, 32 };
    private static final int PATCH = 512;
    private final Vector4f center = new Vector4f();
    private final IntBuffer viewport = BufferUtils.createIntBuffer(16);
    private int texture;
    private int lastCracklePulse = Integer.MIN_VALUE;

    public void draw(Minecraft client, PortalCamera camera, List<ViewPlanner.Node> roots, float partialTicks) {
        double clock = (client.renderViewEntity.ticksExisted + (double) partialTicks) * .05;
        for (var node : roots) {
            var portal = node.portal();
            if (!(portal.shape() instanceof FramelessShape shape)) continue;
            var surface = FramelessSurface.of(portal, camera.eye(), false);
            double intensity = surface.interference();
            if (intensity <= 0) continue;
            int id = portal.id()
                .hashCode();
            double phase = clock * 3.2 + PortalNoise.cell(id, 64, 21);
            int pulse = (int) Math.floor(phase);
            double time = (phase - pulse) / 3.2;
            if (PortalNoise.cell(id, pulse, 2) * 3.2 > .4 + 2.4 * intensity) continue;
            double duration = .050 + .09 * PortalNoise.cell(id, pulse, 3);
            if (time > duration) {
                if (PortalNoise.cell(id, pulse, 4) >= .35) continue;
                time -= duration + .035;
                duration *= .65;
                intensity *= .5;
                if (time < 0 || time > duration) continue;
            }
            camera.project(
                portal.surfacePoint(
                    shape.bounds()
                        .centerU(),
                    shape.bounds()
                        .centerV()),
                center);
            if (center.w < 1 || Math.abs(center.x) >= center.w || Math.abs(center.y) >= center.w) continue;
            float x = center.x / center.w, y = center.y / center.w;
            intensity *= PortalNoise.smooth(4 * (1 - Math.max(Math.abs(x), Math.abs(y))));
            if (intensity < .06) continue;
            burst(client, portal, pulse, id, x, y, intensity * (.67 + .33 * Math.sin(Math.PI * time / duration)));
        }
    }

    private void burst(Minecraft mc, PortalSnapshot portal, int pulse, int seed, float cx, float cy, double power) {
        viewport.clear();
        GL11.glGetInteger(GL11.GL_VIEWPORT, viewport);
        int width = viewport.get(2), height = viewport.get(3);
        if (width <= 0 || height <= 0 || GL11.glGetInteger(GL13.GL_SAMPLES) > 1) return;
        int scale = Math.min(4, new ScaledResolution(mc, mc.displayWidth, mc.displayHeight).getScaleFactor());
        int mx = Math.round((cx + 1) * width * .5F), my = Math.round((cy + 1) * height * .5F);
        var bounds = portal.shape()
            .bounds();
        double focal = height * .5 / Math.tan(Math.toRadians(mc.gameSettings.fovSetting) * .5);
        int rx = Math.min(52 * scale, (int) (bounds.width() * focal / center.w * .40));
        int ry = Math.min(40 * scale, (int) (bounds.height() * focal / center.w * .42));
        if (rx < 4 || ry < 4) return;
        int left = Math.max(0, mx - rx - 11 * scale), bottom = Math.max(0, my - ry - 6 * scale);
        int right = Math.min(width, mx + rx + 11 * scale), top = Math.min(height, my + ry + 6 * scale);
        try (var state = new PortalRenderState()) {
            FBO.glBindFramebuffer(GL30.GL_FRAMEBUFFER, state.framebuffer());
            OpenGlHelper.setActiveTexture(OpenGlHelper.lightmapTexUnit);
            GL11.glDisable(GL11.GL_TEXTURE_2D);
            OpenGlHelper.setActiveTexture(OpenGlHelper.defaultTexUnit);
            GL11.glEnable(GL11.GL_TEXTURE_2D);
            if (texture == 0) allocate();
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            GL11.glCopyTexSubImage2D(
                GL11.GL_TEXTURE_2D,
                0,
                0,
                0,
                left + viewport.get(0),
                bottom + viewport.get(1),
                right - left,
                top - bottom);
            GL11.glMatrixMode(GL11.GL_PROJECTION);
            GL11.glLoadIdentity();
            GL11.glMatrixMode(GL11.GL_MODELVIEW);
            GL11.glLoadIdentity();
            GL11.glDisable(GL11.GL_LIGHTING);
            GL11.glDisable(GL11.GL_CULL_FACE);
            GL11.glDisable(GL11.GL_ALPHA_TEST);
            GL11.glDisable(GL11.GL_FOG);
            GL11.glEnable(GL11.GL_DEPTH_TEST);
            GL11.glDepthFunc(GL11.GL_LEQUAL);
            GL11.glDepthMask(false);
            GL11.glDisable(GL11.GL_BLEND);
            GL11.glColorMask(true, true, true, false);
            GL11.glColor4f(1, 1, 1, 1);
            float z = center.z / center.w - .00005F;
            int strips = 4 + (int) (12 * power);
            GL11.glBegin(GL11.GL_QUADS);
            try {
                for (int i = 0; i < strips; i++) {
                    int x = mx + (int) ((2 * PortalNoise.cell(seed, pulse, i + 10) - 1) * rx);
                    int y = my + (int) ((2 * PortalNoise.cell(seed, pulse, i + 32) - 1) * ry);
                    int w = WIDTHS[(int) (PortalNoise.cell(seed, pulse, i + 56) * WIDTHS.length)] * scale;
                    int h = HEIGHTS[(int) (PortalNoise.cell(seed, pulse, i + 80) * HEIGHTS.length)] * scale;
                    int dx = (int) Math.round((2 * PortalNoise.cell(seed, pulse, i + 108) - 1) * 10 * scale * power);
                    int dy = i % 4 == 0
                        ? (int) Math.round((2 * PortalNoise.cell(seed, pulse, i + 136) - 1) * 4 * scale * power)
                        : 0;
                    if ((dx | dy) == 0) continue;
                    int x0 = Math.max(x - w / 2, Math.max(left, left - dx));
                    int y0 = Math.max(y - h / 2, Math.max(bottom, bottom - dy));
                    int x1 = Math.min(x + w / 2, Math.min(right, right - dx));
                    int y1 = Math.min(y + h / 2, Math.min(top, top - dy));
                    if (x1 <= x0 || y1 <= y0) continue;
                    point(x0, y0, z, width, height, dx - left, dy - bottom);
                    point(x1, y0, z, width, height, dx - left, dy - bottom);
                    point(x1, y1, z, width, height, dx - left, dy - bottom);
                    point(x0, y1, z, width, height, dx - left, dy - bottom);
                }
            } finally {
                GL11.glEnd();
            }
        }
    }

    private static void point(int x, int y, float z, int width, int height, int du, int dv) {
        GL11.glTexCoord2f((float) (x + du) / PATCH, (float) (y + dv) / PATCH);
        GL11.glVertex3f(2F * x / width - 1, 2F * y / height - 1, z);
    }

    private void allocate() {
        texture = GL11.glGenTextures();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexImage2D(
            GL11.GL_TEXTURE_2D,
            0,
            GL11.GL_RGBA8,
            PATCH,
            PATCH,
            0,
            GL11.GL_RGBA,
            GL11.GL_UNSIGNED_BYTE,
            (ByteBuffer) null);
    }

    @Override
    public void close() {
        if (texture != 0) GL11.glDeleteTextures(texture);
        texture = 0;
    }
}
