package dev.immersiveportals.classic.mixins.late;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.compat.TelepadMenu;
import dev.immersiveportals.classic.server.PortalTileMenus;
import micdoodle8.mods.galacticraft.planets.asteroids.network.PacketSimpleAsteroids;
import micdoodle8.mods.galacticraft.planets.asteroids.network.PacketSimpleAsteroids.EnumSimplePacketAsteroids;

@Mixin(value = PacketSimpleAsteroids.class, remap = false)
public abstract class MixinPortalTelepadRequest {

    @Shadow
    private EnumSimplePacketAsteroids type;

    @Inject(method = "handleServerSide", at = @At("HEAD"), cancellable = true)
    private void ipclassic$address(EntityPlayer sender, CallbackInfo callback) {
        if (type == EnumSimplePacketAsteroids.S_UPDATE_ADVANCED_GUI && sender instanceof EntityPlayerMP player
            && PortalTileMenus.active(player.openContainer, TelepadMenu.class)) callback.cancel();
    }
}
