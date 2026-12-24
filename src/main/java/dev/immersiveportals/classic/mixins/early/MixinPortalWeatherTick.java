package dev.immersiveportals.classic.mixins.early;

import net.minecraft.world.WorldServer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalBooleanRef;

import dev.immersiveportals.classic.portal.PortalWeatherPath;

@Mixin(WorldServer.class)
public abstract class MixinPortalWeatherTick {

    @WrapOperation(
        method = "func_147456_g",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/WorldServer;canLightningStrikeAt(III)Z"))
    private boolean ipclassic$lightning(WorldServer world, int x, int y, int z, Operation<Boolean> original) {
        return !PortalWeatherPath.fall(world, x, y, z, true) && original.call(world, x, y, z);
    }

    @WrapOperation(
        method = "func_147456_g",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/WorldServer;getPrecipitationHeight(II)I",
            ordinal = 1))
    private int ipclassic$rain(WorldServer world, int x, int z, Operation<Integer> original,
        @Share("ipclassic$diverted") LocalBooleanRef diverted) {
        int y = original.call(world, x, z);
        diverted.set(PortalWeatherPath.fall(world, x, y, z, false));
        return y;
    }

    /*
     * Ice formation is independent of precipitation. Only suppress the two diverted rain checks.
     */
    @ModifyExpressionValue(
        method = "func_147456_g",
        at = { @At(value = "INVOKE", target = "Lnet/minecraft/world/WorldServer;isRaining()Z", ordinal = 1),
            @At(value = "INVOKE", target = "Lnet/minecraft/world/WorldServer;isRaining()Z", ordinal = 2) })
    private boolean ipclassic$localRain(boolean raining, @Share("ipclassic$diverted") LocalBooleanRef diverted) {
        return raining && !diverted.get();
    }
}
