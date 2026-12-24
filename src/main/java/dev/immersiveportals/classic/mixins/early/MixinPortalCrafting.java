package dev.immersiveportals.classic.mixins.early;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.ContainerPlayer;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.InventoryCraftResult;
import net.minecraft.inventory.InventoryCrafting;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;

import dev.immersiveportals.classic.client.PortalTravelGui.DeferredResult;
import dev.immersiveportals.classic.travel.TravelMessage;

@Mixin(ContainerPlayer.class)
public abstract class MixinPortalCrafting {

    @Shadow
    @Final
    private EntityPlayer thePlayer;

    @WrapWithCondition(
        method = "<init>(Lnet/minecraft/entity/player/InventoryPlayer;ZLnet/minecraft/entity/player/EntityPlayer;)V",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/inventory/ContainerPlayer;onCraftMatrixChanged(Lnet/minecraft/inventory/IInventory;)V"),
        require = 0)
    private boolean ipclassic$initialRecipe(ContainerPlayer menu, IInventory input) {
        if (menu.isLocalWorld || thePlayer == null
            || thePlayer.getClass() != EntityClientPlayerMP.class
            || thePlayer.inventoryContainer != null
            || menu.getClass() != ContainerPlayer.class
            || menu.windowId != 0
            || menu.craftMatrix != input
            || input == null
            || input.getClass() != InventoryCrafting.class
            || input.getSizeInventory() != 4
            || !(menu.craftResult instanceof DeferredResult result)
            || menu.craftResult.getClass() != InventoryCraftResult.class) return true;
        var client = Minecraft.getMinecraft();
        if (!(client.getNetHandler() instanceof TravelMessage.Receiver receiver)) return true;
        var travel = receiver.ipclassic$portalRespawn();
        if (travel == null || !travel.seamless()
            || client.theWorld == null
            || thePlayer.worldObj != client.theWorld
            || client.theWorld.provider.dimensionId != travel.destination()
            || !thePlayer.getUniqueID()
                .equals(client.thePlayer.getUniqueID())
            || menu.craftResult.getStackInSlot(0) != null) return true;
        for (int i = 0; i < 4; i++) {
            if (input.getStackInSlot(i) != null) return true;
        }
        result.ipclassic$deferRecipe(menu);
        return false;
    }

    @Inject(method = "onCraftMatrixChanged", at = @At("HEAD"))
    private void ipclassic$matrixChanged(IInventory input, CallbackInfo ci) {
        var menu = (ContainerPlayer) (Object) this;
        if (!menu.isLocalWorld && menu.craftResult instanceof DeferredResult result) result.ipclassic$deferRecipe(null);
    }
}
