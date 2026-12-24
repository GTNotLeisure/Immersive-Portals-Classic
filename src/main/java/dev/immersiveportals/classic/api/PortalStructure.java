package dev.immersiveportals.classic.api;

import java.util.UUID;

import net.minecraft.block.Block;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.ChunkPosition;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.common.util.ForgeDirection;

import dev.immersiveportals.classic.compat.Protection;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.BlockPassage;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.server.PortalStreaming;

public class PortalStructure {

    public record Cell(WorldServer world, int x, int y, int z) {

        private static final int COLUMN_LIMIT = 30_000_000 >> 4;

        public Cell step(ForgeDirection side, int distance) {
            return new Cell(
                world,
                x + side.offsetX * distance,
                y + side.offsetY * distance,
                z + side.offsetZ * distance);
        }

        public boolean loaded() {
            return y >= 0 && y < 256 && loadedColumn(world, x >> 4, z >> 4) != null;
        }

        /*
         * Resolve the live world and its resident cell with a single dimension table lookup.
         */
        public static Cell findLoaded(int dimension, int x, int y, int z) {
            if (y < 0 || y >= 256) return null;
            var world = PortalStreaming.tickets()
                .liveWorld(dimension);
            if (world == null || residentColumn(world, x >> 4, z >> 4) == null) return null;
            return new Cell(world, x, y, z);
        }

        public boolean loadedWithNeighbors() {
            if (y < 0 || y >= 256
                || !PortalStreaming.tickets()
                    .isLive(world))
                return false;
            for (int cx = (int) ((x - 1L) >> 4); cx <= (x + 1L) >> 4; cx++) {
                for (int cz = (int) ((z - 1L) >> 4); cz <= (z + 1L) >> 4; cz++) {
                    if (residentColumn(world, cx, cz) == null) return false;
                }
            }
            return true;
        }

        /**
         * Check the resident server column without going through a provider that can load it.
         */
        public static Chunk loadedColumn(WorldServer world, int cx, int cz) {
            if (!PortalStreaming.tickets()
                .isLive(world)) return null;
            return residentColumn(world, cx, cz);
        }

        private static Chunk residentColumn(WorldServer world, int cx, int cz) {
            if (cx < -COLUMN_LIMIT || cx >= COLUMN_LIMIT
                || cz < -COLUMN_LIMIT
                || cz >= COLUMN_LIMIT
                || world.theChunkProviderServer == null) return null;
            long key = ChunkCoordIntPair.chunkXZ2Int(cx, cz);
            return world.theChunkProviderServer.loadedChunkHashMap.getValueByKey(key) instanceof Chunk chunk
                && chunk.isChunkLoaded
                && chunk.worldObj == world
                && chunk.xPosition == cx
                && chunk.zPosition == cz
                && !chunk.isEmpty() ? chunk : null;
        }

        public TileEntity tile() {
            if (y < 0 || y > 255) return null;
            return tile(loadedColumn(world, x >> 4, z >> 4));
        }

        private TileEntity tile(Chunk chunk) {
            if (chunk == null || chunk.chunkTileEntityMap.isEmpty()) return null;
            /*
             * World.getTileEntity may create a missing tile while a structure is only probing its surroundings.
             */
            var tile = chunk.chunkTileEntityMap.get(new ChunkPosition(x & 15, y, z & 15));
            return tile != null && !tile.isInvalid()
                && tile.getWorldObj() == world
                && tile.xCoord == x
                && tile.yCoord == y
                && tile.zCoord == z ? tile : null;
        }

        public boolean permits(Cell other) {
            return Protection.allowLink(world, x, z, other.world, other.x, other.z);
        }
    }

    public record BlockData(Cell cell, Block block, int metadata, int damage) {}

    private final Cell anchor;
    private final ForgeDirection side;
    private final PortalConnections.Link first;
    private final Vec3D step;
    private final PortalBlockRotation rotation;

    private PortalStructure(Cell anchor, ForgeDirection side, PortalConnections.Link first) {
        this.anchor = anchor;
        this.side = side;
        this.first = first;
        step = new Vec3D(side.offsetX, side.offsetY, side.offsetZ);
        rotation = first.rotation();
    }

    public static PortalStructure open(Cell anchor, ForgeDirection side) {
        var link = PortalConnections.structure(anchor, side);
        if (link == null) return null;
        return new PortalStructure(anchor, side, link);
    }

    /*
     * Match both endpoints in one reciprocal lookup, including the direction seen by the receiving tile.
     */
    public static PortalStructure between(Cell anchor, ForgeDirection side, Cell destination, ForgeDirection incoming) {
        var opening = open(anchor, side);
        if (opening == null || destination == null) return null;
        var link = opening.first;
        return link.world() == destination.world && link.x() == destination.x
            && link.y() == destination.y
            && link.z() == destination.z
            && link.direction()
                .getOpposite() == incoming ? opening : null;
    }

    public static PortalStructure open(Cell anchor, ForgeDirection side, UUID owner) {
        var result = open(anchor, side);
        return result != null && owner != null
            && owner.equals(
                result.face()
                    .group()
                    .primary()
                    .owner()) ? result : null;
    }

    public boolean active() {
        return first.sameRoute(PortalConnections.structure(anchor, side));
    }

    /**
     * Read both raw metadata and the native damage value in the resolved world. A controller doing its own
     * scan must keep its own block, permission and lifecycle checks and abandon a scan on a missing sample.
     */
    public BlockData read(Cell local) {
        var cell = resolve(local);
        if (cell == null) return null;
        var world = cell.world();
        int x = cell.x(), y = cell.y(), z = cell.z();
        var column = Cell.loadedColumn(world, x >> 4, z >> 4);
        if (column == null) return null;
        var block = column.getBlock(x & 15, y, z & 15);
        int metadata = column.getBlockMetadata(x & 15, y, z & 15);
        var tile = cell.tile(column);
        if (block.hasTileEntity(metadata) && tile == null) return null;
        int damage = block.getDamageValue(world, x, y, z);
        /*
         * Recheck the tile, chunk and opening after the modded damage lookup.
         */
        if (!cell.equals(resolve(local)) || Cell.loadedColumn(world, x >> 4, z >> 4) != column
            || block != column.getBlock(x & 15, y, z & 15)
            || metadata != column.getBlockMetadata(x & 15, y, z & 15)
            || cell.tile(column) != tile) return null;
        return new BlockData(cell, block, metadata, damage);
    }

    public PortalFace face() {
        return first.face();
    }

    public ForgeDirection outgoing() {
        return first.direction();
    }

    public boolean sameLayer(PortalStructure other) {
        return other != null && face() == other.face()
            && side == other.side
            && anchor.world == other.anchor.world
            && first.world() == other.first.world()
            && offset(other.anchor) == 0;
    }

    private long offset(Cell cell) {
        return ((long) cell.x - anchor.x) * side.offsetX + ((long) cell.y - anchor.y) * side.offsetY
            + ((long) cell.z - anchor.z) * side.offsetZ;
    }

    /*
     * Geometry only. Callers still validate every edge, loaded column and claim before using a sample.
     */
    public boolean onExpectedSide(Cell local) {
        if (local.world != anchor.world) return false;
        var portal = face().portal();
        if (portal.hasFlag(PortalFlags.FRAME_BOUND)) return true;
        var center = new Vec3D(local.x + 0.5, local.y + 0.5, local.z + 0.5);
        return BlockPassage.onSide(portal, center, step, offset(local) <= 0);
    }

    /**
     * Inverse for validators that start with actual tiles. Coordinates are relative to the first real exit cell.
     */
    public Cell project(Cell actual) {
        if (actual.world == anchor.world) return actual.equals(resolve(actual)) ? actual : null;
        if (actual.world != first.world() || !actual.loaded()) return null;
        var inverse = rotation.inverse();
        var next = anchor.step(side, 1);
        var local = next.step(inverse.east(), actual.x - first.x())
            .step(inverse.up(), actual.y - first.y())
            .step(inverse.south(), actual.z - first.z());
        return actual.equals(resolve(local)) ? local : null;
    }

    /**
     * Map a source-space coordinate. Every remote column must cross the very same face in both directions.
     */
    public Cell resolve(Cell cell) {
        if (!onExpectedSide(cell)) return null;
        long offset = offset(cell);
        if (offset <= 0) return cell.loaded() && active() && anchor.permits(cell) ? cell : null;
        if (offset > Integer.MAX_VALUE || !active()) return null;
        int depth = (int) offset;
        var edge = cell.step(side, -depth);
        if (!edge.loaded() || !anchor.permits(edge)) return null;
        var link = edge.equals(anchor) ? first : PortalConnections.structure(edge, side);
        if (link == null || link.world() != first.world()
            || link.direction() != first.direction()
            || link.face() != first.face()) return null;
        var expected = new Cell(first.world(), first.x(), first.y(), first.z()).step(rotation.east(), edge.x - anchor.x)
            .step(rotation.up(), edge.y - anchor.y)
            .step(rotation.south(), edge.z - anchor.z);
        if (link.x() != expected.x || link.y() != expected.y || link.z() != expected.z) return null;
        var mapped = expected.step(link.direction(), depth - 1);
        return mapped.loaded() && anchor.permits(mapped) ? mapped : null;
    }
}
