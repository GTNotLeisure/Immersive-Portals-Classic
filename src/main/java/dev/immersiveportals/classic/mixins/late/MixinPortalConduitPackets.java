package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import crazypants.enderio.conduit.gui.PacketFluidChannel;
import crazypants.enderio.conduit.gui.PacketFluidFilter;
import crazypants.enderio.conduit.gui.PacketOpenConduitUI;
import crazypants.enderio.conduit.gui.PacketSlotVisibility;
import crazypants.enderio.conduit.gui.item.PacketExistingItemFilterSnapshot;
import crazypants.enderio.conduit.gui.item.PacketModItemFilter;
import crazypants.enderio.conduit.packet.PacketConnectionMode;
import crazypants.enderio.conduit.packet.PacketExtractMode;
import crazypants.enderio.conduit.packet.PacketItemConduitFilter;
import crazypants.enderio.conduit.packet.PacketOCConduitSignalColor;
import crazypants.enderio.conduit.packet.PacketRedstoneConduitOutputStrength;
import crazypants.enderio.conduit.packet.PacketRedstoneConduitSignalColor;
import crazypants.enderio.conduit.packet.PacketRoundRobinMode;
import dev.immersiveportals.classic.compat.MachineMenus;

@Mixin(
    value = { PacketOpenConduitUI.class, PacketSlotVisibility.class, PacketConnectionMode.class,
        PacketExtractMode.class, PacketRoundRobinMode.class, PacketRedstoneConduitSignalColor.class,
        PacketRedstoneConduitOutputStrength.class, PacketOCConduitSignalColor.class, PacketFluidChannel.class,
        PacketFluidFilter.class, PacketItemConduitFilter.class, PacketModItemFilter.class,
        PacketExistingItemFilterSnapshot.class },
    remap = false)
public abstract class MixinPortalConduitPackets {

    /*
     * Reject unsequenced actions before Ender Core resolves packet coordinates in the player's physical world.
     */
    @WrapMethod(
        method = "onMessage(Lcpw/mods/fml/common/network/simpleimpl/IMessage;Lcpw/mods/fml/common/network/simpleimpl/MessageContext;)Lcpw/mods/fml/common/network/simpleimpl/IMessage;",
        require = 1)
    private IMessage ipclassic$conduit(IMessage message, MessageContext context, Operation<IMessage> original) {
        var player = context.getServerHandler().playerEntity;
        if (MachineMenus.queueNative(player, target -> original.call(message, context))) return null;
        return original.call(message, context);
    }
}
