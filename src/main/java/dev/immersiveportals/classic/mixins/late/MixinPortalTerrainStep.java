package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.immersiveportals.classic.server.PortalStreaming;

@Pseudo
@Mixin(targets = "dev.chunker.server.ServerTerrain", remap = false)
public abstract class MixinPortalTerrainStep {

    @Inject(method = "step()Z", at = @At("HEAD"), cancellable = true, require = 0)
    private void ipclassic$paceDistantTerrain(CallbackInfoReturnable<Boolean> result) {
        if (!PortalStreaming.tickets()
            .allowTerrainWork()) result.setReturnValue(false);
    }
}
