package dev.immersiveportals.classic.mixins.late;

import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.common.util.ForgeDirection;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;

import dev.immersiveportals.classic.compat.GtItemSink;
import gregtech.api.interfaces.metatileentity.IMetaTileEntity;
import gregtech.api.util.GTItemTransfer;

@Mixin(value = GTItemTransfer.class, remap = false)
public abstract class MixinPortalGTItemOutput {

    /*
     * Only the two-argument push performs its own neighbor lookup. Explicit targets are owned by the caller.
     */
    @ModifyArg(
        method = "push(Lgregtech/api/interfaces/tileentity/IHasWorldObjectAndCoords;Lnet/minecraftforge/common/util/ForgeDirection;)V",
        at = @At(
            value = "INVOKE",
            target = "Lgregtech/api/util/GTItemTransfer;push(Ljava/lang/Object;Lnet/minecraftforge/common/util/ForgeDirection;Ljava/lang/Object;)V"),
        index = 2,
        require = 1)
    private Object ipclassic$push(Object source, ForgeDirection side, Object target) {
        return target == null && source instanceof TileEntity tile ? GtItemSink.find(tile, side, null) : target;
    }

    @WrapOperation(
        method = "outOfMachine(Lgregtech/api/interfaces/metatileentity/IMetaTileEntity;Lnet/minecraftforge/common/util/ForgeDirection;)V",
        at = @At(
            value = "INVOKE",
            target = "Lgregtech/api/util/GTItemTransfer;sink(Ljava/lang/Object;Lnet/minecraftforge/common/util/ForgeDirection;)V"),
        require = 1)
    private void ipclassic$output(GTItemTransfer transfer, Object target, ForgeDirection incoming,
        Operation<Void> original, @Local(argsOnly = true) IMetaTileEntity machine) {
        if (target == null && machine.getBaseMetaTileEntity() instanceof TileEntity tile)
            target = GtItemSink.find(tile, incoming.getOpposite(), machine);
        original.call(transfer, target, incoming);
    }
}
