package dev.immersiveportals.classic.compat;

import net.minecraft.block.Block;
import net.minecraft.inventory.IInventory;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.common.util.ForgeDirection;

import cpw.mods.fml.common.ModContainer;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.client.PortalTileView;
import dev.immersiveportals.classic.mixins.late.AccessorPortalRack;
import dev.immersiveportals.classic.net.TileDescriptions;
import li.cil.oc.api.component.RackMountable;
import li.cil.oc.api.internal.Rack;
import li.cil.oc.common.GuiType$;
import scala.Option$;

public class RackMenu extends FmlMenu {

    private static final int CONNECTIONS = 4;

    private final int slot;
    private final RackMountable mount;
    private final byte[] state;

    private RackMenu(ModContainer mod, int gui, TileEntity tile, int slot, RackMountable mount) {
        super(mod, gui, tile);
        this.slot = slot;
        this.mount = mount;
        state = slot < 0 ? TileDescriptions.EMPTY : new byte[] { (byte) slot };
    }

    private static boolean mounted(int gui, TileEntity tile) {
        if (!(tile instanceof Rack)) return false;
        var types = GuiType$.MODULE$;
        return gui == types.ServerInRack()
            .id() || gui
                == types.DiskDriveMountableInRack()
                    .id();
    }

    /*
     * Only the two mountable screens encode a slot in the upper byte of the FML Y argument.
     */
    protected static int blockY(int gui, TileEntity tile, int y) {
        return mounted(gui, tile) ? GuiType$.MODULE$.extractY(y) : y;
    }

    protected static FmlMenu createMenu(ModContainer mod, int gui, TileEntity tile, int y, byte[] state) {
        if (tile instanceof Rack && gui == GuiType$.MODULE$.Rack()
            .id()) return new RackMenu(mod, gui, tile, -1, null);
        if (!mounted(gui, tile)) return new FmlMenu(mod, gui, tile);
        var rack = (Rack) tile;
        if (state != null && state.length != 1) return null;
        int slot = state == null ? GuiType$.MODULE$.extractSlot(y) : Byte.toUnsignedInt(state[0]);
        if (slot >= rack.getSizeInventory()) return null;
        if (state != null) return new RackMenu(mod, gui, tile, slot, null);
        if (GuiType$.MODULE$.extractY(y) != tile.yCoord) return null;
        var mount = rack.getMountable(slot);
        return mount instanceof IInventory ? new RackMenu(mod, gui, tile, slot, mount) : null;
    }

    @Override
    public int guiY(int blockY) {
        return slot < 0 ? blockY : GuiType$.MODULE$.embedSlot(blockY, slot);
    }

    @Override
    public byte[] describe(TileEntity tile) {
        return state;
    }

    @Override
    public boolean accepts(Block block, TileEntity tile) {
        if (!super.accepts(block, tile)) return false;
        if (slot < 0) return true;
        var rack = (Rack) tile;
        return mount != null ? rack.getMountable(slot) == mount : rack.getStackInSlot(slot) != null;
    }

    @SideOnly(Side.CLIENT)
    public void connect(int bay, int node, ForgeDirection side) {
        if (slot < 0 && node >= 0 && node < CONNECTIONS)
            PortalTileView.configure(1 + bay * CONNECTIONS + node, side.ordinal());
    }

    @Override
    public boolean configure(TileEntity tile, int key, int value) {
        if (slot >= 0 || tile != target
            || !(tile instanceof Rack rack)
            || !(tile instanceof AccessorPortalRack controls)) return false;
        if (key == 0) {
            if (value > 1) return false;
            controls.ipclassic$setRelay(value != 0);
            return true;
        }
        int bay = (key - 1) / CONNECTIONS;
        int node = (key - 1) % CONNECTIONS;
        if (bay >= rack.getSizeInventory() || value > ForgeDirection.UNKNOWN.ordinal()) return false;
        var mounted = rack.getMountable(bay);
        if (mounted == null
            || node > 0 && (mounted.getConnectableCount() < node || mounted.getConnectableAt(node - 1) == null))
            return false;
        var side = ForgeDirection.getOrientation(value);
        if (side == ForgeDirection.SOUTH) return false;
        controls.ipclassic$connect(bay, node - 1, Option$.MODULE$.apply(side == ForgeDirection.UNKNOWN ? null : side));
        return true;
    }
}
