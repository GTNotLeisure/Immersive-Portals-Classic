package dev.immersiveportals.classic.mixins.early;

import net.minecraft.block.BlockHopper;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.IHopper;
import net.minecraft.tileentity.TileEntityHopper;
import net.minecraftforge.common.util.ForgeDirection;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;

import dev.immersiveportals.classic.server.PortalInventories;
import dev.immersiveportals.classic.travel.PortalCargo;
import dev.immersiveportals.classic.travel.PortalPickup;

@Mixin(TileEntityHopper.class)
public abstract class MixinPortalHopper {

    /*
     * A provisional cart can be visible during another passenger's join event, before the move commits.
     */
    @ModifyReturnValue(method = "func_145893_b", at = @At("RETURN"))
    private static IInventory ipclassic$committed(IInventory inventory) {
        return inventory instanceof Entity carrier && PortalCargo.reserved(carrier) ? null : inventory;
    }

    @ModifyReturnValue(method = "func_145895_l", at = @At("RETURN"))
    private IInventory ipclassic$output(IInventory local) {
        if (local != null) return local;
        var hopper = (TileEntityHopper) (Object) this;
        int direction = BlockHopper.getDirectionFromMetadata(hopper.getBlockMetadata());
        return PortalInventories.output(hopper, ForgeDirection.getOrientation(direction));
    }

    /*
     * Forge asks both stack limits after slot and side callbacks. Keep the offer intact if those closed the route.
     */
    @Inject(
        method = "func_145899_c",
        at = { @At(value = "INVOKE", target = "Ljava/lang/Math;min(II)I", ordinal = 0, remap = false),
            @At(value = "INVOKE", target = "Ljava/lang/Math;min(II)I", ordinal = 2, remap = false) },
        cancellable = true,
        require = 2)
    private static void ipclassic$commit(IInventory inventory, ItemStack offer, int slot, int side,
        CallbackInfoReturnable<ItemStack> callback) {
        if (!PortalInventories.accepts(inventory)) callback.setReturnValue(offer);
    }

    @ModifyReturnValue(method = "func_145884_b", at = @At("RETURN"))
    private static IInventory ipclassic$input(IInventory local, IHopper hopper) {
        if (hopper instanceof Entity carrier && PortalCargo.reserved(carrier)) return null;
        return local != null ? local : PortalInventories.find(hopper, ForgeDirection.UP);
    }

    @Inject(
        method = "func_145891_a",
        at = @At(
            value = "INVOKE_ASSIGN",
            target = "Lnet/minecraft/tileentity/TileEntityHopper;func_145897_a(Lnet/minecraft/world/World;DDD)Lnet/minecraft/entity/item/EntityItem;"),
        cancellable = true,
        require = 0)
    private static void ipclassic$looseItem(IHopper hopper, CallbackInfoReturnable<Boolean> callback,
        @Local EntityItem local) {
        if (local == null && PortalInventories.collect(hopper)) callback.setReturnValue(true);
    }

    @WrapMethod(method = "func_145898_a")
    private static boolean ipclassic$insert(IInventory inventory, EntityItem item, Operation<Boolean> original) {
        if (inventory instanceof Entity carrier && PortalCargo.reserved(carrier)) return false;
        return PortalPickup.insert(item, () -> original.call(inventory, item));
    }

    @WrapOperation(
        method = "func_145898_a",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/entity/item/EntityItem;getEntityItem()Lnet/minecraft/item/ItemStack;"))
    private static ItemStack ipclassic$stack(EntityItem item, Operation<ItemStack> original) {
        var selected = PortalInventories.selected(item);
        return selected != null ? selected : original.call(item);
    }

    @Inject(
        method = "func_145898_a",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/tileentity/TileEntityHopper;func_145889_a(Lnet/minecraft/inventory/IInventory;Lnet/minecraft/item/ItemStack;I)Lnet/minecraft/item/ItemStack;"),
        cancellable = true)
    private static void ipclassic$checkOffer(IInventory inventory, EntityItem item,
        CallbackInfoReturnable<Boolean> callback, @Local ItemStack offered) {
        if (!PortalInventories.permits(inventory, item, offered)) callback.setReturnValue(false);
    }
}
