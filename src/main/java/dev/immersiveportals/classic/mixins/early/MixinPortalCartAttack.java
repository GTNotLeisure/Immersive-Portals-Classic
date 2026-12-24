package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.item.EntityMinecart;
import net.minecraft.util.DamageSource;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.travel.PortalCargo;

@Mixin(EntityMinecart.class)
public abstract class MixinPortalCartAttack {

    @WrapOperation(
        method = "attackEntityFrom",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/entity/item/EntityMinecart;killMinecart(Lnet/minecraft/util/DamageSource;)V"))
    private void ipclassic$destroyCart(EntityMinecart cart, DamageSource source, Operation<Void> original) {
        /**
         * A modded kill override may spawn its cargo directly into the world before a pending join can roll back.
         */
        if (PortalCargo.reserved(cart)) cart.setDead();
        else original.call(cart, source);
    }
}
