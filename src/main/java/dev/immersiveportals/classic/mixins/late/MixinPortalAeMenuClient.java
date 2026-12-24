package dev.immersiveportals.classic.mixins.late;

import net.minecraft.client.Minecraft;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import appeng.container.AEBaseContainer;
import appeng.core.sync.AppEngPacket;
import appeng.core.sync.network.NetworkHandler;
import appeng.core.sync.packets.PacketClickOrDragFakeSlot;
import appeng.core.sync.packets.PacketConfigButton;
import appeng.core.sync.packets.PacketInventoryAction;
import appeng.core.sync.packets.PacketSwapSlots;
import appeng.core.sync.packets.PacketValueConfig;
import appeng.core.sync.packets.PacketVirtualSlot;
import dev.immersiveportals.classic.client.PortalTileView;
import dev.immersiveportals.classic.compat.AeMenus;
import dev.immersiveportals.classic.compat.AePhantomSlots;
import dev.immersiveportals.classic.compat.FmlMenu;

@Mixin(value = NetworkHandler.class, remap = false)
public abstract class MixinPortalAeMenuClient {

    @Inject(method = "sendToServer", at = @At("HEAD"), cancellable = true)
    private void ipclassic$bindAction(AppEngPacket action, CallbackInfo callback) {
        if (!(action instanceof PacketSwapSlots || action instanceof PacketInventoryAction
            || action instanceof PacketConfigButton
            || action instanceof PacketValueConfig
            || action instanceof PacketClickOrDragFakeSlot
            || action instanceof PacketVirtualSlot)
            || !(PortalTileView.active(AeMenus.class) || PortalTileView.active(FmlMenu.class)
                && Minecraft.getMinecraft().thePlayer.openContainer instanceof AEBaseContainer))
            return;
        callback.cancel();
        var data = action.getProxy()
            .payload();
        if (action instanceof PacketVirtualSlot) AePhantomSlots.send(data.duplicate());
        else PortalTileView.sendPacket(data);
    }
}
