package dev.immersiveportals.classic.mixins.late;

import net.minecraft.entity.player.EntityPlayer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.compat.MachineMenus;
import tconstruct.util.network.CraftingStationDumpPacket;

@Mixin(value = CraftingStationDumpPacket.class, remap = false)
public abstract class MixinPortalStationDump {

    @Inject(method = "handleServerSide", at = @At("HEAD"), cancellable = true)
    private void ipclassic$boundDump(EntityPlayer player, CallbackInfo callback) {
        if (MachineMenus.isolated(player.openContainer)) callback.cancel();
    }
}
