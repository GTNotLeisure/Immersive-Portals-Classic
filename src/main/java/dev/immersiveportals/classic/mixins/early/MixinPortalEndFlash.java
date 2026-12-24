package dev.immersiveportals.classic.mixins.early;

import net.coderbot.iris.shadow.ShadowMatrices;
import net.coderbot.iris.uniforms.CelestialUniforms;

import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;

import dev.immersiveportals.classic.client.render.PortalShaderView;

@Mixin(value = { CelestialUniforms.class, ShadowMatrices.class }, remap = false)
public abstract class MixinPortalEndFlash {

    @ModifyReturnValue(method = { "isEndFlashShadowActive", "isEndFlashShadow" }, at = @At("RETURN"), require = 0)
    private static boolean ipclassic$flashShadow(boolean original) {
        var scene = PortalShaderView.environment();
        return original && (scene == null || scene.local());
    }

    @ModifyReturnValue(method = "getEndFlashPosition", at = @At("RETURN"), require = 0)
    private Vector4f ipclassic$flashPosition(Vector4f original) {
        var scene = PortalShaderView.environment();
        return scene == null || scene.local() ? original : new Vector4f(0, 0, 0, 0);
    }
}
