package dev.immersiveportals.classic.client.render;

import java.nio.FloatBuffer;

import net.minecraft.block.BlockLiquid;
import net.minecraft.block.material.Material;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.Vec3;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.biome.BiomeGenBase;
import net.minecraftforge.client.IRenderHandler;

import org.lwjgl.opengl.GL11;

import dev.immersiveportals.classic.client.SceneLights;
import dev.immersiveportals.classic.client.SnapshotWorld;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;
import dev.immersiveportals.classic.mixins.early.AccessorPortalStars;
import dev.immersiveportals.classic.mixins.early.AccessorPortalWeather;
import dev.immersiveportals.classic.net.SceneMessage.Atmosphere;

public class PortalEnvironment {

    private static final WorldProviderSurface SURFACE = new WorldProviderSurface();
    private static final ResourceLocation SUN = new ResourceLocation("textures/environment/sun.png");
    private static final ResourceLocation MOON = new ResourceLocation("textures/environment/moon_phases.png");
    private static final ResourceLocation END_SKY = new ResourceLocation("textures/environment/end_sky.png");

    private final Atmosphere snapshot;
    private final SnapshotWorld lightmapWorld;
    private final boolean local;
    private final Vec3D eye;
    private final Vec3D forward;
    private final BiomeGenBase biome;
    private final float temperature;
    private final int eyeFluid;
    private final boolean sky;
    private final boolean endSky;
    private final PortalSky skySource;
    private final IRenderHandler skyRenderer;
    private final float partialTicks;
    private final float ambient;
    private final long time;
    private final long ticks;
    private final int eyeLight;
    private final float angle;
    private final float rain;
    private final PortalWeather weather;
    private final float thunder;
    private final int moon;
    private final float daylight;
    private final float red;
    private final float green;
    private final float blue;
    private final float skyRed;
    private final float skyGreen;
    private final float skyBlue;
    private final float starlight;
    private final float fogStart;
    private final float fogEnd;

    public PortalEnvironment(World current, PortalTerrain terrain, int dimension, Vec3D exit, PortalCamera camera,
        int radius, float partialTicks) {
        this(current, terrain, dimension, exit, camera, radius, partialTicks, null);
    }

    protected PortalEnvironment(World current, PortalTerrain terrain, int dimension, Vec3D exit, PortalCamera camera,
        int radius, float partialTicks, PortalSnapshot portal) {
        local = current.provider.dimensionId == dimension;
        eye = camera.eye();
        forward = camera.forward();
        var remote = local ? null : terrain.atmosphere(dimension);
        snapshot = local || remote != null ? remote : PortalCameraExit.sky(portal);
        sky = local ? !current.provider.hasNoSky : snapshot == null ? terrain.hasSky(dimension) : snapshot.sky();
        this.partialTicks = partialTicks;
        endSky = dimension == 1 && !sky;
        ambient = local ? current.provider.lightBrightnessTable[0] : brightness(dimension, 0);
        time = local ? current.getWorldTime() : snapshot == null ? terrain.worldTime(dimension) : snapshot.time();
        ticks = local ? current.getTotalWorldTime() : snapshot == null ? time : snapshot.ticks();
        angle = local ? current.getCelestialAngle(partialTicks)
            : snapshot == null ? SURFACE.calculateCelestialAngle(time, partialTicks) : snapshot.angle();
        moon = local ? current.getMoonPhase() : snapshot == null ? SURFACE.getMoonPhase(time) : snapshot.moon();
        rain = sky
            ? clamp(
                local ? current.getRainStrength(partialTicks)
                    : snapshot == null ? terrain.rainStrength(dimension) : snapshot.rain())
            : 0;
        weather = PortalWeather.create(terrain, dimension, eye, exit, rain);
        thunder = !sky ? 0 : local ? thunder(current) : snapshot == null ? 0 : snapshot.thunder();
        float storm = rain * thunder;
        var sample = sample(exit, portal);
        int x = (int) Math.floor(sample.x()), y = (int) Math.floor(sample.y()), z = (int) Math.floor(sample.z());
        boolean live = local && !current.getChunkFromChunkCoords(x >> 4, z >> 4)
            .isEmpty();
        var blocks = live ? current : terrain.blocks(dimension);
        lightmapWorld = snapshot != null && blocks instanceof SnapshotWorld world
            && world.provider.dimensionId == dimension ? world : null;
        var source = local ? current : lightmapWorld;
        skySource = source instanceof PortalSky.Source access ? access.ipclassic$skySource() : null;
        skyRenderer = skySource == null ? null : skySource.renderer();
        float flash = !sky ? 0 : local ? clamp(current.lastLightningBolt - partialTicks) : lightning() == null ? 0 : 1;
        float elevation = (float) Math.cos(angle * Math.PI * 2);
        biome = blocks == null ? null : blocks.getBiomeGenForCoords(x, z);
        temperature = biome == null ? 0 : biome.getFloatTemperature(x, y, z);
        var fallback = biomeSky(elevation, storm, flash);
        var custom = sky && skySource != null ? skySource.sample(sample, angle, partialTicks, fallback) : null;
        float darkness = clamp(0.75f - 2 * elevation);
        starlight = !sky ? 0
            : (1 - rain) * (custom != null ? custom.stars()
                : local ? current.getStarBrightness(partialTicks) : darkness * darkness * 0.5f);
        float sunlight = clamp(elevation * 2 + 0.2f) * (1 - 0.3125f * rain) * (1 - 0.3125f * storm);
        /*
         * Lightning overrides sky intensity in the lightmap, not the daylight used for its warm tint.
         */
        daylight = custom != null ? custom.sun()
            : local ? current.getSunBrightness(partialTicks) : !sky && snapshot == null ? 0.2f : 0.2f + 0.8f * sunlight;
        Vec3 fog = custom != null ? custom.fog()
            : local ? current.getFogColor(partialTicks) : remoteFog(dimension, sky, elevation);
        float dim = 1 - 0.5f * storm;
        red = (float) fog.xCoord * (1 - 0.5f * rain) * dim;
        green = (float) fog.yCoord * (1 - 0.5f * rain) * dim;
        blue = (float) fog.zCoord * (1 - 0.4f * rain) * dim;
        var color = custom == null ? fallback : custom.color();
        skyRed = (float) color.xCoord;
        skyGreen = (float) color.yCoord;
        skyBlue = (float) color.zCoord;
        eyeLight = blocks == null ? 0 : SceneLights.sample(blocks, x, y, z, 0);
        eyeFluid = fluid(blocks, x, y, z, sample.y() - y);
        float distance = (float) Math.max(
            0,
            exit.sub(camera.eye())
                .dot(camera.forward()));
        int horizon = Math.max(radius, PortalDistantTerrain.distanceChunks());
        fogStart = distance + horizon * (sky ? 9 : 5);
        fogEnd = distance + horizon * 16;
    }

    private Vec3 biomeSky(float elevation, float storm, float flash) {
        int color = !sky ? 0 : biome == null ? 0x78a7ff : biome.getSkyColorByTemp(temperature);
        float light = clamp(2 * elevation + 0.5f) / 255;
        float r = light * (color >> 16 & 255), g = light * (color >> 8 & 255), b = light * (color & 255);
        // Vanilla applies two successive weather blends, with rain-weighted thunder and a short lightning flash.
        float overcast = (r * 0.3f + g * 0.59f + b * 0.11f) * 0.6f;
        r += (overcast - r) * rain * 0.75f;
        g += (overcast - g) * rain * 0.75f;
        b += (overcast - b) * rain * 0.75f;
        float thundercloud = (r * 0.3f + g * 0.59f + b * 0.11f) * 0.2f;
        r += (thundercloud - r) * storm * 0.75f;
        g += (thundercloud - g) * storm * 0.75f;
        b += (thundercloud - b) * storm * 0.75f;
        return Vec3.createVectorHelper(
            r + (0.8f - r) * flash * 0.45f,
            g + (0.8f - g) * flash * 0.45f,
            b + (1 - b) * flash * 0.45f);
    }

    private Vec3D sample(Vec3D exit, PortalSnapshot portal) {
        if (exit.equals(eye)) return eye;
        if (portal == null) return exit.addScaled(forward, 0.001);
        /*
         * Turning at a grid-aligned exit must not move eye light or fluid sampling across a wall or floor.
         */
        var warp = portal.warp();
        var normal = portal.curved() ? portal.normalAt(
            warp.inverse()
                .applyPoint(exit))
            : portal.frame()
                .normal();
        var side = warp.applyDirection(normal);
        boolean back = portal.drawsBothSides() && side.dot(eye.sub(exit)) < 0;
        return exit.addScaled(side, back ? 0.001 : -0.001);
    }

    private static Vec3 remoteFog(int dimension, boolean sky, float elevation) {
        // Custom-color hooks on WorldProvider.getFogColor expect a live provider with a World.
        if (!sky) {
            return dimension == -1 ? Vec3.createVectorHelper(0.20, 0.03, 0.03)
                : Vec3.createVectorHelper(0.04, 0.03, 0.06);
        }
        float light = clamp(2 * elevation + 0.5f);
        float warm = 0.94f * light + 0.06f;
        return Vec3.createVectorHelper(0.75294f * warm, 0.84706f * warm, 0.91f * light + 0.09f);
    }

    private static int fluid(IBlockAccess blocks, int x, int y, int z, double height) {
        if (blocks == null) return 0;
        var block = blocks.getBlock(x, y, z);
        var material = block.getMaterial();
        if (material != Material.water && material != Material.lava) return 0;
        if (block instanceof BlockLiquid && blocks.getBlock(x, y + 1, z)
            .getMaterial() != material) {
            double surface = 1 - BlockLiquid.getLiquidHeightPercent(blocks.getBlockMetadata(x, y, z)) + 1.0 / 9;
            if (height >= surface) return 0;
        }
        return material == Material.water ? 1 : 2;
    }

    private static float clamp(float value) {
        return Math.max(0, Math.min(1, value));
    }

    private static float thunder(World world) {
        return world instanceof AccessorPortalWeather weather ? clamp(weather.ipclassic$thunderStrength())
            : world.isThundering() ? 1 : 0;
    }

    public long time() {
        return time;
    }

    public long ticks() {
        return ticks;
    }

    public float angle() {
        return angle;
    }

    public int moon() {
        return moon;
    }

    public float rain() {
        return rain;
    }

    public PortalWeather weather() {
        return weather;
    }

    public int eyeLight() {
        return eyeLight;
    }

    public int eyeFluid() {
        return eyeFluid;
    }

    public boolean local() {
        return local;
    }

    public Vec3D eye() {
        return eye;
    }

    public Vec3D forward() {
        return forward;
    }

    public BiomeGenBase biome() {
        return biome;
    }

    public float temperature() {
        return temperature;
    }

    public float thunder() {
        return thunder;
    }

    public Vec3D lightning() {
        return snapshot == null ? null : snapshot.lightning();
    }

    public boolean hasSky() {
        return sky;
    }

    protected boolean hasEndSky() {
        return endSky;
    }

    protected boolean hasSkyRenderer() {
        return skyRenderer != null;
    }

    protected boolean drawSkyRenderer(Minecraft client) {
        skyState();
        return skySource.render(client, skyRenderer, partialTicks);
    }

    public float ambient() {
        return ambient;
    }

    public float fogEnd() {
        return fogEnd;
    }

    public int shaderDistance() {
        // The inverse G-buffer model view already accounts for portal scale.
        return (int) Math.ceil(fogEnd);
    }

    public Vec3 skyColor() {
        return Vec3.createVectorHelper(skyRed, skyGreen, skyBlue);
    }

    public float brightness(int dimension, int level) {
        return snapshot == null ? Atmosphere.defaultBrightness(dimension, level) : snapshot.brightness(level);
    }

    public float daylight() {
        return daylight;
    }

    protected SnapshotWorld lightmapWorld() {
        return lightmapWorld;
    }

    public void clear(Minecraft mc, PortalCamera camera, FloatBuffer scratch) {
        GL11.glColorMask(true, true, true, true);
        GL11.glDepthMask(true);
        GL11.glClearDepth(1);
        GL11.glClearColor(red, green, blue, 1);
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
        if (!sky && !endSky && !hasSkyRenderer()) return;
        camera.applySky(scratch);
        if (hasSkyRenderer() && drawSkyRenderer(mc)) return;
        if (!sky && !endSky) return;
        if (endSky) {
            beginEndSky(mc);
            drawEndSky();
            return;
        }
        skyState();
        GL11.glDisable(GL11.GL_BLEND);
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glShadeModel(GL11.GL_SMOOTH);
        GL11.glBegin(GL11.GL_TRIANGLE_STRIP);
        for (int i = 0; i <= 24; i++) {
            double theta = Math.PI * i / 12;
            float x = 8 * (float) Math.cos(theta);
            float z = 8 * (float) Math.sin(theta);
            GL11.glColor3f(red, green, blue);
            GL11.glVertex3f(x, 0, z);
            GL11.glColor3f(skyRed, skyGreen, skyBlue);
            GL11.glVertex3f(x, 4, z);
        }
        GL11.glEnd();
        GL11.glColor3f(skyRed, skyGreen, skyBlue);
        GL11.glBegin(GL11.GL_TRIANGLE_FAN);
        GL11.glVertex3f(0, 4, 0);
        for (int i = 0; i <= 24; i++) {
            double theta = Math.PI * i / 12;
            GL11.glVertex3f(8 * (float) Math.cos(theta), 4, 8 * (float) Math.sin(theta));
        }
        GL11.glEnd();
        beginCelestials(0);
        if (PortalCompatibility.celestialBodies(false)) {
            sun(mc);
            moon(mc);
        }
        if (starsVisible()) stars(mc);
    }

    private static void skyState() {
        GL11.glDisable(GL11.GL_CULL_FACE);
        GL11.glDisable(GL11.GL_LIGHTING);
        GL11.glDisable(GL11.GL_FOG);
        GL11.glDisable(GL11.GL_ALPHA_TEST);
        GL11.glDisable(GL11.GL_DEPTH_TEST);
        GL11.glDepthMask(false);
        OpenGlHelper.setActiveTexture(OpenGlHelper.lightmapTexUnit);
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        OpenGlHelper.setActiveTexture(OpenGlHelper.defaultTexUnit);
    }

    protected void beginEndSky(Minecraft client) {
        skyState();
        GL11.glEnable(GL11.GL_TEXTURE_2D);
        GL11.glEnable(GL11.GL_BLEND);
        OpenGlHelper.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
        client.getTextureManager()
            .bindTexture(END_SKY);
        float tint = 40 / 255f;
        GL11.glColor4f(tint, tint, tint, 1);
    }

    protected void drawEndSky() {
        celestialBody(-10, 10, 0, 0, 16, 16);
        for (int face = 1; face < 6; face++) {
            GL11.glPushMatrix();
            if (face < 4) GL11.glRotatef(90 * face, 1, 0, 0);
            else GL11.glRotatef(face == 4 ? 90 : -90, 0, 0, 1);
            celestialBody(-10, 10, 0, 0, 16, 16);
            GL11.glPopMatrix();
        }
    }

    public void beginCelestials(float pathRotation) {
        skyState();
        GL11.glEnable(GL11.GL_TEXTURE_2D);
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE);
        GL11.glColor4f(1, 1, 1, 1 - rain);
        GL11.glRotatef(-90, 0, 1, 0);
        if (pathRotation != 0) GL11.glRotatef(pathRotation, 0, 0, 1);
        GL11.glRotatef(angle * 360, 1, 0, 0);
    }

    public void sun(Minecraft mc) {
        mc.getTextureManager()
            .bindTexture(SUN);
        celestialBody(10, 3, 0, 0, 1, 1);
    }

    public void moon(Minecraft mc) {
        mc.getTextureManager()
            .bindTexture(MOON);
        float u = moon % 4 * 0.25f;
        float v = moon / 4 * 0.5f;
        celestialBody(-10, 2, u + 0.25f, v, u, v + 0.5f);
    }

    public boolean starsVisible() {
        return starlight > 0 && PortalCompatibility.celestialBodies(true);
    }

    public void stars(Minecraft mc) {
        if (!(mc.renderGlobal instanceof AccessorPortalStars host) || host.ipclassic$starList() <= 0) return;
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glColor4f(starlight, starlight, starlight, starlight);
        // The native list has radius 100. Keep its angles even on a short portal lens.
        GL11.glScalef(0.1f, 0.1f, 0.1f);
        GL11.glCallList(host.ipclassic$starList());
    }

    private static void celestialBody(float y, float halfWidth, float u0, float v0, float u1, float v1) {
        GL11.glBegin(GL11.GL_QUADS);
        GL11.glTexCoord2f(u0, v0);
        GL11.glVertex3f(-halfWidth, y, -halfWidth);
        GL11.glTexCoord2f(u1, v0);
        GL11.glVertex3f(halfWidth, y, -halfWidth);
        GL11.glTexCoord2f(u1, v1);
        GL11.glVertex3f(halfWidth, y, halfWidth);
        GL11.glTexCoord2f(u0, v1);
        GL11.glVertex3f(-halfWidth, y, halfWidth);
        GL11.glEnd();
    }

    public void applyFog(FloatBuffer scratch) {
        scratch.clear();
        scratch.put(red)
            .put(green)
            .put(blue)
            .put(1)
            .flip();
        GL11.glFog(GL11.GL_FOG_COLOR, scratch);
        GL11.glFogi(GL11.GL_FOG_MODE, GL11.GL_LINEAR);
        GL11.glFogf(GL11.GL_FOG_START, fogStart);
        GL11.glFogf(GL11.GL_FOG_END, fogEnd);
        GL11.glEnable(GL11.GL_FOG);
    }
}
