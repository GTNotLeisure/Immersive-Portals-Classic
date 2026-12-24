package dev.immersiveportals.classic.mixins.early;

import net.minecraft.client.renderer.entity.RendererLivingEntity;
import net.minecraft.entity.EntityLivingBase;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;

import dev.immersiveportals.classic.client.render.PortalPlayerPose;

@Mixin(RendererLivingEntity.class)
public abstract class MixinPortalPlayerPose {

    @Unique
    private static final String IPCLASSIC_LIVING = "doRender(Lnet/minecraft/entity/EntityLivingBase;DDDFF)V";

    @ModifyExpressionValue(
        method = IPCLASSIC_LIVING,
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/entity/RendererLivingEntity;interpolateRotation(FFF)F",
            ordinal = 1),
        require = 0)
    private float ipclassic$head(float yaw, EntityLivingBase living, double x, double y, double z, float facing,
        float partial) {
        return PortalPlayerPose.head(living, yaw, partial);
    }

    @ModifyExpressionValue(
        method = IPCLASSIC_LIVING,
        at = { @At(value = "FIELD", target = "Lnet/minecraft/entity/EntityLivingBase;prevRotationPitch:F"),
            @At(value = "FIELD", target = "Lnet/minecraft/entity/EntityLivingBase;rotationPitch:F") },
        require = 0)
    private float ipclassic$pitch(float pitch, EntityLivingBase living, double x, double y, double z, float facing,
        float partial) {
        return PortalPlayerPose.pitch(living, pitch, partial);
    }

    @Inject(
        method = IPCLASSIC_LIVING,
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/entity/RendererLivingEntity;renderLivingAt(Lnet/minecraft/entity/EntityLivingBase;DDD)V",
            shift = At.Shift.AFTER),
        require = 0)
    private void ipclassic$tilt(EntityLivingBase living, double x, double y, double z, float yaw, float partial,
        CallbackInfo ci) {
        PortalPlayerPose.rotate(living, partial);
    }
}
