package dev.immersiveportals.classic.mixins.late;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.compat.PortalMachineFactory;
import dev.immersiveportals.classic.server.PortalInteraction;
import gregtech.api.interfaces.metatileentity.IMetaTileEntity;
import gregtech.api.modularui2.MetaTileEntityGuiHandler;

@Mixin(value = MetaTileEntityGuiHandler.class, remap = false)
public abstract class MixinPortalGTOpen {

    @Inject(method = "open", at = @At("HEAD"), cancellable = true)
    private static void ipclassic$open(EntityPlayer player, IMetaTileEntity controller, CallbackInfo callback) {
        if (!(player instanceof EntityPlayerMP server) || !PortalInteraction.remote(server)) return;
        callback.cancel();
        PortalMachineFactory.open(server, controller);
    }
}
