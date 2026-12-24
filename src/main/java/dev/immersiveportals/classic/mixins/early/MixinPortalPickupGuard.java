package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.item.EntityXPOrb;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.projectile.EntityArrow;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.travel.PortalPickup;

@Mixin({ EntityItem.class, EntityXPOrb.class, EntityArrow.class })
public abstract class MixinPortalPickupGuard {

    @Inject(method = "onCollideWithPlayer", at = @At("HEAD"), cancellable = true)
    private void ipclassic$preventRecursivePickup(EntityPlayer player, CallbackInfo callback) {
        if (!PortalPickup.enter((Entity) (Object) this, player)) callback.cancel();
    }
}
