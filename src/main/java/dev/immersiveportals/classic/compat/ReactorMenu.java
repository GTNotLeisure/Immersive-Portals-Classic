package dev.immersiveportals.classic.compat;

import java.nio.ByteBuffer;

import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.WorldServer;

import com.brandon3055.draconicevolution.client.gui.GuiHandler;
import com.brandon3055.draconicevolution.common.blocks.multiblock.IReactorPart;
import com.brandon3055.draconicevolution.common.container.ContainerReactor;
import com.brandon3055.draconicevolution.common.tileentities.multiblocktiles.reactor.TileReactorCore;
import com.brandon3055.draconicevolution.common.tileentities.multiblocktiles.reactor.TileReactorCore.ReactorState;
import com.brandon3055.draconicevolution.common.tileentities.multiblocktiles.reactor.TileReactorStabilizer;

import cpw.mods.fml.common.ModContainer;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.client.MenuWorld;
import dev.immersiveportals.classic.mixins.late.AccessorPortalReactorMenu;
import dev.immersiveportals.classic.server.PortalTileMenus;

public class ReactorMenu extends ControllerMenu<TileReactorCore> {

    private ReactorMenu(ModContainer mod, int gui, TileEntity part, TileReactorCore master) {
        super(mod, gui, part, master, 2 + 3 * Double.BYTES + 9 * Integer.BYTES);
    }

    public static boolean multiblock(TileEntity tile) {
        return tile instanceof TileReactorStabilizer || tile instanceof TileReactorCore;
    }

    public static FmlMenu forMenu(ModContainer mod, int gui, TileEntity target, TileEntity owner) {
        if (gui != GuiHandler.GUIID_REACTOR || !(owner instanceof TileReactorCore master)
            || target != master && !(target instanceof TileReactorStabilizer)) return null;
        var menu = new ReactorMenu(mod, gui, target, master);
        return menu.linked(target, owner) ? menu : null;
    }

    public static TileReactorCore controller(IReactorPart part) {
        if (!(part instanceof TileReactorStabilizer stabilizer)
            || !(stabilizer.getWorldObj() instanceof WorldServer world)) return null;
        var position = part.getMasterLocation();
        if (!position.initialized
            || !(new Cell(world, position.posX, position.posY, position.posZ).tile() instanceof TileReactorCore core))
            return null;
        return pointsAt(stabilizer, core) ? core : null;
    }

    private static boolean pointsAt(TileReactorStabilizer part, TileReactorCore core) {
        var location = part.getMasterLocation();
        if (!part.isActive() || !location.initialized
            || !location.isThisLocation(core.xCoord, core.yCoord, core.zCoord)) return false;
        int dx = core.xCoord - part.xCoord;
        int dy = core.yCoord - part.yCoord;
        int dz = core.zCoord - part.zCoord;
        int distance = Math.abs(dx) + Math.abs(dy) + Math.abs(dz);
        var facing = part.getFacing();
        return distance > 0 && distance <= TileReactorCore.MAXIMUM_PART_DISTANCE
            && dx == facing.offsetX * distance
            && dy == facing.offsetY * distance
            && dz == facing.offsetZ * distance;
    }

    /*
     * Native validation mutates the reactor. Read the four resident stabilizers without ticking the core.
     */
    @Override
    protected boolean assembled(WorldServer world) {
        if (!master.isStructureValid || master.reactorState == ReactorState.INVALID
            || master.stabilizerLocations.size() != 4
            || new Cell(world, master.xCoord, master.yCoord, master.zCoord).tile() != master) return false;
        boolean present = part == master;
        int directions = 0;
        for (var position : master.stabilizerLocations) {
            var cell = new Cell(world, position.posX, position.posY, position.posZ);
            if (!(cell.tile() instanceof TileReactorStabilizer stabilizer) || !pointsAt(stabilizer, master))
                return false;
            directions |= 1 << stabilizer.getFacing()
                .ordinal();
            if (stabilizer == part) present = true;
        }
        return present && Integer.bitCount(directions) == 4;
    }

    @Override
    public TileEntity owner(Container menu, EntityPlayer player) {
        return menu instanceof ContainerReactor && menu instanceof AccessorPortalReactorMenu reactor
            && reactor.ipclassic$core() == master
            && reactor.ipclassic$viewer() == player ? super.owner(menu, player) : null;
    }

    public static boolean isolated(Container menu) {
        if (!(menu instanceof AccessorPortalReactorMenu reactor)) return false;
        return reactor.ipclassic$core()
            .getWorldObj().isRemote ? clientMenu(reactor) : PortalTileMenus.active(menu, ReactorMenu.class);
    }

    @SideOnly(Side.CLIENT)
    private static boolean clientMenu(AccessorPortalReactorMenu reactor) {
        return reactor.ipclassic$core()
            .getWorldObj() instanceof MenuWorld;
    }

    /*
     * The opening description supplies static limits. Keep the five changing statistics at native container precision.
     */
    @Override
    protected void capture(ByteBuffer data) {
        data.put((byte) master.reactorState.ordinal())
            .put((byte) (master.isStructureValid ? 1 : 0))
            .putDouble(master.reactionTemperature)
            .putDouble(master.fieldCharge)
            .putDouble(master.maxFieldCharge)
            .putInt(master.energySaturation)
            .putInt(master.maxEnergySaturation)
            .putInt(master.reactorFuel)
            .putInt(master.convertedFuel)
            .putInt((int) (master.conversionUnit * 100))
            .putInt((int) (master.tempDrainFactor * 1000))
            .putInt((int) master.generationRate)
            .putInt(master.fieldDrain)
            .putInt((int) (master.fuelUseRate * 1000000));
    }

    @Override
    @SideOnly(Side.CLIENT)
    protected void restore(ByteBuffer data) {
        boolean offline = master.reactorState == ReactorState.OFFLINE;
        master.reactorState = ReactorState.getState(data.get());
        master.isStructureValid = data.get() != 0;
        master.reactionTemperature = data.getDouble();
        master.fieldCharge = data.getDouble();
        master.maxFieldCharge = data.getDouble();
        master.energySaturation = data.getInt();
        master.maxEnergySaturation = data.getInt();
        master.reactorFuel = data.getInt();
        master.convertedFuel = data.getInt();
        master.conversionUnit = data.getInt() / 100D;
        master.tempDrainFactor = data.getInt() / 1000D;
        master.generationRate = data.getInt();
        master.fieldDrain = data.getInt();
        master.fuelUseRate = data.getInt() / 1000000D;
        var menu = Minecraft.getMinecraft().thePlayer.openContainer;
        if (offline != (master.reactorState == ReactorState.OFFLINE) && menu instanceof ContainerReactor reactor
            && menu instanceof AccessorPortalReactorMenu handle
            && handle.ipclassic$core() == master) reactor.receiveSyncData(offline ? 99 : 98, 1);
    }

    @Override
    protected boolean enabled(EntityPlayerMP player, int key, int value) {
        if (key != 20) return false;
        var state = master.reactorState;
        return switch (value) {
            case 0 -> (state == ReactorState.OFFLINE || state == ReactorState.STOPPING && !master.canStart())
                && master.canCharge();
            case 1 -> (state == ReactorState.STARTING || state == ReactorState.STOPPING) && master.canStart();
            case 2 -> (state == ReactorState.STARTING || state == ReactorState.ONLINE) && master.canStop();
            default -> false;
        };
    }

    @Override
    protected boolean press(int key, int value) {
        var previous = master.reactorState;
        master.processButtonPress(value);
        return previous != master.reactorState;
    }
}
