package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.network.Packet;
import net.minecraft.network.play.client.C0DPacketCloseWindow;
import net.minecraft.network.play.client.C0EPacketClickWindow;
import net.minecraft.network.play.client.C0FPacketConfirmTransaction;
import net.minecraft.network.play.client.C11PacketEnchantItem;
import net.minecraft.network.play.client.C12PacketUpdateSign;
import net.minecraft.network.play.client.C17PacketCustomPayload;
import net.minecraft.network.play.server.S23PacketBlockChange;
import net.minecraft.network.play.server.S35PacketUpdateTileEntity;
import net.minecraft.world.WorldServer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;

import dev.immersiveportals.classic.server.PortalContainerSession;
import dev.immersiveportals.classic.server.PortalInteraction;
import dev.immersiveportals.classic.server.PortalSigns;

@Mixin(NetHandlerPlayServer.class)
public abstract class MixinPortalWindow {

    @Shadow
    public EntityPlayerMP playerEntity;

    @ModifyExpressionValue(
        method = "processUpdateSign",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/server/MinecraftServer;worldServerForDimension(I)Lnet/minecraft/world/WorldServer;"))
    private WorldServer ipclassic$signWorld(WorldServer original, C12PacketUpdateSign packet) {
        return PortalSigns.destination(original, playerEntity, packet);
    }

    @Inject(method = "processCloseWindow", at = @At("HEAD"), cancellable = true)
    private void ipclassic$closeMatchingMenu(C0DPacketCloseWindow packet, CallbackInfo callback) {
        var menu = playerEntity.openContainer;
        if (PortalContainerSession.tracked(menu)
            && ((AccessorPortalCloseWindow) packet).ipclassic$window() != menu.windowId) {
            callback.cancel();
        }
    }

    @WrapMethod(method = "processClickWindow")
    private void ipclassic$click(C0EPacketClickWindow packet, Operation<Void> original) {
        ipclassic$dispatch(packet, packet.func_149548_c(), original);
    }

    @WrapMethod(method = "processConfirmTransaction")
    private void ipclassic$confirm(C0FPacketConfirmTransaction packet, Operation<Void> original) {
        ipclassic$dispatch(packet, packet.func_149532_c(), original);
    }

    @WrapMethod(method = "processEnchantItem")
    private void ipclassic$enchant(C11PacketEnchantItem packet, Operation<Void> original) {
        ipclassic$dispatch(packet, packet.func_149539_c(), original);
    }

    @Inject(
        method = "processClickWindow",
        at = @At(
            value = "INVOKE_ASSIGN",
            target = "Lnet/minecraft/inventory/Container;slotClick(IIILnet/minecraft/entity/player/EntityPlayer;)Lnet/minecraft/item/ItemStack;"),
        cancellable = true)
    private void ipclassic$afterClick(C0EPacketClickWindow packet, CallbackInfo callback) {
        if (PortalContainerSession.retired(playerEntity)) callback.cancel();
    }

    @Inject(
        method = "processEnchantItem",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/inventory/Container;detectAndSendChanges()V"),
        cancellable = true)
    private void ipclassic$afterEnchant(C11PacketEnchantItem packet, CallbackInfo callback) {
        if (PortalContainerSession.retired(playerEntity)) callback.cancel();
    }

    @WrapMethod(method = "processVanilla250Packet")
    private void ipclassic$menuAction(C17PacketCustomPayload packet, Operation<Void> original) {
        String channel = packet.func_149559_c();
        if ("MC|Beacon".equals(channel) || "MC|TrSel".equals(channel) || "MC|ItemName".equals(channel))
            ipclassic$dispatch(packet, playerEntity.openContainer.windowId, original);
        else original.call(packet);
    }

    @Unique
    private void ipclassic$dispatch(Packet packet, int window, Operation<Void> original) {
        var menu = playerEntity.openContainer;
        if (menu == playerEntity.inventoryContainer || !PortalContainerSession.tracked(menu)) original.call(packet);
        else if (menu.windowId == window)
            PortalContainerSession.dispatch(playerEntity, menu, () -> original.call(packet));
    }

    // Some tools send a direct correction from inside the server callback. These packets have no dimension field.
    @Inject(method = "sendPacket", at = @At("HEAD"), cancellable = true)
    private void ipclassic$filterRemoteUpdate(Packet packet, CallbackInfo callback) {
        if ((packet instanceof S23PacketBlockChange || packet instanceof S35PacketUpdateTileEntity)
            && (PortalInteraction.remote(playerEntity) || PortalContainerSession.remoteCallback(playerEntity)))
            callback.cancel();
    }
}
