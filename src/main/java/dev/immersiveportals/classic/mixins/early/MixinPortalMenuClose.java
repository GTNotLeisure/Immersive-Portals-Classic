package dev.immersiveportals.classic.mixins.early;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.Container;
import net.minecraft.item.ItemStack;
import net.minecraft.network.play.server.S2EPacketCloseWindow;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.client.PortalTileView;
import dev.immersiveportals.classic.portal.PortalMenuView;

@Mixin(NetHandlerPlayClient.class)
public abstract class MixinPortalMenuClose {

    @Inject(method = "handleCloseWindow", at = @At("HEAD"), cancellable = true)
    private void ipclassic$closeMatchingMenu(S2EPacketCloseWindow message, CallbackInfo callback) {
        int window = ((AccessorPortalServerCloseWindow) message).ipclassic$window();
        if (!PortalTileView.matchesWindow(window)) callback.cancel();
    }

    @WrapOperation(
        method = "handleCloseWindow",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/entity/EntityClientPlayerMP;closeScreenNoPacket()V"),
        require = 0)
    private void ipclassic$closeScreen(EntityClientPlayerMP player, Operation<Void> original) {
        var menu = player.openContainer;
        if (ipclassic$menuPlayer(menu) == null) original.call(player);
        else PortalMenuView.invoke(player, menu, () -> original.call(player));
        if (player.openContainer != menu) PortalMenuView.unbind(menu);
    }

    /*
     * The first call in each slot handler updates the player inventory.
     */
    @WrapOperation(
        method = "handleWindowItems",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/inventory/Container;putStacksInSlots([Lnet/minecraft/item/ItemStack;)V",
            ordinal = 1))
    private void ipclassic$contents(Container menu, ItemStack[] stacks, Operation<Void> original) {
        var player = ipclassic$menuPlayer(menu);
        if (player == null) original.call(menu, stacks);
        else PortalMenuView.invoke(player, menu, () -> original.call(menu, stacks));
    }

    @WrapOperation(
        method = "handleSetSlot",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/inventory/Container;putStackInSlot(ILnet/minecraft/item/ItemStack;)V",
            ordinal = 1))
    private void ipclassic$slot(Container menu, int slot, ItemStack stack, Operation<Void> original) {
        var player = ipclassic$menuPlayer(menu);
        if (player == null) original.call(menu, slot, stack);
        else PortalMenuView.invoke(player, menu, () -> original.call(menu, slot, stack));
    }

    @WrapOperation(
        method = "handleWindowProperty",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/inventory/Container;updateProgressBar(II)V"))
    private void ipclassic$progress(Container menu, int key, int value, Operation<Void> original) {
        var player = ipclassic$menuPlayer(menu);
        if (player == null) original.call(menu, key, value);
        else PortalMenuView.invoke(player, menu, () -> original.call(menu, key, value));
    }

    @Unique
    private EntityPlayer ipclassic$menuPlayer(Container menu) {
        var client = Minecraft.getMinecraft();
        var player = client.thePlayer;
        return player != null && player.sendQueue == (Object) this
            && player.openContainer == menu
            && menu != player.inventoryContainer
            && player.worldObj == client.theWorld
            && client.func_152345_ab() ? player : null;
    }
}
