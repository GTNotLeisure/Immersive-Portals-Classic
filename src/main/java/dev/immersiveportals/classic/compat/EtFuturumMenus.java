package dev.immersiveportals.classic.compat;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityEnchantmentTable;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

import cpw.mods.fml.common.ModContainer;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.client.MenuWorld;
import dev.immersiveportals.classic.mixins.late.AccessorPortalEnchantment;
import dev.immersiveportals.classic.portal.TileMenuAdapter;
import ganymedes01.etfuturum.ModBlocks;
import ganymedes01.etfuturum.inventory.ContainerEnchantment;
import ganymedes01.etfuturum.inventory.ContainerNewBrewingStand;
import ganymedes01.etfuturum.lib.GUIIDs;
import ganymedes01.etfuturum.tileentities.TileEntityNewBrewingStand;

public class EtFuturumMenus implements TileMenuAdapter {

    public static boolean beacon(Block block) {
        return ModBlocks.BEACON.isEnabled() && block == ModBlocks.BEACON.get();
    }

    public static boolean brewing(TileEntity tile) {
        return ModBlocks.BREWING_STAND.isEnabled() && tile.getClass() == TileEntityNewBrewingStand.class;
    }

    @Override
    public ModContainer mod() {
        return Mods.EtFuturum.container();
    }

    @Override
    public int guiId(Block block) {
        if (ModBlocks.BREWING_STAND.isEnabled() && block == ModBlocks.BREWING_STAND.get()) return GUIIDs.BREWING_STAND;
        if (ModBlocks.ENCHANTMENT_TABLE.isEnabled() && block == ModBlocks.ENCHANTMENT_TABLE.get()
            && AccessorPortalEnchantment.class.isAssignableFrom(ContainerEnchantment.class))
            return GUIIDs.ENCHANTING_TABLE;
        return -1;
    }

    @Override
    public boolean accepts(Block block, TileEntity tile) {
        return tile != null && switch (guiId(block)) {
            case GUIIDs.BREWING_STAND -> tile.getClass() == TileEntityNewBrewingStand.class;
            case GUIIDs.ENCHANTING_TABLE -> tile.getClass() == TileEntityEnchantmentTable.class;
            default -> false;
        };
    }

    @Override
    public int mutableMetadata(Block block) {
        // A brewing stand updates the three bottle bits after a slot changes.
        return block == ModBlocks.BREWING_STAND.get() ? 7 : 0;
    }

    @Override
    public boolean usable(EntityPlayerMP player, TileEntity tile) {
        // The enchanting table owns a temporary inventory in its container.
        if (tile instanceof TileEntityEnchantmentTable)
            return player.getDistanceSq(tile.xCoord + 0.5, tile.yCoord + 0.5, tile.zCoord + 0.5) <= 64;
        return TileMenuAdapter.super.usable(player, tile);
    }

    @Override
    public TileEntity owner(Container menu) {
        if (menu.getClass() == ContainerNewBrewingStand.class
            && menu.getSlot(0).inventory instanceof TileEntityNewBrewingStand stand) return stand;
        if (menu.getClass() != ContainerEnchantment.class || !(menu instanceof AccessorPortalEnchantment table))
            return null;
        var world = table.ipclassic$world();
        if (world.isRemote) return clientTile(world);
        int x = table.ipclassic$x(), y = table.ipclassic$y(), z = table.ipclassic$z();
        return world instanceof WorldServer server ? new Cell(server, x, y, z).tile() : null;
    }

    @SideOnly(Side.CLIENT)
    private static TileEntity clientTile(World world) {
        // GuiEnchantment passes (0, 0, 0) to its client container. The isolated world holds exactly one tile.
        return world instanceof MenuWorld menu ? menu.tile() : null;
    }
}
