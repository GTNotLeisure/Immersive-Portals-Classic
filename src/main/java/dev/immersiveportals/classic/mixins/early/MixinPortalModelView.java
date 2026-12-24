package dev.immersiveportals.classic.mixins.early;

import net.coderbot.iris.uniforms.MatrixUniforms;

import org.joml.Matrix4fc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.gtnewhorizons.angelica.rendering.RenderingState;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;

import dev.immersiveportals.classic.client.render.PortalShaderView;

@Mixin(value = MatrixUniforms.class, remap = false)
public abstract class MixinPortalModelView {

    /**
     * PortalCamera already removed the eye offset and submitted all geometry relative to that eye.
     */
    @ModifyReturnValue(method = "getGbufferModelView", at = @At("RETURN"), require = 0)
    private static Matrix4fc ipclassic$eyeOrigin(Matrix4fc original) {
        return PortalShaderView.rendering() ? RenderingState.INSTANCE.getModelViewMatrix() : original;
    }
}
