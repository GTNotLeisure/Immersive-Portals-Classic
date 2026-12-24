package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.gtnewhorizons.angelica.dynamiclights.DynamicLights;
import com.gtnewhorizons.angelica.dynamiclights.IDynamicLightWorldRenderer;

import dev.immersiveportals.classic.client.render.PortalRenderer;

@Mixin(value = DynamicLights.class, remap = false)
public abstract class MixinPortalDynamicLights {

    @Inject(
        method = { "scheduleChunkRebuild(Lcom/gtnewhorizons/angelica/dynamiclights/IDynamicLightWorldRenderer;III)V",
            "scheduleChunkRebuildForRemoval(Lcom/gtnewhorizons/angelica/dynamiclights/IDynamicLightWorldRenderer;III)V" },
        at = @At("HEAD"),
        require = 0)
    private static void ipclassic$lightSection(IDynamicLightWorldRenderer renderer, int x, int y, int z,
        CallbackInfo ci) {
        if (renderer != null && renderer == DynamicLights.getActiveRenderer()) PortalRenderer.lightChanged(x, y, z);
    }
}
