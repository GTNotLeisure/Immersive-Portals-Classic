package dev.immersiveportals.classic.server;

import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;

public class SavedColumns {

    public interface Provider {

        Chunk ipclassic$existing(int x, int z);
    }

    private SavedColumns() {}

    public static boolean restore(WorldServer world, int minX, int minZ, int maxX, int maxZ) {
        if (minX > maxX || minZ > maxZ
            || (long) maxX - minX > 3
            || (long) maxZ - minZ > 3
            || minX < -1875000
            || maxX >= 1875000
            || minZ < -1875000
            || maxZ >= 1875000) return false;
        var provider = world.theChunkProviderServer;
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                if (provider.chunkExists(x, z)) continue;
                if (!(provider instanceof Provider columns)) return false;
                try {
                    var chunk = columns.ipclassic$existing(x, z);
                    if (chunk == null || !chunk.isChunkLoaded
                        || chunk.isEmpty()
                        || chunk.worldObj != world
                        || chunk.xPosition != x
                        || chunk.zPosition != z
                        || !provider.chunkExists(x, z)) return false;
                } finally {
                    // A load listener may have started watching the column or acquired a ticket.
                    if (provider.chunkExists(x, z) && !world.getPlayerManager()
                        .func_152621_a(x, z)
                        && !world.getPersistentChunks()
                            .containsKey(new ChunkCoordIntPair(x, z))) {
                        provider.unloadChunksIfNotNearSpawn(x, z);
                    }
                }
            }
        }
        return true;
    }
}
