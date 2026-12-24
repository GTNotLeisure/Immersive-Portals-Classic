package dev.immersiveportals.classic.mixins.late;

import java.util.List;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.compat.GalacticraftMenu;
import dev.immersiveportals.classic.compat.MachineMenus;
import dev.immersiveportals.classic.server.PortalTileMenus;
import micdoodle8.mods.galacticraft.core.inventory.ContainerOxygenDistributor;
import micdoodle8.mods.galacticraft.core.network.PacketSimple;
import micdoodle8.mods.galacticraft.core.network.PacketSimple.EnumSimplePacket;

@Mixin(value = PacketSimple.class, remap = false)
public abstract class MixinPortalLoaderRequest {

    @Shadow
    private EnumSimplePacket type;

    @Shadow
    private List<Object> data;

    @Inject(method = "handleServerSide", at = @At("HEAD"), cancellable = true)
    private void ipclassic$toggle(EntityPlayer sender, CallbackInfo callback) {
        if (!(sender instanceof EntityPlayerMP player)) return;
        if (type == EnumSimplePacket.S_ON_ADVANCED_GUI_CLICKED_INT
            && player.openContainer instanceof ContainerOxygenDistributor
            && PortalTileMenus.active(player.openContainer, GalacticraftMenu.class)) {
            callback.cancel();
            return;
        }
        if (type != EnumSimplePacket.S_UPDATE_DISABLEABLE_BUTTON || !GalacticraftMenu.accepts(player.openContainer))
            return;
        var fields = data;
        if (MachineMenus.queueNative(player, target -> GalacticraftMenu.request(target, fields))) callback.cancel();
    }
}
