package dev.immersiveportals.classic.mixins.late;

import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;

import dev.immersiveportals.classic.portal.PortalWeatherPath;
import gregtech.api.interfaces.tileentity.ICoverable;
import gregtech.common.covers.CoverDrain;

@Mixin(value = CoverDrain.class, remap = false)
public abstract class MixinPortalGTDrain {

    @ModifyExpressionValue(
        method = "doCoverThings",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;isRaining()Z", remap = true),
        require = 1)
    private boolean ipclassic$rain(boolean original, @Local ICoverable tile,
        @Share("ipclassic$rain") LocalRef<PortalWeatherPath> weather) {
        var path = PortalWeatherPath.trace(tile.getWorld(), tile.getXCoord(), tile.getYCoord() + 1, tile.getZCoord());
        weather.set(path);
        return path == null ? original : path.raining();
    }

    @WrapOperation(
        method = "doCoverThings",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;getPrecipitationHeight(II)I", remap = true),
        require = 1)
    private int ipclassic$height(World world, int x, int z, Operation<Integer> original,
        @Share("ipclassic$rain") LocalRef<PortalWeatherPath> weather) {
        var path = weather.get();
        return path == null ? original.call(world, x, z) : path.precipitationHeight();
    }

    @ModifyExpressionValue(
        method = "doCoverThings",
        at = @At(value = "FIELD", target = "Lnet/minecraft/world/biome/BiomeGenBase;rainfall:F", remap = true),
        require = 1)
    private float ipclassic$rainfall(float original, @Share("ipclassic$rain") LocalRef<PortalWeatherPath> weather) {
        var path = weather.get();
        return path == null ? original : path.rainfall();
    }

    @ModifyExpressionValue(
        method = "doCoverThings",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;isThundering()Z", remap = true),
        require = 1)
    private boolean ipclassic$thunder(boolean original, @Share("ipclassic$rain") LocalRef<PortalWeatherPath> weather) {
        var path = weather.get();
        return path == null ? original : path.thundering();
    }
}
