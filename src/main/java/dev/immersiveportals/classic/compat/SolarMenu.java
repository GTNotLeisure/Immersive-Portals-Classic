package dev.immersiveportals.classic.compat;

import java.nio.ByteBuffer;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.WorldServer;

import cpw.mods.fml.common.ModContainer;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import micdoodle8.mods.galacticraft.core.blocks.BlockMulti;
import micdoodle8.mods.galacticraft.core.inventory.ContainerSolar;
import micdoodle8.mods.galacticraft.core.tile.TileEntityMulti;
import micdoodle8.mods.galacticraft.core.tile.TileEntitySolar;

public class SolarMenu extends ControllerMenu<TileEntitySolar> {

    private float boost;
    private boolean daytime;
    private boolean wet;

    private SolarMenu(ModContainer mod, int gui, TileEntity part, TileEntitySolar master) {
        super(mod, gui, part, master, 2 * Float.BYTES + 3 * Integer.BYTES + 3);
    }

    public static boolean multiblock(TileEntity tile) {
        if (tile instanceof TileEntitySolar) return true;
        if (!(tile instanceof TileEntityMulti) || !(tile.getBlockType() instanceof BlockMulti)) return false;
        int meta = tile.getBlockMetadata();
        return meta == 0 || meta == 4;
    }

    public static FmlMenu forMenu(ModContainer mod, int gui, TileEntity target, TileEntity owner) {
        if (gui != -1 || !(owner instanceof TileEntitySolar master) || !multiblock(target)) return null;
        var menu = new SolarMenu(mod, gui, target, master);
        return menu.linked(target, owner) ? menu : null;
    }

    public static TileEntitySolar controller(TileEntityMulti part) {
        var position = part.mainBlockPosition;
        if (position == null || !(part.getWorldObj() instanceof WorldServer world)) return null;
        var base = new Cell(world, position.x, position.y, position.z).tile();
        return base instanceof TileEntitySolar panel && member(part, panel) ? panel : null;
    }

    private static boolean member(TileEntityMulti piece, TileEntitySolar panel) {
        var position = piece.mainBlockPosition;
        if (position == null || position.x != panel.xCoord
            || position.y != panel.yCoord
            || position.z != panel.zCoord
            || !(piece.getBlockType() instanceof BlockMulti)) return false;
        int dx = Math.abs(piece.xCoord - panel.xCoord);
        int dz = Math.abs(piece.zCoord - panel.zCoord);
        return switch (piece.yCoord - panel.yCoord) {
            case 1 -> dx == 0 && dz == 0 && piece.getBlockMetadata() == 0;
            case 2 -> dx <= 1 && dz <= 1 && piece.getBlockMetadata() == (panel.getTierGC() == 1 ? 4 : 0);
            default -> false;
        };
    }

    @Override
    protected boolean assembled(WorldServer world) {
        if (new Cell(world, master.xCoord, master.yCoord, master.zCoord).tile() != master) return false;
        var pole = new Cell(world, master.xCoord, master.yCoord + 1, master.zCoord).tile();
        if (!(pole instanceof TileEntityMulti strut) || !member(strut, master)) return false;
        boolean present = part == master || part == strut;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                var cell = new Cell(world, master.xCoord + dx, master.yCoord + 2, master.zCoord + dz);
                if (!(cell.tile() instanceof TileEntityMulti piece) || !member(piece, master)) return false;
                if (piece == part) present = true;
            }
        }
        return present;
    }

    @Override
    public TileEntity owner(Container menu, EntityPlayer player) {
        return menu instanceof ContainerSolar && menu.getSlot(0).inventory == master ? super.owner(menu, player) : null;
    }

    @Override
    public boolean sendDescription() {
        return false;
    }

    @Override
    protected void capture(ByteBuffer data) {
        var world = master.getWorldObj();
        data.putFloat(master.getEnergyStoredGC())
            .putFloat(master.getSolarBoost())
            .putInt(master.solarStrength)
            .putInt(master.generateWatts)
            .putInt(master.disableCooldown)
            .put((byte) (master.getDisabled(0) ? 1 : 0))
            .put((byte) (world.isDaytime() ? 1 : 0))
            .put((byte) (world.isRaining() || world.isThundering() ? 1 : 0));
    }

    @Override
    @SideOnly(Side.CLIENT)
    protected void restore(ByteBuffer data) {
        master.storage.setEnergyStored(data.getFloat());
        boost = data.getFloat();
        master.solarStrength = data.getInt();
        master.generateWatts = data.getInt();
        master.disableCooldown = data.getInt();
        master.disabled = data.get() != 0;
        daytime = data.get() != 0;
        wet = data.get() != 0;
    }

    public float boost() {
        return boost;
    }

    public boolean daytime() {
        return daytime;
    }

    public boolean wet() {
        return wet;
    }

    @Override
    protected boolean enabled(EntityPlayerMP player, int key, int value) {
        return key == 0 && master.disableCooldown == 0 && value == (master.getDisabled(0) ? 0 : 1);
    }

    @Override
    protected boolean press(int key, int value) {
        master.setDisabled(0, value != 0);
        return master.getDisabled(0) == (value != 0);
    }
}
