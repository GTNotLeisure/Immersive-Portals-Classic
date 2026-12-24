package dev.immersiveportals.classic.client.render;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.potion.Potion;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;

import com.gtnewhorizons.angelica.config.AngelicaConfig;
import com.prupe.mcpatcher.cc.Lightmap;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.client.SnapshotWorld;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.mixins.early.AccessorPortalLightmap;
import jss.notfine.config.MCPatcherForgeConfig;

public class PortalLightmap implements AutoCloseable {

    public interface Updater {

        public boolean ipclassic$updatePortalLightmap(SnapshotWorld world, DynamicTexture target, float sun,
            float partialTicks);
    }

    private final float[] light = new float[16];
    private DynamicTexture texture;
    private boolean valid;
    private boolean nativeUnavailable;
    private boolean customUnavailable;
    private Class<?> failedProvider;
    private boolean snapshot;
    private int source;
    private int dimension;
    private float sunlight;
    private float gamma;
    private float nightVision;
    private float torchStrength;
    private float bossTint;
    private boolean lightning;

    public void bind(Minecraft mc, int target, PortalEnvironment environment, float partialTicks) {
        if (target == mc.theWorld.provider.dimensionId) {
            mc.entityRenderer.enableLightmap(partialTicks);
            return;
        }
        bindRemote(mc, target, environment, partialTicks, true);
    }

    /**
     * Angelica samples unit 1 in the shadow pass even with fixed-function texturing disabled.
     */
    protected void bindShadow(Minecraft mc, int target, PortalEnvironment environment, float partialTicks) {
        if (target != mc.theWorld.provider.dimensionId) bindRemote(mc, target, environment, partialTicks, false);
    }

    private void bindRemote(Minecraft mc, int target, PortalEnvironment environment, float partialTicks,
        boolean enable) {
        OpenGlHelper.setActiveTexture(OpenGlHelper.lightmapTexUnit);
        try {
            var world = environment.lightmapWorld();
            float level = environment.daylight();
            if (world != null && world.provider.getClass() == failedProvider) world = null;
            if (world != null) {
                try {
                    float sun = world.getSunBrightness(1);
                    if (Float.isFinite(sun)) level = sun;
                    else world = null;
                } catch (RuntimeException | LinkageError failure) {
                    failedProvider = world.provider.getClass();
                    world = null;
                    ImmersivePortals.LOG.warn("Using snapshot daylight for provider {}", failedProvider, failure);
                }
            }
            boolean changed = false;
            for (int i = 0; i < light.length; i++) {
                float value = environment.brightness(target, i);
                if (light[i] == value) continue;
                light[i] = value;
                changed = true;
            }
            var renderer = (AccessorPortalLightmap) mc.entityRenderer;
            float vision = mc.thePlayer.isPotionActive(Potion.nightVision)
                ? renderer.ipclassic$nightVision(mc.thePlayer, partialTicks)
                : 0;
            float torch = renderer.ipclassic$torchFlicker() * 0.1f + 1.5f;
            float boss = renderer.ipclassic$bossColor();
            float previous = renderer.ipclassic$previousBossColor();
            float tint = boss > 0 ? previous + (boss - previous) * partialTicks : 0;
            boolean flash = environment.hasSky() && environment.lightning() != null;
            if (!valid || changed
                || snapshot != (world != null)
                || source != mc.theWorld.provider.dimensionId
                || dimension != target
                || sunlight != level
                || gamma != mc.gameSettings.gammaSetting
                || nightVision != vision
                || torchStrength != torch
                || bossTint != tint
                || lightning != flash) {
                valid = false;
                snapshot = world != null;
                source = mc.theWorld.provider.dimensionId;
                dimension = target;
                sunlight = level;
                gamma = mc.gameSettings.gammaSetting;
                nightVision = vision;
                torchStrength = torch;
                bossTint = tint;
                lightning = flash;
                upload(mc, world, partialTicks);
                valid = true;
            } else GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture.getGlTextureId());
            if (enable) GL11.glEnable(GL11.GL_TEXTURE_2D);
            GL11.glMatrixMode(GL11.GL_TEXTURE);
            GL11.glLoadIdentity();
            GL11.glScalef(1 / 256.0f, 1 / 256.0f, 1 / 256.0f);
            GL11.glTranslatef(8, 8, 8);
        } finally {
            GL11.glMatrixMode(GL11.GL_MODELVIEW);
            OpenGlHelper.setActiveTexture(OpenGlHelper.defaultTexUnit);
        }
    }

    private void upload(Minecraft mc, SnapshotWorld world, float partialTicks) {
        int previous = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        try {
            if (texture == null) texture = new DynamicTexture(16, 16);
            if (world == null || !updateNative(mc, world, partialTicks)) {
                OpenGlHelper.setActiveTexture(OpenGlHelper.lightmapTexUnit);
                updateFallback();
            }
            /*
             * Texture hooks can change both the active unit and its binding.
             */
            OpenGlHelper.setActiveTexture(OpenGlHelper.lightmapTexUnit);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture.getGlTextureId());
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        } catch (RuntimeException | Error failure) {
            OpenGlHelper.setActiveTexture(OpenGlHelper.lightmapTexUnit);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, previous);
            throw failure;
        }
    }

    private boolean updateNative(Minecraft mc, SnapshotWorld world, float partialTicks) {
        if (Mods.RPLE.isModLoaded()) return false;
        if (!customUnavailable && Mods.angelicaRenderer()) {
            try {
                if (customLightmap(mc, world, partialTicks)) {
                    OpenGlHelper.setActiveTexture(OpenGlHelper.lightmapTexUnit);
                    texture.updateDynamicTexture();
                    return true;
                }
            } catch (RuntimeException | LinkageError failure) {
                customUnavailable = true;
                ImmersivePortals.LOG.warn("Custom portal lightmaps unavailable until resource reload", failure);
            }
        }
        if (nativeUnavailable || !(mc.entityRenderer instanceof Updater updater)) return false;
        try (var ignored = PortalRenderAccess.enter(world)) {
            OpenGlHelper.setActiveTexture(OpenGlHelper.lightmapTexUnit);
            return updater.ipclassic$updatePortalLightmap(world, texture, sunlight, partialTicks);
        } catch (RuntimeException | LinkageError failure) {
            nativeUnavailable = true;
            ImmersivePortals.LOG.warn("Using fallback portal lightmaps until resource reload", failure);
            return false;
        }
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private boolean customLightmap(Minecraft mc, SnapshotWorld world, float partialTicks) {
        return AngelicaConfig.enableMCPatcherForgeFeatures && MCPatcherForgeConfig.CustomColors.enabled
            && MCPatcherForgeConfig.CustomColors.lightmaps
            && Lightmap.computeLightmap(mc.entityRenderer, world, texture.getTextureData(), partialTicks);
    }

    private void updateFallback() {
        float sun = sunlight;
        int[] pixels = texture.getTextureData();
        for (int i = 0; i < pixels.length; i++) {
            float sky = light[i >> 4] * (lightning ? 1 : 0.05f + 0.95f * sun);
            float warmSky = sky * (0.35f + 0.65f * sun);
            float torch = light[i & 15] * torchStrength;
            float greenTorch = torch * (0.36f * torch + 0.64f);
            float blueTorch = torch * (0.6f * torch * torch + 0.4f);
            float red = 0.03f + 0.96f * (warmSky + torch);
            float green = 0.03f + 0.96f * (warmSky + greenTorch);
            float blue = 0.03f + 0.96f * (sky + blueTorch);
            if (dimension == 1) {
                red = 0.22f + 0.75f * torch;
                green = 0.28f + 0.75f * greenTorch;
                blue = 0.25f + 0.75f * blueTorch;
            } else if (bossTint != 0) {
                red *= 1 - 0.3f * bossTint;
                green *= 1 - 0.4f * bossTint;
                blue *= 1 - 0.4f * bossTint;
            }
            float scale = nightVision == 0 ? 1 : 1 - nightVision + nightVision / Math.max(red, Math.max(green, blue));
            pixels[i] = 0xff000000 | channel(red * scale) << 16 | channel(green * scale) << 8 | channel(blue * scale);
        }
        texture.updateDynamicTexture();
    }

    private int channel(float light) {
        float value = Math.min(1, light);
        float inverse = 1 - value;
        float bright = 1 - inverse * inverse * inverse * inverse;
        float result = 0.03f + 0.96f * (value + (bright - value) * gamma);
        return (int) (255 * Math.max(0, Math.min(1, result)));
    }

    @Override
    public void close() {
        valid = false;
        nativeUnavailable = false;
        customUnavailable = false;
        failedProvider = null;
        if (texture != null) {
            texture.deleteGlTexture();
            texture = null;
        }
    }
}
