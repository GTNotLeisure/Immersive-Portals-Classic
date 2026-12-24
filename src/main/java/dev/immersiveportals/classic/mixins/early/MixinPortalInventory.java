package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.ContainerPlayer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;

import dev.immersiveportals.classic.client.PortalTravelGui;
import dev.immersiveportals.classic.travel.PortalTeleporter;

@Mixin(EntityPlayer.class)
public abstract class MixinPortalInventory {

    // Vanilla removes the living player from the old world via setDead. Both callbacks would drop the cursor and grid.
    @WrapWithCondition(
        method = "setDead",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/inventory/Container;onContainerClosed(Lnet/minecraft/entity/player/EntityPlayer;)V"))
    private boolean ipclassic$closeInventory(Container menu, EntityPlayer player) {
        if (player != (Object) this || player.getHealth() <= 0 || player.deathTime != 0) return true;
        if (player instanceof EntityPlayerMP server) {
            if ((menu == player.inventoryContainer || menu == player.openContainer)
                && PortalTeleporter.carrying(server)) return false;
            return !(menu instanceof ContainerPlayer) || menu != player.inventoryContainer
                || menu.windowId != 0
                || menu != player.openContainer
                || !PortalTeleporter.transferringInventory(server);
        }
        if (player.worldObj != null && player.worldObj.isRemote
            && (menu == player.inventoryContainer || menu == player.openContainer)
            && PortalTravelGui.carrying(player, player.openContainer)) return false;
        if (menu.windowId != 0) return true;
        return player.worldObj == null || !player.worldObj.isRemote
            || !PortalTravelGui.transferringInventory(player, menu);
    }
}
