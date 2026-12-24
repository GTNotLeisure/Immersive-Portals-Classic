package dev.immersiveportals.classic.mixins.early;

import net.minecraft.client.multiplayer.PlayerControllerMP;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.Container;
import net.minecraft.item.ItemStack;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.portal.PortalMenuView;

@Mixin(PlayerControllerMP.class)
public abstract class MixinPortalMenuClick {

    @WrapOperation(
        method = "windowClick",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/inventory/Container;slotClick(IIILnet/minecraft/entity/player/EntityPlayer;)Lnet/minecraft/item/ItemStack;"))
    private ItemStack ipclassic$predict(Container menu, int slot, int button, int mode, EntityPlayer player,
        Operation<ItemStack> original) {
        if (menu == player.inventoryContainer) return original.call(menu, slot, button, mode, player);
        return PortalMenuView.invoke(player, menu, () -> original.call(menu, slot, button, mode, player));
    }
}
