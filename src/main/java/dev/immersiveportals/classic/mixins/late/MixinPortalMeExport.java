package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;

import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IAEStack;
import appeng.parts.automation.PartBaseExportBus;
import appeng.util.InventoryAdaptor;
import dev.immersiveportals.classic.compat.MeBusInventory;

@Mixin(value = PartBaseExportBus.class, remap = false)
public abstract class MixinPortalMeExport {

    /*
     * A callback can fill the source grid after extraction. Preserve a rejected return at the exporting bus.
     */
    @ModifyExpressionValue(
        method = "pushItemIntoTarget",
        at = @At(
            value = "INVOKE",
            target = "Lappeng/api/storage/IMEInventory;injectItems(Lappeng/api/storage/data/IAEStack;Lappeng/api/config/Actionable;Lappeng/api/networking/security/BaseActionSource;)Lappeng/api/storage/data/IAEStack;"),
        require = 1)
    private IAEStack<?> ipclassic$remainder(IAEStack<?> remainder, @Local InventoryAdaptor target) {
        if (remainder instanceof IAEItemStack item && target instanceof MeBusInventory remote) remote.recover(item);
        return remainder;
    }
}
