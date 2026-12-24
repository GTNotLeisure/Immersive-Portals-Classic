package dev.immersiveportals.classic.mixins.early;

import net.minecraft.inventory.ContainerPlayer;
import net.minecraft.inventory.InventoryCraftResult;
import net.minecraft.item.ItemStack;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.immersiveportals.classic.client.PortalTravelGui.DeferredResult;

@Mixin(InventoryCraftResult.class)
public abstract class MixinPortalCraftResult implements DeferredResult {

    @Unique
    private ContainerPlayer ipclassic$pendingRecipe;

    @Override
    public void ipclassic$deferRecipe(ContainerPlayer menu) {
        ipclassic$pendingRecipe = menu;
    }

    @Inject(method = { "getStackInSlot", "getStackInSlotOnClosing", "decrStackSize" }, at = @At("HEAD"))
    private void ipclassic$readRecipe(CallbackInfoReturnable<ItemStack> cir) {
        var menu = ipclassic$pendingRecipe;
        if (menu == null) return;
        ipclassic$pendingRecipe = null;
        if (menu.craftResult == (Object) this) menu.onCraftMatrixChanged(menu.craftMatrix);
    }

    @Inject(method = "setInventorySlotContents", at = @At("HEAD"))
    private void ipclassic$replaceRecipe(CallbackInfo ci) {
        ipclassic$pendingRecipe = null;
    }
}
