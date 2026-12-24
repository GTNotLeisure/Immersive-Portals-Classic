package dev.immersiveportals.classic.mixins.late;

import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.fluids.IFluidHandler;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;

import dev.immersiveportals.classic.compat.GtPipeOutputs;
import dev.immersiveportals.classic.config.PortalConfig;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.implementations.MTEFluidPipe;

@Mixin(value = MTEFluidPipe.class, remap = false)
public abstract class MixinPortalGTFluidPipe {

    @WrapOperation(
        method = "distributeFluid",
        at = @At(
            value = "INVOKE",
            target = "Lgregtech/api/interfaces/tileentity/IGregTechTileEntity;getITankContainerAtSide(Lnet/minecraftforge/common/util/ForgeDirection;)Lnet/minecraftforge/fluids/IFluidHandler;"),
        require = 1)
    private IFluidHandler ipclassic$tank(IGregTechTileEntity base, ForgeDirection side,
        Operation<IFluidHandler> original, @Local(argsOnly = true) int index) {
        var local = original.call(base, side);
        if (local != null || !PortalConfig.fluidOutputsThroughPortals) return local;
        return GtPipeOutputs.tank(this, side, index);
    }
}
