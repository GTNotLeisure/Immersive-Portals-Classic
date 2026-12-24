package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.compat.PortalMapSettings;
import journeymap.client.cartography.ColorManager;

@Mixin(value = ColorManager.class, remap = false)
public abstract class MixinPortalMapColors {

    @WrapOperation(
        method = "ensureCurrent()V",
        at = @At(value = "INVOKE", target = "Ljourneymap/client/Constants;getModNames()Ljava/lang/String;"),
        require = 0)
    private String ipclassic$modNames(Operation<String> original) {
        var prepared = PortalMapSettings.modNames();
        return prepared == null ? original.call() : prepared;
    }
}
