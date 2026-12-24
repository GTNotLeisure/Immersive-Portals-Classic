package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.compat.LegacyMachineMenu;
import gregtech.api.metatileentity.CoverableTileEntity;

@Mixin(value = CoverableTileEntity.class, remap = false)
public abstract class MixinPortalLegacyTabs {

    @Inject(method = "addCoverTabs", at = @At("HEAD"), cancellable = true)
    private void ipclassic$machineOnly(CallbackInfo callback) {
        if (LegacyMachineMenu.suppressTabs(this)) callback.cancel();
    }
}
