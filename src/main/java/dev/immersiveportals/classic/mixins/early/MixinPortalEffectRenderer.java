package dev.immersiveportals.classic.mixins.early;

import net.minecraft.client.particle.EffectRenderer;
import net.minecraft.client.particle.EntityFX;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;

import dev.immersiveportals.classic.client.render.PortalFragments;
import dev.immersiveportals.classic.client.render.SceneEffects;

@Mixin(EffectRenderer.class)
public abstract class MixinPortalEffectRenderer {

    @Shadow
    protected World worldObj;

    @Inject(method = "clearEffects", at = @At("HEAD"))
    private void ipclassic$keepNearby(World next, CallbackInfo callback) {
        PortalFragments.depart((EffectRenderer) (Object) this, worldObj, next);
    }

    @Inject(method = "addEffect", at = @At("HEAD"), cancellable = true)
    private void ipclassic$routeParticle(EntityFX particle, CallbackInfo callback) {
        SceneEffects.attach(particle);
        if (PortalFragments.acceptRemote(particle)) callback.cancel();
    }

    /** Custom effects can use prevPos as an animation origin unrelated to the beginning of this tick. */
    @WrapOperation(
        method = "updateEffects",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/particle/EntityFX;onUpdate()V"))
    private void ipclassic$moveParticle(EntityFX fx, Operation<Void> original,
        @Share("ipclassic$detached") LocalRef<EntityFX> detached) {
        double x = fx.posX, y = fx.posY, z = fx.posZ;
        original.call(fx);
        if (!fx.isDead && worldObj != null
            && fx.worldObj == worldObj
            && PortalFragments.teleportLocalParticle(fx, worldObj.provider.dimensionId, x, y, z)) detached.set(fx);
    }

    /** Vanilla removes this entry after onUpdate. The destination keeps the live particle. */
    @WrapOperation(
        method = "updateEffects",
        at = @At(value = "FIELD", target = "Lnet/minecraft/client/particle/EntityFX;isDead:Z"))
    private boolean ipclassic$detachParticle(EntityFX fx, Operation<Boolean> original,
        @Share("ipclassic$detached") LocalRef<EntityFX> detached) {
        if (fx != detached.get()) return original.call(fx);
        detached.set(null);
        return true;
    }
}
