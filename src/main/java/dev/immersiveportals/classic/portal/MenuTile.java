package dev.immersiveportals.classic.portal;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.network.PacketBuffer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

import dev.immersiveportals.classic.api.PortalStructure.Cell;

public record MenuTile(int dimension, int x, int y, int z, Block block, int metadata) {

    public static final int MAX_BYTES = 4 * Integer.BYTES + 1 + 3;

    public MenuTile {
        if (block == null || block == Blocks.air
            || y < 0
            || y > 255
            || Math.abs((long) x) > 30_000_000
            || Math.abs((long) z) > 30_000_000
            || metadata < 0
            || metadata > 0xffff) throw new IllegalArgumentException("Invalid remote menu block");
    }

    public static MenuTile at(World world, int x, int y, int z) {
        return new MenuTile(
            world.provider.dimensionId,
            x,
            y,
            z,
            world.getBlock(x, y, z),
            world.getBlockMetadata(x, y, z));
    }

    public boolean at(double px, double py, double pz) {
        return contains(x, y, z, px, py, pz);
    }

    public static boolean contains(int x, int y, int z, double px, double py, double pz) {
        return px >= x && px < x + 1 && py >= y && py < y + 1 && pz >= z && pz < z + 1;
    }

    public boolean matches(World world, TileEntity tile) {
        return matches(world, tile, 0);
    }

    public boolean matches(World world, TileEntity tile, int mutableBits) {
        if (world == null || world.provider.dimensionId != dimension) return false;
        if (tile == null) {
            return !block.hasTileEntity(metadata) && world.blockExists(x, y, z)
                && world.getBlock(x, y, z) == block
                && world.getBlockMetadata(x, y, z) == metadata
                && (world instanceof WorldServer server ? new Cell(server, x, y, z).tile() == null
                    : world.getTileEntity(x, y, z) == null);
        }
        if (world instanceof WorldServer server) {
            if (new Cell(server, x, y, z).tile() != tile) return false;
        } else if (tile.getWorldObj() != world || tile.isInvalid()
            || tile.xCoord != x
            || tile.yCoord != y
            || tile.zCoord != z
            || !world.blockExists(x, y, z)
            || world.getTileEntity(x, y, z) != tile) return false;
        return world.getBlock(x, y, z) == block && ((world.getBlockMetadata(x, y, z) ^ metadata) & ~mutableBits) == 0;
    }

    public void write(PacketBuffer out) {
        out.writeInt(dimension)
            .writeInt(x)
            .writeByte(y)
            .writeInt(z)
            .writeInt(Block.getIdFromBlock(block));
        out.writeVarIntToBuffer(metadata);
    }

    public static MenuTile read(PacketBuffer in) {
        return new MenuTile(
            in.readInt(),
            in.readInt(),
            in.readUnsignedByte(),
            in.readInt(),
            Block.getBlockById(in.readInt()),
            in.readVarIntFromBuffer());
    }
}
