package dev.immersiveportals.classic.compat;

import net.minecraft.world.World;

import dev.immersiveportals.classic.portal.PortalWeatherPath;

public record RailTankRain(float humidity, boolean outside, boolean wet, boolean snow) {

    /*
     * Railcraft needs just one open column. Keep humidity and precipitation together on that column.
     */
    public static RailTankRain sample(World world, int x, int y, int z) {
        if (!PortalWeatherPath.nearby(world, x, z, 1)) return null;
        int roof = y + 3;
        PortalWeatherPath open = null;
        boolean mapped = false;
        boolean local = false;
        for (int px = x - 1; px <= x + 1; px++) {
            for (int pz = z - 1; pz <= z + 1; pz++) {
                var path = PortalWeatherPath.trace(world, px, roof, pz);
                if (path == null) {
                    if (!local && !world.provider.hasNoSky) local = world.canBlockSeeTheSky(px, roof, pz);
                    continue;
                }
                mapped = true;
                if (!path.sky() || !path.exposed()) continue;
                if (path.raining() || path.snowing()) return new RailTankRain(path.rainfall(), true, true, path.snow());
                if (open == null) open = path;
            }
        }
        if (!mapped) return null;
        if (open != null && !local) return new RailTankRain(open.rainfall(), true, false, false);
        var biome = world.getBiomeGenForCoords(x, z);
        return new RailTankRain(biome.rainfall, local, local && world.isRaining(), biome.getEnableSnow());
    }
}
