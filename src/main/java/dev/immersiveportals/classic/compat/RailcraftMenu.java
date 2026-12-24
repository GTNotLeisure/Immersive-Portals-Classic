package dev.immersiveportals.classic.compat;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.IInventory;
import net.minecraft.tileentity.TileEntity;

import cpw.mods.fml.common.ModContainer;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.client.MenuWorld;
import mods.railcraft.common.blocks.RailcraftTileEntity;
import mods.railcraft.common.blocks.machine.ITankTile;
import mods.railcraft.common.blocks.machine.MultiBlockPattern;
import mods.railcraft.common.blocks.machine.TileMultiBlock;
import mods.railcraft.common.blocks.machine.alpha.TileSteamTurbine;
import mods.railcraft.common.gui.EnumGui;
import mods.railcraft.common.gui.containers.RailcraftContainer;

public class RailcraftMenu extends FmlMenu {

    private final TileMultiBlock part;
    private final TileMultiBlock master;
    private final MultiBlockPattern pattern;
    private byte[] layout;

    private RailcraftMenu(ModContainer mod, int gui, TileMultiBlock part, TileMultiBlock master) {
        super(mod, gui, master);
        this.part = part;
        this.master = master;
        pattern = master.getPattern();
    }

    public static boolean multiblock(TileEntity tile) {
        return tile instanceof TileMultiBlock;
    }

    public static FmlMenu forMenu(ModContainer mod, int gui, TileEntity target, TileEntity owner) {
        if (!(owner instanceof TileMultiBlock master))
            return target == owner && owner != null ? new FmlMenu(mod, gui, owner) : null;
        var type = EnumGui.fromOrdinal(gui);
        if (type == null || !type.hasContainer() || !(target instanceof TileMultiBlock part)) return null;
        var menu = new RailcraftMenu(mod, gui, part, master);
        if (master.getWorldObj().isRemote) return part == master ? menu : null;
        return menu.linked(target, owner) ? menu : null;
    }

    /*
     * Railcraft clears a stale master pointer when queried. Check the native structure state before reading it.
     */
    @Override
    public boolean linked(TileEntity target, TileEntity owner) {
        if (target != part || owner != master
            || part.getWorldObj() != master.getWorldObj()
            || !master.isStructureValid()
            || !master.isMaster()
            || master.getMasterBlock() != master
            || !part.isStructureValid()
            || part.getMasterBlock() != master
            || part.getPattern() != master.getPattern()) return false;
        if (master.getWorldObj().isRemote) return part == master;
        if (master.getPattern() != pattern || !master.getUUID()
            .equals(part.getMasterUUID())) return false;
        if (part == master) return true;
        for (var component : master.getComponents()) {
            if (component == part) return true;
        }
        return false;
    }

    private IInventory inventory() {
        if (master instanceof ITankTile tank) return tank.getInventory();
        if (master instanceof TileSteamTurbine turbine) return turbine.getInventory();
        return master instanceof IInventory inventory ? inventory : null;
    }

    @Override
    public TileEntity owner(Container menu, EntityPlayer player) {
        if (!(menu instanceof RailcraftContainer) || menu.inventorySlots.isEmpty() || !master.isStructureValid())
            return null;
        var inventory = inventory();
        if (inventory == null || menu.getSlot(0).inventory != inventory) return null;
        return super.owner(menu, player);
    }

    @Override
    public boolean usable(EntityPlayerMP player, TileEntity tile) {
        if (tile != master || !master.isStructureValid()
            || part != master && !RailcraftTileEntity.isUseableByPlayerHelper(part, player)) return false;
        var inventory = inventory();
        return inventory != null && inventory.isUseableByPlayer(player)
            && (inventory == master || RailcraftTileEntity.isUseableByPlayerHelper(master, player));
    }

    @Override
    public boolean sendDescription() {
        return false;
    }

    /*
     * Only the initial controller layout needs its tile packet. Subsequent progress and gauge updates use the window
     * ID.
     */
    @Override
    public byte[] describe(TileEntity tile) {
        if (layout != null) return layout;
        var bytes = new ByteArrayOutputStream(40);
        try {
            master.writePacketData(new DataOutputStream(bytes));
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        layout = bytes.toByteArray();
        return layout;
    }

    @Override
    @SideOnly(Side.CLIENT)
    public void update(TileEntity tile, byte[] state) {
        if (tile != master || !(master.getWorldObj() instanceof MenuWorld))
            throw new IllegalArgumentException("Invalid Railcraft menu world");
        var data = new DataInputStream(new ByteArrayInputStream(state));
        try {
            master.readPacketData(data);
            if (data.available() != 0 || !linked(master, master))
                throw new IllegalArgumentException("Invalid Railcraft controller layout");
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}
