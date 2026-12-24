package dev.immersiveportals.classic.mixins.late;

import net.coderbot.iris.uniforms.CameraUniforms;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;

import dev.immersiveportals.classic.client.render.PortalShaderView;

@Mixin(value = CameraUniforms.class, remap = false)
public abstract class MixinPortalCameraDistance {

    @ModifyReturnValue(method = "getRenderDistanceInBlocks", at = @At("RETURN"), require = 0)
    private static int ipclassic$distance(int original) {
        var scene = PortalShaderView.environment();
        return scene == null ? original : scene.shaderDistance();
    }
}
