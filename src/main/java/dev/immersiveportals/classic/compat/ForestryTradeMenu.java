package dev.immersiveportals.classic.compat;

import java.nio.charset.StandardCharsets;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.tileentity.TileEntity;

import cpw.mods.fml.common.ModContainer;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.client.PortalTileView;
import dev.immersiveportals.classic.net.TileDescriptions;
import dev.immersiveportals.classic.server.PortalContainerSession;
import forestry.mail.gui.ContainerTradeName;
import forestry.mail.gui.ContainerTrader;
import forestry.mail.tiles.TileTrader;
import io.netty.buffer.Unpooled;

public class ForestryTradeMenu extends FmlMenu {

    private static final int MAX_NAME = 32;
    private String address;
    private byte[] state = TileDescriptions.EMPTY;

    private ForestryTradeMenu(ModContainer mod, int gui, TileTrader trader) {
        super(mod, gui, trader);
    }

    protected static FmlMenu createMenu(ModContainer mod, int gui, TileEntity tile) {
        return tile instanceof TileTrader trader ? new ForestryTradeMenu(mod, gui, trader)
            : new FmlMenu(mod, gui, tile);
    }

    @Override
    public TileEntity owner(Container menu, EntityPlayer player) {
        var station = (TileTrader) target;
        if (menu instanceof ContainerTradeName naming ? naming.getAddress() != station.getAddress()
            : !(menu instanceof ContainerTrader trade) || trade.getAddress() != station.getAddress()) return null;
        return super.owner(menu, player);
    }

    @Override
    public byte[] describe(TileEntity tile) {
        var station = (TileTrader) tile;
        var linked = station.getAddress();
        if (linked == null || !linked.isValid()) return TileDescriptions.EMPTY;
        var name = linked.getName();
        if (!name.equals(address)) {
            state = name.getBytes(StandardCharsets.UTF_8);
            address = name;
        }
        return state;
    }

    @Override
    @SideOnly(Side.CLIENT)
    public void update(TileEntity tile, byte[] state) {
        if (state.length > 0) ((TileTrader) tile).handleSetAddressResponse(new String(state, StandardCharsets.UTF_8));
    }

    @SideOnly(Side.CLIENT)
    public void setAddress(String name) {
        if (name.isBlank() || name.length() > MAX_NAME) return;
        var data = Unpooled.wrappedBuffer(name.getBytes(StandardCharsets.UTF_8));
        try {
            PortalTileView.sendPacket(data);
        } finally {
            data.release();
        }
    }

    @Override
    public boolean handlePacket(EntityPlayerMP player, TileEntity tile, byte[] payload) {
        return tile == target && submit(player, tile, new String(payload, StandardCharsets.UTF_8));
    }

    public static boolean submit(EntityPlayerMP player, TileEntity tile, String name) {
        var context = PortalContainerSession.currentTarget();
        if (context == null || context.player() != player
            || context.tile() != tile
            || !(player.openContainer instanceof ContainerTradeName menu)
            || !(tile instanceof TileTrader station)
            || menu.getAddress() != station.getAddress()
            || station.isLinked()
            || !station.getAccessHandler()
                .allowsAlteration(player)
            || name.isBlank()
            || name.length() > MAX_NAME) return false;
        station.handleSetAddressRequest(name);
        if (player.openContainer == menu && PortalContainerSession.currentTarget() == context)
            menu.detectAndSendChanges();
        return station.isLinked();
    }
}
