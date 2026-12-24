package dev.immersiveportals.classic.compat;

import java.nio.ByteBuffer;

import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.WorldServer;

import cpw.mods.fml.common.ModContainer;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.mixins.late.AccessorPortalTelepad;
import dev.immersiveportals.classic.server.PortalContainerSession;
import micdoodle8.mods.galacticraft.planets.GuiIdsPlanets;
import micdoodle8.mods.galacticraft.planets.asteroids.inventory.ContainerShortRangeTelepad;
import micdoodle8.mods.galacticraft.planets.asteroids.tile.TileEntityShortRangeTelepad;
import micdoodle8.mods.galacticraft.planets.asteroids.tile.TileEntityShortRangeTelepad.EnumTelepadSearchResult;
import micdoodle8.mods.galacticraft.planets.asteroids.tile.TileEntityTelepadFake;

public class TelepadMenu extends ControllerMenu<TileEntityShortRangeTelepad> {

    private static final EnumTelepadSearchResult[] RESULTS = EnumTelepadSearchResult.values();

    private TelepadMenu(ModContainer mod, int gui, TileEntity part, TileEntityShortRangeTelepad master) {
        super(mod, gui, part, master, Float.BYTES + 4 * Integer.BYTES + 5);
    }

    public static boolean multiblock(TileEntity tile) {
        return tile instanceof TileEntityTelepadFake || tile instanceof TileEntityShortRangeTelepad;
    }

    public static FmlMenu forMenu(ModContainer mod, int gui, TileEntity target, TileEntity owner) {
        if (gui != GuiIdsPlanets.MACHINE_ASTEROIDS || !(owner instanceof TileEntityShortRangeTelepad master)
            || target != master && !(target instanceof TileEntityTelepadFake)) return null;
        var menu = new TelepadMenu(mod, gui, target, master);
        return menu.linked(target, owner) ? menu : null;
    }

    public static TileEntityShortRangeTelepad controller(TileEntityTelepadFake part) {
        var position = part.mainBlockPosition;
        if (position == null || !(part.getWorldObj() instanceof WorldServer world)
            || !(new Cell(world, position.x, position.y, position.z)
                .tile() instanceof TileEntityShortRangeTelepad master))
            return null;
        return belongs(part, master) ? master : null;
    }

    private static boolean belongs(TileEntityTelepadFake part, TileEntityShortRangeTelepad master) {
        var position = part.mainBlockPosition;
        var cached = ((AccessorPortalTelepad) part).ipclassic$telepad();
        return position != null && position.x == master.xCoord
            && position.y == master.yCoord
            && position.z == master.zCoord
            && (cached == null || cached.get() == master);
    }

    @Override
    protected boolean assembled(WorldServer world) {
        if (new Cell(world, master.xCoord, master.yCoord, master.zCoord).tile() != master) return false;
        boolean present = part == master;
        for (int dy = 0; dy <= 2; dy += 2) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (dy == 0 && dx == 0 && dz == 0) continue;
                    var cell = new Cell(world, master.xCoord + dx, master.yCoord + dy, master.zCoord + dz);
                    if (!(cell.tile() instanceof TileEntityTelepadFake member) || !belongs(member, master)
                        || member.getBlockMetadata() != (dy == 0 ? 1 : 0)) return false;
                    if (member == part) present = true;
                }
            }
        }
        return present;
    }

    @Override
    public TileEntity owner(Container menu, EntityPlayer player) {
        return menu instanceof ContainerShortRangeTelepad && menu.getSlot(0).inventory == master
            ? super.owner(menu, player)
            : null;
    }

    @Override
    public boolean sendDescription() {
        return false;
    }

    private boolean mayEdit(EntityPlayer player) {
        return player.getGameProfile()
            .getName()
            .equals(master.getOwner());
    }

    @Override
    protected void capture(ByteBuffer data) {
        var selection = PortalContainerSession.currentTarget();
        data.putFloat(master.getEnergyStoredGC())
            .putInt(master.address)
            .putInt(master.targetAddress)
            .putInt(master.teleportTime)
            .putInt(master.disableCooldown)
            .put((byte) master.targetAddressResult.ordinal())
            .put((byte) (master.addressValid ? 1 : 0))
            .put((byte) (master.teleporting ? 1 : 0))
            .put((byte) (master.getDisabled(0) ? 1 : 0))
            .put((byte) (selection != null && mayEdit(selection.player()) ? 1 : 0));
    }

    /*
     * The address setters update Galacticraft's shared address book. Restore only the isolated display fields.
     */
    @Override
    @SideOnly(Side.CLIENT)
    protected void restore(ByteBuffer data) {
        master.storage.setEnergyStored(data.getFloat());
        master.address = data.getInt();
        master.targetAddress = data.getInt();
        master.teleportTime = data.getInt();
        master.disableCooldown = data.getInt();
        master.targetAddressResult = RESULTS[data.get()];
        master.addressValid = data.get() != 0;
        master.teleporting = data.get() != 0;
        master.disabled = data.get() != 0;
        master.setOwner(
            data.get() == 0 ? ""
                : Minecraft.getMinecraft().thePlayer.getGameProfile()
                    .getName());
    }

    @Override
    public boolean configure(EntityPlayerMP player, TileEntity tile, int key, int value, String text) {
        if (key == 0) return super.configure(player, tile, key, value, text);
        if ((key != 1 && key != 2) || value != 0 || text.isEmpty() || text.length() > 6) return false;
        int address;
        try {
            address = Integer.parseInt(text);
        } catch (NumberFormatException invalid) {
            return false;
        }
        return super.configure(player, tile, key, address, "");
    }

    @Override
    protected boolean enabled(EntityPlayerMP player, int key, int value) {
        if (key == 0) return master.disableCooldown == 0 && value == (master.getDisabled(0) ? 0 : 1);
        return value >= -1 && mayEdit(player) && (key == 1 ? master.address : master.targetAddress) != value;
    }

    @Override
    protected boolean press(int key, int value) {
        switch (key) {
            case 0 -> master.setDisabled(0, value != 0);
            case 1 -> master.setAddress(value);
            case 2 -> master.setTargetAddress(value);
            default -> {
                return false;
            }
        }
        return true;
    }
}
