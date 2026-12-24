package dev.immersiveportals.classic.mixins.early;

import net.minecraft.client.renderer.entity.Render;
import net.minecraft.entity.Entity;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;

import dev.immersiveportals.classic.client.ActorMotion;
import dev.immersiveportals.classic.client.render.PortalActors;

@Mixin(Render.class)
public abstract class MixinPortalActorShadow {

    @WrapWithCondition(
        method = "doRenderShadowAndFire",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/entity/Render;renderShadow(Lnet/minecraft/entity/Entity;DDDFF)V"))
    private boolean ipclassic$allowShadow(Render render, Entity entity, double x, double y, double z, float opacity,
        float partial) {
        if (PortalActors.projected(entity)) return false;
        var step = ActorMotion.sample(entity, partial);
        return step == null || !step.adjusted();
    }
}
