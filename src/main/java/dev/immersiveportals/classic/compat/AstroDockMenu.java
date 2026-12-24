package dev.immersiveportals.classic.compat;

import java.nio.ByteBuffer;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.MathHelper;
import net.minecraft.world.WorldServer;

import cpw.mods.fml.common.ModContainer;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.mixins.late.AccessorPortalAstroDock;
import micdoodle8.mods.galacticraft.planets.GuiIdsPlanets;
import micdoodle8.mods.galacticraft.planets.asteroids.entities.EntityAstroMiner;
import micdoodle8.mods.galacticraft.planets.asteroids.inventory.ContainerAstroMinerDock;
import micdoodle8.mods.galacticraft.planets.asteroids.tile.TileEntityMinerBase;

public class AstroDockMenu extends ControllerMenu<TileEntityMinerBase> {

    private static final int NO_MINER = -2;

    private AstroDockMenu(ModContainer mod, int gui, TileEntityMinerBase part, TileEntityMinerBase master) {
        super(mod, gui, part, master, Float.BYTES + 2 + 4 * Integer.BYTES);
    }

    public static boolean multiblock(TileEntity tile) {
        return tile instanceof TileEntityMinerBase;
    }

    public static FmlMenu forMenu(ModContainer mod, int gui, TileEntity target, TileEntity owner) {
        if (gui != GuiIdsPlanets.MACHINE_ASTEROIDS || !(owner instanceof TileEntityMinerBase master)
            || !(target instanceof TileEntityMinerBase part)) return null;
        var menu = new AstroDockMenu(mod, gui, part, master);
        return menu.linked(target, owner) ? menu : null;
    }

    /*
     * Galacticraft's getMaster can remove blocks when a reference goes stale. Inspect the resident chunk instead.
     */
    public static TileEntityMinerBase controller(TileEntityMinerBase dock) {
        if (!(dock.getWorldObj() instanceof WorldServer world)) return null;
        var position = ((AccessorPortalAstroDock) dock).ipclassic$controllerPosition();
        if (position == null
            || !(new Cell(world, position.x, position.y, position.z).tile() instanceof TileEntityMinerBase master))
            return null;
        return master.isMaster && belongs(dock, master) ? master : null;
    }

    private static boolean belongs(TileEntityMinerBase dock, TileEntityMinerBase master) {
        if (dock.isMaster) return dock == master;
        var link = (AccessorPortalAstroDock) dock;
        var position = link.ipclassic$controllerPosition();
        var reference = link.ipclassic$controllerReference();
        return position != null && position.x == master.xCoord
            && position.y == master.yCoord
            && position.z == master.zCoord
            && (reference == null || reference.get() == master);
    }

    @Override
    protected boolean assembled(WorldServer world) {
        if (!master.isMaster || new Cell(world, master.xCoord, master.yCoord, master.zCoord).tile() != master)
            return false;
        boolean present = part == master;
        for (int i = 1; i < 8; i++) {
            var cell = new Cell(world, master.xCoord + (i & 1), master.yCoord + (i >> 1 & 1), master.zCoord + (i >> 2));
            if (!(cell.tile() instanceof TileEntityMinerBase dock) || !belongs(dock, master)) return false;
            if (dock == part) present = true;
        }
        return present;
    }

    @Override
    public TileEntity owner(Container menu, EntityPlayer player) {
        return menu instanceof ContainerAstroMinerDock && master.isMaster
            && menu.getSlot(0).inventory == master
            && menu.getSlot(TileEntityMinerBase.HOLDSIZE).inventory == master ? super.owner(menu, player) : null;
    }

    @Override
    public boolean sendDescription() {
        return false;
    }

    private EntityAstroMiner miner() {
        var miner = master.linkedMiner;
        return miner != null && !miner.isDead
            && miner.getUniqueID()
                .equals(master.linkedMinerID)
            && miner.worldObj == master.getWorldObj()
            && miner.worldObj.getEntityByID(miner.getEntityId()) == miner ? miner : null;
    }

    @Override
    protected void capture(ByteBuffer data) {
        data.putFloat(master.getEnergyStoredGC())
            .put((byte) master.facing);
        var miner = miner();
        if (miner == null) {
            data.put((byte) NO_MINER)
                .putLong(0)
                .putLong(0);
            return;
        }
        data.put((byte) (miner.playerMP == null ? EntityAstroMiner.AISTATE_OFFLINE : miner.AIstate))
            .putInt(MathHelper.floor_double(miner.posX))
            .putInt(MathHelper.floor_double(miner.posY))
            .putInt(MathHelper.floor_double(miner.posZ))
            .putInt(miner.mineCount);
    }

    @Override
    @SideOnly(Side.CLIENT)
    protected void restore(ByteBuffer data) {
        if (!master.isMaster) master.setMainBlockPos(master.xCoord, master.yCoord, master.zCoord);
        master.storage.setEnergyStored(data.getFloat());
        master.facing = data.get();
        int activity = data.get();
        if (activity == NO_MINER) {
            master.linkedMinerID = null;
            master.linkedMiner = null;
            master.linkCountDown = 0;
            return;
        }
        /*
         * The GUI reads a miner's fields directly. A worldless display object avoids the constructor's network request.
         */
        if (master.linkedMiner == null) {
            master.linkedMiner = new EntityAstroMiner(null);
            master.linkedMinerID = master.linkedMiner.getUniqueID();
        }
        master.linkCountDown = 20;
        var miner = master.linkedMiner;
        miner.AIstate = activity;
        miner.setPosition(data.getInt(), data.getInt(), data.getInt());
        miner.mineCount = data.getInt();
    }

    @Override
    protected boolean enabled(EntityPlayerMP player, int key, int value) {
        if (key != 0 || value != 0) return false;
        var miner = miner();
        return miner != null && miner.playerMP != null
            && (miner.AIstate == EntityAstroMiner.AISTATE_TRAVELLING
                || miner.AIstate == EntityAstroMiner.AISTATE_MINING);
    }

    @Override
    protected boolean press(int key, int value) {
        master.setDisabled(0, true);
        return master.linkedMiner.AIstate == EntityAstroMiner.AISTATE_RETURNING;
    }
}
