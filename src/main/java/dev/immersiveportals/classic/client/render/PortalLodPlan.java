package dev.immersiveportals.classic.client.render;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import dev.immersiveportals.classic.core.plan.ViewCone;

public class PortalLodPlan {

    public record Section(int dimension, int level, int x, int y, int z) {

        public int size() {
            return 32 << level;
        }
    }

    public record Coverage(long a, long b, long c, long d, long e, long f, long g, long h) {

        private static final Coverage EMPTY = new Coverage(0);
        private static final Coverage FULL = new Coverage(-1L);

        public Coverage(long columns) {
            this(columns, columns, columns, columns, columns, columns, columns, columns);
        }

        public long hidden() {
            return a & b & c & d & e & f & g & h;
        }

        public boolean covered(int x, int y, int z) {
            if (this == EMPTY) return false;
            return (layer(y >> 2) & 1L << ((x >> 2) + (z >> 2) * 8)) != 0;
        }

        protected boolean exposes(long[] occupied) {
            for (int i = 0; i < occupied.length; i++) {
                if ((occupied[i] & ~layer(i)) != 0) return true;
            }
            return false;
        }

        protected long layer(int y) {
            return switch (y) {
                case 0 -> a;
                case 1 -> b;
                case 2 -> c;
                case 3 -> d;
                case 4 -> e;
                case 5 -> f;
                case 6 -> g;
                default -> h;
            };
        }
    }

    public record Request(Section section, int distance, Coverage coverage) {

        public Request(Section section, int distance, long hidden) {
            this(section, distance, new Coverage(hidden));
        }

        public long hidden() {
            return coverage.hidden();
        }
    }

    private final int dimension;
    private final boolean sky;
    private final int x;
    private final int z;
    private final int radius;
    private final int minTileX;
    private final int minTileZ;
    private final int width;
    private final int depth;
    private final long[] coverage;
    private int nearLevels = 0xffff;
    private long[] missing;
    private int batchTile;
    private long batchColumns;
    private int batchMask;
    private final List<Request> requests = new ArrayList<>();

    public PortalLodPlan(int dimension, int x, int z, int radius) {
        this(dimension, x, z, radius, dimension == 0);
    }

    public PortalLodPlan(int dimension, int x, int z, int radius, boolean sky) {
        this.dimension = dimension;
        this.sky = sky;
        this.x = x;
        this.z = z;
        this.radius = radius;
        /*
         * Match each level-two section's 8 by 8 chunk footprint and Coverage bit order.
         */
        minTileX = (x - radius) >> 3;
        minTileZ = (z - radius) >> 3;
        width = ((x + radius) >> 3) - minTileX + 1;
        depth = ((z + radius) >> 3) - minTileZ + 1;
        coverage = new long[width * depth];
    }

    public int dimension() {
        return dimension;
    }

    public boolean sky() {
        return sky;
    }

    public void limitHeight(int levels) {
        nearLevels = levels & 0xffff;
    }

    private int tile(int chunkX, int chunkZ) {
        return ((chunkX >> 3) - minTileX) * depth + ((chunkZ >> 3) - minTileZ);
    }

    private static long column(int chunkX, int chunkZ) {
        return 1L << ((chunkX & 7) | ((chunkZ & 7) << 3));
    }

    public void cover(int chunkX, int chunkZ) {
        coverage[tile(chunkX, chunkZ)] |= column(chunkX, chunkZ);
    }

    protected void coverPending(int chunkX, int chunkZ, int pending) {
        int mask = pending & nearLevels;
        if (mask == nearLevels) return;
        int tile = tile(chunkX, chunkZ);
        long column = column(chunkX, chunkZ);
        coverage[tile] |= column;
        if (mask == 0) return;
        if (batchTile == tile && batchMask == mask) {
            batchColumns |= column;
            return;
        }
        if (batchMask != 0) pending(batchTile, batchColumns, batchMask);
        batchTile = tile;
        batchColumns = column;
        batchMask = mask;
    }

    /*
     * Deferred updates only set bits. Flush them before clearing a bit or reading coverage.
     */
    private void flushPending() {
        if (batchMask == 0) return;
        pending(batchTile, batchColumns, batchMask);
        batchMask = 0;
    }

    /**
     * The near mesh search is bounded vertically too. Keep distant terrain above and below that range.
     */
    public void cover(int chunkX, int chunkZ, int low, int high) {
        low = Math.max(0, low);
        high = Math.min(15, high);
        if (low > high) return;
        cover(chunkX, chunkZ);
        int below = (1 << low) - 1;
        int above = 0xffff & (-1 << (high + 1));
        pending(chunkX, chunkZ, below | above);
    }

    public void pending(int chunkX, int chunkZ, int mask) {
        mask &= 0xffff;
        if (mask == 0) return;
        pending(tile(chunkX, chunkZ), column(chunkX, chunkZ), mask);
    }

    protected void pendingSection(int chunkX, int sectionY, int chunkZ) {
        if (missing == null) missing = new long[coverage.length << 4];
        missing[(tile(chunkX, chunkZ) << 4) + sectionY] |= column(chunkX, chunkZ);
    }

    private void pending(int tile, long columns, int mask) {
        if (missing == null) missing = new long[coverage.length << 4];
        int offset = tile << 4;
        for (; mask != 0; mask &= mask - 1) {
            missing[offset + Integer.numberOfTrailingZeros(mask)] |= columns;
        }
    }

    /**
     * A retained return mesh fills just one missing section. Preserve the status of all its neighbors.
     */
    protected boolean coverSection(int chunkX, int sectionY, int chunkZ) {
        if (sectionY < 0 || sectionY > 15) return false;
        int level = 1 << sectionY;
        if ((nearLevels & level) == 0 || Math.abs(chunkX - x) > radius || Math.abs(chunkZ - z) > radius) return false;
        int tile = tile(chunkX, chunkZ);
        long column = column(chunkX, chunkZ);
        if ((coverage[tile] & column) == 0) {
            coverage[tile] |= column;
            if (nearLevels != level) pending(tile, column, nearLevels & ~level);
        }
        flushPending();
        if (missing != null) missing[(tile << 4) + sectionY] &= ~column;
        return true;
    }

    public List<Request> visible(int distance, PortalCamera camera, ViewCone cone) {
        return visible(distance, camera, cone, null);
    }

    public List<Request> visible(int distance, PortalCamera camera, ViewCone cone, Predicate<Section> finer) {
        flushPending();
        requests.clear();
        for (int sx = (x - distance) >> 5; sx <= (x + distance) >> 5; sx++) {
            for (int sz = (z - distance) >> 5; sz <= (z + distance) >> 5; sz++) {
                collect(sx, sz, 4, distance, camera, cone, finer);
            }
        }
        requests.sort((left, right) -> Integer.compare(left.distance(), right.distance()));
        return requests;
    }

    private void collect(int sx, int sz, int level, int distance, PortalCamera camera, ViewCone cone,
        Predicate<Section> finer) {
        int span = 2 << level;
        int left = sx * span;
        int front = sz * span;
        int dx = Math.max(0, Math.max(left - x, x - (left + span - 1)));
        int dz = Math.max(0, Math.max(front - z, z - (front + span - 1)));
        int squared = dx * dx + dz * dz;
        if (squared > distance * distance) return;
        int minX = left << 4;
        int minZ = front << 4;
        int side = span << 4;
        if (!visible(camera, cone, minX, 0, minZ, side, 256)) return;
        if (level > 2) {
            if (Math.max(dx, dz) > Math.max(radius, span)) {
                // One coarse section spans the full world height and cannot overlap a near column.
                var section = new Section(dimension, level, sx, 0, sz);
                if (finer == null || !finer.test(section)) {
                    requests.add(new Request(section, squared, Coverage.EMPTY));
                    return;
                }
            }
            for (int i = 0; i < 4; i++) {
                collect(sx * 2 + (i & 1), sz * 2 + (i >> 1), level - 1, distance, camera, cone, finer);
            }
            return;
        }
        int tx = sx - minTileX;
        int tz = sz - minTileZ;
        int tile = tx * depth + tz;
        long hidden = tx >= 0 && tx < width && tz >= 0 && tz < depth ? coverage[tile] : 0;
        if (hidden == -1L && missing == null && nearLevels == 0xffff) return;
        for (int y = 0; y < 256; y += side) {
            if (visible(camera, cone, minX, y, minZ, side, y + side)) {
                var mask = layers(tile << 4, y >> 4, hidden);
                if (mask.hidden() != -1L)
                    requests.add(new Request(new Section(dimension, level, sx, y / side, sz), squared, mask));
            }
        }
    }

    private static boolean visible(PortalCamera camera, ViewCone cone, int x, int y, int z, int side, int top) {
        return camera == null
            || camera.intersects(x, y, z, x + side, top, z + side) && cone.mayContain(x, y, z, x + side, top, z + side);
    }

    private Coverage layers(int offset, int first, long hidden) {
        int levels = (nearLevels >>> first) & 255;
        if (hidden == 0 || levels == 0) return Coverage.EMPTY;
        if (missing == null && levels == 255) return hidden == -1L ? Coverage.FULL : new Coverage(hidden);
        return new Coverage(
            layer(offset, first, hidden),
            layer(offset, first + 1, hidden),
            layer(offset, first + 2, hidden),
            layer(offset, first + 3, hidden),
            layer(offset, first + 4, hidden),
            layer(offset, first + 5, hidden),
            layer(offset, first + 6, hidden),
            layer(offset, first + 7, hidden));
    }

    private long layer(int offset, int y, long hidden) {
        if ((nearLevels & (1 << y)) == 0) return 0;
        return missing == null ? hidden : hidden & ~missing[offset + y];
    }
}
