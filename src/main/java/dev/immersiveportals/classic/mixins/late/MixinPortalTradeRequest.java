package dev.immersiveportals.classic.mixins.late;

import net.minecraft.entity.player.EntityPlayerMP;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.compat.ForestryTradeMenu;
import dev.immersiveportals.classic.compat.MachineMenus;
import dev.immersiveportals.classic.net.PortalNetwork;
import dev.immersiveportals.classic.server.PortalContainerSession;
import forestry.core.network.DataInputStreamForestry;
import forestry.core.network.packets.PacketCoordinates;
import forestry.mail.network.packets.PacketTraderAddressRequest;

@Mixin(value = PacketTraderAddressRequest.class, remap = false)
public abstract class MixinPortalTradeRequest {

    @Shadow
    private String addressName;

    @Inject(method = "onPacketData", at = @At("HEAD"), cancellable = true)
    private void ipclassic$address(DataInputStreamForestry data, EntityPlayerMP player, CallbackInfo callback) {
        var menu = player.openContainer;
        if (MachineMenus.isolated(menu)) {
            callback.cancel();
            return;
        }
        if (!PortalContainerSession.tracked(menu)) return;
        callback.cancel();
        var packet = (PacketCoordinates) (Object) this;
        var name = addressName;
        PortalNetwork.enqueue(player, () -> PortalContainerSession.dispatch(player, menu, () -> {
            var target = PortalContainerSession.currentTarget();
            if (target != null && target.world() == player.worldObj
                && target.atBlock(packet.getPosX(), packet.getPosY(), packet.getPosZ()))
                ForestryTradeMenu.submit(player, target.tile(), name);
        }));
    }
}
