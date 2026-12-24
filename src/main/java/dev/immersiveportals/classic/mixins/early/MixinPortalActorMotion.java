package dev.immersiveportals.classic.mixins.early;

import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.entity.Entity;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.client.ActorMotion;
import dev.immersiveportals.classic.client.render.PortalCompatibility;
import dev.immersiveportals.classic.client.render.PortalRenderer;

@Mixin(RenderManager.class)
public abstract class MixinPortalActorMotion {

    @WrapOperation(
        method = "renderEntityStatic",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/entity/RenderManager;func_147939_a(Lnet/minecraft/entity/Entity;DDDFFZ)Z"))
    private boolean ipclassic$renderStep(RenderManager renderer, Entity entity, double x, double y, double z, float yaw,
        float partial, boolean debug, Operation<Boolean> original) {
        if (ActorMotion.retired(entity)) return false;
        var step = ActorMotion.sample(entity, partial);
        try (var clip = PortalRenderer.nativeBody(entity, step)) {
            if (step == null) {
                boolean drawn = original.call(renderer, entity, x, y, z, yaw, partial, debug);
                if (drawn && clip != null && !PortalCompatibility.renderingShadows()) ActorMotion.displayed(entity);
                return drawn;
            }
            var position = step.position();
            double px = position.x() - RenderManager.renderPosX;
            double py = position.y() - RenderManager.renderPosY;
            double pz = position.z() - RenderManager.renderPosZ;
            try (var pose = step.apply(entity, px, py, pz)) {
                return original.call(renderer, entity, px, py, pz, step.rotation(yaw), partial, debug);
            }
        }
    }
}
