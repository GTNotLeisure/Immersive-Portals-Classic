package dev.immersiveportals.classic.mixins.late;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.compat.MachineMenus;
import dev.immersiveportals.classic.compat.PortalMachineFactory;
import dev.immersiveportals.classic.server.PortalInteraction;
import gregtech.api.metatileentity.CommonMetaTileEntity;

@Mixin(value = CommonMetaTileEntity.class, remap = false)
public abstract class MixinPortalGTMenu {

    @Inject(method = "openGui", at = @At("HEAD"), cancellable = true)
    private void ipclassic$open(EntityPlayer player, CallbackInfo callback) {
        if (!(player instanceof EntityPlayerMP server) || !PortalInteraction.remote(server)) return;
        // Keep GT's own switch, client-side checks and onGuiOpened callback for the validated controller.
        if (!PortalMachineFactory.opening(server, (CommonMetaTileEntity) (Object) this)
            && !MachineMenus.openingLegacy(server, this)) callback.cancel();
    }
}
