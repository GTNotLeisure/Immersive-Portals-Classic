package dev.immersiveportals.classic.compat;

import java.nio.ByteBuffer;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.tileentity.TileEntity;

import cpw.mods.fml.common.ModContainer;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.client.PortalTileView;
import dev.immersiveportals.classic.server.PortalContainerSession;
import gtPlusPlus.core.container.ContainerVolumetricFlaskSetter;
import gtPlusPlus.core.handler.GuiHandler;
import gtPlusPlus.core.tileentities.general.TileEntityVolumetricFlaskSetter;
import io.netty.buffer.Unpooled;

public class FlaskMenu extends FmlMenu {

    private int capacity;
    private byte[] state;

    private FlaskMenu(ModContainer mod, int gui, TileEntityVolumetricFlaskSetter setter) {
        super(mod, gui, setter);
    }

    protected static FmlMenu createMenu(ModContainer mod, int gui, TileEntity tile) {
        if (gui != GuiHandler.GUI18) return new FmlMenu(mod, gui, tile);
        return tile instanceof TileEntityVolumetricFlaskSetter setter ? new FlaskMenu(mod, gui, setter) : null;
    }

    private static boolean bound(Container menu, TileEntity tile) {
        return menu instanceof ContainerVolumetricFlaskSetter setter && setter.mTileEntity == tile
            && setter.inventoryChest == setter.mTileEntity.getInventory();
    }

    @Override
    public TileEntity owner(Container menu, EntityPlayer player) {
        return bound(menu, target) ? super.owner(menu, player) : null;
    }

    @Override
    public boolean sendDescription() {
        return false;
    }

    @Override
    public byte[] describe(TileEntity tile) {
        int value = ((TileEntityVolumetricFlaskSetter) tile).getCustomValue();
        if (state == null || value != capacity) {
            capacity = value;
            state = ByteBuffer.allocate(Integer.BYTES)
                .putInt(value)
                .array();
        }
        return state;
    }

    @Override
    @SideOnly(Side.CLIENT)
    public void update(TileEntity tile, byte[] state) {
        if (state.length != Integer.BYTES) throw new IllegalArgumentException("Invalid flask capacity");
        ((TileEntityVolumetricFlaskSetter) tile).setCustomValue(
            ByteBuffer.wrap(state)
                .getInt());
    }

    @SideOnly(Side.CLIENT)
    public void send(int value) {
        var data = Unpooled.buffer(Integer.BYTES, Integer.BYTES);
        try {
            PortalTileView.sendPacket(data.writeInt(value));
        } finally {
            data.release();
        }
    }

    @Override
    public boolean handlePacket(EntityPlayerMP player, TileEntity tile, byte[] payload) {
        return tile == target && payload.length == Integer.BYTES
            && submit(
                player,
                tile,
                ByteBuffer.wrap(payload)
                    .getInt());
    }

    public static boolean submit(EntityPlayerMP player, TileEntity tile, int value) {
        var context = PortalContainerSession.currentTarget();
        if (context == null || context.player() != player
            || context.tile() != tile
            || !(tile instanceof TileEntityVolumetricFlaskSetter setter)
            || !bound(player.openContainer, tile)
            || setter.getCustomValue() == value) return false;
        setter.setCustomValue(value);
        return true;
    }
}
