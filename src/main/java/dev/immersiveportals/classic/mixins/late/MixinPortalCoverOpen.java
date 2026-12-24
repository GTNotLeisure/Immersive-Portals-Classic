package dev.immersiveportals.classic.mixins.late;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraftforge.common.util.ForgeDirection;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.compat.MachineMenus;
import gregtech.api.interfaces.tileentity.ICoverable;
import gregtech.api.modularui2.CoverUIFactory;

@Mixin(value = CoverUIFactory.class, remap = false)
public abstract class MixinPortalCoverOpen {

    @Inject(method = "open", at = @At("HEAD"), cancellable = true)
    private void ipclassic$cover(EntityPlayerMP player, int id, ICoverable tile, ForgeDirection side,
        CallbackInfo callback) {
        if (MachineMenus.remoteMachine(player)) callback.cancel();
    }
}
