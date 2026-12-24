package dev.immersiveportals.classic.core.geom;

import java.awt.geom.Area;
import java.awt.geom.Path2D;
import java.awt.geom.PathIterator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.TreeSet;

public class PenShape implements Shape2D {

    public static final String KIND = "pen";
    private static final Rect2D UNIT = new Rect2D(0, 0, 1, 1);
    private static final int MAX_BOUNDARY = 2048;
    private static final int MAX_TRIANGLES = 4096;

    private final PenPath path;
    private final Rect2D domain;
    private final Mesh mesh;
    private final Rect2D bounds;
    private final List<List<Vec2D>> contours;
    private final double[] triangles;
    private final double originU, originV, scaleU, scaleV;

    public PenShape(PenPath path, Rect2D domain) {
        this(path, domain, fill(path), false, false);
    }

    private PenShape(PenPath path, Rect2D domain, Mesh mesh, boolean flipU, boolean flipV) {
        this.path = path;
        this.domain = domain;
        this.mesh = mesh;
        double area = mesh.area() * domain.area();
        if (!(area > 0 && Double.isFinite(area))) throw new IllegalArgumentException("Invalid pen domain");
        originU = flipU ? domain.maxU() : domain.minU();
        originV = flipV ? domain.maxV() : domain.minV();
        scaleU = flipU ? -domain.width() : domain.width();
        scaleV = flipV ? -domain.height() : domain.height();
        bounds = mesh.bounds()
            .scaled(scaleU, scaleV)
            .translated(originU, originV);
        boolean reverse = flipU != flipV;
        var loops = new ArrayList<List<Vec2D>>(
            mesh.contours()
                .size());
        for (var contour : mesh.contours()) {
            var points = new ArrayList<Vec2D>(contour.size());
            for (var point : contour) points.add(new Vec2D(u(point.u()), v(point.v())));
            if (reverse) Collections.reverse(points);
            loops.add(List.copyOf(points));
        }
        contours = List.copyOf(loops);
        triangles = new double[mesh.count() * 6];
        int i = 0;
        for (var span : mesh.spans()) {
            double y0 = v(span.bottom()), y1 = v(span.top());
            if (span.right0() > span.left0())
                i = triangle(i, u(span.left0()), u(span.right0()), y0, u(span.right1()), y1, reverse);
            if (span.right1() > span.left1())
                i = triangle(i, u(span.right1()), u(span.left1()), y1, u(span.left0()), y0, reverse);
        }
    }

    private double u(double value) {
        return originU + scaleU * value;
    }

    private double v(double value) {
        return originV + scaleV * value;
    }

    private int triangle(int i, double a, double b, double base, double tip, double height, boolean reverse) {
        triangles[i++] = reverse ? b : a;
        triangles[i++] = base;
        triangles[i++] = reverse ? a : b;
        triangles[i++] = base;
        triangles[i++] = tip;
        triangles[i++] = height;
        return i;
    }

    private record Edge(Vec2D low, Vec2D high) {

        private double at(double y) {
            if (y == low.v()) return low.u();
            if (y == high.v()) return high.u();
            return low.u() + (high.u() - low.u()) * ((y - low.v()) / (high.v() - low.v()));
        }
    }

    private record Span(double bottom, double top, double left0, double right0, double left1, double right1) {

        private double left(double y) {
            return left0 + (left1 - left0) * ((y - bottom) / (top - bottom));
        }

        private double right(double y) {
            return right0 + (right1 - right0) * ((y - bottom) / (top - bottom));
        }
    }

    private record Mesh(List<List<Vec2D>> contours, Rect2D bounds, Span[] spans, int count, double area) {

        private int first(double y) {
            int low = 0, high = spans.length;
            while (low < high) {
                int mid = (low + high) >>> 1;
                if (spans[mid].top() <= y) low = mid + 1;
                else high = mid;
            }
            return low;
        }
    }

    private static List<List<Vec2D>> boundary(Area filled) {
        var loops = new ArrayList<List<Vec2D>>();
        var loop = new ArrayList<Vec2D>();
        var point = new double[6];
        int vertices = 0;
        for (var it = filled.getPathIterator(null); !it.isDone(); it.next()) {
            if (it.currentSegment(point) == PathIterator.SEG_CLOSE) {
                int last = loop.size() - 1;
                if (last > 0 && loop.get(last)
                    .equals(loop.get(0))) loop.remove(last);
                if (loop.size() >= 3) loops.add(List.copyOf(loop));
                loop.clear();
                continue;
            }
            var next = new Vec2D(point[0], point[1]);
            if (!loop.isEmpty() && loop.get(loop.size() - 1)
                .equals(next)) continue;
            if (++vertices > MAX_BOUNDARY) throw new IllegalArgumentException("Pen outline too complex");
            loop.add(next);
        }
        return List.copyOf(loops);
    }

    private static Mesh fill(PenPath path) {
        var outline = new Path2D.Double(path.evenOdd() ? Path2D.WIND_EVEN_ODD : Path2D.WIND_NON_ZERO);
        for (var loop : path.flatten(UNIT)) {
            if (loop.size() < 3) continue;
            outline.moveTo(
                loop.get(0)
                    .u(),
                loop.get(0)
                    .v());
            for (int i = 1; i < loop.size(); i++) outline.lineTo(
                loop.get(i)
                    .u(),
                loop.get(i)
                    .v());
            outline.closePath();
        }
        var filled = new Area(outline);
        var contours = boundary(filled);
        var levels = new TreeSet<Double>();
        var edges = new ArrayList<Edge>();
        for (var loop : contours) {
            var a = loop.get(loop.size() - 1);
            for (var b : loop) {
                levels.add(b.v());
                if (a.v() != b.v()) edges.add(a.v() < b.v() ? new Edge(a, b) : new Edge(b, a));
                a = b;
            }
        }
        if (edges.isEmpty()) throw new IllegalArgumentException("Empty pen shape");
        edges.sort(
            Comparator.comparingDouble(
                edge -> edge.low()
                    .v()));
        var active = new ArrayList<Edge>();
        var spans = new ArrayList<Span>();
        double area = 0;
        int index = 0, count = 0;
        /*
         * Area splits intersections first, so paired edges cannot change order within a horizontal band.
         */
        double bottom = levels.first();
        for (double top : levels) {
            if (top <= bottom) continue;
            active.removeIf(
                edge -> edge.high()
                    .v() < top);
            while (index < edges.size() && edges.get(index)
                .low()
                .v() < top) active.add(edges.get(index++));
            double low = bottom;
            active.sort(Comparator.comparingDouble(edge -> edge.at(low) + edge.at(top)));
            if ((active.size() & 1) != 0) throw new IllegalArgumentException("Open pen boundary");
            for (int i = 0; i < active.size(); i += 2) {
                var left = active.get(i);
                var right = active.get(i + 1);
                double l0 = left.at(bottom), r0 = Math.max(l0, right.at(bottom));
                double l1 = left.at(top), r1 = Math.max(l1, right.at(top));
                if (l0 == r0 && l1 == r1) continue;
                count += l0 == r0 || l1 == r1 ? 1 : 2;
                if (count > MAX_TRIANGLES) throw new IllegalArgumentException("Pen mesh too complex");
                spans.add(new Span(bottom, top, l0, r0, l1, r1));
                area += ((r0 - l0) + (r1 - l1)) * (top - bottom) * .5;
            }
            bottom = top;
        }
        var box = filled.getBounds2D();
        var bounds = new Rect2D(box.getMinX(), box.getMinY(), box.getMaxX(), box.getMaxY());
        return new Mesh(contours, bounds, spans.toArray(Span[]::new), count, area);
    }

    public PenPath path() {
        return path;
    }

    public Rect2D domain() {
        return domain;
    }

    public List<List<Vec2D>> contours() {
        return contours;
    }

    @Override
    public String kind() {
        return KIND;
    }

    @Override
    public boolean contains(double u, double v) {
        if (!bounds.contains(u, v)) return false;
        double x = (u - originU) / scaleU, y = (v - originV) / scaleV;
        var spans = mesh.spans();
        for (int i = mesh.first(y); i < spans.length && spans[i].bottom() <= y; i++) {
            var span = spans[i];
            if (x < span.left(y)) return false;
            if (x < span.right(y)) return true;
        }
        return false;
    }

    @Override
    public boolean overlaps(Rect2D rect) {
        if (!bounds.overlaps(rect)) return false;
        double x0 = (rect.minU() - originU) / scaleU, x1 = (rect.maxU() - originU) / scaleU;
        double y0 = (rect.minV() - originV) / scaleV, y1 = (rect.maxV() - originV) / scaleV;
        double left = Math.min(x0, x1), right = Math.max(x0, x1);
        double bottom = Math.min(y0, y1), top = Math.max(y0, y1);
        var spans = mesh.spans();
        for (int i = mesh.first(bottom); i < spans.length && spans[i].bottom() < top; i++) {
            var span = spans[i];
            double a = Math.max(bottom, span.bottom()), b = Math.min(top, span.top());
            if (Math.min(span.left(a), span.left(b)) < right && Math.max(span.right(a), span.right(b)) > left)
                return true;
        }
        return false;
    }

    @Override
    public Rect2D bounds() {
        return bounds;
    }

    @Override
    public double area() {
        return mesh.area() * domain.area();
    }

    @Override
    public int triangleCount() {
        return mesh.count();
    }

    @Override
    public double[] triangles() {
        return triangles.clone();
    }

    @Override
    public PenShape scaled(double su, double sv) {
        if (su == 1 && sv == 1) return this;
        return new PenShape(
            path.mirrored(su < 0, sv < 0),
            domain.scaled(su, sv),
            mesh,
            scaleU * su < 0,
            scaleV * sv < 0);
    }

    @Override
    public PenShape translated(double du, double dv) {
        if (du == 0 && dv == 0) return this;
        return new PenShape(path, domain.translated(du, dv), mesh, scaleU < 0, scaleV < 0);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof PenShape pen && path.equals(pen.path) && domain.equals(pen.domain);
    }

    @Override
    public int hashCode() {
        return 31 * path.hashCode() + domain.hashCode();
    }
}
