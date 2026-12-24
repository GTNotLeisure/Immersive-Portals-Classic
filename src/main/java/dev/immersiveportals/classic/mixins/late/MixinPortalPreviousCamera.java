package dev.immersiveportals.classic.mixins.late;

import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.client.render.PortalShaderView;

@Mixin(targets = "net.coderbot.iris.uniforms.CameraUniforms$CameraPositionTracker", remap = false)
public abstract class MixinPortalPreviousCamera {

    @Shadow
    private Vector3d currentCameraPosition;

    @Shadow
    private Vector3d previousCameraPosition;

    @Shadow
    private Vector3d currentCameraPositionUnshifted;

    @Shadow
    private Vector3d previousCameraPositionUnshifted;

    @Inject(method = "update", at = @At("RETURN"), require = 0)
    private void ipclassic$firstFrame(CallbackInfo ci) {
        var history = PortalShaderView.history();
        if (history == null || !history.firstFrame()) return;
        previousCameraPosition.set(currentCameraPosition);
        previousCameraPositionUnshifted.set(currentCameraPositionUnshifted);
    }
}
