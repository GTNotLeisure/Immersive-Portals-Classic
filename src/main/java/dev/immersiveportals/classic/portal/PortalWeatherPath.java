package dev.immersiveportals.classic.portal;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.entity.effect.EntityLightningBolt;
import net.minecraft.init.Blocks;
import net.minecraft.util.MathHelper;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.biome.BiomeGenBase;

import cpw.mods.fml.relauncher.FMLLaunchHandler;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.client.ClientPortals;
import dev.immersiveportals.classic.client.RemoteBlocks;
import dev.immersiveportals.classic.compat.Protection;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.portal.PortalIndex.WeatherFace;
import dev.immersiveportals.classic.server.PortalBoundaries;
import dev.immersiveportals.classic.server.PortalStreaming;
import dev.immersiveportals.classic.travel.NetherPortals;

public class PortalWeatherPath {

    private static final double EPSILON = 1e-6;
    private final PortalRegistry registry;
    private final long revision;
    private final int start;
    private final List<Column> columns = new ArrayList<>(3);
    private final double opening;
    private boolean aligned = true;
    private Column end;
    private BiomeGenBase biome;
    private boolean snow;
    private int precipitation = Integer.MIN_VALUE;

    private record Column(World world, int x, int z, double bottom, double top, double scale, double offset) {

        private double local(double y) {
            return (y - offset) / scale;
        }

        private int floor() {
            return highest(world, x, z, top);
        }
    }

    private record Hit(WeatherFace face, Vec3D point) {}

    private PortalWeatherPath(PortalRegistry registry, int start, double opening) {
        this.registry = registry;
        this.revision = registry == null ? 0 : registry.revision();
        this.start = start;
        this.opening = opening;
    }

    public static boolean active(World world) {
        if (!PortalConfig.weatherThroughPortals || !PortalConfig.useThroughPortals
            || world == null
            || world.provider == null) return false;
        if (world.isRemote) return FMLLaunchHandler.side()
            .isClient() && clientActive(world);
        var registry = PortalBoundaries.weatherRegistry();
        return registry != null && world instanceof WorldServer
            && !registry.weather(world.provider.dimensionId)
                .isEmpty();
    }

    @SideOnly(Side.CLIENT)
    private static boolean clientActive(World world) {
        return (world instanceof WorldClient || world instanceof RemoteBlocks) && Minecraft.getMinecraft()
            .func_152345_ab()
            && !ClientPortals.weather(world.provider.dimensionId)
                .isEmpty();
    }

    private static List<WeatherFace> faces(World world, int x, int z) {
        if (!PortalConfig.weatherThroughPortals || !PortalConfig.useThroughPortals
            || world == null
            || world.provider == null) return List.of();
        if (world.isRemote) return FMLLaunchHandler.side()
            .isClient() ? clientFaces(world, x, z) : List.of();
        if (!(world instanceof WorldServer)) return List.of();
        var registry = PortalBoundaries.weatherRegistry();
        return registry == null ? List.of() : registry.weather(world.provider.dimensionId, x, z);
    }

    @SideOnly(Side.CLIENT)
    private static List<WeatherFace> clientFaces(World world, int x, int z) {
        if (!(world instanceof WorldClient || world instanceof RemoteBlocks) || !Minecraft.getMinecraft()
            .func_152345_ab()) return List.of();
        return ClientPortals.weather(world.provider.dimensionId, x, z);
    }

    public static boolean nearby(World world, int x, int z, int radius) {
        for (int bx = (x - radius) >> 6; bx <= (x + radius) >> 6; bx++) {
            for (int bz = (z - radius) >> 6; bz <= (z + radius) >> 6; bz++) {
                for (var entry : faces(world, bx << 6, bz << 6)) {
                    var box = entry.surface()
                        .bounds();
                    if (box.minX() <= x + radius + 1 && box.maxX() >= x - radius
                        && box.minZ() <= z + radius + 1
                        && box.maxZ() >= z - radius) return true;
                }
            }
        }
        return false;
    }

    private static Hit nearest(World world, double x, double y, double z, boolean down) {
        Vec3D from = null;
        Vec3D to = null;
        Hit hit = null;
        double nearest = Double.POSITIVE_INFINITY;
        var candidates = faces(world, MathHelper.floor_double(x), MathHelper.floor_double(z));
        for (int i = 0; i < candidates.size(); i++) {
            var face = candidates.get(i);
            var portal = face.surface();
            var box = portal.bounds();
            if (x < box.minX() || x > box.maxX()
                || z < box.minZ()
                || z > box.maxZ()
                || (down ? box.minY() > y : box.maxY() < y)) continue;
            if (from == null) {
                from = new Vec3D(x, y, z);
                to = new Vec3D(x, down ? 0 : world.getHeight(), z);
            }
            double fraction = down != face.outlet() ? 1 - portal.crossingFraction(to, from, 0)
                : portal.crossingFraction(from, to, 0);
            if (fraction < nearest - 1e-10 || down == face.outlet() && fraction <= nearest + 1e-10) {
                hit = new Hit(face, from.lerp(to, fraction));
                nearest = fraction;
            }
        }
        return hit;
    }

    public static PortalWeatherPath above(World world, int x, double opening, int z) {
        return trace(world, x, MathHelper.floor_double(opening), z, opening + EPSILON);
    }

    public static PortalWeatherPath trace(World world, int x, int y, int z) {
        return trace(world, x, y, z, Math.max(0, y) - EPSILON);
    }

    private static PortalWeatherPath trace(World world, int x, int y, int z, double from) {
        if (y >= 256 || from >= 256) return null;
        var hit = nearest(world, x + .5, from, z + .5, false);
        if (hit == null) return null;
        var path = new PortalWeatherPath(world.isRemote ? null : PortalBoundaries.weatherRegistry(), y, hit.point.y());
        path.follow(world, x, z, hit);
        return path;
    }

    /*
     * Route the original sampled column before the bolt constructor can ignite its source world.
     */
    public static boolean fall(WorldServer source, int x, int y, int z, boolean lightning) {
        if (source.provider.hasNoSky || !source.isRaining()) return false;
        var hit = nearest(source, x + .5, source.getHeight() + EPSILON, z + .5, true);
        if (hit == null || y > hit.point.y() + EPSILON) return false;
        var climate = source.getBiomeGenForCoords(x, z);
        if (climate == null || !climate.canSpawnLightningBolt() && !climate.getEnableSnow()) return true;
        int level = MathHelper.floor_double(hit.point.y());
        boolean snow = climate.getEnableSnow() || climate.getFloatTemperature(x, level, z) < .15f;
        if (lightning && (snow || !source.isThundering() || !source.canBlockSeeTheSky(x, level, z))) return true;
        WorldServer world = source;
        for (int depth = 0; depth < PortalConfig.maxDepth; depth++) {
            if (!hit.face.outlet()) return true;
            var point = hit.face.surface()
                .warp()
                .applyPoint(hit.point);
            int tx = MathHelper.floor_double(point.x());
            int tz = MathHelper.floor_double(point.z());
            if (!(destination(world, hit, point, tx, tz) instanceof WorldServer target)
                || Cell.loadedColumn(target, tx >> 4, tz >> 4) == null) return true;
            world = target;
            int floor = highest(world, tx, tz, point.y());
            hit = nearest(world, point.x(), point.y() - EPSILON, point.z(), true);
            if (hit != null && floor <= hit.point.y() + EPSILON) continue;
            if (floor <= 0 || floor > point.y() + EPSILON) return true;
            var cell = new Cell(world, tx, floor - 1, tz);
            if (lightning) {
                if (!cell.loadedWithNeighbors()) return true;
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (!Protection.allowLink(source, x, z, world, tx + dx, tz + dz)) return true;
                    }
                }
                world.addWeatherEffect(new EntityLightningBolt(world, tx, floor, tz));
            } else if (snow) {
                if (floor < world.getHeight() && world.isAirBlock(tx, floor, tz)
                    && world.getSavedLightValue(EnumSkyBlock.Block, tx, floor, tz) < 10
                    && Blocks.snow_layer.canPlaceBlockAt(world, tx, floor, tz))
                    world.setBlock(tx, floor, tz, Blocks.snow_layer);
            } else {
                world.getBlock(tx, floor - 1, tz)
                    .fillWithRain(world, tx, floor - 1, tz);
            }
            return true;
        }
        return true;
    }

    private void follow(World world, int x, int z, Hit hit) {
        double scale = 1;
        double offset = 0;
        double bottom = 0;
        while (hit != null) {
            if (hit.face.outlet() || columns.size() >= PortalConfig.maxDepth
                || !loaded(world, x, z, columns.isEmpty() ? Math.max(start, 0) : bottom, hit.point.y())) return;
            var portal = hit.face.surface();
            var warp = portal.warp();
            var point = warp.applyPoint(hit.point);
            int tx = MathHelper.floor_double(point.x());
            int tz = MathHelper.floor_double(point.z());
            var target = destination(world, hit, point, tx, tz);
            if (target == null) return;
            columns.add(new Column(world, x, z, bottom, hit.point.y(), scale, offset));
            aligned &= !portal.curved() && Math.abs(warp.scale() - 1) < EPSILON
                && Math.abs(point.x() - tx - .5) < EPSILON
                && Math.abs(point.z() - tz - .5) < EPSILON
                && Math.abs(hit.point.y() - Math.rint(hit.point.y())) < EPSILON
                && Math.abs(point.y() - Math.rint(point.y())) < EPSILON;
            scale *= warp.scale();
            offset = point.y() - (hit.point.y() - offset) * warp.scale();
            x = tx;
            z = tz;
            world = target;
            bottom = point.y();
            hit = nearest(world, point.x(), bottom + EPSILON, point.z(), false);
        }
        if (!loaded(world, x, z, bottom, world.getHeight())) return;
        end = new Column(world, x, z, bottom, world.getHeight(), scale, offset);
        columns.add(end);
        if (world.provider.hasNoSky) return;
        biome = world.getBiomeGenForCoords(x, z);
        if (biome == null || !biome.canSpawnLightningBolt() && !biome.getEnableSnow()) {
            biome = null;
            return;
        }
        int temperatureY = Math.max(MathHelper.floor_double(bottom), world.getPrecipitationHeight(x, z));
        snow = biome.getEnableSnow() || biome.getFloatTemperature(x, temperatureY, z) < .15f;
    }

    private static boolean loaded(World world, int x, int z, double bottom, double top) {
        return world instanceof WorldServer server ? Cell.loadedColumn(server, x >> 4, z >> 4) != null
            : world.isRemote && loadedClient(world, x, z, bottom, top);
    }

    @SideOnly(Side.CLIENT)
    private static boolean loadedClient(World world, int x, int z, double bottom, double top) {
        if (world instanceof RemoteBlocks remote) {
            int first = Math.max(0, MathHelper.floor_double(bottom) >> 4);
            int last = Math.min(16, (MathHelper.ceiling_double_int(top) + 15) >> 4);
            int mask = (1 << last) - (1 << first);
            return remote.hasColumn(x >> 4, z >> 4) && (remote.pendingSections(x >> 4, z >> 4) & mask) == 0;
        }
        return world instanceof WorldClient && !world.getChunkFromChunkCoords(x >> 4, z >> 4)
            .isEmpty();
    }

    private static World destination(World world, Hit hit, Vec3D point, int x, int z) {
        if (!point.isFinite() || point.y() < 0 || point.y() > 256) return null;
        int dimension = Integer.parseInt(
            hit.face.surface()
                .targetDimension());
        if (world.isRemote) return clientWorld(dimension, x, Math.min(255, MathHelper.floor_double(point.y())), z);
        var target = PortalStreaming.tickets()
            .liveWorld(dimension);
        if (!(world instanceof WorldServer origin) || target == null
            || PortalStreaming.tickets()
                .liveWorld(origin.provider.dimensionId) != origin
            || origin.captureBlockSnapshots
            || origin.restoringBlockSnapshots
            || target.captureBlockSnapshots
            || target.restoringBlockSnapshots
            || (dimension == -1 || origin.provider.dimensionId == -1) && !origin.func_73046_m()
                .getAllowNether()
            || !NetherPortals.intact(hit.face.group())
            || !Protection.allowLink(
                origin,
                MathHelper.floor_double(hit.point.x()),
                MathHelper.floor_double(hit.point.z()),
                target,
                x,
                z))
            return null;
        return target;
    }

    @SideOnly(Side.CLIENT)
    private static World clientWorld(int dimension, int x, int y, int z) {
        return ClientPortals.terrain()
            .loadedWorld(Minecraft.getMinecraft(), dimension, x, y, z);
    }

    public int sourceX() {
        return end.x;
    }

    public int sourceZ() {
        return end.z;
    }

    public double sourceY(double y) {
        return y * end.scale + end.offset;
    }

    public boolean complete() {
        return end != null
            && (registry == null || registry.revision() == revision && PortalBoundaries.weatherRegistry() == registry);
    }

    public boolean aligned() {
        return aligned && complete();
    }

    public double openingY() {
        return opening;
    }

    public int ceiling() {
        return MathHelper.ceiling_double_int(opening - EPSILON);
    }

    public int height() {
        return complete() ? MathHelper.ceiling_double_int(end.local(end.top) - EPSILON) : start;
    }

    /*
     * Check each real block once when an unaligned opening carries weather but cannot carry a rigid rod.
     */
    public boolean airAboveOpening() {
        if (!complete()) return false;
        for (int i = 1; i < columns.size(); i++) {
            var column = columns.get(i);
            int top = MathHelper.ceiling_double_int(column.top - EPSILON);
            if (column == end) top--;
            for (int y = MathHelper.floor_double(column.bottom + EPSILON); y < top; y++) {
                if (column.world.getBlock(column.x, y, column.z) != Blocks.air) return false;
            }
        }
        return true;
    }

    public Cell cell(int y) {
        if (registry == null || !complete() || y < start || y >= height()) return null;
        for (var column : columns) {
            double value = (y + .5) * column.scale + column.offset;
            if (value >= column.top) continue;
            var cell = new Cell((WorldServer) column.world, column.x, MathHelper.floor_double(value), column.z);
            return cell.loaded() ? cell : null;
        }
        return null;
    }

    public boolean sky() {
        if (!hasSky()) return false;
        for (var column : columns) {
            int from = column == columns.get(0) ? start : MathHelper.floor_double(column.bottom);
            if (column.world.canBlockSeeTheSky(column.x, from, column.z)) continue;
            if (column == end) return false;
            for (int y = Math.max(0, from); y < column.top - EPSILON; y++) {
                if (column.world.getBlock(column.x, y, column.z)
                    .getLightOpacity(column.world, column.x, y, column.z) > 0) return false;
            }
        }
        return true;
    }

    /*
     * A native height above the opening belongs to the discarded half of this column.
     */
    private static int highest(World world, int x, int z, double top) {
        int height = world.getPrecipitationHeight(x, z);
        if (height <= top + EPSILON) return height;
        for (int y = MathHelper.ceiling_double_int(top - EPSILON) - 1; y >= 0; y--) {
            var material = world.getBlock(x, y, z)
                .getMaterial();
            if (material.blocksMovement() || material.isLiquid()) return y + 1;
        }
        return -1;
    }

    public int precipitationHeight() {
        if (!complete()) return Integer.MAX_VALUE;
        if (precipitation != Integer.MIN_VALUE) return precipitation;
        for (int index = columns.size() - 1; index >= 0; index--) {
            var column = columns.get(index);
            int floor = column.floor();
            if (floor > column.bottom + EPSILON)
                return precipitation = MathHelper.ceiling_double_int(column.local(floor) - EPSILON);
        }
        return precipitation = -1;
    }

    public boolean exposed() {
        return precipitationHeight() <= start;
    }

    public boolean snow() {
        return snow;
    }

    public boolean precipitationPossible() {
        return biome != null && complete();
    }

    public BiomeGenBase climate(BiomeGenBase original) {
        return hasSky() ? end.world.getBiomeGenForCoords(end.x, end.z) : original;
    }

    public float strength() {
        return complete() && biome != null ? end.world.getRainStrength(1) : 0;
    }

    public float rainfall() {
        return complete() && biome != null ? biome.rainfall : 0;
    }

    public boolean raining() {
        return !snow && strength() > .2f;
    }

    public boolean snowing() {
        return snow && strength() > .2f;
    }

    public boolean thundering() {
        return raining() && end.world.isThundering();
    }

    public boolean daytime() {
        return hasSky() && end.world.isDaytime();
    }

    public int darkness() {
        return hasSky() ? end.world.skylightSubtracted : 15;
    }

    public boolean hasSky() {
        return complete() && !end.world.provider.hasNoSky;
    }
}
