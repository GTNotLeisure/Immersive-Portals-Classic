package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.compat.SGCraftPortals;
import gcewing.sg.renderers.SGBaseTERenderer;
import gcewing.sg.tileentities.SGBaseTE;

@Mixin(value = SGBaseTERenderer.class, remap = false)
public abstract class MixinPortalSGCraftRenderer {

    @Inject(method = "renderEventHorizon", at = @At("HEAD"), cancellable = true)
    private void ipclassic$skipEventHorizon(SGBaseTE te, CallbackInfo ci) {
        if (SGCraftPortals.hideEventHorizon(te)) {
            ci.cancel();
        }
    }
}
