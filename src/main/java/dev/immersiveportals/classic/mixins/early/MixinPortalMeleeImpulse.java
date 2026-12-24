package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.server.PortalInteraction;

@Mixin(EntityPlayer.class)
public abstract class MixinPortalMeleeImpulse {

    @WrapOperation(
        method = "attackTargetEntityWithCurrentItem",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/entity/Entity;addVelocity(DDD)V"),
        require = 0)
    private void ipclassic$projectImpulse(Entity victim, double x, double y, double z, Operation<Void> original) {
        var impulse = PortalInteraction.meleeImpulse((Entity) (Object) this, victim, x, z);
        if (impulse == null) original.call(victim, x, y, z);
        else original.call(victim, impulse.x(), y, impulse.z());
    }
}
