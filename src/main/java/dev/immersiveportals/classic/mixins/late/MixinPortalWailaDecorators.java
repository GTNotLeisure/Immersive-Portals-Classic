package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.compat.PortalWaila;
import mcp.mobius.waila.overlay.DecoratorRenderer;
import mcp.mobius.waila.overlay.RayTracing;

@Mixin(value = DecoratorRenderer.class, remap = false)
public abstract class MixinPortalWailaDecorators {

    @Inject(method = "onRenderWorldLast", at = @At("HEAD"), cancellable = true)
    private void ipclassic$avoidLocalLookup(CallbackInfo callback) {
        // This renderer always uses the player's local world and camera for its overlay.
        if (PortalWaila.remote(
            RayTracing.instance()
                .getTarget()))
            callback.cancel();
    }
}
