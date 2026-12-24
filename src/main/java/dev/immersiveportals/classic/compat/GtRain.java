package dev.immersiveportals.classic.compat;

import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.ForgeDirection;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.portal.PortalWeatherPath;
import gregtech.api.metatileentity.BaseMetaTileEntity;

public record GtRain(boolean raining, boolean thundering) {

    /*
     * The exposed face and the weather must belong to the same column.
     */
    @Optional.Method(modid = Mods.Id.GREG_TECH)
    public static GtRain sample(BaseMetaTileEntity machine, boolean localPossible) {
        if (!(machine.getWorldObj() instanceof WorldServer world)
            || !PortalWeatherPath.nearby(world, machine.xCoord, machine.zCoord, 1)) return null;
        PortalWeatherPath[] paths = null;
        for (var side : ForgeDirection.VALID_DIRECTIONS) {
            if (side == ForgeDirection.DOWN) continue;
            var path = PortalWeatherPath.trace(
                world,
                machine.xCoord + side.offsetX,
                machine.yCoord + side.offsetY,
                machine.zCoord + side.offsetZ);
            if (path == null) continue;
            if (paths == null) paths = new PortalWeatherPath[ForgeDirection.VALID_DIRECTIONS.length];
            paths[side.ordinal()] = path;
        }
        if (paths == null) return null;
        boolean local = localPossible && !world.provider.hasNoSky;
        boolean localRain = local && world.isRaining();
        boolean localThunder = local && world.isThundering();
        boolean rain = false;
        boolean thunder = false;
        for (var side : ForgeDirection.VALID_DIRECTIONS) {
            if (side == ForgeDirection.DOWN || machine.hasCoverAtSide(side)) continue;
            var path = paths[side.ordinal()];
            int height;
            if (path == null) {
                if (!localRain && !localThunder) continue;
                int x = machine.xCoord + side.offsetX;
                int z = machine.zCoord + side.offsetZ;
                var column = Cell.loadedColumn(world, x >> 4, z >> 4);
                if (column == null) continue;
                height = column.getPrecipitationHeight(x & 15, z & 15);
            } else {
                if (path.rainfall() <= 0) continue;
                height = path.precipitationHeight();
            }
            if (height > machine.yCoord + side.offsetY || height < 0 && side != ForgeDirection.UP) continue;
            rain |= path == null ? localRain : path.raining() || path.snowing();
            thunder |= path == null ? localThunder : path.thundering();
            if (rain && thunder) break;
        }
        return new GtRain(rain, thunder);
    }
}
