package dev.immersiveportals.classic.client.render;

import java.awt.geom.Area;
import java.awt.geom.Path2D;
import java.awt.geom.PathIterator;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import dev.immersiveportals.classic.core.geom.AnnulusShape;
import dev.immersiveportals.classic.core.geom.CylinderShape;
import dev.immersiveportals.classic.core.geom.FramelessShape;
import dev.immersiveportals.classic.core.geom.PenShape;
import dev.immersiveportals.classic.core.geom.PolygonShape;
import dev.immersiveportals.classic.core.geom.RectUnionShape;
import dev.immersiveportals.classic.core.geom.Shape2D;

public record PortalOutline(List<Segment> segments, double length) {

    private static final Map<Shape2D, PortalOutline> OUTLINES = new WeakHashMap<>();

    public record Segment(double u, double v, double du, double dv, double start, double length) {}

    public static PortalOutline of(Shape2D shape) {
        return OUTLINES.computeIfAbsent(shape, PortalOutline::build);
    }

    private static PortalOutline build(Shape2D shape) {
        var path = new Path2D.Double(Path2D.WIND_NON_ZERO);
        if (shape.isRectangular()) {
            var bounds = shape.bounds();
            path.moveTo(bounds.minU(), bounds.minV());
            path.lineTo(bounds.maxU(), bounds.minV());
            path.lineTo(bounds.maxU(), bounds.maxV());
            path.lineTo(bounds.minU(), bounds.maxV());
            path.closePath();
        } else if (shape instanceof FramelessShape door) {
            contour(path, door.contour());
        } else if (shape instanceof AnnulusShape ring) {
            contour(path, ring.contour(false));
            contour(path, ring.contour(true));
        } else if (shape instanceof CylinderShape cylinder) {
            var bounds = cylinder.bounds();
            int n = cylinder.segments();
            path.moveTo(bounds.minU(), bounds.minV());
            for (int i = 1; i <= n; i++) path.lineTo(bounds.minU() + bounds.width() * i / n, bounds.minV());
            if (cylinder.closed()) path.moveTo(bounds.maxU(), bounds.maxV());
            else path.lineTo(bounds.maxU(), bounds.maxV());
            for (int i = n - 1; i >= 0; i--) path.lineTo(bounds.minU() + bounds.width() * i / n, bounds.maxV());
            if (!cylinder.closed()) path.closePath();
        } else if (shape instanceof PenShape pen) {
            for (var contour : pen.contours()) {
                var start = contour.get(0);
                path.moveTo(start.u(), start.v());
                for (int i = 1; i < contour.size(); i++) {
                    var point = contour.get(i);
                    path.lineTo(point.u(), point.v());
                }
                path.closePath();
            }
        } else if (shape instanceof PolygonShape polygon) {
            contour(path, polygon.coordinates());
        } else if (shape instanceof RectUnionShape union) {
            for (var box : union.parts()) {
                path.moveTo(box.minU(), box.minV());
                path.lineTo(box.maxU(), box.minV());
                path.lineTo(box.maxU(), box.maxV());
                path.lineTo(box.minU(), box.maxV());
                path.closePath();
            }
            return trace(new Area(path).getPathIterator(null));
        } else {
            var points = shape.triangles();
            for (int i = 0; i < points.length; i += 6) {
                double x = points[i], y = points[i + 1];
                boolean reverse = (points[i + 2] - x) * (points[i + 5] - y) < (points[i + 3] - y) * (points[i + 4] - x);
                int a = i + (reverse ? 4 : 2), b = i + (reverse ? 2 : 4);
                path.moveTo(x, y);
                path.lineTo(points[a], points[a + 1]);
                path.lineTo(points[b], points[b + 1]);
                path.closePath();
            }
            return trace(new Area(path).getPathIterator(null));
        }
        return trace(path.getPathIterator(null));
    }

    private static void contour(Path2D path, double[] points) {
        path.moveTo(points[0], points[1]);
        for (int i = 2; i < points.length; i += 2) path.lineTo(points[i], points[i + 1]);
        path.closePath();
    }

    private static PortalOutline trace(PathIterator path) {
        var edges = new ArrayList<Segment>();
        double[] p = new double[6];
        double u = 0, v = 0, startU = 0, startV = 0, length = 0;
        for (; !path.isDone(); path.next()) {
            int type = path.currentSegment(p);
            if (type == PathIterator.SEG_MOVETO) {
                startU = u = p[0];
                startV = v = p[1];
                continue;
            }
            double x = type == PathIterator.SEG_CLOSE ? startU : p[0];
            double y = type == PathIterator.SEG_CLOSE ? startV : p[1];
            double distance = Math.hypot(x - u, y - v);
            if (distance > 1.0e-8) {
                edges.add(new Segment(u, v, (x - u) / distance, (y - v) / distance, length, distance));
                length += distance;
            }
            u = x;
            v = y;
        }
        return new PortalOutline(List.copyOf(edges), length);
    }
}
