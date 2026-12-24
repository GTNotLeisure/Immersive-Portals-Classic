// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.core.frame;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

public class PlacementSearch {

    public enum Status {
        RUNNING,
        NEEDS_CHUNKS,
        DONE
    }

    public record Rules(int radius, int stride, int verticalWindow, int minY, int maxY, boolean requireGround,
        double verticalWeight, double goodEnough) {

        public Rules {
            if (radius < 0 || stride < 1 || verticalWindow < 0 || maxY <= minY || goodEnough < 0) {
                throw new IllegalArgumentException("invalid placement rules");
            }
        }

        public static Rules defaults(int minY, int maxY) {
            return new Rules(96, 2, 40, minY, maxY, true, 2.0, 24.0);
        }
    }

    private final List<FrameTemplate> templates;
    private final int centerX;
    private final int centerY;
    private final int centerZ;
    private final Rules rules;
    private final int maxRing;

    private int ring;
    private int ringIndex;
    private List<Integer> columnCandidates;
    private int candidateIndex;
    private int templateIndex;

    private Placement best;
    private Status status = Status.RUNNING;
    private final Set<Long> pendingChunks = new HashSet<>();
    private long probes;

    public PlacementSearch(List<FrameTemplate> templates, int centerX, int centerY, int centerZ, Rules rules) {
        if (templates.isEmpty()) {
            throw new IllegalArgumentException("no templates");
        }
        this.templates = List.copyOf(templates);
        this.rules = rules;
        this.centerX = centerX;
        this.centerY = Math.max(rules.minY() + 1, Math.min(rules.maxY() - 2, centerY));
        this.centerZ = centerZ;
        this.maxRing = rules.radius() / rules.stride();
    }

    public Status status() {
        return status;
    }

    public Set<Long> pendingChunks() {
        return Set.copyOf(pendingChunks);
    }

    public long probesUsed() {
        return probes;
    }

    public static long chunkKey(int chunkX, int chunkZ) {
        return ((long) chunkX << 32) | (chunkZ & 0xFFFFFFFFL);
    }

    public Optional<Placement> result() {
        if (best != null) {
            return Optional.of(best);
        }
        if (status == Status.DONE) {
            return Optional.of(placementAt(templates.get(0), centerX, centerY, centerZ, true, Double.MAX_VALUE));
        }
        return Optional.empty();
    }

    public Optional<Placement> runToCompletion(BlockLookup probe) {
        while (step(probe, Integer.MAX_VALUE) == Status.RUNNING) {}
        if (status == Status.NEEDS_CHUNKS) {
            throw new IllegalStateException("probe answered UNKNOWN for " + pendingChunks.size() + " chunks");
        }
        return result();
    }

    public Status step(BlockLookup probe, int budget) {
        if (status == Status.DONE) {
            return status;
        }
        pendingChunks.clear();
        CountingProbe counting = new CountingProbe(probe);
        try {
            while (counting.count < budget) {
                boolean ringStart = ringIndex == 0 && columnCandidates == null;
                if (ring > maxRing || (best != null && ring * (double) rules.stride() > best.score())
                    || (best != null && ringStart && ring > 0 && best.score() <= rules.goodEnough())) {
                    status = Status.DONE;
                    return status;
                }
                int[] off = ringOffset(ring, ringIndex);
                int x = centerX + off[0] * rules.stride();
                int z = centerZ + off[1] * rules.stride();

                if (columnCandidates == null) {
                    List<Integer> found = scanColumn(counting, x, z);
                    if (found == null) {
                        return pause(counting);
                    }
                    columnCandidates = found;
                    candidateIndex = 0;
                    templateIndex = 0;
                }
                if (candidateIndex >= columnCandidates.size()) {
                    nextColumn();
                    continue;
                }
                int y = columnCandidates.get(candidateIndex);
                FrameTemplate t = templates.get(templateIndex);
                Placement candidate = placementAt(t, x, y, z, false, 0);
                Evaluation e = evaluate(counting, candidate);
                if (e == Evaluation.UNKNOWN) {
                    return pause(counting);
                }
                if (e == Evaluation.FITS) {
                    double horizontal = Math.sqrt((double) off[0] * off[0] + (double) off[1] * off[1]) * rules.stride();
                    double score = horizontal + Math.abs(y - centerY) * rules.verticalWeight();
                    if (best == null || score < best.score()) {
                        best = placementAt(t, x, y, z, false, score);
                    }
                    nextColumn();
                    continue;
                }
                templateIndex++;
                if (templateIndex >= templates.size()) {
                    templateIndex = 0;
                    candidateIndex++;
                }
            }
            status = Status.RUNNING;
            return status;
        } finally {
            probes += counting.count;
        }
    }

    private Status pause(CountingProbe counting) {
        pendingChunks.addAll(counting.unknownChunks);
        status = Status.NEEDS_CHUNKS;
        return status;
    }

    private void nextColumn() {
        columnCandidates = null;
        ringIndex++;
        int ringSize = ring == 0 ? 1 : ring * 8;
        if (ringIndex >= ringSize) {
            ringIndex = 0;
            ring++;
        }
    }

    private List<Integer> scanColumn(BlockLookup probe, int x, int z) {
        int lo = Math.max(rules.minY() + 1, centerY - rules.verticalWindow());
        int hi = Math.min(rules.maxY() - 2, centerY + rules.verticalWindow());
        if (hi < lo) {
            return List.of();
        }
        BlockKind[] column = new BlockKind[hi - lo + 3];
        for (int y = lo - 1; y <= hi + 1; y++) {
            BlockKind c = probe.classify(x, y, z);
            if (c == BlockKind.UNKNOWN) {
                return null;
            }
            column[y - (lo - 1)] = c;
        }
        List<Integer> spots = new ArrayList<>();
        for (int y = lo; y <= hi; y++) {
            BlockKind below = column[y - lo];
            BlockKind at = column[y - lo + 1];
            BlockKind above = column[y - lo + 2];
            if (below != BlockKind.OPEN && at == BlockKind.OPEN && above == BlockKind.OPEN) {
                spots.add(y);
            }
        }
        spots.sort((p, q) -> Integer.compare(Math.abs(p - centerY), Math.abs(q - centerY)));
        return spots;
    }

    public static int[] ringOffset(int r, int index) {
        if (r == 0) {
            return new int[] { 0, 0 };
        }
        int side = 2 * r;
        int seg = index / side;
        int pos = index % side;
        return switch (seg) {
            case 0 -> new int[] { -r + pos, -r };
            case 1 -> new int[] { r, -r + pos };
            case 2 -> new int[] { r - pos, r };
            default -> new int[] { -r, r - pos };
        };
    }

    private static Placement placementAt(FrameTemplate t, int x, int y, int z, boolean forced, double score) {
        PlaneAxis ax = t.axis();
        if (ax.isVertical()) {
            int a = ax.a(x, y, z);
            int c = ax.c(x, y, z);
            return new Placement(t, a - t.width() / 2, y - t.bottomRow(), c, forced, score);
        }
        return new Placement(t, x - t.width() / 2, z - t.height() / 2, y - 1, forced, score);
    }

    private enum Evaluation {
        FITS,
        BLOCKED,
        UNKNOWN
    }

    private Evaluation evaluate(BlockLookup probe, Placement p) {
        for (int[] cell : p.interiorCells()) {
            BlockKind c = probe.classify(cell[0], cell[1], cell[2]);
            if (c == BlockKind.UNKNOWN) {
                return Evaluation.UNKNOWN;
            }
            if (c != BlockKind.OPEN) {
                return Evaluation.BLOCKED;
            }
        }
        for (int[] cell : p.frameCells()) {
            if (cell[1] < rules.minY() || cell[1] >= rules.maxY()) {
                return Evaluation.BLOCKED;
            }
            if (probe.classify(cell[0], cell[1], cell[2]) == BlockKind.UNKNOWN) {
                return Evaluation.UNKNOWN;
            }
        }
        for (int[] cell : p.clearanceCells()) {
            BlockKind c = probe.classify(cell[0], cell[1], cell[2]);
            if (c == BlockKind.UNKNOWN) {
                return Evaluation.UNKNOWN;
            }
            if (c != BlockKind.OPEN) {
                return Evaluation.BLOCKED;
            }
        }
        if (rules.requireGround() && p.template()
            .axis()
            .isVertical()) {
            PlaneAxis ax = p.template()
                .axis();
            int row = p.template()
                .bottomRow();
            int[] state = { 0 };
            p.template()
                .forEachInteriorCell((a, b) -> {
                    if (b != row || state[0] != 0) {
                        return;
                    }
                    for (int side = -1; side <= 1; side += 2) {
                        int wa = p.minA() + a, wb = p.minB() + b - 1, wc = p.plane() + side;
                        BlockKind g = probe
                            .classify(ax.worldX(wa, wb, wc), ax.worldY(wa, wb, wc), ax.worldZ(wa, wb, wc));
                        if (g == BlockKind.UNKNOWN) {
                            state[0] = 2;
                            return;
                        }
                        if (g == BlockKind.OPEN) {
                            state[0] = 1;
                        }
                    }
                });
            if (state[0] == 2) {
                return Evaluation.UNKNOWN;
            }
            if (state[0] == 1) {
                return Evaluation.BLOCKED;
            }
        }
        return Evaluation.FITS;
    }

    private static class CountingProbe implements BlockLookup {

        private final BlockLookup inner;
        private final Set<Long> unknownChunks = new HashSet<>();
        private int count;

        private CountingProbe(BlockLookup inner) {
            this.inner = inner;
        }

        @Override
        public BlockKind classify(int x, int y, int z) {
            count++;
            BlockKind c = inner.classify(x, y, z);
            if (c == BlockKind.UNKNOWN) {
                unknownChunks.add(chunkKey(x >> 4, z >> 4));
            }
            return c;
        }
    }
}
