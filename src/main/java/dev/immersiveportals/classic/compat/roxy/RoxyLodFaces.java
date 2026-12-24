package dev.immersiveportals.classic.compat.roxy;

import java.util.Arrays;

import dev.immersiveportals.classic.compat.roxy.RoxyLodSource.State;

public class RoxyLodFaces {

    private static final int[] STEP = { -1024, 1024, -32, 32, -1, 1 };
    private static final long MATERIAL = -1L << 27;
    private static final long[] EMPTY = new long[0];
    private static final int RETAINED_FACES = 8192;
    private static final ThreadLocal<RoxyLodFaces> SCRATCH = ThreadLocal.withInitial(RoxyLodFaces::new);

    private final long[] plane = new long[1024];
    private long[] output = new long[256];
    private int size;

    private RoxyLodFaces() {}

    public static long[] build(long[] cells, int level, boolean sky, State[] blocks) {
        if (cells.length != 32768 || level < 0 || level > 4) throw new IllegalArgumentException("Invalid Voxy LOD");
        var result = SCRATCH.get();
        try {
            result.collect(cells, level, sky, blocks);
            return result.size == 0 ? EMPTY : Arrays.copyOf(result.output, result.size);
        } catch (RuntimeException | Error failure) {
            // A partial layer cannot be reused by the next tile after a failed read.
            SCRATCH.remove();
            throw failure;
        } finally {
            result.size = 0;
            if (result.output.length > RETAINED_FACES) SCRATCH.remove();
        }
    }

    private void collect(long[] cells, int level, boolean sky, State[] blocks) {
        int rows = Math.min(32, 256 >> level);
        for (int face = 0; face < 6; face++) {
            int depth = face < 2 ? rows : 32;
            int height = face < 2 ? 32 : rows;
            for (int layer = 0; layer < depth; layer++) {
                boolean edge = (face & 1) == 0 ? layer == 0 : layer == depth - 1;
                // A section edge has no neighboring light sample. Never assume sky light in a roofed dimension.
                long outside = sky && face != 0 ? 15L << 56 : 0;
                boolean visible = false;
                for (int v = 0; v < height; v++) {
                    int origin = index(face, layer, 0, v);
                    int stride = face < 4 ? 1 : 32;
                    for (int u = 0; u < 32; u++) {
                        int index = origin + u * stride;
                        long cell = cells[index];
                        int id = block(cell);
                        if (id == 0 || id >= blocks.length) continue;
                        long adjacent = edge ? outside : cells[index + STEP[face]];
                        int other = block(adjacent);
                        if (id == other || other >= blocks.length || other != 0 && blocks[other].opacity() >= 15)
                            continue;
                        long light = Math.max(cell >>> 60, adjacent >>> 60) << 60;
                        light |= Math.max((cell >>> 56) & 15, (adjacent >>> 56) & 15) << 56;
                        long material = (cell & MATERIAL & ((1L << 56) - 1)) | light;
                        if (level == 0) {
                            append(material | index | (long) face << 15);
                            continue;
                        }
                        plane[u | v << 5] = material;
                        visible = true;
                    }
                }
                if (visible) merge(face, layer, height, level);
            }
        }
    }

    private static int index(int face, int layer, int u, int v) {
        if (face < 2) return u | v << 5 | layer << 10;
        if (face < 4) return u | layer << 5 | v << 10;
        return layer | u << 5 | v << 10;
    }

    private void append(long face) {
        if (size == output.length) output = Arrays.copyOf(output, size * 2);
        output[size++] = face;
    }

    /*
     * Keep each fine face inside one 16-block section so streamed terrain can replace it independently.
     */
    private void merge(int face, int layer, int rows, int level) {
        int boundary = level <= 2 ? (16 >> level) - 1 : 31;
        for (int v = 0; v < rows; v++) {
            int bottom = level <= 2 ? (v | boundary) + 1 : Math.min(rows, v + 16);
            for (int u = 0; u < 32; u++) {
                int start = u | v << 5;
                long material = plane[start];
                if (material == 0) continue;
                int width = 1;
                int limit = (u | boundary) + 1;
                while (u + width < limit && plane[start + width] == material) width++;
                int height = 1;
                while (v + height < bottom && matches(plane, start + height * 32, width, material)) height++;
                for (int row = start; row < start + height * 32; row += 32) Arrays.fill(plane, row, row + width, 0);
                // Voxy reserves the high 37 bits for block, biome and light. The low 27 encode this rectangle.
                append(
                    material | index(face, layer, u, v)
                        | (long) face << 15
                        | (long) (width - 1) << 18
                        | (long) (height - 1) << 23);
                u += width - 1;
            }
        }
    }

    private static boolean matches(long[] plane, int row, int width, long material) {
        for (int i = 0; i < width; i++) if (plane[row + i] != material) return false;
        return true;
    }

    public static int block(long face) {
        return (int) (face >>> 27) & 0xFFFFF;
    }
}
