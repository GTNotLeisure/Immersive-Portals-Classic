package dev.immersiveportals.classic.core.portal;

import java.awt.geom.AffineTransform;
import java.awt.geom.Area;
import java.awt.geom.Path2D;
import java.awt.geom.PathIterator;
import java.awt.geom.Rectangle2D;

import dev.immersiveportals.classic.core.geom.AnnulusShape;
import dev.immersiveportals.classic.core.geom.ConvexSection;
import dev.immersiveportals.classic.core.geom.CylinderShape;
import dev.immersiveportals.classic.core.geom.FramelessShape;
import dev.immersiveportals.classic.core.geom.PenShape;
import dev.immersiveportals.classic.core.geom.PolygonShape;
import dev.immersiveportals.classic.core.geom.Rect2D;
import dev.immersiveportals.classic.core.geom.RectUnionShape;
import dev.immersiveportals.classic.core.geom.Shape2D;
import dev.immersiveportals.classic.core.math.Frame3D;
import dev.immersiveportals.classic.core.math.Vec3D;

public class BlockPassage {

    public enum Coverage {
        NONE,
        PARTIAL,
        FULL
    }

    private static final double ERROR = 1.0e-8;
    private static final double HALF = 0.5 - ERROR;

    private BlockPassage() {}

    /*
     * A planar unit square fits between neighboring centers only along its dominant direction.
     */
    public static boolean canSeparate(PortalSnapshot portal, Vec3D step) {
        var frame = portal.frame();
        if (portal.curved()) return Math.abs(
            frame.axisV()
                .dot(step))
            < 1 - ERROR;
        int axis = step.dominantAxis();
        var normal = frame.normal();
        double transverse = Math.abs(normal.get((axis + 1) % 3)) + Math.abs(normal.get((axis + 2) % 3));
        return -normal.dot(step) > transverse;
    }

    /*
     * Static blocks must keep the same layer pair across the footprint. Moving blocks use the silhouette.
     */
    public static boolean withinLayer(PortalSnapshot portal, Vec3D from, Vec3D step) {
        if (portal.shape() instanceof CylinderShape cylinder) {
            var sweep = new CylinderSweep(portal.frame(), cylinder, step);
            if (sweep.coverage(from, step) != Coverage.FULL || sweep.minTime <= ERROR || sweep.maxTime >= 1 - ERROR)
                return false;
            boolean insideFirst = cylinder.radius() < 0;
            return onSide(portal, insideFirst ? from : from.add(step), step, insideFirst);
        }
        var normal = portal.frame()
            .normal();
        double approach = -normal.dot(step);
        double start = portal.signedDistance(from);
        int axis = step.dominantAxis();
        double reach = 0.5 * (Math.abs(normal.get((axis + 1) % 3)) + Math.abs(normal.get((axis + 2) % 3)));
        if (portal.hasFlag(PortalFlags.FRAME_BOUND)) return reach <= ERROR && Math.abs(start - approach) <= ERROR;
        return start - reach > ERROR && start + reach < approach - ERROR;
    }

    /*
     * A deep section inside a tube must not emerge through the opposite wall. The interior is convex.
     */
    public static boolean onSide(PortalSnapshot portal, Vec3D center, Vec3D step, boolean incoming) {
        double sign = incoming ? 1 : -1;
        if (!(sign * portal.signedDistance(center) > ERROR)) return false;
        if (!(portal.shape() instanceof CylinderShape cylinder) || incoming != (cylinder.radius() < 0)) return true;
        int axis = step.dominantAxis();
        var u = Vec3D.unit((axis + 1) % 3);
        var v = Vec3D.unit((axis + 2) % 3);
        for (int i = 0; i < 4; i++) {
            var corner = center.addScaled(u, (i & 1) == 0 ? -0.5 : 0.5)
                .addScaled(v, (i & 2) == 0 ? -0.5 : 0.5);
            if (!(sign * portal.signedDistance(corner) > ERROR)) return false;
        }
        return true;
    }

    public static Coverage coverage(PortalSnapshot portal, Vec3D from, Vec3D step) {
        if (portal.shape() instanceof CylinderShape cylinder)
            return new CylinderSweep(portal.frame(), cylinder, step).coverage(from, step);
        var frame = portal.frame();
        var normal = frame.normal();
        double approach = -normal.dot(step);
        if (approach <= ERROR) return Coverage.NONE;
        var local = from.sub(frame.origin());
        double start = local.dot(normal);
        int axis = step.dominantAxis();
        int u = (axis + 1) % 3;
        int v = (axis + 2) % 3;
        double reach = HALF * (Math.abs(normal.get(u)) + Math.abs(normal.get(v)));
        if (start + reach <= ERROR || start - reach > approach + ERROR) return Coverage.NONE;
        boolean frameCell = portal.hasFlag(PortalFlags.FRAME_BOUND) && Math.abs(start - approach) <= ERROR
            && reach <= ERROR;
        boolean crosses = start > ERROR && (start < approach - ERROR || frameCell);
        boolean endsOnFace = Math.abs(start - approach) <= ERROR && portal.projectsInside(from.add(step));
        if (portal.shape() instanceof AnnulusShape || portal.shape() instanceof FramelessShape) {
            return elliptical(portal.shape(), frame, local, step, approach, u, v, crosses, endsOnFace);
        }
        var shape = portal.shape();
        if (crosses && (shape.isRectangular() || shape instanceof PolygonShape polygon && polygon.isConvex())
            && corners(portal, local, normal, step, approach, u, v)) return Coverage.FULL;

        // Viewed along the stroke, the moving cube always occupies a unit square. Project the entire outline
        // into that plane, so a narrow slit, an interior hole or a concave notch remains visible to the test.
        var opening = projected(portal, frame, local, u, v);
        if (!opening.intersects(-HALF, -HALF, HALF * 2, HALF * 2)) return Coverage.NONE;
        if (crosses && opening.contains(-HALF, -HALF, HALF * 2, HALF * 2)) return Coverage.FULL;
        if (endsOnFace || start - reach > ERROR && start + reach < approach - ERROR
            || touchesStroke(opening, start, approach, normal.get(u), normal.get(v))) return Coverage.PARTIAL;
        return Coverage.NONE;
    }

    private static Coverage elliptical(Shape2D shape, Frame3D frame, Vec3D local, Vec3D step, double approach, int u,
        int v, boolean crosses, boolean endsOnFace) {
        var box = shape.bounds();
        double admission = shape instanceof FramelessShape ? FramelessShape.ADMISSION : 1;
        double floor = shape instanceof FramelessShape door ? door.bottom() * 2 / box.height() / admission : -1;
        double hole = shape instanceof AnnulusShape ring ? ring.innerRatio() * ring.innerRatio() : 0;
        var square = new Vec3D[8];
        boolean above = true;
        // The supporting plane maps the moving square to a parallelogram in normalized ellipse coordinates.
        for (int i = 0; i < 4; i++) {
            var p = local.addScaled(Vec3D.unit(u), i == 0 || i == 3 ? -HALF : HALF)
                .addScaled(Vec3D.unit(v), i < 2 ? -HALF : HALF);
            double distance = p.dot(frame.normal()) / approach;
            var hit = p.addScaled(step, distance);
            square[i] = new Vec3D(
                (hit.dot(frame.axisU()) - box.centerU()) * 2 / box.width() / admission,
                (hit.dot(frame.axisV()) - box.centerV()) * 2 / box.height() / admission,
                distance);
            above &= square[i].y() >= floor - ERROR;
        }
        if (crosses && above) {
            var coverage = radial(square, 4, hole);
            if (coverage != Coverage.PARTIAL) return coverage;
        }
        if (endsOnFace) return Coverage.PARTIAL;
        var clipped = new Vec3D[8];
        int n = clip(square, 4, clipped, 2, 0, true);
        n = clip(clipped, n, square, 2, 1, false);
        if (n < 3) return Coverage.NONE;
        if (!above) {
            n = clip(square, n, clipped, 1, floor, true);
            square = clipped;
        }
        return n < 3 || radial(square, n, hole) == Coverage.NONE ? Coverage.NONE : Coverage.PARTIAL;
    }

    private static int clip(Vec3D[] input, int count, Vec3D[] output, int axis, double limit, boolean greater) {
        if (count < 3) return 0;
        int n = 0;
        var a = input[count - 1];
        double d = a.get(axis) - limit;
        for (int i = 0; i < count; i++) {
            var b = input[i];
            double t = b.get(axis) - limit;
            if (d * t < 0) output[n++] = a.lerp(b, d / (d - t));
            if (greater ? t >= 0 : t <= 0) output[n++] = b;
            a = b;
            d = t;
        }
        return n;
    }

    private static Coverage radial(Vec3D[] points, int count, double hole) {
        double min = Double.POSITIVE_INFINITY, max = 0;
        boolean left = false, right = false;
        var a = points[count - 1];
        for (int i = 0; i < count; i++) {
            var b = points[i];
            double side = a.x() * b.y() - b.x() * a.y();
            left |= side > 0;
            right |= side < 0;
            double dx = b.x() - a.x(), dy = b.y() - a.y(), d = dx * dx + dy * dy;
            double t = d == 0 ? 0 : Math.max(0, Math.min(1, -(a.x() * dx + a.y() * dy) / d));
            double x = a.x() + dx * t, y = a.y() + dy * t;
            min = Math.min(min, x * x + y * y);
            max = Math.max(max, a.x() * a.x() + a.y() * a.y());
            a = b;
        }
        if (!left || !right) min = 0;
        if (max <= hole || min >= 1) return Coverage.NONE;
        return max <= 1 + 1e-12 && min >= hole - 1e-12 ? Coverage.FULL : Coverage.PARTIAL;
    }

    private static class CylinderSweep {

        private final Frame3D frame;
        private final CylinderShape cylinder;
        private final double axial;
        private final double radial;
        private final Vec3D forward;
        private final Vec3D lateral;
        private final double radius;
        private double minTime = Double.POSITIVE_INFINITY;
        private double maxTime = Double.NEGATIVE_INFINITY;
        private double minHeight = Double.POSITIVE_INFINITY;
        private double maxHeight = Double.NEGATIVE_INFINITY;

        private CylinderSweep(Frame3D frame, CylinderShape cylinder, Vec3D step) {
            this.frame = frame;
            this.cylinder = cylinder;
            this.radius = cylinder.radius();
            var axis = frame.axisV();
            axial = step.dot(axis);
            var radialStep = step.addScaled(axis, -axial);
            radial = radialStep.length();
            forward = radialStep.normalized();
            lateral = axis.cross(forward);
        }

        private Coverage coverage(Vec3D from, Vec3D step) {
            if (radial < ERROR) return Coverage.NONE;
            var bounds = cylinder.bounds();
            var origin = frame.toWorld(bounds.centerU(), 0, -radius);
            var relative = from.sub(origin);
            int axis = step.dominantAxis();
            var u = Vec3D.unit((axis + 1) % 3)
                .mul(HALF);
            var v = Vec3D.unit((axis + 2) % 3)
                .mul(HALF);
            double center = relative.dot(lateral);
            double extent = Math.abs(u.dot(lateral)) + Math.abs(v.dot(lateral));
            double r = Math.abs(radius);
            double lo = Math.max(-r, center - extent), hi = Math.min(r, center + extent);
            if (!(lo < hi)) return Coverage.NONE;

            // Unwrap the visible half without splitting a complete tube at its texture seam.
            boolean complete = center - extent > -r && center + extent < r;
            if (!cylinder.closed()) {
                double offset = Math.atan2(-forward.dot(frame.axisU()), -forward.dot(frame.normal()));
                double a = offset - Math.asin(lo / radius), b = offset - Math.asin(hi / radius);
                double half = Math.abs(cylinder.angleRadians()) * .5;
                boolean touches = false, fits = false;
                for (int i = -1; i <= 1; i++) {
                    double left = CylinderShape.TURN * i - half, right = CylinderShape.TURN * i + half;
                    touches |= Math.max(a, b) > left && Math.min(a, b) < right;
                    fits |= Math.min(a, b) >= left - ERROR && Math.max(a, b) <= right + ERROR;
                }
                if (!touches) return Coverage.NONE;
                complete &= fits;
            }

            var a = relative.sub(u)
                .sub(v);
            var b = relative.add(u)
                .sub(v);
            var c = relative.add(u)
                .add(v);
            var d = relative.sub(u)
                .add(v);
            edge(a, b);
            edge(b, c);
            edge(c, d);
            edge(d, a);
            if (maxTime < -ERROR || minTime > 1 + ERROR || maxHeight <= bounds.minV() || minHeight >= bounds.maxV())
                return Coverage.NONE;
            // The center decides ownership, just as on a steep plane. The entire silhouette still has
            // to fit the same oriented branch, including any interior height extrema along a curved edge.
            var start = frame.toLocal(from);
            var end = frame.toLocal(from.add(step));
            double t = cylinder.crossingFraction(start, end, 0);
            if (Double.isFinite(t)) {
                if (complete && t > ERROR
                    && t < 1 - ERROR
                    && minHeight >= bounds.minV() - ERROR
                    && maxHeight <= bounds.maxV() + ERROR) return Coverage.FULL;
                return Coverage.PARTIAL;
            }
            // Independent limits on time, angle and height can all overlap at different points.
            // Clip the actual stroke volume before treating this as a competing opening.
            var section = ConvexSection.cylindrical(frame, cylinder);
            if (section.box(from.addScaled(step, .5), new Vec3D(HALF, HALF, HALF), ERROR) < 3) return Coverage.NONE;
            return section.cylinder(0, step, 0) ? Coverage.PARTIAL : Coverage.NONE;
        }

        private void edge(Vec3D a, Vec3D b) {
            double sa = a.dot(lateral), sb = b.dot(lateral);
            double r = Math.abs(radius);
            if (Math.abs(sa) <= r) sample(a, sa);
            double ds = sb - sa;
            if (Math.abs(ds) < 1e-14) return;
            if (Math.abs(sa) > r || Math.abs(sb) > r) {
                at(a, b, sa, ds, r);
                at(a, b, sa, ds, -r);
            }
            var delta = b.sub(a);
            double df = delta.dot(forward);
            extremum(a, b, sa, ds, df / ds);
            if (Math.abs(axial) > ERROR) extremum(a, b, sa, ds, (df - radial * delta.dot(frame.axisV()) / axial) / ds);
        }

        private void extremum(Vec3D a, Vec3D b, double start, double span, double slope) {
            at(a, b, start, span, radius * slope / Math.hypot(1, slope));
        }

        private void at(Vec3D a, Vec3D b, double start, double span, double offset) {
            double t = (offset - start) / span;
            if (t > 0 && t < 1) sample(a.lerp(b, t), offset);
        }

        private void sample(Vec3D point, double side) {
            double depth = -Math.copySign(Math.sqrt(Math.max(0, radius * radius - side * side)), radius);
            double time = (depth - point.dot(forward)) / radial;
            double height = point.dot(frame.axisV()) + axial * time;
            minTime = Math.min(minTime, time);
            maxTime = Math.max(maxTime, time);
            minHeight = Math.min(minHeight, height);
            maxHeight = Math.max(maxHeight, height);
        }
    }

    private static boolean corners(PortalSnapshot portal, Vec3D local, Vec3D normal, Vec3D step, double approach, int u,
        int v) {
        /*
         * Leave polygon edge ties to the projected square inset by ERROR.
         */
        double half = portal.shape() instanceof PolygonShape ? .5 : HALF;
        for (int i = 0; i < 4; i++) {
            var point = local.addScaled(Vec3D.unit(u), (i & 1) == 0 ? half : -half)
                .addScaled(Vec3D.unit(v), (i & 2) == 0 ? half : -half);
            var hit = point.addScaled(step, point.dot(normal) / approach);
            if (!portal.shape()
                .contains(
                    hit.dot(
                        portal.frame()
                            .axisU()),
                    hit.dot(
                        portal.frame()
                            .axisV())))
                return false;
        }
        return true;
    }

    private static Area projected(PortalSnapshot portal, Frame3D frame, Vec3D local, int u, int v) {
        // Union before projection. A shared seam must not become a sliver when the frame is tilted.
        var transform = new AffineTransform(
            frame.axisU()
                .get(u),
            frame.axisU()
                .get(v),
            frame.axisV()
                .get(u),
            frame.axisV()
                .get(v),
            -local.get(u),
            -local.get(v));
        return outline(portal.shape()).createTransformedArea(transform);
    }

    /**
     * A fresh shape in its own local coordinates. Analytic ring and cylinder tests retain their exact boundaries.
     */
    public static Area outline(Shape2D shape) {
        var outline = new Path2D.Double(Path2D.WIND_NON_ZERO);
        if (shape instanceof PolygonShape || shape instanceof FramelessShape) {
            // PolygonShape.contains toggles at each crossed edge. Overlapping rectangles instead form a union.
            outline.setWindingRule(Path2D.WIND_EVEN_ODD);
            append(
                outline,
                shape instanceof PolygonShape polygon ? polygon.coordinates() : ((FramelessShape) shape).contour());
        } else if (shape instanceof PenShape pen) {
            outline.setWindingRule(Path2D.WIND_EVEN_ODD);
            for (var contour : pen.contours()) {
                var start = contour.get(0);
                outline.moveTo(start.u(), start.v());
                for (int i = 1; i < contour.size(); i++) {
                    var point = contour.get(i);
                    outline.lineTo(point.u(), point.v());
                }
                outline.closePath();
            }
        } else if (shape instanceof AnnulusShape ring) {
            outline.setWindingRule(Path2D.WIND_EVEN_ODD);
            append(outline, ring.contour(false));
            append(outline, ring.contour(true));
        } else if (shape instanceof RectUnionShape union) {
            for (var rect : union.parts()) append(outline, rect);
        } else append(outline, shape.bounds());
        return new Area(outline);
    }

    private static void append(Path2D outline, double[] points) {
        outline.moveTo(points[0], points[1]);
        for (int i = 2; i < points.length; i += 2) outline.lineTo(points[i], points[i + 1]);
        outline.closePath();
    }

    private static void append(Path2D outline, Rect2D rect) {
        outline.append(new Rectangle2D.Double(rect.minU(), rect.minV(), rect.width(), rect.height()), false);
    }

    // Another gate may overlap only a corner. Ignore one lying entirely behind or beyond this stroke.
    private static boolean touchesStroke(Area opening, double start, double approach, double u, double v) {
        opening.intersect(new Area(new Rectangle2D.Double(-HALF, -HALF, HALF * 2, HALF * 2)));
        double low = Double.POSITIVE_INFINITY;
        double high = Double.NEGATIVE_INFINITY;
        var point = new double[6];
        for (var outline = opening.getPathIterator(null); !outline.isDone(); outline.next()) {
            int type = outline.currentSegment(point);
            if (type == PathIterator.SEG_CLOSE) {
                if (high > ERROR && low < approach - ERROR) return true;
                low = Double.POSITIVE_INFINITY;
                high = Double.NEGATIVE_INFINITY;
            } else {
                double offset = start + point[0] * u + point[1] * v;
                low = Math.min(low, offset);
                high = Math.max(high, offset);
            }
        }
        return false;
    }
}
