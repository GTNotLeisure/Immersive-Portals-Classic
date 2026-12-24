package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.EntityTrackerEntry;
import net.minecraft.entity.player.EntityPlayerMP;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.travel.PortalRelations;

@Mixin(EntityTrackerEntry.class)
public abstract class MixinPortalSeatTracking {

    @Inject(method = "tryStartWachingThis", at = @At("HEAD"), cancellable = true, require = 1)
    private void ipclassic$trackSeat(EntityPlayerMP player, CallbackInfo ci) {
        if (PortalRelations.deferSeat(player, (EntityTrackerEntry) (Object) this)) ci.cancel();
    }
}
