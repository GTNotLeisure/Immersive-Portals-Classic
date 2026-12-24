package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.Entity;
import net.minecraft.entity.IMerchant;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntitySign;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Dynamic;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.server.PortalContainerSession;
import dev.immersiveportals.classic.server.PortalInteraction;

@Mixin(EntityPlayerMP.class)
public abstract class MixinPortalMenus {

    @Inject(method = "func_146100_a", at = @At("HEAD"), cancellable = true)
    private void ipclassic$placingSign(TileEntity tile, CallbackInfo callback) {
        if (tile instanceof TileEntitySign sign && PortalInteraction.deferSign((EntityPlayerMP) (Object) this, sign))
            callback.cancel();
    }

    /*
     * Validate before vanilla sends the window packet or opens a writable menu.
     */
    @Inject(method = { "displayGUIWorkbench", "displayGUIAnvil" }, at = @At("HEAD"), cancellable = true)
    private void ipclassic$station(int x, int y, int z, CallbackInfo callback) {
        if (!PortalInteraction.canOpenMenu((EntityPlayerMP) (Object) this, x, y, z)) callback.cancel();
    }

    @Inject(method = "displayGUIEnchantment", at = @At("HEAD"), cancellable = true)
    private void ipclassic$enchantment(int x, int y, int z, String title, CallbackInfo callback) {
        if (!PortalInteraction.canOpenMenu((EntityPlayerMP) (Object) this, x, y, z)) callback.cancel();
    }

    @Inject(method = "displayGUIMerchant", at = @At("HEAD"), cancellable = true)
    private void ipclassic$trade(IMerchant merchant, String title, CallbackInfo callback) {
        if (!PortalInteraction.canOpenMenu((EntityPlayerMP) (Object) this, merchant)) callback.cancel();
    }

    @ModifyArg(
        method = "displayGUIEnchantment",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/inventory/ContainerEnchantment;<init>(Lnet/minecraft/entity/player/InventoryPlayer;Lnet/minecraft/world/World;III)V"),
        index = 1)
    private World ipclassic$enchanting(World original) {
        return PortalInteraction.containerWorld((EntityPlayerMP) (Object) this, original);
    }

    @ModifyArg(
        method = "displayGUIAnvil",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/inventory/ContainerRepair;<init>(Lnet/minecraft/entity/player/InventoryPlayer;Lnet/minecraft/world/World;IIILnet/minecraft/entity/player/EntityPlayer;)V"),
        index = 1)
    private World ipclassic$repair(World original) {
        return PortalInteraction.containerWorld((EntityPlayerMP) (Object) this, original);
    }

    @ModifyArg(
        method = "displayGUIMerchant",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/inventory/ContainerMerchant;<init>(Lnet/minecraft/entity/player/InventoryPlayer;Lnet/minecraft/entity/IMerchant;Lnet/minecraft/world/World;)V"),
        index = 2)
    private World ipclassic$merchant(World original) {
        return PortalInteraction.containerWorld((EntityPlayerMP) (Object) this, original);
    }

    @WrapMethod(method = "onUpdate")
    private void ipclassic$beforeSlotSync(Operation<Void> original) {
        var player = (EntityPlayerMP) (Object) this;
        var menu = player.openContainer;
        if (menu == player.inventoryContainer || !PortalContainerSession.tracked(menu)) original.call();
        else PortalContainerSession.update(player, menu, original::call);
    }

    @WrapOperation(
        method = { "onUpdate", "onItemPickup" },
        at = @At(value = "INVOKE", target = "Lnet/minecraft/inventory/Container;detectAndSendChanges()V"),
        require = 0)
    private void ipclassic$slotSync(Container menu, Operation<Void> original) {
        ipclassic$sendChanges(menu, original);
    }

    @Dynamic("Player API moves the native body into localOnUpdate")
    @WrapOperation(
        method = "localOnUpdate",
        remap = false,
        at = @At(value = "INVOKE", remap = true, target = "Lnet/minecraft/inventory/Container;detectAndSendChanges()V"),
        require = 0)
    private void ipclassic$localSlotSync(Container menu, Operation<Void> original) {
        ipclassic$sendChanges(menu, original);
    }

    @Unique
    private void ipclassic$sendChanges(Container menu, Operation<Void> original) {
        var player = (EntityPlayerMP) (Object) this;
        if (menu == player.inventoryContainer || !PortalContainerSession.tracked(menu)) original.call(menu);
        else PortalContainerSession.synchronize(player, menu, () -> original.call(menu));
    }

    @WrapOperation(
        method = "onUpdate",
        at = @At(
            value = "INVOKE",
            remap = false,
            target = "Lnet/minecraftforge/common/ForgeHooks;canInteractWith(Lnet/minecraft/entity/player/EntityPlayer;Lnet/minecraft/inventory/Container;)Z"),
        require = 0)
    private boolean ipclassic$checkedSlotSync(EntityPlayer player, Container menu, Operation<Boolean> original) {
        return ipclassic$access(player, menu, original);
    }

    @Dynamic("Player API moves the native body into localOnUpdate")
    @WrapOperation(
        method = "localOnUpdate",
        remap = false,
        at = @At(
            value = "INVOKE",
            remap = false,
            target = "Lnet/minecraftforge/common/ForgeHooks;canInteractWith(Lnet/minecraft/entity/player/EntityPlayer;Lnet/minecraft/inventory/Container;)Z"),
        require = 0)
    private boolean ipclassic$checkedLocalSync(EntityPlayer player, Container menu, Operation<Boolean> original) {
        return ipclassic$access(player, menu, original);
    }

    @Unique
    private boolean ipclassic$access(EntityPlayer player, Container menu, Operation<Boolean> original) {
        if (menu != player.inventoryContainer && player instanceof EntityPlayerMP server
            && PortalContainerSession.synchronizedAccess(server, menu)) return true;
        return original.call(player, menu);
    }

    @WrapMethod(method = "closeContainer")
    private void ipclassic$closeMenu(Operation<Void> original) {
        PortalContainerSession.close((EntityPlayerMP) (Object) this, original::call);
    }

    @Inject(method = "mountEntity", at = @At("HEAD"), cancellable = true)
    private void ipclassic$preventRemoteMount(Entity mount, CallbackInfo callback) {
        var player = (EntityPlayerMP) (Object) this;
        if (mount != null && PortalInteraction.active(player, mount.worldObj)) callback.cancel();
    }
}
