package dev.immersiveportals.classic.client.render;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.WeakHashMap;

import dev.immersiveportals.classic.core.geom.CylinderShape;
import dev.immersiveportals.classic.core.geom.PenShape;
import dev.immersiveportals.classic.core.geom.PolygonShape;
import dev.immersiveportals.classic.core.geom.Rect2D;
import dev.immersiveportals.classic.core.geom.RectUnionShape;
import dev.immersiveportals.classic.core.geom.Shape2D;
import dev.immersiveportals.classic.core.portal.PortalSpecCodec;

public class PortalBodyClip {

    // A standalone foreground draw can reuse both halves of the ordinary nested curve uniform.
    public static final int COORDINATES = PortalCurveShader.FLOATS - 16;
    private static final int MAX_CELLS = PortalSpecCodec.MAX_SHAPE_ELEMENTS;
    private static final Map<Shape2D, PortalBodyClip> CONTOURS = new WeakHashMap<>();
    private static final Comparator<Rect2D> LEFT_TO_RIGHT = Comparator.comparingDouble(Rect2D::minU)
        .thenComparingDouble(Rect2D::maxU)
        .thenComparingDouble(Rect2D::minV)
        .thenComparingDouble(Rect2D::maxV);

    public record Part(boolean rectangles, double[] coordinates, Rect2D bounds, double ellipseStep) {

        private Part(boolean rectangles, double[] coordinates) {
            this(rectangles, coordinates, extent(coordinates), 0);
        }

        private static Rect2D extent(double[] xy) {
            double left = xy[0], right = left, bottom = xy[1], top = bottom;
            for (int i = 2; i < xy.length; i += 2) {
                left = Math.min(left, xy[i]);
                right = Math.max(right, xy[i]);
                bottom = Math.min(bottom, xy[i + 1]);
                top = Math.max(top, xy[i + 1]);
            }
            return new Rect2D(left, bottom, right, top);
        }
    }

    private final List<Part> outlines = new ArrayList<>();
    private final List<Part> cells = new ArrayList<>();
    private double[] polygon;

    protected static PortalBodyClip contour(Shape2D shape) {
        return CONTOURS.computeIfAbsent(shape, PortalBodyClip::new);
    }

    protected static void clear() {
        CONTOURS.clear();
    }

    public static boolean needed(Shape2D shape) {
        return !shape.isRectangular() && !(shape instanceof CylinderShape);
    }

    public PortalBodyClip(Shape2D shape) {
        if (shape.isRectangular()) {
            var part = rectangle(shape.bounds());
            outlines.add(part);
            cells.add(part);
            return;
        }
        if (shape instanceof RectUnionShape union) {
            rectangles(union.parts());
            return;
        }
        double[] triangles = shape.triangles();
        for (int i = 0; i + 6 <= triangles.length && cells.size() < MAX_CELLS; i += 6) {
            double area = turn(triangles, i, i + 2, i + 4);
            if (area == 0) continue;
            double[] triangle = Arrays.copyOfRange(triangles, i, i + 6);
            if (area < 0) {
                System.arraycopy(triangles, i + 4, triangle, 2, 2);
                System.arraycopy(triangles, i + 2, triangle, 4, 2);
            }
            cells.add(new Part(false, triangle));
        }
        if (shape instanceof PenShape pen) {
            double[] xy = evenOddLoop(pen);
            if (xy.length <= COORDINATES) outlines.add(new Part(false, xy));
            else polygon = xy;
        } else if (shape instanceof PolygonShape polygon) {
            double[] xy = polygon.coordinates();
            if (xy.length <= COORDINATES) outlines.add(new Part(false, xy));
            else {
                double step = ellipseStep(xy, polygon.bounds());
                if (step > 0) outlines.add(new Part(false, new double[0], polygon.bounds(), step));
                else this.polygon = xy;
            }
        }
        if (outlines.isEmpty()) combineTriangles();
        combineCells();
    }

    private static double[] evenOddLoop(PenShape pen) {
        var contours = pen.contours();
        int size = 4 * (contours.size() - 1);
        for (var contour : contours) size += 2 * contour.size();
        var xy = new double[size];
        int i = 0;
        for (var contour : contours) {
            if (i > 0) {
                xy[i++] = xy[0];
                xy[i++] = xy[1];
            }
            int start = i;
            for (var point : contour) {
                xy[i++] = point.u();
                xy[i++] = point.v();
            }
            if (start > 0) {
                xy[i++] = xy[start];
                xy[i++] = xy[start + 1];
            }
        }
        return xy;
    }

    public List<Part> parts(boolean shader) {
        return shader ? outlines : cells;
    }

    /**
     * Fit one native draw to the body footprint without cutting outside the aperture.
     */
    protected Part around(Rect2D footprint) {
        if (polygon != null) {
            double[] xy = clip(polygon, 0, footprint.minU(), true);
            xy = clip(xy, 0, footprint.maxU(), false);
            xy = clip(xy, 1, footprint.minV(), true);
            xy = clip(xy, 1, footprint.maxV(), false);
            return xy.length < 6 || xy.length > COORDINATES ? null : new Part(false, xy);
        }
        var xy = new double[COORDINATES];
        int size = 0;
        for (var cell : cells) {
            if (!cell.bounds()
                .overlaps(footprint)) continue;
            if (!cell.rectangles() || size == COORDINATES) return null;
            System.arraycopy(cell.coordinates(), 0, xy, size, 4);
            size += 4;
        }
        return size == 0 ? null : new Part(true, Arrays.copyOf(xy, size));
    }

    private static double[] clip(double[] xy, int axis, double edge, boolean lower) {
        if (xy.length == 0) return xy;
        int count = 0, last = xy.length - 2;
        double[] next = new double[xy.length * 2];
        for (int i = 0; i < xy.length; i += 2) {
            double a = xy[last + axis], b = xy[i + axis];
            boolean before = lower ? a >= edge : a <= edge;
            boolean inside = lower ? b >= edge : b <= edge;
            if (inside != before && a != edge && b != edge) {
                double f = (edge - a) / (b - a);
                int other = 1 - axis;
                next[count + axis] = edge;
                next[count + other] = xy[last + other] + f * (xy[i + other] - xy[last + other]);
                count += 2;
            }
            if (inside) {
                next[count++] = xy[i];
                next[count++] = xy[i + 1];
            }
            last = i;
        }
        return Arrays.copyOf(next, count);
    }

    // The editor and Stargates create regular samples around an ellipse. Verify the actual vertices
    // before using one angular step to reproduce the same chords, including after a reflection.
    private static double ellipseStep(double[] xy, Rect2D bounds) {
        if (xy.length % 8 != 0 || bounds.area() <= 0) return 0;
        double step = 4 * Math.PI / xy.length;
        double u = 2 / bounds.width(), v = 2 / bounds.height();
        double cx = bounds.centerU(), cy = bounds.centerV();
        long start = Math.round(Math.atan2((xy[1] - cy) * v, (xy[0] - cx) * u) / step);
        for (int i = 0; i < xy.length; i += 2) {
            double angle = (start + i / 2) * step;
            if (Math.abs((xy[i] - cx) * u - Math.cos(angle)) > 1e-9
                || Math.abs((xy[i + 1] - cy) * v - Math.sin(angle)) > 1e-9) return 0;
        }
        return step;
    }

    private static double turn(double[] xy, int i, int j, int k) {
        return (xy[j] - xy[i]) * (xy[k + 1] - xy[i + 1]) - (xy[j + 1] - xy[i + 1]) * (xy[k] - xy[i]);
    }

    // Four available side planes can also cover a convex pair of ears without replaying the actor.
    private void combineCells() {
        int kept = 0;
        double[] quad = new double[8];
        for (int i = 0; i < cells.size(); i++) {
            var cell = cells.get(i);
            if (i + 1 < cells.size()) {
                System.arraycopy(cell.coordinates(), 0, quad, 0, 6);
                if (attach(
                    quad,
                    6,
                    cells.get(i + 1)
                        .coordinates())
                    && turn(quad, 0, 2, 4) > 0
                    && turn(quad, 2, 4, 6) > 0
                    && turn(quad, 4, 6, 0) > 0
                    && turn(quad, 6, 0, 2) > 0) {
                    cell = new Part(false, quad.clone());
                    i++;
                }
            }
            cells.set(kept++, cell);
        }
        cells.subList(kept, cells.size())
            .clear();
    }

    // Adjacent ears have opposite orientations along their common edge. Replace that edge with
    // the two outside edges. A disconnected ear starts a new contour, preserving holes and gaps.
    private void combineTriangles() {
        double[] loop = new double[COORDINATES];
        int size = 0;
        for (var cell : cells) {
            var triangle = cell.coordinates();
            if (size != 0 && size < loop.length && attach(loop, size, triangle)) {
                size += 2;
                continue;
            }
            if (size != 0) outlines.add(new Part(false, Arrays.copyOf(loop, size)));
            System.arraycopy(triangle, 0, loop, 0, 6);
            size = 6;
        }
        if (size != 0) outlines.add(new Part(false, Arrays.copyOf(loop, size)));
    }

    private static boolean attach(double[] loop, int size, double[] triangle) {
        for (int i = 0; i < size; i += 2) {
            int j = (i + 2) % size;
            for (int a = 0; a < 6; a += 2) {
                int b = (a + 2) % 6;
                if (loop[i] != triangle[b] || loop[i + 1] != triangle[b + 1]
                    || loop[j] != triangle[a]
                    || loop[j + 1] != triangle[a + 1]) continue;
                int c = (a + 4) % 6;
                System.arraycopy(loop, i + 2, loop, i + 4, size - i - 2);
                loop[i + 2] = triangle[c];
                loop[i + 3] = triangle[c + 1];
                return true;
            }
        }
        return false;
    }

    private void rectangles(List<Rect2D> parts) {
        var sorted = parts.toArray(Rect2D[]::new);
        Arrays.sort(sorted, Comparator.comparingDouble(Rect2D::minV));
        var ends = sorted.clone();
        Arrays.sort(ends, Comparator.comparingDouble(Rect2D::maxV));
        var active = new TreeSet<>(LEFT_TO_RIGHT);
        int end = 0;
        // Frame scanners already return disjoint rectangles. Keep these intact, even across many rows.
        boolean overlap = false;
        for (var next : sorted) {
            if (next.area() == 0) continue;
            while (end < ends.length && ends[end].maxV() <= next.minV()) active.remove(ends[end++]);
            var left = active.floor(next);
            var right = active.ceiling(next);
            if (left != null && left.maxU() > next.minU() || right != null && right.minU() < next.maxU()) {
                overlap = true;
                break;
            }
            active.add(next);
        }
        if (overlap) mergeRows(sorted, ends);
        else for (var rect : sorted) if (rect.area() > 0) cells.add(rectangle(rect));
        if (overlap && parts.size() <= COORDINATES / 4) {
            double[] xy = new double[parts.size() * 4];
            for (int i = 0; i < parts.size(); i++) {
                var rect = parts.get(i);
                xy[i * 4] = rect.minU();
                xy[i * 4 + 1] = rect.minV();
                xy[i * 4 + 2] = rect.maxU();
                xy[i * 4 + 3] = rect.maxV();
            }
            outlines.add(new Part(true, xy));
            return;
        }
        for (int i = 0; i < cells.size(); i += COORDINATES / 4) {
            int count = Math.min(COORDINATES / 4, cells.size() - i);
            var xy = new double[count * 4];
            for (int j = 0; j < count; j++) System.arraycopy(
                cells.get(i + j)
                    .coordinates(),
                0,
                xy,
                j * 4,
                4);
            outlines.add(new Part(true, xy));
        }
    }

    // API shapes may overlap. Union each horizontal band once so transparent limbs never blend twice.
    private void mergeRows(Rect2D[] starts, Rect2D[] ends) {
        var active = new TreeSet<>(LEFT_TO_RIGHT);
        var columns = new HashMap<Double, Integer>();
        int start = 0, end = 0;
        double bottom = starts[0].minV();
        while (end < ends.length && cells.size() < MAX_CELLS) {
            while (start < starts.length && starts[start].minV() <= bottom) active.add(starts[start++]);
            while (end < ends.length && ends[end].maxV() <= bottom) active.remove(ends[end++]);
            if (end == ends.length) break;
            double top = ends[end].maxV();
            if (start < starts.length) top = Math.min(top, starts[start].minV());
            double left = 0, right = 0;
            for (var rect : active) {
                if (rect.width() <= 0) continue;
                if (right <= left || rect.minU() > right) {
                    if (right > left) addCell(columns, left, bottom, right, top);
                    left = rect.minU();
                    right = rect.maxU();
                } else right = Math.max(right, rect.maxU());
            }
            if (right > left) addCell(columns, left, bottom, right, top);
            bottom = top;
        }
    }

    private void addCell(Map<Double, Integer> columns, double left, double bottom, double right, double top) {
        var index = columns.get(left);
        if (index != null) {
            var old = cells.get(index)
                .bounds();
            if (old.maxU() == right && old.maxV() == bottom) {
                cells.set(index, rectangle(new Rect2D(left, old.minV(), right, top)));
                return;
            }
        }
        if (cells.size() >= MAX_CELLS) return;
        columns.put(left, cells.size());
        cells.add(rectangle(new Rect2D(left, bottom, right, top)));
    }

    private static Part rectangle(Rect2D rect) {
        return new Part(true, new double[] { rect.minU(), rect.minV(), rect.maxU(), rect.maxV() }, rect, 0);
    }
}
