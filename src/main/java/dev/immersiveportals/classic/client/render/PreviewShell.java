package dev.immersiveportals.classic.client.render;

import java.util.ArrayList;
import java.util.List;

import dev.immersiveportals.classic.core.geom.FramelessShape;
import dev.immersiveportals.classic.core.math.Frame3D;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.frameless.DoorSettings;
import dev.immersiveportals.classic.frameless.DoorSite;

public record PreviewShell(List<Tile> shell, List<Tile> floor, List<Edge> rim, List<Edge> marker) {

    private static final double STEP = .25;
    private static final double HALF = STEP / 2;

    public record Tile(Vec3D point, int axis, int sign, int seed, double altitude, double order) {

        public Tile(Vec3D point, Vec3D normal, int seed, double altitude) {
            this(
                point,
                normal.dominantAxis(),
                normal.get(normal.dominantAxis()) < 0 ? -1 : 1,
                seed,
                altitude,
                PortalNoise.cell(seed, 29, 17));
        }
    }

    public record Edge(Vec3D from, Vec3D to) {}

    public static PreviewShell build(DoorSite site, DoorSettings settings, boolean centered) {
        return new Builder(site, settings, centered).mesh();
    }

    private static class Builder {

        private final List<Tile> shell = new ArrayList<>();
        private final List<Tile> floor = new ArrayList<>();
        private final List<Edge> rim = new ArrayList<>();
        private final List<Edge> marker = new ArrayList<>();
        private final DoorSite site;
        private final DoorSettings settings;
        private final Frame3D basis;
        private final FramelessShape shape;
        private final double cy;
        private final int width;
        private final int depth;
        private final int lower;
        private final int upper;
        private final int[] spans;

        private Builder(DoorSite site, DoorSettings settings, boolean centered) {
            this.site = site;
            this.settings = settings;
            shape = site.shape(settings, centered, false);
            var frame = site.frame(settings, centered);
            basis = frame.movedTo(Vec3D.ZERO);
            cy = frame.origin()
                .sub(site.base())
                .dot(frame.axisV());
            width = (int) Math.ceil(shape.radiusU() * 4);
            depth = site.mounted() ? 1 : (int) Math.ceil(shape.radiusN() * 4);
            lower = site.horizontal() ? -(int) Math.ceil(shape.radiusV() * 4) : 0;
            upper = (int) Math.ceil((cy + shape.radiusV()) * 4);
            spans = new int[(upper - lower) * depth * 2];
        }

        private int index(int x, int y, int z) {
            return row(y, z) * (width * 2) + x + width;
        }

        private int row(int y, int z) {
            return (z + depth) * (upper - lower) + y - lower;
        }

        private int span(int y, int z) {
            return y >= lower && y < upper && z >= -depth && z < depth ? spans[row(y, z)] : 0;
        }

        private boolean present(int x, int y, int z) {
            int half = span(y, z);
            return x >= -half && x < half;
        }

        /*
         * Preserve the strict center test at both ends of a symmetric row.
         */
        private void measure(int back) {
            double[] distances = new double[width];
            for (int x = 0; x < width; x++) {
                double u = (x * STEP + HALF) / shape.radiusU();
                distances[x] = u * u;
            }
            for (int y = lower; y < upper; y++) {
                double v = (y * STEP + HALF - cy) / shape.radiusV();
                double radius = shape.radiusN() * shape.depthFactor(v);
                for (int z = back; z < depth; z++) {
                    double d = site.mounted() ? 0 : (z * STEP + HALF) / radius;
                    double limit = .81 - v * v - d * d;
                    if (limit <= 0) continue;
                    int count = 0;
                    while (count < width && distances[count] < limit) count++;
                    spans[row(y, z)] = count;
                }
            }
        }

        private PreviewShell mesh() {
            int back = site.mounted() ? 0 : -depth;
            measure(back);
            for (int z = back; z < depth; z++) {
                for (int y = lower; y < upper; y++) {
                    int half = span(y, z);
                    if (half == 0) continue;
                    if (site.mounted() || y == 0) {
                        for (int x = -half; x < half; x++) base(x, y, z);
                    }
                    if (site.mounted()) continue;
                    int inside = Math.min(half - 1, span(y + 1, z));
                    if (y > 0) inside = Math.min(inside, span(y - 1, z));
                    inside = Math.min(inside, Math.min(span(y, z - 1), span(y, z + 1)));
                    for (int x = -half; x < -inside; x++) hull(x, y, z);
                    for (int x = inside; x < half; x++) hull(x, y, z);
                }
            }
            mark();
            return new PreviewShell(List.copyOf(shell), List.copyOf(floor), List.copyOf(rim), List.copyOf(marker));
        }

        private void hull(int x, int y, int z) {
            int key = index(x, y, z);
            var c = basis.toWorld(x * STEP + HALF, y * STEP + HALF, z * STEP + HALF);
            double altitude = (y + .5) / upper;
            for (int sign = -1; sign <= 1; sign += 2) {
                if (!present(x + sign, y, z)) face(
                    c,
                    basis.axisU()
                        .mul(sign),
                    key,
                    altitude);
                if ((y > 0 || sign > 0) && !present(x, y + sign, z)) face(
                    c,
                    basis.axisV()
                        .mul(sign),
                    key,
                    altitude);
                if (!present(x, y, z + sign)) face(
                    c,
                    basis.normal()
                        .mul(sign),
                    key,
                    altitude);
            }
        }

        private void face(Vec3D point, Vec3D normal, int key, double altitude) {
            shell.add(new Tile(point.addScaled(normal, HALF), normal, key, altitude));
        }

        private void base(int x, int y, int z) {
            boolean patch = site.mounted();
            var along = patch ? basis.axisV() : basis.normal();
            var normal = patch ? basis.normal() : basis.axisV();
            var center = basis.axisU()
                .mul(x * STEP + HALF)
                .addScaled(along, (patch ? y : z) * STEP + HALF);
            floor.add(
                new Tile(
                    center.addScaled(normal, .018),
                    normal,
                    index(x, y, z),
                    (double) (y - lower) / (upper - lower)));
            var line = center.addScaled(normal, .022);
            for (int sign = -1; sign <= 1; sign += 2) {
                if (!present(x + sign, y, z)) edge(rim, line.addScaled(basis.axisU(), sign * HALF), along, HALF);
                if (patch ? !present(x, y + sign, z) : !present(x, y, z + sign))
                    edge(rim, line.addScaled(along, sign * HALF), basis.axisU(), HALF);
            }
        }

        private void mark() {
            var a = basis.axisU();
            double w = settings.width() * .5;
            if (site.mounted()) {
                var b = basis.axisV();
                double h = settings.height() * .5;
                var center = basis.toWorld(0, site.horizontal() ? 0 : h, .030);
                for (int sign = -1; sign <= 1; sign += 2) {
                    edge(marker, center.addScaled(a, sign * w), b, h);
                    edge(marker, center.addScaled(b, sign * h), a, w);
                }
            } else {
                var center = basis.axisV()
                    .mul(.030);
                edge(marker, center, a, w);
                edge(marker, center.addScaled(a, -w), basis.normal(), .32);
                edge(marker, center.addScaled(a, w), basis.normal(), .32);
            }
        }

        private static void edge(List<Edge> lines, Vec3D center, Vec3D axis, double half) {
            lines.add(new Edge(center.addScaled(axis, -half), center.addScaled(axis, half)));
        }
    }
}
