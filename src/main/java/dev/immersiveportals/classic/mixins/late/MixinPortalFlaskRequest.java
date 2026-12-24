package dev.immersiveportals.classic.mixins.late;

import net.minecraft.entity.player.EntityPlayer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import dev.immersiveportals.classic.compat.FlaskMenu;
import dev.immersiveportals.classic.compat.MachineMenus;
import gtPlusPlus.core.network.packet.PacketVolumetricFlaskGui;

@Mixin(value = PacketVolumetricFlaskGui.class, remap = false)
public abstract class MixinPortalFlaskRequest {

    @Inject(
        method = "handleServerMessage(Lnet/minecraft/entity/player/EntityPlayer;LgtPlusPlus/core/network/packet/PacketVolumetricFlaskGui;Lcpw/mods/fml/common/network/simpleimpl/MessageContext;)Lcpw/mods/fml/common/network/simpleimpl/IMessage;",
        at = @At("HEAD"),
        cancellable = true)
    private void ipclassic$capacity(EntityPlayer sender, PacketVolumetricFlaskGui packet, MessageContext context,
        CallbackInfoReturnable<IMessage> callback) {
        var player = context.getServerHandler().playerEntity;
        if (MachineMenus.queueNative(player, target -> {
            if (target.atBlock(packet.getX(), packet.getY(), packet.getZ()))
                FlaskMenu.submit(player, target.tile(), packet.getCustomValue());
        })) callback.setReturnValue(null);
    }
}
