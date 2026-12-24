package dev.immersiveportals.classic.mixins.late;

import net.minecraftforge.common.util.ForgeDirection;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;

import dev.immersiveportals.classic.compat.GtPipeOutputs;
import dev.immersiveportals.classic.config.PortalConfig;
import gregtech.api.metatileentity.implementations.MTEItemPipe;
import gregtech.api.util.GTItemTransfer;

@Mixin(value = MTEItemPipe.class, remap = false)
public abstract class MixinPortalGTItemPipe {

    @WrapOperation(
        method = "insertItemStackIntoTileEntity",
        at = @At(
            value = "INVOKE",
            target = "Lgregtech/api/util/GTItemTransfer;sink(Ljava/lang/Object;Lnet/minecraftforge/common/util/ForgeDirection;)V"),
        require = 1)
    private void ipclassic$sink(GTItemTransfer transfer, Object target, ForgeDirection incoming,
        Operation<Void> original, @Local(argsOnly = true) Object sender) {
        if (target == null && PortalConfig.itemOutputsThroughPortals)
            target = GtPipeOutputs.items(this, sender, incoming.getOpposite());
        original.call(transfer, target, incoming);
    }
}
