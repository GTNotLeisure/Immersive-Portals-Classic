package dev.immersiveportals.classic.mixins.late;

import net.minecraft.item.ItemStack;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.jaquadro.minecraft.storagedrawers.block.tile.TileEntityDrawers;
import com.jaquadro.minecraft.storagedrawers.inventory.InventoryStorage;

import dev.immersiveportals.classic.client.MenuWorld;
import dev.immersiveportals.classic.client.PortalTileView;
import dev.immersiveportals.classic.compat.DrawerMenu;

@Mixin(value = InventoryStorage.class, remap = false)
public abstract class MixinPortalDrawerInventory {

    @Shadow
    private TileEntityDrawers tile;

    @Inject(method = { "setInventorySlotContents", "func_70299_a" }, at = @At("HEAD"))
    private void ipclassic$drawerStack(int slot, ItemStack stack, CallbackInfo callback) {
        if (tile.getWorldObj() instanceof MenuWorld && PortalTileView.adapter(tile) instanceof DrawerMenu menu)
            menu.applyStack(slot, stack);
    }
}
