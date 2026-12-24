package dev.immersiveportals.classic.core.geom;

import java.awt.geom.CubicCurve2D;
import java.awt.geom.FlatteningPathIterator;
import java.awt.geom.PathIterator;
import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

public record PenPath(List<Knot> knots, boolean evenOdd) {

    public static final int GRID = 32;
    public static final int MAX_KNOTS = 32;
    public static final int MAX_BYTES = 2 + MAX_KNOTS * (6 * Double.BYTES + 1);
    private static final int DEPTH = 5;
    public static final int MAX_VERTICES = MAX_KNOTS << DEPTH;

    public record Knot(double u, double v, double inU, double inV, double outU, double outV, boolean move,
        boolean smooth) {

        public Knot {
            if (!(u >= 0 && u <= GRID
                && v >= 0
                && v <= GRID
                && validHandle(inU)
                && validHandle(inV)
                && validHandle(outU)
                && validHandle(outV))) throw new IllegalArgumentException("Invalid pen coordinates");
        }

        private static boolean validHandle(double coordinate) {
            return coordinate >= -2 * GRID && coordinate <= 3 * GRID;
        }

        public static Knot corner(double u, double v, boolean move) {
            return new Knot(u, v, u, v, u, v, move, false);
        }

        private Knot mirrored(boolean x, boolean y) {
            return new Knot(
                x ? GRID - u : u,
                y ? GRID - v : v,
                x ? GRID - inU : inU,
                y ? GRID - inV : inV,
                x ? GRID - outU : outU,
                y ? GRID - outV : outV,
                move,
                smooth);
        }
    }

    public PenPath {
        if (knots.size() < 2 || knots.size() > MAX_KNOTS
            || !knots.getFirst()
                .move())
            throw new IllegalArgumentException("Invalid path start or anchor count");
        knots = List.copyOf(knots);
        int start = 0;
        for (int i = 1; i <= knots.size(); i++) {
            if (i < knots.size() && !knots.get(i)
                .move()) continue;
            if (i - start < 2) throw new IllegalArgumentException("Incomplete contour");
            start = i;
        }
    }

    public PenPath mirrored(boolean u, boolean v) {
        if (!u && !v) return this;
        return new PenPath(
            knots.stream()
                .map(k -> k.mirrored(u, v))
                .toList(),
            evenOdd);
    }

    public static Vec2D at(Knot a, Knot b, double t) {
        double s = 1 - t, aa = s * s * s, ab = 3 * s * s * t, ba = 3 * s * t * t, bb = t * t * t;
        return new Vec2D(
            aa * a.u + ab * a.outU + ba * b.inU + bb * b.u,
            aa * a.v + ab * a.outV + ba * b.inV + bb * b.v);
    }

    public List<List<Vec2D>> flatten(Rect2D domain) {
        var result = new ArrayList<List<Vec2D>>();
        var curve = new CubicCurve2D.Double();
        var xy = new double[6];
        int first = 0;
        while (first < knots.size()) {
            int end = first + 1;
            while (end < knots.size() && !knots.get(end).move) end++;
            var loop = new ArrayList<Vec2D>();
            for (int i = first; i < end; i++) {
                var a = knots.get(i);
                var b = knots.get(i + 1 == end ? first : i + 1);
                loop.add(map(domain, a.u, a.v));
                if (a.u == a.outU && a.v == a.outV && b.u == b.inU && b.v == b.inV) continue;
                curve.setCurve(a.u, a.v, a.outU, a.outV, b.inU, b.inV, b.u, b.v);
                var samples = new FlatteningPathIterator(curve.getPathIterator(null), 1.0 / GRID, DEPTH);
                samples.next();
                while (!samples.isDone()) {
                    int type = samples.currentSegment(xy);
                    samples.next();
                    if (!samples.isDone() && type == PathIterator.SEG_LINETO) loop.add(map(domain, xy[0], xy[1]));
                }
            }
            result.add(List.copyOf(loop));
            first = end;
        }
        return List.copyOf(result);
    }

    private static Vec2D map(Rect2D domain, double u, double v) {
        return new Vec2D(domain.minU() + domain.width() * (u / GRID), domain.minV() + domain.height() * (v / GRID));
    }

    public void write(DataOutput out) throws IOException {
        out.writeByte(knots.size());
        out.writeBoolean(evenOdd);
        for (var k : knots) {
            out.writeByte((k.move ? 1 : 0) | (k.smooth ? 2 : 0));
            out.writeDouble(k.u);
            out.writeDouble(k.v);
            out.writeDouble(k.inU);
            out.writeDouble(k.inV);
            out.writeDouble(k.outU);
            out.writeDouble(k.outV);
        }
    }

    public static PenPath read(DataInput in) throws IOException {
        int count = in.readUnsignedByte(), fill = in.readUnsignedByte();
        if (count < 2 || count > MAX_KNOTS || fill > 1) throw new IllegalArgumentException("Invalid pen header");
        var knots = new ArrayList<Knot>(count);
        for (int i = 0; i < count; i++) {
            int flags = in.readUnsignedByte();
            if (flags > 3) throw new IllegalArgumentException("Invalid pen anchor flags");
            knots.add(
                new Knot(
                    in.readDouble(),
                    in.readDouble(),
                    in.readDouble(),
                    in.readDouble(),
                    in.readDouble(),
                    in.readDouble(),
                    (flags & 1) != 0,
                    (flags & 2) != 0));
        }
        return new PenPath(knots, fill == 1);
    }
}
