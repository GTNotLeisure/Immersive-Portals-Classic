package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.EntityLivingBase;
import net.minecraft.util.DamageSource;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.travel.PortalCargo;

@Mixin(EntityLivingBase.class)
public abstract class MixinPortalLivingDeath {

    @Inject(method = "onDeath", at = @At("HEAD"), cancellable = true)
    private void ipclassic$discardUnownedDrops(DamageSource source, CallbackInfo callback) {
        var entity = (EntityLivingBase) (Object) this;
        if (!PortalCargo.reserved(entity)) return;
        /**
         * Vanilla resets Forge capture and publishes loot even when a temporary copy dies inside a join callback.
         */
        entity.isDead = true;
        callback.cancel();
    }
}
