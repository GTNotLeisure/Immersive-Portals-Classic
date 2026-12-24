package dev.immersiveportals.classic.mixins.late;

import net.coderbot.iris.pipeline.ShadowRenderer;
import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.client.renderer.culling.Frustrum;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.gtnewhorizons.angelica.compat.mojang.GameModeUtil;
import com.gtnewhorizons.angelica.compat.toremove.MatrixStack;

import dev.immersiveportals.classic.client.render.PortalRenderer;

@Mixin(value = ShadowRenderer.class, remap = false)
public abstract class MixinPortalActorShadows {

    @Shadow
    @Final
    private boolean shouldRenderEntities;

    @Inject(
        method = { "renderEntities", "renderPlayerEntity" },
        at = @At(
            value = "INVOKE",
            target = "Lnet/coderbot/iris/pipeline/ShadowRenderer;setupEntityShadowState(Lcom/gtnewhorizons/angelica/compat/toremove/MatrixStack;DDD)V",
            shift = At.Shift.AFTER),
        require = 0)
    private void ipclassic$begin(EntityRenderer renderer, Frustrum frustum, Object buffer, MatrixStack matrices,
        double x, double y, double z, float partial, CallbackInfo ci) {
        PortalRenderer.beginActorShadows(frustum, x, y, z, partial, !shouldRenderEntities, GameModeUtil.isSpectator());
    }

    @Inject(method = "teardownEntityShadowState", at = @At("HEAD"), require = 0)
    private void ipclassic$finish(CallbackInfo ci) {
        PortalRenderer.finishActorShadows();
    }
}
