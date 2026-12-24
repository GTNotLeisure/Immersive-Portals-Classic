package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import crazypants.enderio.machine.PacketIoMode;
import crazypants.enderio.machine.PacketRedstoneMode;
import crazypants.enderio.machine.alloy.PacketClientState;
import dev.immersiveportals.classic.compat.MachineMenus;

@Mixin(value = { PacketIoMode.class, PacketRedstoneMode.class, PacketClientState.class }, remap = false)
public abstract class MixinPortalEnderPackets {

    /*
     * FML invokes the shared IMessage bridge before any handler looks up coordinates in the player's world.
     */
    @WrapMethod(
        method = "onMessage(Lcpw/mods/fml/common/network/simpleimpl/IMessage;Lcpw/mods/fml/common/network/simpleimpl/MessageContext;)Lcpw/mods/fml/common/network/simpleimpl/IMessage;",
        require = 1)
    private IMessage ipclassic$control(IMessage message, MessageContext context, Operation<IMessage> original) {
        var player = context.getServerHandler().playerEntity;
        if (MachineMenus.nativePacket(player, player.openContainer, () -> original.call(message, context))) return null;
        return original.call(message, context);
    }
}
