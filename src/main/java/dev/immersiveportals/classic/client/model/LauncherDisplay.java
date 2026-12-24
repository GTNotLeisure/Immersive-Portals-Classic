package dev.immersiveportals.classic.client.model;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.client.IItemRenderer.ItemRenderType;

import org.lwjgl.opengl.GL11;

import com.gtnewhorizon.gtnhlib.client.model.ItemContext;
import com.gtnewhorizon.gtnhlib.client.model.baked.BakedModel;
import com.gtnewhorizon.gtnhlib.client.model.unbaked.JSONModel;
import com.gtnewhorizon.gtnhlib.client.renderer.cel.model.quad.ModelQuadView;
import com.gtnewhorizon.gtnhlib.client.renderer.cel.model.quad.properties.ModelQuadFacing;

import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.client.DoorControls;
import dev.immersiveportals.classic.client.render.FormationEffects;
import dev.immersiveportals.classic.client.render.PortalCompatibility;
import dev.immersiveportals.classic.client.render.UnlitPass;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.frameless.DoorSettings;

public class LauncherDisplay {

    private static final ResourceLocation SCREEN = new ResourceLocation(
        ImmersivePortals.MOD_ID,
        "textures/items/launcher_screen.png");
    private static final ResourceLocation DIGITS = new ResourceLocation(
        ImmersivePortals.MOD_ID,
        "textures/items/launcher_digits.png");

    private record Panel(ModelQuadView face, Vec3D origin, Vec3D right, Vec3D down) {

        private static Panel from(ModelQuadView quad, TextureAtlasSprite texture) {
            var corners = new Vec3D[4];
            for (int i = 0; i < 4; i++) {
                int u = corner(quad.getTexU(i), texture.getMinU(), texture.getMaxU());
                int v = corner(quad.getTexV(i), texture.getMinV(), texture.getMaxV());
                if (u < 0 || v < 0 || corners[u + 2 * v] != null) return null;
                corners[u + 2 * v] = new Vec3D(quad.getX(i), quad.getY(i), quad.getZ(i));
            }
            return new Panel(quad, corners[0], corners[1].sub(corners[0]), corners[2].sub(corners[0]));
        }

        private static int corner(float value, float min, float max) {
            if (Math.abs(value - min) < 1e-6F) return 0;
            return Math.abs(value - max) < 1e-6F ? 1 : -1;
        }

        private void vertex(double x, double y, double u, double v) {
            GL11.glTexCoord2d(u, v);
            GL11.glVertex3d(
                origin.x() + right.x() * x + down.x() * y,
                origin.y() + right.y() * x + down.y() * y,
                origin.z() + right.z() * x + down.z() * y);
        }
    }

    private Panel panel;
    private double last = -1;
    private double start;
    private double changed;
    private double radiusX;
    private double radiusY;
    private double depth;
    private int width;
    private int height;
    private LauncherLens mesh;

    /*
     * Tint zero marks the panel whose baked UVs orient the standalone screen texture.
     */
    public void bind(JSONModel source, BakedModel baked, ItemContext context) {
        panel = null;
        var name = source.getTextures()
            .get("#gun");
        if (name == null || baked.isDynamic()) return;
        var atlas = Minecraft.getMinecraft()
            .getTextureMapBlocks();
        var texture = atlas.getAtlasSprite(name);
        if (texture == atlas.getAtlasSprite("missingno")) return;
        ModelQuadView found = null;
        try {
            for (var direction : ModelQuadFacing.VALUES) {
                context.quadFacing = direction;
                for (var quad : baked.getQuads(context)) {
                    if (quad.getColorIndex() != 0 || quad.celeritas$getSprite() != texture) continue;
                    if (found != null) return;
                    found = quad;
                }
            }
        } finally {
            context.reset();
        }
        if (found != null) panel = Panel.from(found, texture);
    }

    public boolean rendersScreen(ModelQuadView quad) {
        return panel != null && panel.face() == quad;
    }

    public void draw(ItemRenderType type, ItemStack stack) {
        boolean shadows = PortalCompatibility.renderingShadows();
        boolean firstPerson = !shadows && type == ItemRenderType.EQUIPPED_FIRST_PERSON;
        if (panel == null && !firstPerson) return;
        var settings = DoorControls.launcherSettings(stack);
        GL11.glPushMatrix();
        try (var pass = new UnlitPass()) {
            GL11.glDisable(GL11.GL_FOG);
            if (panel != null) display(settings, shadows);
            if (firstPerson) {
                GL11.glScaled(1.0 / 16, 1.0 / 16, 1.0 / 16);
                lens(settings);
            }
        } finally {
            GL11.glPopMatrix();
        }
    }

    private void display(DoorSettings size, boolean shadows) {
        GL11.glPushMatrix();
        GL11.glPushAttrib(
            GL11.GL_ENABLE_BIT | GL11.GL_CURRENT_BIT
                | GL11.GL_COLOR_BUFFER_BIT
                | GL11.GL_DEPTH_BUFFER_BIT
                | GL11.GL_POLYGON_BIT);
        try {
            GL11.glEnable(GL11.GL_TEXTURE_2D);
            GL11.glEnable(GL11.GL_ALPHA_TEST);
            GL11.glAlphaFunc(GL11.GL_GREATER, .1F);
            GL11.glColor4f(1, 1, 1, 1);
            var textures = Minecraft.getMinecraft()
                .getTextureManager();
            textures.bindTexture(SCREEN);
            GL11.glBegin(GL11.GL_QUADS);
            panel.vertex(0, 0, 0, 0);
            panel.vertex(0, 1, 0, 1);
            panel.vertex(1, 1, 1, 1);
            panel.vertex(1, 0, 1, 0);
            GL11.glEnd();
            if (shadows) return;

            GL11.glDepthMask(false);
            GL11.glTranslated(-0.02 / 16, 0, 0);
            GL11.glEnable(GL11.GL_POLYGON_OFFSET_FILL);
            GL11.glPolygonOffset(0, -1);
            textures.bindTexture(DIGITS);
            GL11.glBegin(GL11.GL_QUADS);
            drawNumber(size.width(), 2);
            drawNumber(size.height(), 14);
            GL11.glEnd();
        } finally {
            GL11.glPopAttrib();
            GL11.glPopMatrix();
        }
    }

    private void drawNumber(int value, int py) {
        if (value >= 10) drawDigit(value / 10, 22, py);
        drawDigit(value % 10, 30, py);
    }

    private void drawDigit(int digit, int px, int py) {
        double left = px / 40.0, right = (px + 8) / 40.0;
        double top = py / 26.0, bottom = (py + 11) / 26.0;
        double u0 = digit / 10.0, u1 = (digit + 1) / 10.0;
        panel.vertex(left, top, u0, 0);
        panel.vertex(left, bottom, u0, 1);
        panel.vertex(right, bottom, u1, 1);
        panel.vertex(right, top, u1, 0);
    }

    private void lens(DoorSettings size) {
        double seconds = FormationEffects.time();
        double dt = seconds - last;
        double rx = size.width() * .5 + 1.5, ry = size.height() * .62;
        double targetDepth = Math.max(2, Math.min(5, .65 * Math.min(rx, ry * 1.35)));
        if (last < 0 || dt < 0 || dt > .3) {
            start = seconds;
            radiusX = rx;
            radiusY = ry;
            depth = targetDepth;
            changed = seconds - .3;
        } else {
            if (width != size.width() || height != size.height()) changed = seconds;
            double blend = -Math.expm1(-dt / .071);
            radiusX += blend * (rx - radiusX);
            radiusY += blend * (ry - radiusY);
            depth += blend * (targetDepth - depth);
        }
        last = seconds;
        width = size.width();
        height = size.height();
        double alpha = Math.min(1, (seconds - start) / .25);
        if (alpha <= 0) return;
        double pulse = Math.min(1, (seconds - changed) / .3);
        double bounce = 1 + .11 * (1 - pulse) * Math.sin(pulse * Math.PI * 2);
        double dz = depth * .75 * .45;
        GL11.glTranslated(8, 7.75 + .25 * Math.sin(seconds * 2.1), .3 - 4.5 - dz);
        GL11.glRotated(14 * Math.sin(.9 * seconds), 0, 1, 0);
        GL11.glRotated(5 * Math.sin(.7 * seconds + 1.3), 1, 0, 0);
        GL11.glScaled(.75 * radiusX * bounce, .75 * radiusY * bounce, dz);
        GL11.glEnable(GL11.GL_DEPTH_TEST);
        int sx = Math.max(3, (int) Math.round(2 * radiusX));
        int sy = Math.max(3, (int) Math.round(2 * radiusY));
        if (mesh == null || !mesh.matches(sx, sy)) mesh = new LauncherLens(sx, sy);
        mesh.render(seconds, alpha);
    }
}
