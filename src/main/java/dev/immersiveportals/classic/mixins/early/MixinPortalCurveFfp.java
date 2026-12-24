package dev.immersiveportals.classic.mixins.early;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.gtnewhorizons.angelica.glsm.ffp.FragmentShaderGenerator;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;

import dev.immersiveportals.classic.client.render.PortalCurveShader;

@Mixin(value = FragmentShaderGenerator.class, remap = false)
public abstract class MixinPortalCurveFfp {

    @ModifyReturnValue(method = "generate", at = @At("RETURN"))
    private static String ipclassic$clipFragment(String source) {
        return PortalCurveShader.fragment(source);
    }
}
