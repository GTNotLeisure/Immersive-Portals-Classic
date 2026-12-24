package dev.immersiveportals.classic.editor;

import dev.immersiveportals.classic.core.geom.AnnulusShape;
import dev.immersiveportals.classic.core.geom.ConvexSection;
import dev.immersiveportals.classic.core.geom.CylinderShape;
import dev.immersiveportals.classic.core.geom.FramelessShape;
import dev.immersiveportals.classic.core.geom.Rect2D;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;
import dev.immersiveportals.classic.editor.WandGeometry.Opening;

public class OpeningSection {

    private static final double EPSILON = 1e-7;
    private final Opening opening;
    private final CylinderShape bend;
    private final ConvexSection section;
    private final double[] triangles;

    public OpeningSection(Opening opening) {
        this.opening = opening;
        bend = opening.shape() instanceof CylinderShape cylinder ? cylinder : null;
        boolean rounded = opening.shape() instanceof AnnulusShape || opening.shape() instanceof FramelessShape;
        section = bend != null ? ConvexSection.cylindrical(opening.frame(), bend)
            : ConvexSection.planar(
                opening.frame(),
                opening.clearance(),
                rounded ? 2 / opening.width() : 1,
                rounded ? 2 / opening.height() : 1);
        if (bend != null || rounded) {
            triangles = null;
        } else {
            triangles = opening.shape()
                .triangles();
            for (int i = 0; i < triangles.length; i += 2) {
                triangles[i] = opening.u(triangles[i]);
                triangles[i + 1] = opening.v(triangles[i + 1]);
            }
        }
    }

    /**
     * Tight tangent-frame bounds include the wider offset surface of a convex bend.
     */
    public Rect2D lateralBounds() {
        if (bend == null) return new Rect2D(-opening.width() * .5, 0, opening.width() * .5, opening.clearance());
        double r = bend.radius(), outer = r + opening.clearance();
        double half = Math.abs(bend.angleRadians()) * .5;
        double span = Math.max(Math.abs(r), Math.abs(outer)) * Math.sin(Math.min(Math.PI * .5, half));
        double near = r * (Math.cos(half) - 1);
        double far = outer * Math.cos(half) - r;
        return new Rect2D(
            -span,
            Math.min(0, Math.min(near, far)),
            span,
            Math.max(opening.clearance(), Math.max(near, far)));
    }

    public boolean box(double x, double y, double z, double hx, double hy, double hz) {
        var center = new Vec3D(x, y, z);
        if (bend != null) {
            double reach = Math.sqrt(hx * hx + hy * hy + hz * hz);
            double distance = bend.signedDistance(
                opening.frame()
                    .toLocal(center));
            if (distance + reach <= EPSILON || distance - reach >= opening.clearance() - EPSILON) return false;
        }
        int count = section.box(center, new Vec3D(hx, hy, hz), EPSILON);
        return count >= 3 && overlaps(count);
    }

    public boolean surface(PortalSnapshot portal) {
        var mesh = portal.shape()
            .triangles();
        for (int i = 0; i < mesh.length; i += 6) {
            int count = section.triangle(
                portal.surfacePoint(mesh[i], mesh[i + 1]),
                portal.surfacePoint(mesh[i + 2], mesh[i + 3]),
                portal.surfacePoint(mesh[i + 4], mesh[i + 5]),
                EPSILON);
            if (count > 0 && overlaps(count)) return true;
        }
        return false;
    }

    private boolean overlaps(int n) {
        if (bend != null) return section.cylinder(opening.clearance(), null, EPSILON);
        if (opening.shape() instanceof AnnulusShape ring) return section.ring(ring.innerRatio(), 1, EPSILON);
        if (opening.shape() instanceof FramelessShape shape)
            return section.ellipse(shape.bottom() / shape.radiusV(), FramelessShape.ADMISSION, EPSILON);
        for (int i = 0; i < triangles.length; i += 6) {
            if (triangle(n, i)) return true;
        }
        return false;
    }

    private boolean triangle(int count, int start) {
        var previous = section.vertex(count - 1);
        for (int i = 0; i < count; i++) {
            var point = section.vertex(i);
            if (separates(point.y() - previous.y(), previous.x() - point.x(), count, start)) return false;
            previous = point;
        }
        for (int k = 0; k < 6; k += 2) {
            int a = start + k, b = start + (k + 2) % 6;
            if (separates(triangles[a + 1] - triangles[b + 1], triangles[b] - triangles[a], count, start)) return false;
        }
        return true;
    }

    private boolean separates(double x, double y, int count, int start) {
        double error = EPSILON * (Math.abs(x) + Math.abs(y));
        if (error == 0) return false;
        double low = Double.POSITIVE_INFINITY, high = Double.NEGATIVE_INFINITY;
        for (int k = 0; k < 6; k += 2) {
            double value = triangles[start + k] * x + triangles[start + k + 1] * y;
            low = Math.min(low, value);
            high = Math.max(high, value);
        }
        boolean before = true, after = true;
        for (int i = 0; i < count; i++) {
            double p = section.vertex(i)
                .x() * x
                + section.vertex(i)
                    .y() * y;
            before &= p <= low + error;
            after &= p >= high - error;
            if (!before && !after) return false;
        }
        return true;
    }
}
