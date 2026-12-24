package dev.immersiveportals.classic.client;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.inventory.IInventory;
import net.minecraft.tileentity.TileEntity;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.portal.MenuTile;

@SideOnly(Side.CLIENT)
public class MenuWorld extends SnapshotWorld {

    private record Companion(MenuTile address, TileEntity tile, boolean inventory) {}

    private final MenuTile address;
    private final TileEntity tile;
    private List<Companion> companions;

    public MenuWorld(MenuTile address) {
        super(
            address.dimension(),
            ClientPortals.terrain()
                .hasSky(address.dimension()),
            ClientPortals.terrain()
                .atmosphere(address.dimension()));
        this.address = address;
        boolean hasTile = address.block()
            .hasTileEntity(address.metadata());
        tile = hasTile ? createTile(address.block(), address.metadata(), address.x(), address.y(), address.z()) : null;
        if (tile == null && hasTile) throw new IllegalStateException("Cannot construct remote menu tile");
    }

    public TileEntity tile() {
        return tile;
    }

    public TileEntity link(MenuTile other) {
        return link(other, false);
    }

    private TileEntity link(MenuTile other, boolean inventory) {
        if (other.dimension() != address.dimension() || primary(other.x(), other.y(), other.z()))
            throw new IllegalArgumentException("Invalid companion for menu tile");
        var current = companion(other.x(), other.y(), other.z());
        if (current != null && current.address()
            .equals(other) && current.inventory() == inventory) return current.tile();
        var linked = createTile(other.block(), other.metadata(), other.x(), other.y(), other.z());
        if (linked == null) throw new IllegalStateException("Cannot construct linked menu tile");
        if (companions == null) companions = new ArrayList<>(4);
        if (current != null) companions.remove(current);
        companions.add(new Companion(other, linked, inventory));
        return linked;
    }

    public void linkInventory(MenuTile other, int slots) {
        if (!(link(other, true) instanceof IInventory inventory) || inventory.getSizeInventory() != slots)
            throw new IllegalArgumentException("Incompatible linked inventory");
    }

    public boolean attached(double x, double y, double z) {
        if (companions == null) return false;
        for (int i = 0; i < companions.size(); i++) {
            var link = companions.get(i);
            if (link.inventory() && link.address()
                .at(x, y, z)) return true;
        }
        return false;
    }

    private Companion companion(int x, int y, int z) {
        if (companions == null) return null;
        for (int i = 0; i < companions.size(); i++) {
            var link = companions.get(i);
            var position = link.address();
            if (position.x() == x && position.y() == y && position.z() == z) return link;
        }
        return null;
    }

    private boolean primary(int x, int y, int z) {
        return address != null && x == address.x() && y == address.y() && z == address.z();
    }

    @Override
    public boolean blockExists(int x, int y, int z) {
        return primary(x, y, z) || companion(x, y, z) != null;
    }

    @Override
    public TileEntity getTileEntity(int x, int y, int z) {
        if (primary(x, y, z)) return tile;
        var link = companion(x, y, z);
        return link == null ? null : link.tile();
    }

    @Override
    public Block getBlock(int x, int y, int z) {
        if (primary(x, y, z)) return address.block();
        var link = companion(x, y, z);
        return link == null ? Blocks.air
            : link.address()
                .block();
    }

    @Override
    public int getBlockMetadata(int x, int y, int z) {
        if (primary(x, y, z)) return address.metadata();
        var link = companion(x, y, z);
        return link == null ? 0
            : link.address()
                .metadata();
    }
}
