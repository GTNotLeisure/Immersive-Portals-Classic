package dev.immersiveportals.classic.mixins.late;

import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.gtnewhorizons.angelica.rendering.tesr.TesrLightCache;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;

import dev.immersiveportals.classic.client.render.PortalRenderAccess;

@Mixin(value = TesrLightCache.class, remap = false)
public abstract class MixinPortalTileLighting {

    /**
     * Nested TESRs can call the dispatcher again. Its per-tick cache keys only by XYZ in the primary world.
     */
    @ModifyExpressionValue(
        method = "getLightBrightnessForSkyBlocks",
        at = @At(value = "INVOKE", target = "Lcom/gtnewhorizons/angelica/glsm/GLStateManager;isMainThread()Z"))
    private static boolean ipclassic$cachePrimaryLight(boolean eligible, World world, int x, int y, int z,
        int minimum) {
        // The native uncached branch queries the supplied world directly, including any portal light override.
        return eligible && PortalRenderAccess.cacheTileLight(world);
    }
}
