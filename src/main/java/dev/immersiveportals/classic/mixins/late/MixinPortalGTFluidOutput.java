package dev.immersiveportals.classic.mixins.late;

import java.util.function.Predicate;

import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.IFluidHandler;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;

import dev.immersiveportals.classic.compat.GtFluidTransfers;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.server.PortalTileTransfer;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.implementations.MTEHatchCokeOven;
import gregtech.api.metatileentity.implementations.MTEHatchOutput;
import gregtech.common.tileentities.boilers.MTEBoiler;

@Mixin(value = { MTEHatchOutput.class, MTEHatchCokeOven.class, MTEBoiler.class }, remap = false)
public abstract class MixinPortalGTFluidOutput {

    /*
     * GT moved the output hatch lookup from onPostTick to tryAutoPush when it added the failed push cooldown.
     */
    @WrapOperation(
        method = { "onPostTick", "tryAutoPush", "pushSteamToSide" },
        at = @At(
            value = "INVOKE",
            target = "Lgregtech/api/interfaces/tileentity/IGregTechTileEntity;getITankContainerAtSide(Lnet/minecraftforge/common/util/ForgeDirection;)Lnet/minecraftforge/fluids/IFluidHandler;"),
        require = 1)
    private IFluidHandler ipclassic$tank(IGregTechTileEntity origin, ForgeDirection side,
        Operation<IFluidHandler> original, @Share("ipclassic$fluid") LocalRef<PortalTileTransfer> active) {
        active.set(null);
        var local = original.call(origin, side);
        if (local != null || !PortalConfig.fluidOutputsThroughPortals || !(origin instanceof TileEntity tile))
            return local;
        var transfer = PortalTileTransfer.find(tile, side);
        if (transfer == null || !(transfer.target() instanceof IFluidHandler handler)) return null;
        active.set(transfer);
        return handler;
    }

    @WrapOperation(
        method = { "onPostTick", "tryAutoPush", "pushSteamToSide" },
        at = @At(
            value = "INVOKE",
            target = "Lgregtech/api/util/GTUtility;moveFluid(Lnet/minecraftforge/fluids/IFluidHandler;Lnet/minecraftforge/fluids/IFluidHandler;Lnet/minecraftforge/common/util/ForgeDirection;ILjava/util/function/Predicate;)V"),
        require = 1)
    private void ipclassic$move(IFluidHandler source, IFluidHandler target, ForgeDirection drainSide, int limit,
        Predicate<FluidStack> filter, Operation<Void> original,
        @Share("ipclassic$fluid") LocalRef<PortalTileTransfer> active) {
        var transfer = active.get();
        if (transfer == null) original.call(source, target, drainSide, limit, filter);
        else GtFluidTransfers.move(transfer, this, source, target, drainSide, limit, filter);
    }
}
