package dev.immersiveportals.classic.portal;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.IInventory;
import net.minecraft.tileentity.TileEntity;

import cpw.mods.fml.common.ModContainer;

public interface TileMenuAdapter {

    public interface Widgets {

        boolean handleWidget(EntityPlayer player, Container menu, int widget, byte[] payload);
    }

    /*
     * A native window can keep its own widget tree when the player leaves the device's dimension.
     */
    public interface NativeWidgets extends Widgets {

        TileEntity ipclassic$widgetOwner();

        int ipclassic$widgetSession();

        void ipclassic$bindWidgets(int session);
    }

    ModContainer mod();

    int guiId(Block block);

    default boolean handles(Block block) {
        return guiId(block) >= 0;
    }

    default int guiId(Block block, int side) {
        return guiId(block);
    }

    default int guiId(MenuTile address, int side) {
        return guiId(address.block(), side);
    }

    default int guiY(int blockY) {
        return blockY;
    }

    default int mutableMetadata(Block block) {
        return 0;
    }

    default int orientation(TileEntity tile) {
        return 0;
    }

    default boolean usable(EntityPlayerMP player, TileEntity tile) {
        return tile instanceof IInventory inventory && inventory.isUseableByPlayer(player);
    }

    default boolean allowed(EntityPlayerMP player, TileEntity tile, int side) {
        return true;
    }

    boolean accepts(Block block, TileEntity tile);

    /*
     * A controller may receive a click on a different part only while both belong to the same assembly.
     */
    default boolean linked(TileEntity target, TileEntity owner) {
        return target == owner;
    }

    TileEntity owner(Container menu);

    default TileEntity owner(Container menu, EntityPlayer player) {
        return owner(menu);
    }

    default boolean boundTo(Container menu, EntityPlayer player, TileEntity tile) {
        return tile != null && owner(menu, player) == tile;
    }

    /**
     * Most containers synchronize their own slots and progress.
     */
    default byte[] describe(TileEntity tile) {
        return new byte[0];
    }

    default void update(TileEntity tile, byte[] state) {}

    default boolean configure(TileEntity tile, int key, int value) {
        return false;
    }

    default boolean configure(EntityPlayerMP player, TileEntity tile, int key, int value, String text) {
        return text.isEmpty() && configure(tile, key, value);
    }

    /** Validate the entire native action and dispatch only operations supported by this menu. */
    default boolean handlePacket(EntityPlayerMP player, TileEntity tile, byte[] payload) {
        return false;
    }
}
