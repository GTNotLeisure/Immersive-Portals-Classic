package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.cleanroommc.modularui.factory.PosGuiData;
import com.cleanroommc.modularui.screen.ModularPanel;

import dev.immersiveportals.classic.compat.PortalMachineFactory;
import gregtech.api.interfaces.metatileentity.IMetaTileEntity;
import gregtech.common.modularui2.factory.GTBaseGuiBuilder;

@Mixin(value = GTBaseGuiBuilder.class, remap = false)
public abstract class MixinPortalMachineTabs {

    @Shadow
    @Final
    private PosGuiData posGuiData;

    @Shadow
    @Final
    private IMetaTileEntity mte;

    @Inject(method = "build", at = @At("HEAD"))
    private void ipclassic$machineOnly(CallbackInfoReturnable<ModularPanel> callback) {
        if (PortalMachineFactory.suppressTabs(posGuiData, mte))
            ((GTBaseGuiBuilder) (Object) this).doesAddCoverTabs(false);
    }
}
