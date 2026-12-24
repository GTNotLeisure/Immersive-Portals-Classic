package dev.immersiveportals.classic.compat;

import java.nio.ByteBuffer;
import java.util.Arrays;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.WorldServer;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.event.entity.player.PlayerInteractEvent.Action;

import cpw.mods.fml.common.ModContainer;
import cpw.mods.fml.common.eventhandler.Event.Result;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.client.MenuWorld;
import dev.immersiveportals.classic.server.PortalContainerSession;
import dev.immersiveportals.classic.server.PortalTileMenus;

public abstract class ControllerMenu<T extends TileEntity> extends FmlMenu {

    protected final TileEntity part;
    protected final T master;
    private final ByteBuffer display;
    private byte[] state;

    protected ControllerMenu(ModContainer mod, int gui, TileEntity part, T master, int bytes) {
        super(mod, gui, master);
        this.part = part;
        this.master = master;
        display = ByteBuffer.allocate(bytes);
    }

    protected abstract boolean assembled(WorldServer world);

    @Override
    public boolean linked(TileEntity target, TileEntity owner) {
        if (target != part || owner != master || part.getWorldObj() != master.getWorldObj()) return false;
        return master.getWorldObj() instanceof WorldServer world ? assembled(world) : part == master;
    }

    protected abstract void capture(ByteBuffer data);

    @SideOnly(Side.CLIENT)
    protected abstract void restore(ByteBuffer data);

    @Override
    public byte[] describe(TileEntity tile) {
        display.clear();
        capture(display);
        if (!Arrays.equals(state, display.array())) state = display.array()
            .clone();
        return state;
    }

    @Override
    @SideOnly(Side.CLIENT)
    public void update(TileEntity tile, byte[] state) {
        if (tile != master || !(master.getWorldObj() instanceof MenuWorld) || state.length != display.capacity())
            throw new IllegalArgumentException("Invalid controller display");
        restore(ByteBuffer.wrap(state));
    }

    protected abstract boolean enabled(EntityPlayerMP player, int key, int value);

    protected abstract boolean press(int key, int value);

    @Override
    public boolean configure(EntityPlayerMP player, TileEntity tile, int key, int value, String text) {
        var selection = PortalContainerSession.currentTarget();
        if (tile != master || selection == null
            || selection.tile() != part
            || selection.player() != player
            || !text.isEmpty()
            || !enabled(player, key, value)) return false;
        var menu = player.openContainer;
        var event = ForgeEventFactory.onPlayerInteract(
            player,
            Action.RIGHT_CLICK_BLOCK,
            master.xCoord,
            master.yCoord,
            master.zCoord,
            selection.hit().sideHit,
            selection.world());
        return !event.isCanceled() && event.useBlock != Result.DENY
            && PortalContainerSession.currentTarget() == selection
            && selection.routeOpen()
            && PortalTileMenus.active(menu, getClass())
            && PortalTileMenus.validate(menu, player)
            && enabled(player, key, value)
            && press(key, value);
    }
}
