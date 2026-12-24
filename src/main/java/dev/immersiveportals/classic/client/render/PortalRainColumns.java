package dev.immersiveportals.classic.client.render;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import net.minecraft.block.material.Material;
import net.minecraft.client.Minecraft;
import net.minecraft.client.particle.EntityRainFX;
import net.minecraft.client.particle.EntitySmokeFX;
import net.minecraft.util.MathHelper;
import net.minecraft.world.World;

import dev.immersiveportals.classic.client.ClientPortals;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.portal.PortalWeatherPath;

public class PortalRainColumns implements AutoCloseable {

    protected record Fall(int x, int z, double bottom, double top, boolean snow, float strength, boolean lands,
        int sourceX, int sourceZ, double sourceBottom, double sourceTop) {}

    private static PortalRainColumns active;
    private static final Random SPLASH = new Random();
    private static double[] lastLimits;
    private static int revision;
    private PortalRainColumns previous;
    private final int x0;
    private final int z0;
    private final int width;
    private final double[] limits;
    private final List<Fall> falls = new ArrayList<>();
    private boolean clipped;
    private boolean fractional;

    private PortalRainColumns(int x, int z, int radius) {
        x0 = x - radius;
        z0 = z - radius;
        width = 2 * radius + 1;
        limits = new double[width * width];
    }

    protected static PortalRainColumns collect(World world, int x, int y, int z, int radius) {
        if (!PortalConfig.renderPortals || radius <= 0 || !PortalWeatherPath.active(world)) return null;
        int bottom = Math.max(0, y - radius);
        int top = y + radius;
        PortalRainColumns result = null;
        for (int bx = (x - radius) >> 6; bx <= (x + radius) >> 6; bx++) {
            for (int bz = (z - radius) >> 6; bz <= (z + radius) >> 6; bz++) {
                for (var face : ClientPortals.weather(world.provider.dimensionId, bx << 6, bz << 6)) {
                    var bounds = face.surface()
                        .bounds();
                    if (bounds.maxY() <= bottom) continue;
                    int left = Math
                        .max(Math.max(x - radius, bx << 6), MathHelper.ceiling_double_int(bounds.minX() - .5));
                    int right = Math
                        .min(Math.min(x + radius, (bx << 6) + 63), MathHelper.floor_double(bounds.maxX() - .5));
                    int near = Math
                        .max(Math.max(z - radius, bz << 6), MathHelper.ceiling_double_int(bounds.minZ() - .5));
                    int far = Math
                        .min(Math.min(z + radius, (bz << 6) + 63), MathHelper.floor_double(bounds.maxZ() - .5));
                    if (left > right || near > far) continue;
                    if (result == null) result = new PortalRainColumns(x, z, radius);
                    for (int pz = near; pz <= far; pz++) {
                        for (int px = left; px <= right; px++) result.column(world, px, pz, bottom, top);
                    }
                }
            }
        }
        return result;
    }

    private void column(World world, int x, int z, int bottom, int top) {
        int slot = (z - z0) * width + x - x0;
        if (limits[slot] != 0) return;
        double stop = -1;
        double lower = bottom;
        for (var path = PortalWeatherPath.trace(world, x, bottom, z); path
            != null; path = PortalWeatherPath.above(world, x, path.openingY(), z)) {
            double opening = snap(path.openingY());
            stop = opening;
            float strength = path.strength();
            if (strength > 0) {
                int surface = path.precipitationHeight();
                double floor = Math.max(lower, surface);
                double ceiling = Math.min(opening, top);
                if (floor < ceiling) falls.add(
                    new Fall(
                        x,
                        z,
                        floor,
                        ceiling,
                        path.snow(),
                        strength,
                        surface > lower || surface == bottom && lower == bottom,
                        path.sourceX(),
                        path.sourceZ(),
                        path.sourceY(floor),
                        path.sourceY(ceiling)));
            }
            if (opening >= top) break;
            lower = opening;
        }
        limits[slot] = stop;
        if (stop > bottom) {
            clipped = true;
            fractional |= stop < top && stop != Math.ceil(stop);
        }
    }

    private static double snap(double y) {
        double nearest = Math.rint(y);
        return Math.abs(y - nearest) < 1e-6 ? nearest : y;
    }

    public static PortalRainColumns open(Minecraft mc, boolean particles) {
        var viewer = mc.renderViewEntity;
        if (viewer == null || mc.theWorld == null
            || !PortalConfig.weatherThroughPortals
            || PortalCompatibility.renderingShadows()) return null;
        int radius = PortalCompatibility.weatherDistance(Integer.MAX_VALUE);
        if (radius <= 0 || particles && mc.gameSettings.particleSetting >= 2) return null;
        if (particles) radius = 10;
        if (radius == Integer.MAX_VALUE) radius = mc.gameSettings.fancyGraphics ? 10 : 5;
        var columns = collect(
            mc.theWorld,
            MathHelper.floor_double(viewer.posX),
            MathHelper.floor_double(viewer.posY),
            MathHelper.floor_double(viewer.posZ),
            radius);
        if (columns == null) return null;
        columns.previous = active;
        active = columns;
        return columns;
    }

    protected double limit(int x, int z) {
        int dx = x - x0;
        int dz = z - z0;
        return dx < 0 || dz < 0 || dx >= width || dz >= width ? -1 : limits[dz * width + dx];
    }

    public static int height(int x, int z, int original) {
        if (active == null) return original;
        double stop = active.limit(x, z);
        return stop > 0 ? Math.max(original, (int) Math.ceil(stop)) : original;
    }

    public static int revision(int original) {
        var limits = active == null || !active.clipped ? null : active.limits;
        if (lastLimits != limits) {
            if (!sameHeights(lastLimits, limits)) revision++;
            lastLimits = limits;
        }
        return original + revision;
    }

    private static boolean sameHeights(double[] before, double[] after) {
        if (before == null || after == null || before.length != after.length) return false;
        for (int i = 0; i < before.length; i++) {
            if (before[i] == after[i] || before[i] <= 0 && after[i] <= 0) continue;
            if (Math.ceil(before[i]) != Math.ceil(after[i])) return false;
        }
        return true;
    }

    public static int impact(int x, int z, int original) {
        return active != null && original > 0 && active.limit(x, z) >= original ? -1 : original;
    }

    protected List<Fall> falls() {
        return falls;
    }

    public void draw(Minecraft mc, float partialTicks) {
        float strength = fractional && !mc.theWorld.provider.hasNoSky ? mc.theWorld.getRainStrength(partialTicks) : 0;
        if (strength <= 0 && falls.isEmpty()) return;
        mc.entityRenderer.enableLightmap(partialTicks);
        try {
            PortalWeather.primary(mc, partialTicks, strength, width / 2, this)
                .draw(mc, partialTicks, false);
        } finally {
            mc.entityRenderer.disableLightmap(partialTicks);
        }
    }

    public void splashes(Minecraft mc, int tick) {
        if (falls.isEmpty()) return;
        SPLASH.setSeed(tick * 312987231L);
        float density = (mc.gameSettings.fancyGraphics ? 1 : 0.25F) * (mc.gameSettings.particleSetting == 0 ? 1 : 0.5F);
        for (var fall : falls) {
            if (fall.snow() || !fall.lands()) continue;
            int x = fall.x(), z = fall.z(), y = (int) fall.bottom();
            int dx = 10 - Math.abs(x - x0 - 10), dz = 10 - Math.abs(z - z0 - 10);
            if (SPLASH.nextFloat() >= dx * dz * 0.01F * density * fall.strength() * fall.strength()) continue;
            var block = mc.theWorld.getBlock(x, y - 1, z);
            if (block.getMaterial() == Material.air) continue;
            double px = x + SPLASH.nextFloat(), py = y + 0.1 - block.getBlockBoundsMinY(), pz = z + SPLASH.nextFloat();
            mc.effectRenderer.addEffect(
                block.getMaterial() == Material.lava ? new EntitySmokeFX(mc.theWorld, px, py, pz, 0, 0, 0)
                    : new EntityRainFX(mc.theWorld, px, py, pz));
        }
    }

    @Override
    public void close() {
        active = previous;
    }
}
