package dev.immersiveportals.classic.mixins.early;

import net.minecraft.client.renderer.Tessellator;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.immersiveportals.classic.client.render.PortalLegacyCurve;

@Mixin(Tessellator.class)
public abstract class MixinPortalLegacyTexture {

    @Inject(method = "draw", at = @At("HEAD"))
    private void ipclassic$textureState(CallbackInfoReturnable<Integer> callback) {
        PortalLegacyCurve.beforeTessellator();
    }
}
