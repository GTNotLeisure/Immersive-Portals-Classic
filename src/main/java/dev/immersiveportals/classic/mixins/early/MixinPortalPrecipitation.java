package dev.immersiveportals.classic.mixins.early;

import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.immersiveportals.classic.portal.PortalWeatherPath;

@Mixin(World.class)
public abstract class MixinPortalPrecipitation {

    @Inject(method = "canLightningStrikeAt", at = @At("HEAD"), cancellable = true)
    private void ipclassic$rainAt(int x, int y, int z, CallbackInfoReturnable<Boolean> result) {
        var world = (World) (Object) this;
        var path = PortalWeatherPath.trace(world, x, y, z);
        if (path != null) result.setReturnValue(path.raining() && path.exposed() && path.sky());
    }
}
