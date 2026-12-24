package dev.immersiveportals.classic.client.render;

import java.util.Random;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.util.MathHelper;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import net.minecraft.world.biome.BiomeGenBase;

import org.lwjgl.opengl.GL11;

import dev.immersiveportals.classic.client.RemoteBlocks;
import dev.immersiveportals.classic.client.SceneLights;
import dev.immersiveportals.classic.core.math.Vec3D;

public class PortalWeather {

    private static final ResourceLocation RAIN = new ResourceLocation("textures/environment/rain.png");
    private static final ResourceLocation SNOW = new ResourceLocation("textures/environment/snow.png");
    private static final Random RANDOM = new Random();

    private final PortalTerrain terrain;
    private final int dimension;
    private final Vec3D eye;
    private final Vec3D anchor;
    private final float strength;

    private PortalWeather(PortalTerrain terrain, int dimension, Vec3D eye, Vec3D focus, float strength) {
        this.terrain = terrain;
        this.dimension = dimension;
        this.eye = eye;
        this.strength = strength;
        anchor = eye.distanceSquaredTo(focus) <= 64 ? eye : focus;
    }

    public static PortalWeather create(PortalTerrain terrain, int dimension, Vec3D eye, Vec3D focus, float strength) {
        return strength > 0.01F ? new PortalWeather(terrain, dimension, eye, focus, strength) : null;
    }

    public void draw(Minecraft mc, float partialTicks, boolean writeDepth) {
        if (mc.theWorld == null) return;
        World local = dimension == mc.theWorld.provider.dimensionId ? mc.theWorld : null;
        var remote = terrain.blocks(dimension);
        if (local == null && remote == null) return;
        int cx = MathHelper.floor_double(anchor.x());
        int cy = MathHelper.floor_double(anchor.y());
        int cz = MathHelper.floor_double(anchor.z());
        int radius = PortalCompatibility.weatherDistance(mc.gameSettings.fancyGraphics ? 6 : 4);
        if (radius <= 0) return;
        int tickCount = mc.renderViewEntity != null ? mc.renderViewEntity.ticksExisted
            : (int) mc.theWorld.getTotalWorldTime();
        float f5 = (float) tickCount + partialTicks;

        Tessellator tess = Tessellator.instance;
        int activeTex = -1;
        GL11.glPushAttrib(
            GL11.GL_ENABLE_BIT | GL11.GL_COLOR_BUFFER_BIT
                | GL11.GL_DEPTH_BUFFER_BIT
                | GL11.GL_CURRENT_BIT
                | GL11.GL_TEXTURE_BIT
                | GL11.GL_LIGHTING_BIT);
        try (var state = new PortalTessellatorState(tess)) {
            if (!state.prepare()) return;
            OpenGlHelper.setActiveTexture(OpenGlHelper.defaultTexUnit);
            GL11.glDisable(GL11.GL_CULL_FACE);
            GL11.glDisable(GL11.GL_LIGHTING);
            GL11.glEnable(GL11.GL_TEXTURE_2D);
            GL11.glEnable(GL11.GL_DEPTH_TEST);
            GL11.glDepthMask(writeDepth);
            GL11.glEnable(GL11.GL_BLEND);
            if (PortalRenderer.cameraForeground(mc)) PortalRenderer.blendForeground();
            else OpenGlHelper.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
            GL11.glEnable(GL11.GL_ALPHA_TEST);
            GL11.glAlphaFunc(GL11.GL_GREATER, 0.1F);
            GL11.glNormal3f(0, 1, 0);
            GL11.glColor4f(1.0F, 1.0F, 1.0F, 1.0F);

            for (int z = cz - radius; z <= cz + radius; z++) {
                int column = Integer.MIN_VALUE;
                IBlockAccess blocks = null;
                for (int x = cx - radius; x <= cx + radius; x++) {
                    if (column != (x >> 4)) {
                        column = x >> 4;
                        blocks = source(local, remote, column, z >> 4, cy - radius);
                    }
                    if (blocks == null) continue;
                    BiomeGenBase biome = blocks.getBiomeGenForCoords(x, z);
                    if (biome == null || (!biome.canSpawnLightningBolt() && !biome.getEnableSnow())) continue;

                    int precipY = precipitationHeight(blocks, x, z);
                    int y0 = Math.max(cy - radius, precipY);
                    int y1 = Math.max(cy + radius, precipY);
                    if (y0 >= y1) continue;
                    int lightY = Math.max(precipY, cy);

                    float temp = biome.getFloatTemperature(x, y0, z);
                    if (local != null) temp = local.getWorldChunkManager()
                        .getTemperatureAtHeight(temp, precipY);
                    boolean snow = temp < 0.15F;

                    double dx = (x + 0.5) - anchor.x();
                    double dz = (z + 0.5) - anchor.z();
                    float distance = (float) ((dx * dx + dz * dz) / (radius * radius));
                    float alpha = ((1.0F - distance) * (snow ? 0.3F : 0.5F) + 0.5F) * strength;
                    if (alpha <= 0.01F) continue;

                    // The exit can be far from the virtual eye. Face the eye even when the grid follows the exit.
                    double px = x + 0.5 - eye.x(), pz = z + 0.5 - eye.z();
                    double length = Math.sqrt(px * px + pz * pz);
                    if (length < 0.0001) continue;
                    double rx = -0.5 * pz / length, rz = 0.5 * px / length;
                    RANDOM.setSeed(x * x * 3121 + x * 45238971 ^ z * z * 418711 + z * 13761);
                    int brightness = SceneLights.sample(blocks, x, Math.max(0, Math.min(255, lightY)), z, 0);
                    int texture = snow ? 1 : 0;
                    if (activeTex != texture) {
                        if (activeTex >= 0) {
                            activeTex = -1;
                            tess.draw();
                        }
                        mc.getTextureManager()
                            .bindTexture(snow ? SNOW : RAIN);
                        tess.startDrawingQuads();
                        activeTex = texture;
                    }
                    float u = 0;
                    float v;
                    if (!snow) {
                        v = ((float) (tickCount + x * x * 3121 + x * 45238971 + z * z * 418711 + z * 13761 & 31)
                            + partialTicks) / 32.0F * (3.0F + RANDOM.nextFloat());
                    } else {
                        float vFall = ((float) (tickCount & 511) + partialTicks) / 512.0F;
                        u = RANDOM.nextFloat() + f5 * 0.01F * (float) RANDOM.nextGaussian();
                        v = vFall + RANDOM.nextFloat() + f5 * (float) RANDOM.nextGaussian() * 0.001F;
                        brightness = (brightness * 3 + 15728880) / 4;
                    }
                    tess.setBrightness(brightness);
                    tess.setColorRGBA_F(1.0F, 1.0F, 1.0F, alpha);
                    // Subtract in double precision before submitting positions to the tessellator.
                    double bottom = y0 - eye.y(), top = y1 - eye.y();
                    tess.addVertexWithUV(px - rx, bottom, pz - rz, u, y0 * 0.25 + v);
                    tess.addVertexWithUV(px + rx, bottom, pz + rz, u + 1, y0 * 0.25 + v);
                    tess.addVertexWithUV(px + rx, top, pz + rz, u + 1, y1 * 0.25 + v);
                    tess.addVertexWithUV(px - rx, top, pz - rz, u, y1 * 0.25 + v);
                }
            }
            if (activeTex >= 0) tess.draw();
        } finally {
            GL11.glPopAttrib();
        }
    }

    private IBlockAccess source(World local, IBlockAccess remote, int x, int z, int bottom) {
        if (local != null && !local.getChunkFromChunkCoords(x, z)
            .isEmpty()) return local;
        if (remote == null || !terrain.hasColumn(dimension, x, z)) return null;
        // A missing section above the visible rain may still contain a roof.
        if (remote instanceof RemoteBlocks snapshot && bottom < 256
            && snapshot.pendingSections(x, z) >>> Math.max(0, bottom >> 4) != 0) return null;
        return remote;
    }

    private static int precipitationHeight(IBlockAccess blocks, int x, int z) {
        if (blocks instanceof World world) return world.getPrecipitationHeight(x, z);
        for (int y = 255; y > 0; y--) {
            var mat = blocks.getBlock(x, y, z)
                .getMaterial();
            if (mat.blocksMovement() || mat.isLiquid()) return y + 1;
        }
        return -1;
    }
}
