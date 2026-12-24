package dev.immersiveportals.classic.client;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.block.material.Material;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.MathHelper;
import net.minecraft.world.IBlockAccess;

import com.gtnewhorizons.angelica.dynamiclights.DynamicLights;
import com.gtnewhorizons.angelica.dynamiclights.IDynamicLightSource;
import com.gtnewhorizons.angelica.dynamiclights.IDynamicLightWorldRenderer;
import com.gtnewhorizons.angelica.dynamiclights.config.EntityLightConfig;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.core.plan.LoadPlan;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

public class SceneLights {

    private static final double RADIUS = 7.75;
    private final Map<Entity, Position> active = new IdentityHashMap<>();
    private final Long2ObjectOpenHashMap<Section> sections = new Long2ObjectOpenHashMap<>();
    private int delay;

    private static class Section {

        private final List<IDynamicLightSource> sources = new ArrayList<>(2);
    }

    private record Region(int x0, int y0, int z0, int x1, int y1, int z1) {

        private static Region around(double x, double y, double z) {
            return new Region(
                MathHelper.floor_double(x - RADIUS) >> 4,
                Math.max(0, MathHelper.floor_double(y - RADIUS) >> 4),
                MathHelper.floor_double(z - RADIUS) >> 4,
                MathHelper.floor_double(x + RADIUS) >> 4,
                Math.min(15, MathHelper.floor_double(y + RADIUS) >> 4),
                MathHelper.floor_double(z + RADIUS) >> 4);
        }

        private boolean contains(int x, int y, int z) {
            return x >= x0 && x <= x1 && y >= y0 && y <= y1 && z >= z0 && z <= z1;
        }
    }

    @Optional.Interface(
        modid = Mods.Id.ANGELICA,
        iface = "com.gtnewhorizons.angelica.dynamiclights.IDynamicLightSource")
    private static class Position implements IDynamicLightSource {

        private double x, y, z;
        private int level;
        private boolean seen;
        private Region region;

        @Override
        public double angelica$getDynamicLightX() {
            return x;
        }

        @Override
        public double angelica$getDynamicLightY() {
            return y;
        }

        @Override
        public double angelica$getDynamicLightZ() {
            return z;
        }

        @Override
        public int angelica$getLuminance() {
            return level;
        }

        @Override
        public void angelica$resetDynamicLight() {}

        @Override
        public void angelica$dynamicLightTick() {}

        @Override
        @Optional.Method(modid = Mods.Id.ANGELICA)
        public boolean angelica$updateDynamicLight(IDynamicLightWorldRenderer renderer) {
            return false;
        }

        @Override
        @Optional.Method(modid = Mods.Id.ANGELICA)
        public void angelica$scheduleTrackedChunksRebuild(IDynamicLightWorldRenderer renderer) {}
    }

    protected void clear() {
        active.clear();
        sections.clear();
        delay = 0;
    }

    protected void tick(RemoteBlocks world) {
        if (Mods.angelicaRenderer()) update(world);
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private static int luminance(Entity entity, IDynamicLightSource source) {
        /*
         * Remote players have five synchronized slots. Accessory APIs can bind a proxy to the live inventory.
         */
        if (entity instanceof EntityPlayer player) {
            if (player.isBurning()) return 15;
            if (player.isInsideOfMaterial(Material.water)) return 0;
            int light = 0;
            for (int i = 0; i < 5; i++) {
                var stack = player.getEquipmentInSlot(i);
                if (stack != null) light = Math.max(light, DynamicLights.getLuminanceFromItemStack(stack));
            }
            return light;
        }
        source.angelica$dynamicLightTick();
        return source.angelica$getLuminance();
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private void update(RemoteBlocks world) {
        if (DynamicLights.isEnabled()) {
            if (delay > 0) {
                delay--;
                return;
            }
            delay = Math.max(0, DynamicLights.Mode.getDelay() / 50 - 1);
            for (var entity : world.actors()
                .entities()) {
                if (entity.isDead || entity.worldObj != world
                    || !(entity instanceof IDynamicLightSource source)
                    || !EntityLightConfig.isEntityTypeEnabled(source)) continue;
                int level;
                double x, y, z;
                try {
                    level = luminance(entity, source);
                    if (level <= 0) continue;
                    x = source.angelica$getDynamicLightX();
                    y = source.angelica$getDynamicLightY();
                    z = source.angelica$getDynamicLightZ();
                    if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) continue;
                } catch (RuntimeException | LinkageError failure) {
                    world.actors()
                        .warn(entity, failure);
                    continue;
                }
                var previous = active.get(entity);
                if (previous == null) {
                    previous = new Position();
                    active.put(entity, previous);
                }
                previous.seen = true;
                if (level == previous.level && Math.abs(x - previous.x) <= .1
                    && Math.abs(y - previous.y) <= .1
                    && Math.abs(z - previous.z) <= .1) continue;
                var before = previous.region;
                var after = Region.around(x, y, z);
                previous.x = x;
                previous.y = y;
                previous.z = z;
                previous.level = level;
                previous.region = after;
                if (before != null && !before.equals(after)) change(world, previous, before, after, false);
                change(world, previous, after, before, true);
            }
        } else delay = 0;
        if (active.isEmpty()) return;
        for (var iterator = active.entrySet()
            .iterator(); iterator.hasNext();) {
            var entry = iterator.next();
            var position = entry.getValue();
            if (position.seen) position.seen = false;
            else {
                change(world, position, position.region, null, false);
                iterator.remove();
            }
        }
    }

    private static long key(int x, int y, int z) {
        return LoadPlan.key(x, z) << 4 | y;
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private void change(RemoteBlocks world, Position position, Region area, Region other, boolean add) {
        for (int x = area.x0; x <= area.x1; x++) {
            for (int z = area.z0; z <= area.z1; z++) {
                for (int y = area.y0; y <= area.y1; y++) {
                    if (other != null && other.contains(x, y, z)) {
                        if (add) world.lightChanged(x, y, z);
                        continue;
                    }
                    long key = key(x, y, z);
                    if (add) sections.computeIfAbsent(key, ignored -> new Section()).sources.add(position);
                    else {
                        var sources = sections.get(key).sources;
                        sources.remove(position);
                        if (sources.isEmpty()) sections.remove(key);
                    }
                    world.lightChanged(x, y, z);
                }
            }
        }
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    public static List<IDynamicLightSource> sources(RemoteBlocks world, int x, int y, int z) {
        var section = world.lights().sections.get(key(x >> 4, y >> 4, z >> 4));
        return section == null ? List.of() : section.sources;
    }

    public static int sample(IBlockAccess world, int x, int y, int z, int minimum) {
        int light = world.getLightBrightnessForSkyBlocks(x, y, z, minimum);
        return world instanceof RemoteBlocks remote ? apply(remote, x, y, z, light) : light;
    }

    public static int apply(RemoteBlocks world, int x, int y, int z, int light) {
        if (y < 0 || y > 255 || world.lights().sections.isEmpty()) return light;
        var section = world.lights().sections.get(key(x >> 4, y >> 4, z >> 4));
        if (section == null || world.getBlock(x, y, z)
            .isOpaqueCube()) return light;
        return illuminate(section, x, y, z, light);
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private static int illuminate(Section section, int x, int y, int z, int light) {
        if (!DynamicLights.isEnabled()) return light;
        double level = 0;
        for (var source : section.sources) level = DynamicLights.maxDynamicLightLevel(x, y, z, source, level);
        return DynamicLights.get()
            .getLightmapWithDynamicLight(level, light);
    }
}
