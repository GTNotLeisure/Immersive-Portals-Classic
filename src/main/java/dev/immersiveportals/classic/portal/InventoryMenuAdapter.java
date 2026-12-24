package dev.immersiveportals.classic.portal;

import java.util.function.IntUnaryOperator;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.Slot;
import net.minecraft.tileentity.TileEntity;

import cpw.mods.fml.common.ModContainer;
import cpw.mods.fml.common.registry.GameRegistry;

public record InventoryMenuAdapter(ModContainer mod, String blockName, IntUnaryOperator screen)
    implements TileMenuAdapter {

    @Override
    public boolean handles(Block block) {
        // The adapter can be installed before the other mod has registered its blocks.
        return block != null && block == GameRegistry.findBlock(mod.getModId(), blockName);
    }

    @Override
    public int guiId(Block block) {
        return handles(block) ? screen.applyAsInt(0) : -1;
    }

    @Override
    public int guiId(MenuTile address, int side) {
        return handles(address.block()) ? screen.applyAsInt(address.metadata()) : -1;
    }

    @Override
    public boolean accepts(Block block, TileEntity tile) {
        return tile instanceof IInventory inventory && inventory.getSizeInventory() > 0
            && handles(block)
            && tile.getBlockType() == block
            && screen.applyAsInt(tile.getBlockMetadata()) >= 0;
    }

    @Override
    public TileEntity owner(Container menu) {
        return owner(menu, null);
    }

    @Override
    public TileEntity owner(Container menu, EntityPlayer viewer) {
        TileEntity owner = null;
        InventoryPlayer player = viewer == null ? null : viewer.inventory;
        for (Object entry : menu.inventorySlots) {
            if (!(entry instanceof Slot slot)) return null;
            if (slot.inventory instanceof InventoryPlayer inventory) {
                if (player != null && player != inventory) return null;
                player = inventory;
            } else if (slot.inventory instanceof TileEntity tile) {
                if (owner != null && owner != tile || slot.getSlotIndex() < 0
                    || slot.getSlotIndex() >= slot.inventory.getSizeInventory()) return null;
                owner = tile;
            } else return null;
        }
        return owner;
    }
}
