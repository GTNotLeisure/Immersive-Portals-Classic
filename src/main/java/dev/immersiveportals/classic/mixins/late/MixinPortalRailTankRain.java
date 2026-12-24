package dev.immersiveportals.classic.mixins.late;

import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;

import dev.immersiveportals.classic.compat.RailTankRain;
import mods.railcraft.common.blocks.RailcraftTileEntity;
import mods.railcraft.common.blocks.machine.alpha.TileTankWater;

@Mixin(value = TileTankWater.class, remap = false)
public abstract class MixinPortalRailTankRain extends RailcraftTileEntity {

    /*
     * The dimension test precedes Railcraft's clock test. Only a wet opening permits a Nether refill.
     */
    @ModifyExpressionValue(
        method = { "updateEntity", "func_145845_h" },
        at = @At(value = "FIELD", target = "Lnet/minecraft/world/WorldProvider;dimensionId:I", remap = true),
        require = 1)
    private int ipclassic$refill(int dimension, @Share("ipclassic$tank") LocalRef<RailTankRain> weather) {
        if (clock % 8 != 0) return dimension;
        var sample = RailTankRain.sample(worldObj, xCoord, yCoord, zCoord);
        weather.set(sample);
        return dimension == -1 && sample != null && sample.wet() ? 0 : dimension;
    }

    @ModifyExpressionValue(
        method = { "updateEntity", "func_145845_h" },
        at = @At(value = "FIELD", target = "Lnet/minecraft/world/biome/BiomeGenBase;rainfall:F", remap = true),
        require = 1)
    private float ipclassic$humidity(float original, @Share("ipclassic$tank") LocalRef<RailTankRain> weather) {
        return weather.get() == null ? original
            : weather.get()
                .humidity();
    }

    @WrapOperation(
        method = { "updateEntity", "func_145845_h" },
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;canBlockSeeTheSky(III)Z", remap = true),
        require = 1)
    private boolean ipclassic$sky(World world, int x, int y, int z, Operation<Boolean> original,
        @Share("ipclassic$tank") LocalRef<RailTankRain> weather) {
        return weather.get() == null ? original.call(world, x, y, z)
            : weather.get()
                .outside();
    }

    @ModifyExpressionValue(
        method = { "updateEntity", "func_145845_h" },
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;isRaining()Z", remap = true),
        require = 1)
    private boolean ipclassic$rain(boolean original, @Share("ipclassic$tank") LocalRef<RailTankRain> weather) {
        return weather.get() == null ? original
            : weather.get()
                .wet();
    }

    @ModifyExpressionValue(
        method = { "updateEntity", "func_145845_h" },
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/biome/BiomeGenBase;getEnableSnow()Z", remap = true),
        require = 1)
    private boolean ipclassic$snow(boolean original, @Share("ipclassic$tank") LocalRef<RailTankRain> weather) {
        return weather.get() == null ? original
            : weather.get()
                .snow();
    }
}
