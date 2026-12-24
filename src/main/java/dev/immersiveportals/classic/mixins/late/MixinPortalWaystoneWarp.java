package dev.immersiveportals.classic.mixins.late;

import net.blay09.mods.waystones.network.handler.HandlerWarpStone;
import net.blay09.mods.waystones.util.WaystoneEntry;
import net.minecraft.entity.player.EntityPlayerMP;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.immersiveportals.classic.compat.WaystoneMenu;

@Mixin(value = HandlerWarpStone.class, remap = false)
public abstract class MixinPortalWaystoneWarp {

    @Inject(method = "isValidWaystoneSource", at = @At("HEAD"), cancellable = true)
    private void ipclassic$source(EntityPlayerMP player, WaystoneEntry source, CallbackInfoReturnable<Boolean> result) {
        if (WaystoneMenu.accepts(player, source)) result.setReturnValue(true);
    }
}
