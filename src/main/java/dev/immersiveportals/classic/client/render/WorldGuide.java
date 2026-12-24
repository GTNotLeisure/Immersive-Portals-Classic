package dev.immersiveportals.classic.client.render;

import net.minecraft.client.renderer.Tessellator;
import net.minecraft.entity.EntityLivingBase;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GLContext;

import com.gtnewhorizon.gtnhlib.client.renderer.TessellatorManager;

import dev.immersiveportals.classic.core.math.Frame3D;
import dev.immersiveportals.classic.core.math.Vec3D;

public class WorldGuide implements AutoCloseable {

    private static final int QUADS_PER_BATCH = 2046;
    private final UnlitPass pass;
    private Tessellator tiles;
    private int tileCount;
    private final double x;
    private final double y;
    private final double z;

    public WorldGuide(EntityLivingBase viewer, float partialTicks) {
        this(
            viewer.lastTickPosX + (viewer.posX - viewer.lastTickPosX) * partialTicks,
            viewer.lastTickPosY + (viewer.posY - viewer.lastTickPosY) * partialTicks,
            viewer.lastTickPosZ + (viewer.posZ - viewer.lastTickPosZ) * partialTicks);
    }

    public WorldGuide(Vec3D origin) {
        this(origin.x(), origin.y(), origin.z());
    }

    public WorldGuide(double x, double y, double z) {
        this.x = x;
        this.y = y;
        this.z = z;
        pass = new UnlitPass();
        GL11.glEnable(GL11.GL_DEPTH_TEST);
        GL11.glDepthMask(false);
    }

    public Frame3D relative(Frame3D frame) {
        return frame.translated(new Vec3D(-x, -y, -z));
    }

    public void point(Vec3D p) {
        point(p.x(), p.y(), p.z());
    }

    public void point(double px, double py, double pz) {
        if (tiles != null) tiles.addVertex(px - x, py - y, pz - z);
        else GL11.glVertex3d(px - x, py - y, pz - z);
    }

    /*
     * Reuse the idle buffer only when no other renderer owns its vertices.
     */
    public void tiles(Runnable draw) {
        var buffer = Tessellator.instance;
        var caps = GLContext.getCapabilities();
        if (!TessellatorManager.isCurrentlyCapturing() && !TessellatorManager.shouldInterceptDraw(buffer)
            && (!(caps.OpenGL15 || caps.GL_ARB_vertex_buffer_object)
                || GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING) == 0)
            && (!(caps.OpenGL30 || caps.GL_ARB_vertex_array_object)
                || GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING) == 0)) {
            try (var state = new PortalTessellatorState(buffer)) {
                if (state.prepare()) {
                    GL11.glPushClientAttrib(GL11.GL_CLIENT_VERTEX_ARRAY_BIT);
                    tiles = buffer;
                    tileCount = 0;
                    try {
                        draw.run();
                        if (tileCount > 0) buffer.draw();
                    } finally {
                        tiles = null;
                        GL11.glPopClientAttrib();
                    }
                    return;
                }
            }
        }
        GL11.glBegin(GL11.GL_QUADS);
        try {
            draw.run();
        } finally {
            GL11.glEnd();
        }
    }

    public void tileColor(int rgb, double alpha) {
        if (tiles == null) {
            GL11.glColor4f(
                (rgb >>> 16) / 255F,
                (rgb >> 8 & 255) / 255F,
                (rgb & 255) / 255F,
                (float) Math.min(1, alpha / 255));
            return;
        }
        if (tileCount == QUADS_PER_BATCH) {
            tiles.draw();
            tileCount = 0;
        }
        if (tileCount++ == 0) tiles.startDrawingQuads();
        tiles.setColorRGBA_I(rgb, (int) Math.min(255, alpha + .5));
    }

    /**
     * Submit a constant world-width ribbon to a GL_QUADS batch, including in an oblique view.
     */
    public void ribbon(Vec3D a, Vec3D b, Vec3D eye, double width) {
        double dx = b.x() - a.x(), dy = b.y() - a.y(), dz = b.z() - a.z();
        double ex = eye.x() - a.x(), ey = eye.y() - a.y(), ez = eye.z() - a.z();
        double u = dy * ez - dz * ey, v = dz * ex - dx * ez, w = dx * ey - dy * ex;
        double length = Math.sqrt(u * u + v * v + w * w);
        if (length < 1e-8) return;
        double scale = width * .5 / length;
        u *= scale;
        v *= scale;
        w *= scale;
        point(a.x() + u, a.y() + v, a.z() + w);
        point(b.x() + u, b.y() + v, b.z() + w);
        point(b.x() - u, b.y() - v, b.z() - w);
        point(a.x() - u, a.y() - v, a.z() - w);
    }

    @Override
    public void close() {
        pass.close();
    }
}
