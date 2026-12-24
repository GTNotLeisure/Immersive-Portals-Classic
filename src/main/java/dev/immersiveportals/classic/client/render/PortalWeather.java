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

import com.gtnewhorizons.angelica.config.AngelicaConfig;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.client.ClientPortals;
import dev.immersiveportals.classic.client.RemoteBlocks;
import dev.immersiveportals.classic.client.SceneLights;
import dev.immersiveportals.classic.client.render.PortalRainColumns.Fall;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.core.math.Vec3D;

public class PortalWeather {

    public interface Clock {

        int ipclassic$weatherTicks();
    }

    private static final ResourceLocation RAIN = new ResourceLocation("textures/environment/rain.png");
    private static final ResourceLocation SNOW = new ResourceLocation("textures/environment/snow.png");
    private static final Random RANDOM = new Random();

    private final PortalTerrain terrain;
    private final int dimension;
    private final Vec3D eye;
    private final Vec3D anchor;
    private final float strength;
    private final int radius;
    private final PortalRainColumns columns;
    private final boolean nativePass;
    private final boolean instanced;
    private final int tickCount;

    private PortalWeather(PortalTerrain terrain, int dimension, Vec3D eye, Vec3D anchor, float strength, int radius,
        PortalRainColumns columns, boolean nativePass, int tickCount) {
        this.terrain = terrain;
        this.dimension = dimension;
        this.eye = eye;
        this.anchor = anchor;
        this.strength = strength;
        this.radius = radius;
        this.columns = columns;
        this.nativePass = nativePass;
        this.instanced = Mods.angelicaRenderer() && instancedWeather();
        this.tickCount = tickCount;
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private static boolean instancedWeather() {
        return AngelicaConfig.enableInstancedWeather;
    }

    public static PortalWeather create(PortalTerrain terrain, int dimension, Vec3D eye, Vec3D focus, float strength) {
        var mc = Minecraft.getMinecraft();
        int radius = PortalCompatibility.weatherDistance(mc.gameSettings.fancyGraphics ? 6 : 4);
        if (radius <= 0) return null;
        var anchor = eye.distanceSquaredTo(focus) <= 64 ? eye : focus;
        var blocks = mc.theWorld != null && mc.theWorld.provider.dimensionId == dimension ? mc.theWorld
            : terrain.blocks(dimension);
        var columns = blocks instanceof World world ? PortalRainColumns.collect(
            world,
            MathHelper.floor_double(anchor.x()),
            MathHelper.floor_double(anchor.y()),
            MathHelper.floor_double(anchor.z()),
            radius) : null;
        if (strength <= 0.01F && (columns == null || columns.falls()
            .isEmpty())) return null;
        int ticks = ((Clock) mc.entityRenderer).ipclassic$weatherTicks();
        return new PortalWeather(terrain, dimension, eye, anchor, strength, radius, columns, false, ticks);
    }

    protected static PortalWeather primary(Minecraft mc, float partialTicks, float strength, int radius,
        PortalRainColumns columns) {
        var viewer = mc.renderViewEntity;
        var position = new Vec3D(viewer.posX, viewer.posY, viewer.posZ);
        var last = new Vec3D(viewer.lastTickPosX, viewer.lastTickPosY, viewer.lastTickPosZ);
        var world = mc.theWorld;
        int tick = ((Clock) mc.entityRenderer).ipclassic$weatherTicks();
        return new PortalWeather(
            ClientPortals.terrain(),
            world.provider.dimensionId,
            last.lerp(position, partialTicks),
            position,
            strength,
            radius,
            columns,
            true,
            tick);
    }

    public void draw(Minecraft mc, float partialTicks, boolean writeDepth) {
        if (mc.theWorld == null) return;
        World local = dimension == mc.theWorld.provider.dimensionId ? mc.theWorld : null;
        var remote = terrain.blocks(dimension);
        if (local == null && remote == null) return;
        int cx = MathHelper.floor_double(anchor.x());
        int cy = MathHelper.floor_double(anchor.y());
        int cz = MathHelper.floor_double(anchor.z());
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
            if (!nativePass) GL11.glDepthMask(writeDepth);
            GL11.glEnable(GL11.GL_BLEND);
            if (PortalRenderer.cameraForeground(mc)) PortalRenderer.blendForeground();
            else OpenGlHelper.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
            GL11.glEnable(GL11.GL_ALPHA_TEST);
            GL11.glAlphaFunc(GL11.GL_GREATER, 0.1F);
            GL11.glNormal3f(0, 1, 0);
            GL11.glColor4f(1.0F, 1.0F, 1.0F, 1.0F);

            if (strength > 0) {
                for (int z = cz - radius; z <= cz + radius; z++) {
                    int column = Integer.MIN_VALUE;
                    IBlockAccess blocks = null;
                    for (int x = cx - radius; x <= cx + radius; x++) {
                        double stop = columns == null ? -1 : columns.limit(x, z);
                        /*
                         * Native renderers stop on integral heights. Fill the fractional strip up to their first
                         * vertex.
                         */
                        if (nativePass && (stop <= 0 || stop == Math.ceil(stop))) continue;
                        if (column != (x >> 4)) {
                            column = x >> 4;
                            blocks = source(local, remote, column, z >> 4, cy - radius);
                        }
                        if (blocks == null) continue;
                        BiomeGenBase biome = blocks.getBiomeGenForCoords(x, z);
                        if (biome == null || !biome.canSpawnLightningBolt() && !biome.getEnableSnow()) continue;
                        int precipY = precipitationHeight(blocks, x, z);
                        double y0 = Math.max(Math.max(cy - radius, precipY), stop);
                        double y1 = nativePass ? Math.min(cy + radius, Math.ceil(stop)) : cy + radius;
                        if (y0 >= y1) continue;
                        float temp = biome.getFloatTemperature(x, MathHelper.floor_double(y0), z);
                        if (local != null) temp = local.getWorldChunkManager()
                            .getTemperatureAtHeight(temp, precipY);
                        activeTex = emit(
                            mc,
                            partialTicks,
                            activeTex,
                            blocks,
                            x,
                            z,
                            y0,
                            y1,
                            Math.max(precipY, cy),
                            temp < 0.15F,
                            strength,
                            null);
                    }
                }
            }
            if (columns != null) {
                for (var fall : columns.falls()) {
                    int lightY = MathHelper.floor_double(Math.max(fall.bottom(), Math.min(cy, fall.top() - 0.001)));
                    activeTex = emit(
                        mc,
                        partialTicks,
                        activeTex,
                        local == null ? remote : local,
                        fall.x(),
                        fall.z(),
                        fall.bottom(),
                        fall.top(),
                        lightY,
                        fall.snow(),
                        fall.strength(),
                        fall);
                }
            }
            if (activeTex >= 0) tess.draw();
        } finally {
            GL11.glPopAttrib();
        }
    }

    private int emit(Minecraft mc, float partialTicks, int activeTex, IBlockAccess blocks, int x, int z, double y0,
        double y1, int lightY, boolean snow, float intensity, Fall fall) {
        var tess = Tessellator.instance;
        float f5 = tickCount + partialTicks;
        double dx = (x + 0.5) - anchor.x();
        double dz = (z + 0.5) - anchor.z();
        float distance = (float) ((dx * dx + dz * dz) / (radius * radius));
        float alpha = ((1.0F - distance) * (snow ? 0.3F : 0.5F) + 0.5F) * intensity;
        if (alpha <= 0.01F) return activeTex;

        double px = x + 0.5 - eye.x(), pz = z + 0.5 - eye.z();
        boolean nativeStrip = nativePass && fall == null;
        double axisX = nativeStrip ? x - MathHelper.floor_double(anchor.x()) : px;
        double axisZ = nativeStrip ? z - MathHelper.floor_double(anchor.z()) : pz;
        double length = Math.sqrt(axisX * axisX + axisZ * axisZ);
        if (length < 0.0001) return activeTex;
        double rx = -0.5 * axisZ / length, rz = 0.5 * axisX / length;
        int brightness = SceneLights.sample(blocks, x, Math.max(0, Math.min(255, lightY)), z, 0);
        double bottom = y0 - eye.y(), top = y1 - eye.y();
        /*
         * Continue the source column's texture and animation through the opening, including scaled portals.
         */
        if (fall != null) {
            x = fall.sourceX();
            z = fall.sourceZ();
            y0 = fall.sourceBottom();
            y1 = fall.sourceTop();
        }
        long seed = (long) x * x * 3121 + x * 45238971L ^ (long) z * z * 418711 + z * 13761L;
        RANDOM.setSeed(instanced ? seed : (int) seed);
        int texture = snow ? 1 : 0;
        if (activeTex != texture) {
            if (activeTex >= 0) tess.draw();
            mc.getTextureManager()
                .bindTexture(snow ? SNOW : RAIN);
            tess.startDrawingQuads();
            activeTex = texture;
        }
        float u = 0;
        float v;
        if (!snow) {
            v = ((float) (tickCount + x * x * 3121 + x * 45238971 + z * z * 418711 + z * 13761 & 31) + partialTicks)
                / 32.0F
                * (3.0F + RANDOM.nextFloat());
        } else {
            float vFall = ((float) (tickCount & 511) + partialTicks) / 512.0F;
            u = RANDOM.nextFloat() + f5 * 0.01F * (float) RANDOM.nextGaussian();
            v = vFall + RANDOM.nextFloat() + f5 * (float) RANDOM.nextGaussian() * 0.001F;
            brightness = (brightness * 3 + 15728880) / 4;
        }
        tess.setBrightness(brightness);
        tess.setColorRGBA_F(1.0F, 1.0F, 1.0F, alpha);
        tess.addVertexWithUV(px - rx, bottom, pz - rz, u, y0 * 0.25 + v);
        tess.addVertexWithUV(px + rx, bottom, pz + rz, u + 1, y0 * 0.25 + v);
        tess.addVertexWithUV(px + rx, top, pz + rz, u + 1, y1 * 0.25 + v);
        tess.addVertexWithUV(px - rx, top, pz - rz, u, y1 * 0.25 + v);
        return activeTex;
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
