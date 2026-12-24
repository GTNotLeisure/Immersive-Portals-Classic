package dev.immersiveportals.classic.mixins.late;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;

import org.spongepowered.asm.mixin.Mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;

import appeng.container.AEBaseContainer;
import appeng.core.sync.AppEngPacketHandlerBase.PacketTypes;
import appeng.core.sync.network.AppEngServerPacketHandler;
import appeng.core.sync.network.INetworkInfo;
import cpw.mods.fml.common.network.internal.FMLProxyPacket;
import dev.immersiveportals.classic.compat.AeMenus.Guarded;
import dev.immersiveportals.classic.compat.MachineMenus;

@Mixin(value = AppEngServerPacketHandler.class, remap = false)
public abstract class MixinPortalAeMenuPackets implements Guarded {

    @WrapMethod(method = "onPacketData")
    private void ipclassic$validateMenu(INetworkInfo network, FMLProxyPacket packet, EntityPlayer player,
        Operation<Void> original) {
        if (player instanceof EntityPlayerMP server && player.openContainer instanceof AEBaseContainer menu) {
            var data = packet.payload();
            if (data.readableBytes() < Integer.BYTES) return;
            if (data.getInt(data.readerIndex()) != PacketTypes.PACKET_COMPASS_REQUEST.ordinal()
                && MachineMenus.nativePacket(server, menu, () -> original.call(network, packet, player))) return;
        }
        original.call(network, packet, player);
    }
}
