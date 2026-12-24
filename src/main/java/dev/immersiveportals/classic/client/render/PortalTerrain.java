package dev.immersiveportals.classic.client.render;

import java.util.List;

import net.minecraft.entity.Entity;
import net.minecraft.world.IBlockAccess;

import dev.immersiveportals.classic.net.SceneMessage.Atmosphere;

public interface PortalTerrain {

    /**
     * Returns null until the first snapshot arrives. Missing positions in this access are air.
     */
    public IBlockAccess blocks(int dimension);

    /**
     * Section coordinates are in units of sixteen blocks. Zero means absent, any change invalidates the mesh.
     */
    public long revision(int dimension, int sectionX, int sectionY, int sectionZ);

    /**
     * A face, connected texture or ambient occlusion sample can depend on any touching section.
     */
    public default long meshRevision(int dimension, int x, int y, int z, long own) {
        long version = own;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dy = -1; dy <= 1; dy++) {
                    if (y + dy >= 0 && y + dy < 16 && (dx != 0 || dy != 0 || dz != 0)) {
                        version = version * 31 + revision(dimension, x + dx, y + dy, z + dz);
                    }
                }
            }
        }
        return version;
    }

    /**
     * Distinguishes an empty loaded column from an exit that is still being streamed.
     */
    public default boolean hasColumn(int dimension, int chunkX, int chunkZ) {
        return blocks(dimension) != null;
    }

    /**
     * Optional session-local history. Implementations without a distant terrain source may omit it.
     */
    public default PortalRemoteLod distant() {
        return null;
    }

    public default Atmosphere atmosphere(int dimension) {
        return null;
    }

    public default String dimensionName(int dimension) {
        var sky = atmosphere(dimension);
        if (sky != null && !sky.name()
            .isEmpty()) return sky.name();
        return switch (dimension) {
            case -1 -> "Nether";
            case 0 -> "Overworld";
            case 1 -> "The End";
            default -> "";
        };
    }

    public default boolean hasSky(int dimension) {
        return dimension != -1 && dimension != 1;
    }

    public default long worldTime(int dimension) {
        return 6000L;
    }

    public default float rainStrength(int dimension) {
        return 0.0f;
    }

    public default Iterable<? extends Entity> entities(int dimension) {
        return List.of();
    }

    public default Iterable<? extends Entity> renderEntities(int dimension) {
        return entities(dimension);
    }
}
