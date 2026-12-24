package dev.immersiveportals.classic.mixins.late;

import net.minecraft.tileentity.TileEntity;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;

import dev.immersiveportals.classic.client.RemoteBlocks;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.metatileentity.MetaTileEntity;

@Mixin(value = BaseMetaTileEntity.class, remap = false)
public abstract class MixinPortalGTSnapshotMachine {

    // Both texture bytes are dispatched as client events before the full description has been read.
    @WrapWithCondition(
        method = "receiveClientEvent(II)Z",
        at = @At(value = "INVOKE", target = "Lgregtech/api/metatileentity/MetaTileEntity;onClientSoundStateChanged()V"),
        require = 0)
    private boolean ipclassic$liveMachine(MetaTileEntity machine) {
        return !(((TileEntity) (Object) this).getWorldObj() instanceof RemoteBlocks);
    }
}
