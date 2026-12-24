package dev.immersiveportals.classic.mixins.late;

import net.minecraft.world.World;
import net.minecraft.world.biome.BiomeGenBase;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;

import dev.immersiveportals.classic.portal.PortalWeatherPath;
import forestry.core.tiles.IClimatised;
import forestry.farming.multiblock.FarmController;
import forestry.farming.multiblock.FarmHydrationManager;

@Mixin(value = FarmHydrationManager.class, remap = false)
public abstract class MixinPortalFarmRain {

    @Shadow
    @Final
    private IClimatised climatised;

    @ModifyExpressionValue(
        method = "updateServer",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;isRaining()Z", remap = true),
        require = 1)
    private boolean ipclassic$rain(boolean original, World world, BiomeGenBase biome,
        @Share("ipclassic$farm") LocalRef<PortalWeatherPath> weather) {
        if (!(climatised instanceof FarmController farm) || !PortalWeatherPath.active(world)) return original;
        var center = farm.getCoords();
        var path = PortalWeatherPath.trace(world, center[0], center[1] + 1, center[2]);
        weather.set(path);
        return path == null ? original : path.raining() || path.snowing();
    }

    @ModifyExpressionValue(
        method = "updateServer",
        at = @At(
            value = "INVOKE",
            target = "Lforestry/api/core/BiomeHelper;canRainOrSnow(Lnet/minecraft/world/biome/BiomeGenBase;)Z"),
        require = 1)
    private boolean ipclassic$climate(boolean original, @Share("ipclassic$farm") LocalRef<PortalWeatherPath> weather) {
        return weather.get() == null ? original
            : weather.get()
                .precipitationPossible();
    }
}
