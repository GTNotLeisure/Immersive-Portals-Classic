// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.core.frame;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import dev.immersiveportals.classic.core.geom.CellMask2D;

public class FrameScanner {

    private static final int[][] SIDES = { { 1, 0 }, { -1, 0 }, { 0, 1 }, { 0, -1 } };
    private static final int[][] DIAGONALS = { { 1, 1 }, { 1, -1 }, { -1, 1 }, { -1, -1 } };

    private FrameScanner() {}

    public static Optional<FrameScan> scanAny(BlockLookup probe, int x, int y, int z, List<PlaneAxis> axes,
        ScanLimits limits) {
        for (PlaneAxis axis : axes) {
            Optional<FrameScan> r = scan(probe, x, y, z, axis, limits);
            if (r.isPresent()) {
                return r;
            }
        }
        return Optional.empty();
    }

    public static Optional<FrameScan> scan(BlockLookup probe, int x, int y, int z, PlaneAxis axis, ScanLimits limits) {
        int c = axis.c(x, y, z);
        int startA = axis.a(x, y, z);
        int startB = axis.b(x, y, z);
        if (probe.classify(x, y, z) != BlockKind.OPEN) {
            return Optional.empty();
        }
        Set<Long> region = new HashSet<>();
        ArrayDeque<Long> queue = new ArrayDeque<>();
        long start = pack(startA, startB);
        region.add(start);
        queue.add(start);
        int minA = startA, maxA = startA, minB = startB, maxB = startB;

        while (!queue.isEmpty()) {
            long cell = queue.poll();
            int a = unpackA(cell);
            int b = unpackB(cell);
            for (int[] d : SIDES) {
                int na = a + d[0];
                int nb = b + d[1];
                long key = pack(na, nb);
                if (region.contains(key)) {
                    continue;
                }
                BlockKind cls = probe.classify(axis.worldX(na, nb, c), axis.worldY(na, nb, c), axis.worldZ(na, nb, c));
                switch (cls) {
                    case FRAME -> {}
                    case OPEN -> {
                        region.add(key);
                        if (region.size() > limits.maxCells()) {
                            return Optional.empty();
                        }
                        minA = Math.min(minA, na);
                        maxA = Math.max(maxA, na);
                        minB = Math.min(minB, nb);
                        maxB = Math.max(maxB, nb);
                        if (maxA - minA + 1 > limits.maxWidth() || maxB - minB + 1 > limits.maxHeight()) {
                            return Optional.empty();
                        }
                        queue.add(key);
                    }
                    case SOLID, UNKNOWN -> {
                        return Optional.empty();
                    }
                }
            }
        }

        int width = maxA - minA + 1;
        int height = maxB - minB + 1;
        if (width < limits.minWidth() || height < limits.minHeight()) {
            return Optional.empty();
        }
        if (limits.requireRectangle() && region.size() != width * height) {
            return Optional.empty();
        }
        CellMask2D mask = new CellMask2D(width, height);
        for (long cell : region) {
            mask.set(unpackA(cell) - minA, unpackB(cell) - minB, true);
        }
        if (limits.requireCorners()) {
            for (long cell : region) {
                int a = unpackA(cell);
                int b = unpackB(cell);
                for (int[] d : DIAGONALS) {
                    int na = a + d[0];
                    int nb = b + d[1];
                    if (region.contains(pack(na, nb))) {
                        continue;
                    }
                    BlockKind cls = probe
                        .classify(axis.worldX(na, nb, c), axis.worldY(na, nb, c), axis.worldZ(na, nb, c));
                    if (cls != BlockKind.FRAME) {
                        return Optional.empty();
                    }
                }
            }
        }
        return Optional.of(new FrameScan(axis, minA, minB, c, mask));
    }

    public static long pack(int a, int b) {
        return ((long) a << 32) | (b & 0xFFFFFFFFL);
    }

    public static int unpackA(long key) {
        return (int) (key >> 32);
    }

    public static int unpackB(long key) {
        return (int) key;
    }
}
