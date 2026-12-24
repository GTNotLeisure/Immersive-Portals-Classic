package dev.immersiveportals.classic.mixins.early;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;

import dev.immersiveportals.classic.client.render.PortalCurveClip;

@Mixin(value = ShaderManager.class, remap = false)
public abstract class MixinPortalCurveDraw {

    @Shadow
    private int lastBoundProgramId;

    @Inject(method = "preDraw", at = @At("RETURN"))
    private void ipclassic$applyCurve(GLContextState state, CallbackInfo ci) {
        PortalCurveClip.beforeDraw(state.activeProgram == 0 ? lastBoundProgramId : state.activeProgram);
    }
}
