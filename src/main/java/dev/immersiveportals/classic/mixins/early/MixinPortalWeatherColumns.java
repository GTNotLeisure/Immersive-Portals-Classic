package dev.immersiveportals.classic.mixins.early;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import com.gtnewhorizons.angelica.render.WeatherColumns;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;

import dev.immersiveportals.classic.client.render.PortalRainColumns;

@Pseudo
@Mixin(value = WeatherColumns.class, remap = false)
public abstract class MixinPortalWeatherColumns {

    @Shadow
    private int[] keyX;

    @Shadow
    private int[] keyZ;

    @ModifyReturnValue(method = "heightAtSlot", at = @At("RETURN"), require = 0)
    private int ipclassic$height(int original, int slot) {
        return PortalRainColumns.height(keyX[slot], keyZ[slot], original);
    }

    @ModifyReturnValue(method = "heightAt", at = @At("RETURN"), require = 0)
    private int ipclassic$impact(int original, int x, int z) {
        return PortalRainColumns.impact(x, z, original);
    }

    /*
     * The instanced mesh must be refreshed when a portal moves or closes, even if the native heights are unchanged.
     */
    @ModifyReturnValue(method = "revision", at = @At("RETURN"), require = 0)
    private int ipclassic$revision(int original) {
        return PortalRainColumns.revision(original);
    }
}
