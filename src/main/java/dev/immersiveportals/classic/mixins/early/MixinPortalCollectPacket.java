package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.travel.PortalPickup;

@Mixin(EntityLivingBase.class)
public abstract class MixinPortalCollectPacket {

    @Inject(method = "onItemPickup", at = @At("HEAD"), cancellable = true)
    private void ipclassic$skipInvalidCollector(Entity item, int count, CallbackInfo callback) {
        // S0D resolves both IDs in one client world and substitutes the observer for a missing collector.
        // Leave the server player's inventory synchronization and the item's real tracker intact.
        if (PortalPickup.collecting(item, (Entity) (Object) this)) callback.cancel();
    }
}
