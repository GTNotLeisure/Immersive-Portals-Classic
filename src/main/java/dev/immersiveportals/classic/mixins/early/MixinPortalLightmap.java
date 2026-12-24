package dev.immersiveportals.classic.mixins.early;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.world.WorldProvider;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;

import dev.immersiveportals.classic.client.SnapshotWorld;
import dev.immersiveportals.classic.client.render.PortalLightmap;

@Mixin(value = EntityRenderer.class, priority = 900)
public abstract class MixinPortalLightmap implements PortalLightmap.Updater {

    @Shadow
    private Minecraft mc;

    @Shadow
    @Final
    @Mutable
    private DynamicTexture lightmapTexture;

    @Shadow
    @Final
    @Mutable
    private int[] lightmapColors;

    @Shadow
    private boolean lightmapUpdateNeeded;

    @Unique
    private SnapshotWorld ipclassic$lightWorld;

    @Unique
    private float ipclassic$daylight;

    @Unique
    private int ipclassic$samples;

    @Override
    public boolean ipclassic$updatePortalLightmap(SnapshotWorld world, DynamicTexture target, float sun,
        float partialTicks) {
        if (ipclassic$lightWorld != null || mc == null
            || !mc.func_152345_ab()
            || mc.entityRenderer != (Object) this
            || mc.theWorld == null
            || mc.thePlayer == null
            || world == null
            || target == null
            || world.provider.dimensionId == mc.theWorld.provider.dimensionId
            || world.provider.worldObj != world
            || !Float.isFinite(sun)
            || lightmapTexture == null
            || lightmapColors == null
            || lightmapColors.length != 256
            || lightmapTexture.getTextureData() != lightmapColors
            || target == lightmapTexture
            || target.getTextureData() == lightmapColors
            || target.getTextureData().length != 256) return false;
        /*
         * Isolate both mutable fields across color hooks without rebinding the client world.
         */
        var hostTexture = lightmapTexture;
        var hostColors = lightmapColors;
        boolean dirty = lightmapUpdateNeeded;
        try {
            ipclassic$lightWorld = world;
            ipclassic$daylight = sun;
            lightmapTexture = target;
            lightmapColors = target.getTextureData();
            lightmapUpdateNeeded = true;
            ((AccessorPortalLightmap) this).ipclassic$updateLightmap(partialTicks);
            return ipclassic$samples == 7 && !lightmapUpdateNeeded;
        } finally {
            lightmapTexture = hostTexture;
            lightmapColors = hostColors;
            lightmapUpdateNeeded = dirty;
            ipclassic$lightWorld = null;
            ipclassic$daylight = 0;
            ipclassic$samples = 0;
        }
    }

    /*
     * The owner is World in the distributed client and WorldClient in the recompiled client.
     */
    @ModifyExpressionValue(
        method = "updateLightmap",
        at = { @At(value = "FIELD", target = "Lnet/minecraft/world/World;provider:Lnet/minecraft/world/WorldProvider;"),
            @At(
                value = "FIELD",
                target = "Lnet/minecraft/client/multiplayer/WorldClient;provider:Lnet/minecraft/world/WorldProvider;",
                remap = false) },
        require = 0)
    private WorldProvider ipclassic$lightProvider(WorldProvider original) {
        if (ipclassic$lightWorld == null) return original;
        ipclassic$samples |= 1;
        return ipclassic$lightWorld.provider;
    }

    @ModifyExpressionValue(
        method = "updateLightmap",
        at = { @At(value = "INVOKE", target = "Lnet/minecraft/world/World;getSunBrightness(F)F"),
            @At(
                value = "INVOKE",
                target = "Lnet/minecraft/client/multiplayer/WorldClient;getSunBrightness(F)F",
                remap = false) },
        require = 0)
    private float ipclassic$lightSun(float original) {
        if (ipclassic$lightWorld == null) return original;
        ipclassic$samples |= 2;
        return ipclassic$daylight;
    }

    @ModifyExpressionValue(
        method = "updateLightmap",
        at = { @At(value = "FIELD", target = "Lnet/minecraft/world/World;lastLightningBolt:I"),
            @At(
                value = "FIELD",
                target = "Lnet/minecraft/client/multiplayer/WorldClient;lastLightningBolt:I",
                remap = false) },
        require = 0)
    private int ipclassic$lightning(int original) {
        if (ipclassic$lightWorld == null) return original;
        ipclassic$samples |= 4;
        return ipclassic$lightWorld.lastLightningBolt;
    }
}
