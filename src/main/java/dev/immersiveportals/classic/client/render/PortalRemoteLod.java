package dev.immersiveportals.classic.client.render;

import java.lang.ref.WeakReference;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Supplier;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.init.Blocks;

import dev.immersiveportals.classic.api.client.RenderViews;
import dev.immersiveportals.classic.client.RemoteBlocks;
import dev.immersiveportals.classic.client.render.PortalLodPlan.Coverage;
import dev.immersiveportals.classic.client.render.PortalLodPlan.Section;
import dev.immersiveportals.classic.compat.roxy.RoxyLodFaces;
import dev.immersiveportals.classic.compat.roxy.RoxyLodSource.Palette;
import dev.immersiveportals.classic.compat.roxy.RoxyLodSource.State;
import dev.immersiveportals.classic.compat.roxy.RoxyLodSource.Tile;
import dev.immersiveportals.classic.net.ColumnPos;
import dev.immersiveportals.classic.net.SectionData;

public class PortalRemoteLod {

    // At most 32 * 512 sections * 64 samples * 8 bytes = 8 MiB of voxel payload.
    private static final int MAX_GROUPS = 32;
    private static final int LEVEL = 2;
    private static final int[] PROBES = { 17, 51, 19, 49 };
    private static final Palette PALETTE = palette();
    private final Map<Section, Group> groups = new LinkedHashMap<>(32, 0.75f, true);
    private final Section[] keys = new Section[96];
    private final Map<Section, WeakReference<Changes>> watched = new WeakHashMap<>();
    private final Map<List<UUID>, WeakReference<Visibility>> paths = new WeakHashMap<>();
    private final Object identity = new Object();
    private long revision;
    private long generation;
    private long deadline;
    private long budget;
    private int remaining;

    public static class Visibility {

        private final Object source;
        // A live mesh or sample keeps this exact weak key reachable until it loses its last user.
        private final List<UUID> path;
        private boolean valid = true;

        private Visibility(Object source, List<UUID> path) {
            this.source = source;
            this.path = List.copyOf(path);
        }

        public boolean valid() {
            return valid;
        }
    }

    public Visibility visibility(List<UUID> path) {
        if (path.isEmpty()) return null;
        var known = paths.get(path);
        if (known != null) {
            var owner = known.get();
            if (owner != null) return owner;
            // WeakHashMap otherwise retains the old, equal list as the weak key.
            paths.remove(path);
        }
        var owner = new Visibility(identity, path);
        paths.put(owner.path, new WeakReference<>(owner));
        return owner;
    }

    protected boolean owns(Visibility owner) {
        return owner != null && owner.source == identity && owner.valid();
    }

    private static class Group {

        private final long[][] samples = new long[512][];
        private final long[] revisions = new long[512];
        private final long[] changes = new long[64];
        private final Map<Visibility, BitSet> owners = new HashMap<>();
        private Visibility recentOwner;
        private BitSet recentSections;
        private long columns;
        private long revision;
        private long minimumRevision;
        private boolean sky;

        private void record(Visibility owner, int index) {
            if (owner != recentOwner) {
                recentSections = owners.computeIfAbsent(owner, ignored -> new BitSet(512));
                recentOwner = owner;
            }
            recentSections.set(index);
        }

        private void forget(int index) {
            recentOwner = null;
            recentSections = null;
            owners.values()
                .removeIf(bits -> {
                    bits.clear(index);
                    return bits.isEmpty();
                });
        }

        private BitSet withdrawn() {
            recentOwner = null;
            recentSections = null;
            BitSet removed = null;
            var iterator = owners.entrySet()
                .iterator();
            while (iterator.hasNext()) {
                var entry = iterator.next();
                if (entry.getKey()
                    .valid()) continue;
                if (removed == null) removed = entry.getValue();
                else removed.or(entry.getValue());
                iterator.remove();
            }
            if (removed != null) {
                for (var retained : owners.values()) removed.andNot(retained);
            }
            return removed;
        }
    }

    private record Snapshot(long[][] samples, boolean sky) implements Supplier<Tile> {

        // The worker publishes only the finished faces. Reuse its 256 KiB staging area across history jobs.
        private static final ThreadLocal<long[]> CELLS = ThreadLocal.withInitial(() -> new long[32768]);

        @Override
        public Tile get() {
            long[] cells = CELLS.get();
            Arrays.fill(cells, sky ? 15L << 56 : 0L);
            for (int i = 0; i < samples.length; i++) {
                var sample = samples[i];
                if (sample == null) continue;
                int base = (i & 7) << 2 | (i >> 3 & 7) << 7 | (i >> 6) << 12;
                for (int row = 0; row < 16; row++) {
                    int target = base | (row & 3) << 5 | (row >> 2) << 10;
                    System.arraycopy(sample, row * 4, cells, target, 4);
                }
            }
            return new Tile(RoxyLodFaces.build(cells, LEVEL, sky, PALETTE.blocks()), PALETTE);
        }
    }

    public void beginFrame(long deadline) {
        this.deadline = deadline;
        budget = 400_000L;
        remaining = 6;
    }

    public void observe(int dimension, int x, int y, int z, long version, RemoteBlocks view) {
        observe(dimension, x, y, z, version, view, visibility(RenderViews.path()));
    }

    public void observe(int dimension, int x, int y, int z, long version, RemoteBlocks view, Visibility owner) {
        if (!owns(owner) || version == 0 || y < 0 || y >= 16) return;
        var key = group(dimension, x, y, z);
        var group = groups.get(key);
        int index = index(x, y, z);
        if (group != null && group.revisions[index] == version) {
            group.record(owner, index);
            return;
        }
        if (remaining == 0) return;
        long start = System.nanoTime();
        if (start >= deadline || budget <= 0) {
            remaining = 0;
            return;
        }
        var data = view.sectionData(x, y, z);
        if (data == null || !data.hasBlocks()) return;
        if (group == null) {
            if (groups.size() >= MAX_GROUPS) {
                var oldest = groups.keySet()
                    .iterator();
                oldest.next();
                oldest.remove();
            }
            group = new Group();
            group.minimumRevision = revision + 1;
            groups.put(key, group);
        }
        group.sky = view.hasSky();
        if (group.samples[index] != null) group.forget(index);
        group.record(owner, index);
        group.samples[index] = sample(data, group.sky, view, x << 4, z << 4);
        group.revisions[index] = version;
        group.columns |= 1L << (index & 63);
        group.changes[index & 63] = group.revision = ++revision;
        remaining--;
        budget -= System.nanoTime() - start;
    }

    public boolean hasHistory(int dimension) {
        for (var section : groups.keySet()) if (section.dimension() == dimension) return true;
        return false;
    }

    public boolean containsFiner(Section parent) {
        int shift = parent.level() - LEVEL;
        if (shift <= 0) return false;
        for (var section : groups.keySet()) {
            if (section.dimension() == parent.dimension() && section.x() >> shift == parent.x()
                && section.z() >> shift == parent.z()) return true;
        }
        return false;
    }

    public long revision(Section section, long hidden) {
        if (section.level() != LEVEL || groups.isEmpty()) return 0;
        var group = groups.get(section);
        if (group == null || (group.columns & ~hidden) == 0) return 0;
        if (hidden == 0) return group.revision;
        // Changes behind the near mesh must not keep invalidating distant columns in the same tile.
        long visible = 0;
        for (long columns = ~hidden; columns != 0; columns &= columns - 1) {
            visible = Math.max(visible, group.changes[Long.numberOfTrailingZeros(columns)]);
        }
        return visible;
    }

    public Supplier<Tile> snapshot(Section section) {
        var group = groups.get(section);
        return new Snapshot(group.samples.clone(), group.sky);
    }

    public boolean current(Section section, long version) {
        var group = groups.get(section);
        return group != null && version >= group.minimumRevision;
    }

    /*
     * A column is hidden only when all eight heights are covered by this view.
     */
    protected boolean covered(Section section, long version, long hidden, Visibility owner, boolean sky) {
        if (section.level() != LEVEL || hidden == 0 || !owns(owner)) return false;
        var group = groups.get(section);
        if (group == null || group.sky != sky
            || version < group.minimumRevision
            || version > group.revision
            || group.columns == 0
            || (group.columns & ~hidden) != 0) return false;
        var owned = group.owners.get(owner);
        if (owned == null) return false;
        if (group.owners.size() > 1) {
            for (int i = 0; i < group.samples.length; i++) {
                if (group.samples[i] != null && !owned.get(i)) return false;
            }
        }
        return true;
    }

    private enum Surface {
        AIR,
        STONE,
        GRASS,
        DIRT,
        SAND,
        GRAVEL,
        LEAVES,
        LOG,
        PLANKS,
        WATER,
        LAVA,
        SNOW,
        ICE,
        NETHERRACK,
        SOUL_SAND,
        GLOWSTONE,
        END_STONE,
        COBBLESTONE
    }

    private static Palette palette() {
        var surfaces = Surface.values();
        var states = new State[surfaces.length];
        for (var surface : surfaces) {
            int opacity = switch (surface) {
                case AIR -> 0;
                case LEAVES -> 1;
                case WATER, ICE -> 3;
                default -> 15;
            };
            states[surface.ordinal()] = new State(
                "minecraft:" + surface.name()
                    .toLowerCase(Locale.ROOT),
                0,
                opacity);
        }
        int[] biomes = new int[512];
        for (int i = 0; i < 511; i++) biomes[i] = i;
        biomes[511] = -1;
        return new Palette(states, biomes);
    }

    private static long[] sample(SectionData data, boolean sky, RemoteBlocks view, int x, int z) {
        long[] result = new long[64];
        for (int i = 0; i < 64; i++) {
            int origin = (i & 3) << 2 | (i >> 2 & 3) << 6 | (i >> 4) << 10;
            result[i] = cell(data, origin, sky, view, x, z);
        }
        return result;
    }

    /**
     * Look down four shafts so a thin horizontal surface survives the fourfold reduction.
     */
    private static long cell(SectionData data, int origin, boolean sky, RemoteBlocks view, int x, int z) {
        int sunlight = 0;
        int light = 0;
        for (int dy = 3; dy >= 0; dy--) {
            for (int offset : PROBES) {
                int index = origin + (dy << 8) + offset;
                int brightness = data.brightness(index, 0);
                if (sky) sunlight = Math.max(sunlight, brightness >> 20);
                light = Math.max(light, brightness >> 4 & 15);
                var block = data.block(index);
                if (block == Blocks.air) continue;
                var surface = surface(block);
                if (surface == Surface.AIR) continue;
                int biome = Math.min(511, view.getBiomeGenForCoords(x + (index & 15), z + (index >> 4 & 15)).biomeID);
                return (long) surface.ordinal() << 27 | (long) biome << 47 | (long) sunlight << 56 | (long) light << 60;
            }
        }
        return (long) sunlight << 56 | (long) light << 60;
    }

    /**
     * Keep a broad material category only. No block IDs, metadata or tile descriptions survive sampling.
     */
    private static Surface surface(Block block) {
        if (block == Blocks.grass) return Surface.GRASS;
        if (block == Blocks.gravel) return Surface.GRAVEL;
        if (block == Blocks.log || block == Blocks.log2) return Surface.LOG;
        if (block == Blocks.netherrack) return Surface.NETHERRACK;
        if (block == Blocks.soul_sand) return Surface.SOUL_SAND;
        if (block == Blocks.glowstone) return Surface.GLOWSTONE;
        if (block == Blocks.end_stone) return Surface.END_STONE;
        if (block == Blocks.cobblestone) return Surface.COBBLESTONE;
        Material material;
        try {
            material = block.getMaterial();
        } catch (RuntimeException | LinkageError ignored) {
            return Surface.AIR;
        }
        if (material == Material.water) return Surface.WATER;
        if (material == Material.lava) return Surface.LAVA;
        if (material == Material.leaves) return Surface.LEAVES;
        if (material == Material.ice || material == Material.packedIce) return Surface.ICE;
        if (material == Material.craftedSnow) return Surface.SNOW;
        if (material == Material.grass) return Surface.GRASS;
        if (material == Material.ground) return Surface.DIRT;
        if (material == Material.sand) return Surface.SAND;
        if (material == Material.wood) return Surface.PLANKS;
        return material == Material.rock || material == Material.iron ? Surface.STONE : Surface.AIR;
    }

    private Section group(int dimension, int x, int y, int z) {
        return key(dimension, LEVEL, x, y, z);
    }

    private Section key(int dimension, int level, int x, int y, int z) {
        /*
         * Cache the two heights of a 4 by 4 region separately for each resolution.
         */
        int shift = level + 1;
        int sx = x >> shift, sy = y >> shift, sz = z >> shift;
        int index = (sx & 3) | (sz & 3) << 2 | (sy & 1) << 4 | (level - LEVEL) << 5;
        var key = keys[index];
        if (key == null || key.dimension() != dimension || key.x() != sx || key.y() != sy || key.z() != sz) {
            key = new Section(dimension, level, sx, sy, sz);
            keys[index] = key;
        }
        return key;
    }

    private static int index(int x, int y, int z) {
        return (x & 7) | (z & 7) << 3 | (y & 7) << 6;
    }

    /*
     * An update hidden by the near renderer must preserve the exposed part of the same tile.
     */
    protected static class Changes {

        private final Section section;
        private long version;
        private long[] updates;

        private Changes(Section section) {
            this.section = section;
        }

        private void update(int x, int z, int levels) {
            version++;
            if (section.level() != LEVEL) return;
            if (updates == null) updates = new long[512];
            int column = index(x, 0, z);
            for (; levels != 0; levels &= levels - 1)
                updates[column | Integer.numberOfTrailingZeros(levels) << 6] = version;
        }

        protected long version() {
            return version;
        }

        protected boolean current(long previous, Coverage mask, long[] occupied) {
            if (previous == version) return true;
            if (updates == null || occupied == null) return false;
            for (int y = 0; y < occupied.length; y++) {
                for (long visible = occupied[y] & ~mask.layer(y); visible != 0; visible &= visible - 1) {
                    if (updates[(y << 6) | Long.numberOfTrailingZeros(visible)] > previous) return false;
                }
            }
            return true;
        }
    }

    protected Changes changes(Section section) {
        var known = watched.get(section);
        if (known != null) {
            var value = known.get();
            if (value != null) return value;
            watched.remove(section);
        }
        var value = new Changes(section);
        watched.put(section, new WeakReference<>(value));
        return value;
    }

    private void changed(int dimension, int x, int z, int levels) {
        if (levels == 0 || watched.isEmpty()) return;
        for (int level = LEVEL; level <= 4; level++) {
            int span = 2 << level;
            for (int y = 0; y < 16; y += span) {
                int affected = (levels >>> y) & (level == LEVEL ? 255 : 65535);
                if (affected == 0) continue;
                var ref = watched.get(key(dimension, level, x, y, z));
                var changes = ref == null ? null : ref.get();
                if (changes != null) changes.update(x, z, affected);
            }
        }
    }

    public void retainSurface(ColumnPos column, int y, long previous, long revision) {
        if (groups.isEmpty()) return;
        var saved = groups.get(group(column.dimension(), column.x(), y, column.z()));
        if (saved == null) return;
        int index = index(column.x(), y, column.z());
        if (saved.revisions[index] == previous && saved.samples[index] != null) saved.revisions[index] = revision;
    }

    public void invalidate(int dimension, int x, int y, int z) {
        changed(dimension, x, z, 1 << y);
        if (!groups.isEmpty()) invalidate(group(dimension, x, y, z), index(x, y, z), false, 0);
    }

    public void invalidateColumn(int dimension, int x, int z) {
        invalidateColumn(dimension, x, z, 0);
    }

    public void invalidateColumn(int dimension, int x, int z, int pending) {
        changed(dimension, x, z, ~pending & 0xffff);
        if (groups.isEmpty()) return;
        int column = index(x, 0, z);
        for (int y = 0; y < 16; y += 8) invalidate(group(dimension, x, y, z), column, true, pending >>> y);
    }

    private void invalidate(Section key, int index, boolean wholeColumn, int pending) {
        var group = groups.get(key);
        int column = index & 63;
        if (group == null || (group.columns & 1L << column) == 0) return;
        if (!wholeColumn && group.samples[index] == null) return;
        group.changes[column] = group.revision = ++revision;
        boolean remains = false;
        for (int i = column; i < 512; i += 64) {
            if (wholeColumn ? (pending & 1 << (i >> 6)) == 0 : i == index) {
                if (group.samples[i] != null) group.forget(i);
                group.samples[i] = null;
                group.revisions[i] = 0;
            } else if (group.samples[i] != null) remains = true;
        }
        if (remains) return;
        group.columns &= ~(1L << column);
        if (group.columns == 0) groups.remove(key);
    }

    /**
     * A nested view loses access if any face in its path is withdrawn. Distinct paths can share
     * individual samples. Only rebuild a tile when it actually lost a sample.
     */
    public void revoke(UUID face) {
        boolean changed = paths.entrySet()
            .removeIf(entry -> {
                if (!entry.getKey()
                    .contains(face)) return false;
                var owner = entry.getValue()
                    .get();
                if (owner != null) owner.valid = false;
                return true;
            });
        if (!changed) return;
        generation++;
        var tiles = groups.values()
            .iterator();
        while (tiles.hasNext()) {
            var group = tiles.next();
            var removed = group.withdrawn();
            if (removed == null || removed.isEmpty()) continue;
            group.minimumRevision = group.revision = ++revision;
            for (int i = removed.nextSetBit(0); i >= 0; i = removed.nextSetBit(i + 1)) {
                group.samples[i] = null;
                group.revisions[i] = 0;
                group.changes[i & 63] = group.revision;
            }
            group.columns = 0;
            for (int i = 0; i < group.samples.length; i++) {
                if (group.samples[i] != null) group.columns |= 1L << (i & 63);
            }
            if (group.columns == 0) tiles.remove();
        }
    }

    public void clear() {
        for (var path : paths.values()) {
            var owner = path.get();
            if (owner != null) owner.valid = false;
        }
        paths.clear();
        watched.clear();
        groups.clear();
        Arrays.fill(keys, null);
        generation++;
    }

    /**
     * Signals that cached paths and history tiles need another ownership check.
     */
    public long generation() {
        return generation;
    }
}
