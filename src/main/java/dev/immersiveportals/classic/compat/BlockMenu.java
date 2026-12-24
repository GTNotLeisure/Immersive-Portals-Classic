package dev.immersiveportals.classic.compat;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.Slot;
import net.minecraft.tileentity.TileEntity;

import cpw.mods.fml.common.ModContainer;
import dev.immersiveportals.classic.portal.MenuTile;

public class BlockMenu extends FmlMenu {

    private final Block block;

    private BlockMenu(ModContainer mod, int gui, Block block) {
        super(mod, gui, null);
        this.block = block;
    }

    public static boolean handles(Object mod, Block block) {
        var owner = provider(block);
        return owner != null && owner.getMod() == mod;
    }

    public static BlockMenu forBlock(ModContainer mod, int gui, MenuTile address) {
        var block = address.block();
        return mod != null && !block.hasTileEntity(address.metadata()) && provider(block) == mod
            ? new BlockMenu(mod, gui, block)
            : null;
    }

    @Override
    public boolean accepts(Block candidate, TileEntity tile) {
        return block == candidate && tile == null;
    }

    @Override
    public int guiId(Block candidate) {
        return block == candidate ? gui : -1;
    }

    /*
     * A table can combine temporary recipe slots with the opening player's inventory without owning a tile.
     */
    @Override
    public boolean boundTo(Container menu, EntityPlayer player, TileEntity tile) {
        if (menu == null || tile != null || menu == player.inventoryContainer) return false;
        boolean inventory = false;
        for (Object entry : menu.inventorySlots) {
            if (!(entry instanceof Slot slot) || slot.inventory instanceof TileEntity) return false;
            if (slot.inventory instanceof InventoryPlayer owner) {
                if (owner != player.inventory) return false;
                inventory = true;
            }
        }
        return inventory;
    }

    @Override
    public TileEntity owner(Container menu, EntityPlayer player) {
        return null;
    }
}
