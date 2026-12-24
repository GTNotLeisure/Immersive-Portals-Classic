package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

import gregtech.api.metatileentity.CommonMetaTileEntity;

@Mixin(value = CommonMetaTileEntity.class, remap = false)
public interface AccessorMachineSettings {

    @Invoker("useMui2")
    boolean ipclassic$useModular();

    @Invoker("forceUseMui2")
    boolean ipclassic$forceModular();
}
