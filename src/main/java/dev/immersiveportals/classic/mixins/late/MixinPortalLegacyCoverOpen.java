package dev.immersiveportals.classic.mixins.late;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraftforge.common.util.ForgeDirection;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.compat.MachineMenus;
import gregtech.api.gui.modularui.GTUIInfos;
import gregtech.api.interfaces.tileentity.ICoverable;

@Mixin(value = GTUIInfos.class, remap = false)
public abstract class MixinPortalLegacyCoverOpen {

    /*
     * GT sends cover data before asking the legacy factory to open a screen.
     */
    @Inject(method = "openCoverUI", at = @At("HEAD"), cancellable = true)
    private static void ipclassic$cover(ICoverable tile, EntityPlayer player, ForgeDirection side,
        CallbackInfo callback) {
        if (player instanceof EntityPlayerMP server && MachineMenus.remoteMachine(server)) callback.cancel();
    }
}
