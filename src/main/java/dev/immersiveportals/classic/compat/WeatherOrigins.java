package dev.immersiveportals.classic.compat;

import net.minecraft.entity.Entity;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.MathHelper;
import net.minecraft.world.World;
import net.minecraft.world.biome.BiomeGenBase;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.portal.PortalWeatherPath;
import forestry.api.apiculture.IBeeHousing;
import gregtech.api.interfaces.metatileentity.IMetaTileEntity;
import gregtech.common.covers.Cover;
import li.cil.oc.api.network.EnvironmentHost;
import li.cil.oc.server.component.UpgradeSolarGenerator;
import vazkii.botania.api.subtile.SubTileEntity;
import vswe.stevescarts.Modules.ModuleBase;

public class WeatherOrigins {

    private WeatherOrigins() {}

    public static PortalWeatherPath sample(World world, Object origin) {
        if (!PortalWeatherPath.active(world)) return null;
        if (origin instanceof TileEntity tile) return tile(world, tile);
        if (origin instanceof Entity entity) return entity(world, entity);
        if (Mods.GregTech.isModLoaded()) {
            var tile = machine(origin);
            if (tile != null) return tile(world, tile);
        }
        if (Mods.Forestry.isModLoaded() && housing(origin)) return apiary(world, origin);
        if (Mods.Botania.isModLoaded() && flower(origin)) return flower(world, origin);
        if (Mods.OpenComputers.isModLoaded()) {
            var path = hostWeather(world, origin);
            if (path != null) return path;
        }
        if (Mods.StevesCarts.isModLoaded()) return entity(world, cartEntity(origin));
        return null;
    }

    private static PortalWeatherPath tile(World world, TileEntity tile) {
        return tile.getWorldObj() == world ? PortalWeatherPath.trace(world, tile.xCoord, tile.yCoord + 1, tile.zCoord)
            : null;
    }

    private static PortalWeatherPath entity(World world, Entity entity) {
        return entity != null && entity.worldObj == world ? PortalWeatherPath.trace(
            world,
            MathHelper.floor_double(entity.posX),
            MathHelper.floor_double(entity.boundingBox.minY),
            MathHelper.floor_double(entity.posZ)) : null;
    }

    @Optional.Method(modid = Mods.Id.GREG_TECH)
    private static TileEntity machine(Object origin) {
        Object base = origin instanceof IMetaTileEntity machine ? machine.getBaseMetaTileEntity()
            : origin instanceof Cover cover ? cover.getTile() : null;
        return base instanceof TileEntity tile ? tile : null;
    }

    @Optional.Method(modid = Mods.Id.FORESTRY)
    private static boolean housing(Object origin) {
        return origin instanceof IBeeHousing;
    }

    @Optional.Method(modid = Mods.Id.FORESTRY)
    private static PortalWeatherPath apiary(World world, Object origin) {
        var housing = (IBeeHousing) origin;
        if (housing.getWorld() != world) return null;
        var pos = housing.getCoordinates();
        return PortalWeatherPath.trace(world, pos.posX, pos.posY + 1, pos.posZ);
    }

    @Optional.Method(modid = Mods.Id.BOTANIA)
    private static boolean flower(Object origin) {
        return origin instanceof SubTileEntity;
    }

    @Optional.Method(modid = Mods.Id.BOTANIA)
    private static PortalWeatherPath flower(World world, Object origin) {
        var pos = ((SubTileEntity) origin).toChunkCoordinates();
        return PortalWeatherPath.trace(world, pos.posX, pos.posY + 1, pos.posZ);
    }

    @Optional.Method(modid = Mods.Id.STEVES_CARTS)
    private static Entity cartEntity(Object origin) {
        return origin instanceof ModuleBase module ? module.getCart() : null;
    }

    @Optional.Method(modid = Mods.Id.OPEN_COMPUTERS)
    private static PortalWeatherPath hostWeather(World world, Object origin) {
        var host = origin instanceof UpgradeSolarGenerator generator ? generator.host()
            : origin instanceof EnvironmentHost environment ? environment : null;
        if (host == null || world != null && host.world() != world) return null;
        return PortalWeatherPath.trace(
            host.world(),
            MathHelper.floor_double(host.xPosition()),
            MathHelper.floor_double(host.yPosition()) + 1,
            MathHelper.floor_double(host.zPosition()));
    }

    public static boolean sky(World world, int x, int y, int z) {
        var path = PortalWeatherPath.trace(world, x, y, z);
        return path == null ? world.canBlockSeeTheSky(x, y, z) : path.sky();
    }

    public static BiomeGenBase climate(BiomeGenBase biome, Object origin) {
        if (origin instanceof TileEntity tile) {
            var path = sample(tile.getWorldObj(), tile);
            return path == null ? biome : path.climate(biome);
        }
        if (origin instanceof Entity entity) {
            var path = sample(entity.worldObj, entity);
            return path == null ? biome : path.climate(biome);
        }
        if (Mods.GregTech.isModLoaded()) {
            var tile = machine(origin);
            if (tile != null) return climate(biome, tile);
        }
        if (Mods.Forestry.isModLoaded() && housing(origin)) return beeClimate(biome, origin);
        if (Mods.OpenComputers.isModLoaded()) {
            var path = hostWeather(null, origin);
            if (path != null) return path.climate(biome);
        }
        if (Mods.StevesCarts.isModLoaded()) {
            var cart = cartEntity(origin);
            if (cart != null) return climate(biome, cart);
        }
        return biome;
    }

    @Optional.Method(modid = Mods.Id.FORESTRY)
    private static BiomeGenBase beeClimate(BiomeGenBase biome, Object origin) {
        var path = sample(((IBeeHousing) origin).getWorld(), origin);
        return path == null ? biome : path.climate(biome);
    }

    public static int height(World world, int x, int z, Object origin) {
        if (origin instanceof TileEntity tile && tile.getWorldObj() == world)
            return height(world, x, z, tile.yCoord + 1);
        if (origin instanceof Entity actor && actor.worldObj == world)
            return height(world, x, z, MathHelper.floor_double(actor.boundingBox.minY));
        if (PortalWeatherPath.active(world)) {
            if (Mods.GregTech.isModLoaded()) {
                var tile = machine(origin);
                if (tile != null && tile.getWorldObj() == world) return height(world, x, z, tile.yCoord + 1);
            }
            if (Mods.StevesCarts.isModLoaded()) {
                var cart = cartEntity(origin);
                if (cart != null && cart.worldObj == world)
                    return height(world, x, z, MathHelper.floor_double(cart.boundingBox.minY));
            }
        }
        return world.getPrecipitationHeight(x, z);
    }

    public static int height(World world, int x, int z, int y) {
        var path = PortalWeatherPath.trace(world, x, y, z);
        return path == null ? world.getPrecipitationHeight(x, z)
            : Math.min(world.getHeight(), path.precipitationHeight());
    }

    public static boolean rain(PortalWeatherPath path, boolean original) {
        return path == null ? original : path.raining() || path.snowing();
    }

    public static boolean thunder(PortalWeatherPath path, boolean original) {
        return path == null ? original : path.thundering();
    }

    public static boolean day(PortalWeatherPath path, boolean original) {
        return path == null ? original : path.daytime();
    }

    public static boolean noSky(PortalWeatherPath path, boolean original) {
        return path == null ? original : !path.hasSky();
    }

    public static float strength(PortalWeatherPath path, float original) {
        return path == null ? original : path.strength();
    }

    public static int darkness(PortalWeatherPath path, int original) {
        return path == null ? original : path.darkness();
    }
}
