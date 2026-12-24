package dev.immersiveportals.classic.compat;

import java.util.function.BooleanSupplier;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.IInventory;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.play.server.S35PacketUpdateTileEntity;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.WorldServer;

import cpw.mods.fml.common.ModContainer;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.client.MenuWorld;
import dev.immersiveportals.classic.mixins.early.AccessorPortalTileDescription;
import dev.immersiveportals.classic.portal.MenuTile;

public abstract class LinkedInventoryMenu extends FmlMenu {

    private static final String LINKS = "ipclassicInventories";
    private static final int STRIDE = 6;

    private record Member(MenuTile address, TileEntity tile, int slots) {

        private boolean accessible(EntityPlayerMP player, WorldServer world) {
            return address.matches(world, tile) && ((IInventory) tile).getSizeInventory() == slots
                && Protection.allowUse(player, world, address.x(), address.y(), address.z())
                && Protection.allowEdit(player, world, address.x(), address.y(), address.z())
                && Protection.allowItem(player, world, address.x(), address.z());
        }
    }

    private MenuTile selecting;
    private Member[] members;
    private S35PacketUpdateTileEntity layout;

    protected LinkedInventoryMenu(ModContainer mod, int gui, TileEntity target) {
        super(mod, gui, target);
    }

    private Member member(EntityPlayerMP player, TileEntity tile) {
        if (!(tile instanceof IInventory inventory) || tile == target
            || tile.isInvalid()
            || !(target.getWorldObj() instanceof WorldServer world)
            || tile.getWorldObj() != world
            || !world.blockExists(tile.xCoord, tile.yCoord, tile.zCoord)) return null;
        var address = MenuTile.at(world, tile.xCoord, tile.yCoord, tile.zCoord);
        var member = new Member(address, tile, inventory.getSizeInventory());
        return member.accessible(player, world) ? member : null;
    }

    protected boolean select(EntityPlayerMP player, TileEntity tile, BooleanSupplier nativeCheck) {
        var candidate = member(player, tile);
        if (candidate == null) return false;
        selecting = candidate.address();
        try {
            return nativeCheck.getAsBoolean();
        } finally {
            selecting = null;
        }
    }

    protected void capture(EntityPlayerMP player, TileEntity[] children, S35PacketUpdateTileEntity packet) {
        var bound = new Member[children.length];
        int count = 0;
        for (int i = 0; i < children.length; i++) {
            if (children[i] == null) continue;
            bound[i] = member(player, children[i]);
            if (bound[i] == null) return;
            count++;
        }
        /*
         * Slot updates carry inventory contents. Only describe the tiles needed to rebuild the native layout.
         */
        int[] data = new int[count * STRIDE];
        int cursor = 0;
        for (var link : bound) {
            if (link == null) continue;
            var address = link.address();
            data[cursor++] = address.x();
            data[cursor++] = address.y();
            data[cursor++] = address.z();
            data[cursor++] = Block.getIdFromBlock(address.block());
            data[cursor++] = address.metadata();
            data[cursor++] = link.slots();
        }
        ((AccessorPortalTileDescription) packet).ipclassic$description()
            .setIntArray(LINKS, data);
        members = bound;
        layout = packet;
    }

    protected S35PacketUpdateTileEntity layout() {
        return layout;
    }

    @SideOnly(Side.CLIENT)
    protected static void restore(MenuWorld world, NBTTagCompound data) {
        if (!data.hasKey(LINKS, 11)) return;
        var links = data.getIntArray(LINKS);
        if (links.length % STRIDE != 0) throw new IllegalArgumentException("Invalid inventory links");
        for (int i = 0; i < links.length; i += STRIDE) {
            var address = new MenuTile(
                world.provider.dimensionId,
                links[i],
                links[i + 1],
                links[i + 2],
                Block.getBlockById(links[i + 3]),
                links[i + 4]);
            world.linkInventory(address, links[i + 5]);
        }
    }

    protected boolean matches(int index, Object inventory) {
        if (members == null || index >= members.length) return false;
        var member = members[index];
        return member == null ? inventory == null : member.tile() == inventory;
    }

    public boolean attached(double x, double y, double z) {
        if (selecting != null && selecting.at(x, y, z)) return true;
        if (members != null) {
            for (var member : members) {
                if (member != null && member.address()
                    .at(x, y, z)) return true;
            }
        }
        return false;
    }

    @Override
    public boolean usable(EntityPlayerMP player, TileEntity tile) {
        if (members == null) return tile == target;
        var world = (WorldServer) tile.getWorldObj();
        for (var member : members) {
            if (member != null && !member.accessible(player, world)) return false;
        }
        return super.usable(player, tile);
    }
}
