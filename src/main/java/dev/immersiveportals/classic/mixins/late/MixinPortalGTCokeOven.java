package dev.immersiveportals.classic.mixins.late;

import java.util.ArrayList;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

import dev.immersiveportals.classic.compat.GtFluidTransfers;
import gregtech.api.metatileentity.implementations.MTEHatchCokeOven;
import gregtech.common.tileentities.machines.multi.MTECokeOven;

@Mixin(value = MTECokeOven.class, remap = false)
public abstract class MixinPortalGTCokeOven implements GtFluidTransfers.Controller {

    @Shadow
    @Final
    private ArrayList<MTEHatchCokeOven> hatches;

    @Override
    public boolean ipclassic$hasOutlet(Object outlet) {
        for (var hatch : hatches) {
            if (hatch == outlet) return true;
        }
        return false;
    }
}
