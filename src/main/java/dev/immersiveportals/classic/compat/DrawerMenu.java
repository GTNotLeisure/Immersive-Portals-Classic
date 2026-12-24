package dev.immersiveportals.classic.compat;

import java.nio.ByteBuffer;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;

import com.jaquadro.minecraft.storagedrawers.StorageDrawers;
import com.jaquadro.minecraft.storagedrawers.block.tile.TileEntityDrawers;
import com.jaquadro.minecraft.storagedrawers.core.handlers.GuiHandler;
import com.jaquadro.minecraft.storagedrawers.inventory.ContainerDrawers;
import com.jaquadro.minecraft.storagedrawers.security.SecurityManager;

import cpw.mods.fml.common.ModContainer;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

public class DrawerMenu extends FmlMenu {

    private int[] counts;
    private byte[] snapshot;

    private DrawerMenu(ModContainer mod, int gui, TileEntityDrawers drawer) {
        super(mod, gui, drawer);
    }

    protected static FmlMenu createMenu(ModContainer mod, int gui, TileEntity tile) {
        return gui == GuiHandler.drawersGuiID && tile instanceof TileEntityDrawers drawer
            ? new DrawerMenu(mod, gui, drawer)
            : null;
    }

    @Override
    public TileEntity owner(Container menu, EntityPlayer player) {
        return menu instanceof ContainerDrawers ? super.owner(menu, player) : null;
    }

    @Override
    public boolean allowed(EntityPlayerMP player, TileEntity tile, int side) {
        var drawer = (TileEntityDrawers) tile;
        return StorageDrawers.config.cache.enableDrawerUI && !drawer.isSealed()
            && (counts == null || counts.length == drawer.getDrawerCount())
            && SecurityManager.hasAccess(player.getGameProfile(), drawer);
    }

    /*
     * The native slot sends the item but cannot represent a full drawer count in its stack size.
     */
    @Override
    public byte[] describe(TileEntity tile) {
        var drawer = (TileEntityDrawers) tile;
        int size = drawer.getDrawerCount();
        if (counts == null) counts = new int[size];
        boolean changed = snapshot == null;
        for (int i = 0; i < size; i++) {
            int amount = drawer.getDrawer(i)
                .getStoredItemCount();
            changed |= amount != counts[i];
            counts[i] = amount;
        }
        if (changed) {
            var data = ByteBuffer.allocate(size * Integer.BYTES);
            data.asIntBuffer()
                .put(counts);
            snapshot = data.array();
        }
        return snapshot;
    }

    @Override
    @SideOnly(Side.CLIENT)
    public void update(TileEntity tile, byte[] state) {
        var drawer = (TileEntityDrawers) tile;
        int size = drawer.getDrawerCount();
        if (state.length != size * Integer.BYTES) throw new IllegalArgumentException("Invalid portal drawer count");
        if (counts == null) counts = new int[size];
        ByteBuffer.wrap(state)
            .asIntBuffer()
            .get(counts);
        for (int i = 0; i < size; i++) drawer.clientUpdateCount(i, counts[i]);
    }

    @SideOnly(Side.CLIENT)
    public void applyStack(int slot, ItemStack stack) {
        var drawer = (TileEntityDrawers) target;
        int index = drawer.getDrawerInventory()
            .getDrawerSlot(slot);
        var content = drawer.getDrawer(index);
        if (content == null) return;
        var previous = content.getStoredItemPrototype();
        if (previous == stack || previous != null && stack != null
            && previous.isItemEqual(stack)
            && ItemStack.areItemStackTagsEqual(previous, stack)) return;
        content.setStoredItem(stack, counts[index]);
    }
}
