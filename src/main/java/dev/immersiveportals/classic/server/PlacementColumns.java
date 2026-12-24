package dev.immersiveportals.classic.server;

import java.util.HashMap;
import java.util.Map;

import net.minecraft.world.WorldServer;

import dev.immersiveportals.classic.net.ColumnPos;
import dev.immersiveportals.classic.server.SceneTickets.Column;

public class PlacementColumns implements AutoCloseable {

    /**
     * Vanilla populates after its three positive neighbors arrive. Deferred generators can wait for the full ring.
     */
    private static final int[][] NEIGHBORS = { { 1, 0 }, { 0, 1 }, { 1, 1 }, { -1, -1 }, { 0, -1 }, { 1, -1 },
        { -1, 0 }, { -1, 1 } };

    private final Map<ColumnPos, Column> columns = new HashMap<>();
    private final WorldServer world;
    private final int dimension;

    public PlacementColumns(WorldServer world) {
        this.world = world;
        dimension = world.provider.dimensionId;
    }

    public boolean active() {
        return PortalStreaming.tickets()
            .isLive(world);
    }

    /**
     * Inclusive block coordinates. Do not query terrain until all covered columns have finished population.
     */
    public boolean ready(int minX, int minZ, int maxX, int maxZ, long deadline) {
        if (!active()) return false;
        for (int x = minX >> 4; x <= maxX >> 4; x++) {
            for (int z = minZ >> 4; z <= maxZ >> 4; z++) {
                if (deadline != 0 && System.nanoTime() - deadline >= 0) return false;
                var column = acquire(x, z);
                if (column == null) return false;
                var chunk = column.chunk();
                if (chunk.isTerrainPopulated) continue;
                for (int[] offset : NEIGHBORS) {
                    if (deadline != 0 && System.nanoTime() - deadline >= 0) return false;
                    if (acquire(x + offset[0], z + offset[1]) == null) return false;
                    if (chunk.isTerrainPopulated) break;
                }
                if (!chunk.isTerrainPopulated) return false;
            }
        }
        return active();
    }

    private Column acquire(int x, int z) {
        var pos = new ColumnPos(dimension, x, z);
        var column = columns.get(pos);
        if (column == null) {
            column = PortalStreaming.tickets()
                .acquire(pos);
            if (column == null) return null;
            if (column.chunk().worldObj != world) {
                PortalStreaming.tickets()
                    .release(column);
                return null;
            }
            columns.put(pos, column);
        }
        return column;
    }

    @Override
    public void close() {
        columns.values()
            .forEach(PortalStreaming.tickets()::release);
        columns.clear();
    }
}
