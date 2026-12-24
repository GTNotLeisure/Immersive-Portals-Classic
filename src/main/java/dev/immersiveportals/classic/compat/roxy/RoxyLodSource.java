package dev.immersiveportals.classic.compat.roxy;

import java.lang.ref.WeakReference;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;

import dev.immersiveportals.classic.ImmersivePortals;

public class RoxyLodSource {

    private static final long MIN_TABLE_BYTES = 8L << 20;
    private static final ThreadLocal<long[]> CELLS = ThreadLocal.withInitial(() -> new long[32768]);
    private static Terrain terrain;
    private static boolean failed;
    private static volatile Preparation preparation = new Preparation();

    private static class Preparation {

        private final Map<Integer, WeakReference<Palette>> palettes = new HashMap<>();
        private WeakReference<WorldClient> checkedWorld = new WeakReference<>(null);
        private volatile boolean preparing;
        private volatile boolean failed;
        private volatile long nextCheck;
        private long lastCheck;

        private Palette retain(int dimension, Palette candidate) {
            var reference = palettes.get(dimension);
            var previous = reference == null ? null : reference.get();
            // Reopening an append-only database gives the same IDs new Java objects. Compare their definitions
            // once on the worker so unchanged tiles can keep their meshes and their shared registry.
            if (previous != null && previous.blocks.length <= candidate.blocks.length
                && previous.biomeCount == candidate.biomeCount
                && Arrays.equals(previous.biomes, candidate.biomes)
                && Arrays
                    .equals(previous.blocks, 0, previous.blocks.length, candidate.blocks, 0, previous.blocks.length)) {
                if (previous.blocks.length < candidate.blocks.length) previous.blocks = candidate.blocks;
                return previous;
            }
            palettes.put(dimension, new WeakReference<>(candidate));
            return candidate;
        }
    }

    public interface Terrain {

        boolean isEnabled();

        int distance();

        WorldClient ipclassic$clientWorld();

        Object ipclassic$runtime();
    }

    public interface RuntimeView {

        Object ipclassic$world();
    }

    public interface World {

        long[] readSection(int level, int x, int y, int z);

        default int pendingSaves() {
            return 0;
        }

        default long[] ipclassic$readSection(int level, int x, int y, int z, long[] cells) {
            return readSection(level, x, y, z);
        }

        boolean ipclassic$closed();

        Object ipclassic$mapper();

        Object ipclassic$storage();
    }

    public interface Mapper {

        int getBlockStateCount();

        State ipclassic$state(int index);

        int ipclassic$biomeCount();

        String ipclassic$biome(int index);
    }

    public interface Storage {

        long[] ipclassic$flush(long minimumBytes) throws Exception;

        default long ipclassic$misses() {
            return 0;
        }
    }

    private final RuntimeView runtime;
    private final Preparation session = preparation;
    private final int dimension;
    private final CompletableFuture<Boolean> handover;
    private final World world;
    private final Mapper mapper;
    private Palette palette;
    private volatile boolean unavailable;

    public record State(String name, int meta, int opacity) {}

    public static class Palette {

        private volatile State[] blocks = new State[0];
        private volatile int[] biomes = new int[0];
        private int biomeCount = -1;

        private Palette() {}

        public Palette(State[] blocks, int[] biomes) {
            this.blocks = blocks.clone();
            this.biomes = biomes.clone();
        }

        public State[] blocks() {
            return blocks;
        }

        public int[] biomes() {
            return biomes;
        }
    }

    public record Tile(long[] faces, Palette palette, short[] regions) {

        private static final Tile MISSING = new Tile(new long[0], new Palette());

        public Tile(long[] faces, Palette palette) {
            this(faces, palette, null);
        }

        public boolean missing() {
            return this == MISSING;
        }
    }

    public static void register(Terrain instance) {
        terrain = instance;
    }

    public static void disconnect() {
        // The global ModernTerrain singleton survives disconnects. Its old database job can finish independently.
        preparation = new Preparation();
        failed = false;
    }

    public static int distanceChunks() {
        var active = terrain;
        if (active == null || failed) return 0;
        try {
            var world = Minecraft.getMinecraft().theWorld;
            if (!active.isEnabled() || world == null) return 0;
            if ((active.ipclassic$clientWorld() != world || !(active.ipclassic$runtime() instanceof RuntimeView))
                && !RoxyResourceHandoff.presentingCache(world)) return 0;
            return Math.max(0, Math.min(256, active.distance()));
        } catch (RuntimeException | LinkageError failure) {
            disable(failure);
            return 0;
        }
    }

    public static RoxyLodSource current(WorldClient expected, RoxyLodSource previous) {
        var active = terrain;
        if (active == null || failed || expected == null) return null;
        try {
            if (!active.isEnabled() || active.ipclassic$clientWorld() != expected
                || !(active.ipclassic$runtime() instanceof RuntimeView runtime)) return null;
            if (previous != null && previous.runtime == runtime && previous.session == preparation) return previous;
            if (!(runtime.ipclassic$world() instanceof World world)
                || !(world.ipclassic$mapper() instanceof Mapper mapper)) return null;
            return new RoxyLodSource(expected.provider.dimensionId, runtime, world, mapper, null);
        } catch (RuntimeException | LinkageError failure) {
            disable(failure);
            return null;
        }
    }

    public static RoxyLodSource preview(int dimension, Object prepared, CompletableFuture<Boolean> handover) {
        try {
            if (prepared instanceof World world && world.ipclassic$mapper() instanceof Mapper mapper)
                return new RoxyLodSource(dimension, null, world, mapper, handover);
        } catch (RuntimeException | LinkageError failure) {
            ImmersivePortals.LOG.warn("Unable to read the prepared terrain palette", failure);
        }
        return null;
    }

    public boolean available() {
        return session == preparation && !unavailable && (handover == null || !handover.isDone());
    }

    public void stopPreview(Throwable failure) {
        if (!unavailable) ImmersivePortals.LOG.warn("Keeping portal history after a destination read failed", failure);
        unavailable = true;
    }

    public static void disable(Throwable failure) {
        if (!failed) ImmersivePortals.LOG.warn("Disabling distant Voxy terrain in portal views", failure);
        failed = true;
    }

    /**
     * Ask the live database to flush a large memtable before travel, reducing log replay on the return trip.
     */
    public static void prepare(WorldClient expected, boolean approaching) {
        var state = preparation;
        if (terrain == null || failed || state.preparing || state.failed) return;
        long now = System.nanoTime();
        // A new batch of terrain may have arrived between seeing a portal and reaching it.
        if (state.checkedWorld.get() == expected) {
            if (now - state.nextCheck < 0 && (!approaching || now - state.lastCheck < 1_000_000_000L)) return;
        } else state.checkedWorld = new WeakReference<>(expected);
        state.lastCheck = now;
        state.nextCheck = now + 2_000_000_000L;
        var source = current(expected, null);
        if (source == null) return;
        state.preparing = true;
        try {
            CompletableFuture.runAsync(() -> source.prepareStorage(state));
        } catch (RuntimeException failure) {
            preparationFailure(state, failure);
            state.preparing = false;
        }
    }

    private void prepareStorage(Preparation state) {
        try {
            // WorldRuntime.close holds this same monitor until all native database handles have closed.
            synchronized (world) {
                if (preparation != state || world.ipclassic$closed()
                    || !(world.ipclassic$storage() instanceof Storage storage)) return;
                var queued = storage.ipclassic$flush(MIN_TABLE_BYTES);
                if (queued == null) return;
                state.nextCheck = System.nanoTime() + (queued[1] >= MIN_TABLE_BYTES ? 5_000_000_000L : 15_000_000_000L);
                ImmersivePortals.LOG.debug(
                    "Queued a Voxy terrain flush for {} writes ({} bytes) before portal travel",
                    queued[0],
                    queued[1]);
            }
        } catch (Exception | LinkageError failure) {
            preparationFailure(state, failure);
        } finally {
            state.preparing = false;
        }
    }

    private static void preparationFailure(Preparation state, Throwable failure) {
        if (preparation != state) return;
        state.failed = true;
        ImmersivePortals.LOG.warn("Keeping Roxy's normal save schedule after terrain preparation failed", failure);
    }

    private RoxyLodSource(int dimension, RuntimeView runtime, World world, Mapper mapper,
        CompletableFuture<Boolean> handover) {
        this.dimension = dimension;
        this.runtime = runtime;
        this.world = world;
        this.mapper = mapper;
        this.handover = handover;
    }

    /**
     * Called only by the portal's terrain worker. Roxy synchronizes ingest, readSection and close on world.
     */
    public Tile read(int level, int x, int y, int z, boolean sky) {
        long[] voxels;
        synchronized (world) {
            if (!available() || world.ipclassic$closed()) return null;
            /*
             * Only the preview worker reads this detached world before handover. Never probe a live database.
             */
            var storage = handover != null && world.ipclassic$storage() instanceof Storage backend ? backend : null;
            long misses = storage == null ? 0 : storage.ipclassic$misses();
            /*
             * Only detached faces and the palette leave the worker.
             */
            voxels = world.ipclassic$readSection(level, x, y, z, CELLS.get());
            if (voxels == null && storage != null && storage.ipclassic$misses() == misses + 1 && available())
                return Tile.MISSING;
        }
        if (voxels == null || !available()) return null;
        Palette current;
        // A retiring worker can finish after a replacement starts. Serialize palette publication only.
        synchronized (session) {
            if (!available()) return null;
            int blocks = mapper.getBlockStateCount();
            int biomes = mapper.ipclassic$biomeCount();
            boolean first = palette == null;
            if (first) palette = new Palette();
            if (first || blocks > palette.blocks.length) refreshBlocks(blocks);
            if (biomes > palette.biomeCount) refreshBiomes(biomes);
            if (first) palette = session.retain(dimension, palette);
            current = palette;
        }
        return new Tile(RoxyLodFaces.build(voxels, level, sky, current.blocks()), current);
    }

    /*
     * A 128-block tile keeps one draw and one coverage mask. Each 32-block region has exactly one owner.
     */
    public Tile readDetailed(int x, int y, int z, boolean sky, long close, Tile previous) {
        var root = read(2, x, y, z, sky);
        if (root == null || root.faces.length == 0) return root;
        var detail = new Detail(root, close);
        long missingFine = 0;
        long missingClose = 0;
        for (int i = 0; i < 8; i++) {
            int dx = i & 1, dz = i >> 1 & 1, dy = i >> 2;
            int origin = dx * 2 | dz * 8 | dy * 32;
            var part = read(1, x * 2 + dx, y * 2 + dy, z * 2 + dz, sky);
            if (!available()) return null;
            if (part == null || part.missing()) missingFine |= 0x00330033L << origin;
            if (part == null || part.faces.length == 0) continue;
            detail.add(part, (short) (64 | origin));
        }
        for (long bits = close; bits != 0; bits &= bits - 1) {
            int origin = Long.numberOfTrailingZeros(bits);
            var part = read(0, x * 4 + (origin & 3), y * 4 + (origin >> 4), z * 4 + (origin >> 2 & 3), sky);
            if (!available()) return null;
            if (part == null || part.missing()) missingClose |= 1L << origin;
            if (part == null || part.faces.length == 0) continue;
            detail.add(part, (short) origin);
        }
        return detail.compose(previous, missingFine, missingClose);
    }

    private static class Detail {

        private final Tile[] parts;
        private final short[] origins;
        private int count = 1;
        private long finer;
        private long finest;

        private Detail(Tile root, long close) {
            parts = new Tile[9 + Long.bitCount(close)];
            origins = new short[parts.length];
            parts[0] = root;
            origins[0] = 2 << 6;
        }

        private void add(Tile part, short origin) {
            origins[count] = origin;
            parts[count++] = part;
            if (origin < 64) finest |= 1L << origin;
            else for (long face : part.faces) finer |= 1L << region(face, origin);
        }

        /*
         * During handoff a child can lag behind its parent. Retain it only where the new parent still has terrain.
         */
        private long retain(Tile previous, long missingFine, long missingClose) {
            var root = parts[0];
            if (previous == null || previous.palette != root.palette
                || previous.regions == null
                || (missingFine | missingClose) == 0) return 0;
            long retained = 0;
            long coarse = 0;
            for (long face : root.faces) coarse |= 1L << region(face, origins[0]);
            long keepFine = missingFine & coarse & ~finest;
            long keepClose = missingClose & (finer | (missingFine & coarse));
            for (int i = 0; i < previous.faces.length; i++) {
                short origin = previous.regions[i];
                long bit = 1L << region(previous.faces[i], origin);
                if (origin < 64) retained |= bit & keepClose;
                else if (origin < 128) retained |= bit & keepFine;
            }
            return retained;
        }

        private Tile compose(Tile previous, long missingFine, long missingClose) {
            var root = parts[0];
            long retained = retain(previous, missingFine, missingClose);
            if (count == 1 && retained == 0) return root;
            int size = 0;
            for (int i = 0; i < count; i++) size += parts[i].faces.length;
            if (retained != 0) size += previous.faces.length;
            var faces = new long[size];
            var regions = new short[size];
            int written = 0;
            for (int i = 0; i < count; i++) {
                short origin = origins[i];
                int level = origin >> 6;
                long replaced = switch (level) {
                    case 2 -> finer | finest | retained;
                    case 1 -> finest | retained;
                    default -> 0;
                };
                for (long face : parts[i].faces) {
                    if (replaced != 0 && (replaced & 1L << region(face, origin)) != 0) continue;
                    regions[written] = origin;
                    faces[written++] = face;
                }
            }
            if (retained != 0) {
                for (int i = 0; i < previous.faces.length; i++) {
                    long face = previous.faces[i];
                    short origin = previous.regions[i];
                    if ((retained & 1L << region(face, origin)) == 0) continue;
                    regions[written] = origin;
                    faces[written++] = face;
                }
            }
            if (size == written) return new Tile(faces, root.palette, regions);
            return new Tile(Arrays.copyOf(faces, written), root.palette, Arrays.copyOf(regions, written));
        }
    }

    private static int region(long face, short origin) {
        int scale = origin >> 6;
        int x = (int) face & 31;
        int z = (int) (face >> 5) & 31;
        int y = (int) (face >> 10) & 31;
        return (origin & 63) | (x << scale >> 5) | (z << scale >> 5) << 2 | (y << scale >> 5) << 4;
    }

    private void refreshBlocks(int size) {
        if (size == 0) throw new IllegalStateException("Missing Voxy registry");
        State[] previous = palette.blocks();
        State[] blocks = Arrays.copyOf(previous, size);
        for (int i = previous.length; i < size; i++) blocks[i] = mapper.ipclassic$state(i);
        palette.blocks = blocks;
    }

    private void refreshBiomes(int size) {
        int[] biomes = new int[512];
        Arrays.fill(biomes, -1);
        for (int i = 0; i < size; i++) {
            String key = mapper.ipclassic$biome(i);
            if (key.startsWith("gtnh:biome/")) biomes[i] = Integer.parseInt(key.substring("gtnh:biome/".length()));
        }
        palette.biomes = biomes;
        palette.biomeCount = size;
    }
}
