package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.compat.GtWater;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gtPlusPlus.xmod.gregtech.common.tileentities.machines.multi.production.MTEIndustrialFishingPondLegacy;

@Mixin(value = MTEIndustrialFishingPondLegacy.class, remap = false)
public abstract class MixinPortalGTFishing {

    @WrapOperation(
        method = "checkForWater",
        at = @At(
            value = "INVOKE",
            target = "Lgregtech/api/interfaces/tileentity/IGregTechTileEntity;getMetaIDOffset(III)I"),
        require = 1)
    private int ipclassic$metadata(IGregTechTileEntity base, int x, int y, int z, Operation<Integer> original) {
        var pool = GtWater.current(this);
        return pool == null ? original.call(base, x, y, z) : pool.metadata(base, x, y, z);
    }
}
