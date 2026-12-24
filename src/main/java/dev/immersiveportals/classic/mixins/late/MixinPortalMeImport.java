package dev.immersiveportals.classic.mixins.late;

import net.minecraft.item.ItemStack;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;

import appeng.parts.automation.PartImportBus;
import dev.immersiveportals.classic.compat.MeBusInventory;

@Mixin(value = PartImportBus.class, remap = false)
public abstract class MixinPortalMeImport {

    /*
     * AE2 checks power a second time after extraction. Return any surplus before it shrinks the extracted stack.
     */
    @ModifyExpressionValue(
        method = "importStuff(Ljava/lang/Object;Lappeng/api/storage/data/IAEItemStack;Lappeng/api/storage/IMEMonitor;Lappeng/api/networking/energy/IEnergySource;Lappeng/api/config/FuzzyMode;)Z",
        at = @At(value = "INVOKE", target = "Ljava/lang/Math;min(DD)D"),
        require = 1)
    private double ipclassic$power(double available, @Local(argsOnly = true) Object target, @Local ItemStack pulled) {
        if (target instanceof MeBusInventory remote) {
            int excess = pulled.stackSize - (int) (available + .01);
            if (excess > 0) {
                var stack = pulled.copy();
                stack.stackSize = excess;
                remote.recover(remote.addItems(stack));
            }
        }
        return available;
    }

    @ModifyExpressionValue(
        method = "importStuff(Ljava/lang/Object;Lappeng/api/storage/data/IAEItemStack;Lappeng/api/storage/IMEMonitor;Lappeng/api/networking/energy/IEnergySource;Lappeng/api/config/FuzzyMode;)Z",
        at = @At(
            value = "INVOKE",
            target = "Lappeng/util/InventoryAdaptor;addItems(Lnet/minecraft/item/ItemStack;)Lnet/minecraft/item/ItemStack;"),
        require = 1)
    private ItemStack ipclassic$remainder(ItemStack remainder, @Local(argsOnly = true) Object target) {
        if (target instanceof MeBusInventory remote) remote.recover(remainder);
        return remainder;
    }
}
