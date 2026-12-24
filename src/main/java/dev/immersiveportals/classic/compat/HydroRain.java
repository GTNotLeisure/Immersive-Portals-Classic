package dev.immersiveportals.classic.compat;

import java.util.BitSet;

import net.minecraft.block.Block;
import net.minecraft.util.MathHelper;
import net.minecraft.world.WorldServer;

import com.sinthoras.hydroenergy.server.HEDam;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.core.plan.LoadPlan;
import dev.immersiveportals.classic.portal.PortalWeatherPath;
import dev.immersiveportals.classic.server.PortalBoundaries;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

public class HydroRain {

    private final Long2ObjectOpenHashMap<BitSet> columns = new Long2ObjectOpenHashMap<>();
    private PortalRegistry registry;
    private long revision;
    private int dimension;
    private int west;
    private int east;
    private int north;
    private int south;
    private boolean localRain;
    private int delta;

    /*
     * HydroEnergy counts its highest occupied layer even when the simulated water level lies below it.
     */
    @Optional.Method(modid = Mods.Id.HYDRO_ENERGY)
    public boolean sample(WorldServer world, HEDam dam, Block water, boolean raining) {
        localRain = raining;
        delta = 0;
        var current = PortalBoundaries.weatherRegistry();
        if (current == null) return raining;
        if (current != registry || revision != current.revision()
            || dimension != world.provider.dimensionId
            || west != dam.getLimitWest()
            || east != dam.getLimitEast()
            || north != dam.getLimitNorth()
            || south != dam.getLimitSouth()) {
            registry = current;
            revision = current.revision();
            dimension = world.provider.dimensionId;
            west = dam.getLimitWest();
            east = dam.getLimitEast();
            north = dam.getLimitNorth();
            south = dam.getLimitSouth();
            index();
        }
        if (columns.isEmpty()) return raining;
        int top = 255;
        while (top >= 0 && dam.getBlocksOnY(top) <= 0) top--;
        if (top < 0 || top == 255) return raining;
        var entries = columns.long2ObjectEntrySet()
            .fastIterator();
        while (entries.hasNext()) {
            var entry = entries.next();
            int cx = LoadPlan.keyX(entry.getLongKey()), cz = LoadPlan.keyZ(entry.getLongKey());
            var chunk = Cell.loadedColumn(world, cx, cz);
            if (chunk == null) continue;
            var mask = entry.getValue();
            for (int bit = mask.nextSetBit(0); bit >= 0; bit = mask.nextSetBit(bit + 1)) {
                int x = bit & 15, z = bit >> 4;
                if (chunk.getBlock(x, top, z) != water) continue;
                var path = PortalWeatherPath.trace(world, (cx << 4) + x, top + 1, (cz << 4) + z);
                if (path != null && (path.raining() && path.exposed()) != raining) delta += raining ? -1 : 1;
            }
        }
        return raining || delta > 0;
    }

    public int adjust(int total) {
        return localRain ? Math.max(0, total + delta) : Math.min(total, delta);
    }

    /*
     * Cache only the intersection of portal footprints and the reservoir. Overlapping faces share each column.
     */
    private void index() {
        columns.clear();
        for (int bx = west >> 6; bx <= east >> 6; bx++) {
            for (int bz = north >> 6; bz <= south >> 6; bz++) {
                int startX = bx << 6, startZ = bz << 6;
                for (var face : registry.weather(dimension, startX, startZ)) {
                    var box = face.surface()
                        .bounds();
                    int minX = Math.max(Math.max(startX, west), MathHelper.ceiling_double_int(box.minX() - .5));
                    int minZ = Math.max(Math.max(startZ, north), MathHelper.ceiling_double_int(box.minZ() - .5));
                    int maxX = Math.min(Math.min(startX + 63, east), MathHelper.floor_double(box.maxX() - .5));
                    int maxZ = Math.min(Math.min(startZ + 63, south), MathHelper.floor_double(box.maxZ() - .5));
                    for (int z = minZ; z <= maxZ; z++) {
                        for (int x = minX; x <= maxX; x++) {
                            long key = LoadPlan.key(x >> 4, z >> 4);
                            var mask = columns.get(key);
                            if (mask == null) {
                                mask = new BitSet(256);
                                columns.put(key, mask);
                            }
                            mask.set((z & 15) << 4 | (x & 15));
                        }
                    }
                }
            }
        }
    }
}
