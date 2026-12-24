package dev.immersiveportals.classic.mixins.late;

import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.common.util.ForgeDirection;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;

import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.server.PortalTileTransfer;
import gregtech.api.interfaces.tileentity.IEnergyConnected;
import gregtech.api.interfaces.tileentity.IHasWorldObjectAndCoords;

@Mixin(value = IEnergyConnected.Util.class, remap = false)
public abstract class MixinPortalGTEnergy {

    @Unique
    private static boolean ipclassic$injecting;

    /*
     * Keep GregTech's local result and its native output, paint and voltage checks on each side.
     */
    @WrapOperation(
        method = "emitEnergyToNetwork",
        at = @At(
            value = "INVOKE",
            target = "Lgregtech/api/interfaces/tileentity/IHasWorldObjectAndCoords;getTileEntityAtSide(Lnet/minecraftforge/common/util/ForgeDirection;)Lnet/minecraft/tileentity/TileEntity;"),
        require = 1)
    private static TileEntity ipclassic$receiver(IHasWorldObjectAndCoords emitter, ForgeDirection side,
        Operation<TileEntity> original, @Share("ipclassic$energy") LocalRef<PortalTileTransfer> active) {
        active.set(null);
        var local = original.call(emitter, side);
        if (local != null || !PortalConfig.energyThroughPortals
            || ipclassic$injecting
            || !(emitter instanceof TileEntity source)) return local;
        var transfer = PortalTileTransfer.find(source, side);
        if (transfer == null || !(transfer.target() instanceof IEnergyConnected)) return null;
        active.set(transfer);
        return transfer.target();
    }

    @WrapOperation(
        method = "emitEnergyToNetwork",
        at = @At(
            value = "INVOKE",
            target = "Lgregtech/api/interfaces/tileentity/IEnergyConnected;injectEnergyUnits(Lnet/minecraftforge/common/util/ForgeDirection;JJ)J"),
        require = 1)
    private static long ipclassic$inject(IEnergyConnected receiver, ForgeDirection side, long voltage, long amperage,
        Operation<Long> original, @Share("ipclassic$energy") LocalRef<PortalTileTransfer> active) {
        var transfer = active.get();
        if (transfer == null) return original.call(receiver, side, voltage, amperage);
        if (transfer.target() != receiver || transfer.side() != side.getOpposite()
            || !PortalConfig.energyThroughPortals
            || !transfer.valid()) return 0;
        /*
         * An add-on may emit synchronously while accepting a packet that the source has not yet debited.
         */
        ipclassic$injecting = true;
        try {
            return original.call(receiver, transfer.incoming(), voltage, amperage);
        } finally {
            ipclassic$injecting = false;
        }
    }
}
