package dev.immersiveportals.classic.mixins.early;

import java.util.Random;

import net.minecraft.block.BlockFire;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;

import dev.immersiveportals.classic.portal.PortalWeatherPath;

@Mixin(BlockFire.class)
public abstract class MixinPortalRainFire {

    @ModifyExpressionValue(
        method = "updateTick",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;isRaining()Z"))
    private boolean ipclassic$testColumns(boolean raining, World world, int x, int y, int z, Random random) {
        return raining || PortalWeatherPath.nearby(world, x, z, 1);
    }
}
