package dev.immersiveportals.classic.mixins.late;

import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalBooleanRef;

import buildcraft.builders.TileQuarry;
import dev.immersiveportals.classic.portal.PortalWeatherPath;

@Mixin(value = TileQuarry.class, remap = false)
public abstract class MixinPortalQuarryRain {

    @Shadow
    private double headPosX;
    @Shadow
    private double headPosY;
    @Shadow
    private double headPosZ;

    /*
     * BuildCraft samples the moving head with integer casts and scales its own motor speed.
     */
    @WrapOperation(
        method = { "updateEntity", "func_145845_h" },
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;isRaining()Z", remap = true),
        require = 1)
    private boolean ipclassic$head(World world, Operation<Boolean> original,
        @Share("ipclassic$head") LocalBooleanRef mapped) {
        var path = PortalWeatherPath.trace(world, (int) headPosX, (int) headPosY, (int) headPosZ);
        if (path == null) return original.call(world);
        mapped.set(true);
        return (path.raining() || path.snowing()) && path.sky() && path.precipitationHeight() < (int) headPosY;
    }

    @WrapOperation(
        method = { "updateEntity", "func_145845_h" },
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;getHeightValue(II)I", remap = true),
        require = 1)
    private int ipclassic$height(World world, int x, int z, Operation<Integer> original,
        @Share("ipclassic$head") LocalBooleanRef mapped) {
        return mapped.get() ? (int) headPosY - 1 : original.call(world, x, z);
    }
}
