package dev.immersiveportals.classic.frameless;

import dev.immersiveportals.classic.core.math.Frame3D;
import dev.immersiveportals.classic.core.math.Vec3D;

public class DoorFootprint {

    @FunctionalInterface
    public interface Visitor {

        boolean visit(int x, int y, int z);
    }

    private final DoorSite site;
    private final Frame3D frame;
    private final double invWidth;
    private final double invHeight;
    private final double horizontalCenter;
    private final double verticalCenter;
    private final int span;
    private final int bottom;
    private final int top;
    private final int ux;
    private final int uz;
    private final int adjacentLayer;
    private final Floating floating;

    public DoorFootprint(DoorSite site, DoorSettings settings, boolean centered) {
        this.site = site;
        centered |= site.floating();
        frame = site.frame(settings, centered);
        var shape = site.shape(settings, centered, false);
        floating = site.floating() ? new Floating(frame, shape.radiusU(), shape.radiusV()) : null;
        invWidth = 1 / shape.radiusU();
        invHeight = 1 / shape.radiusV();
        ux = (int) frame.axisU()
            .x();
        uz = (int) frame.axisU()
            .z();
        horizontalCenter = site.shiftX() * ux + site.shiftZ() * uz;
        verticalCenter = site.horizontal() ? site.shiftX() * site.up().offsetX + site.shiftZ() * site.up().offsetZ
            : frame.origin()
                .y() - site.y()
                - .5;
        span = (int) Math.ceil(shape.radiusU() + Math.abs(horizontalCenter) - .5);
        bottom = site.horizontal() ? (int) Math.floor(verticalCenter + .5 - shape.radiusV()) : 0;
        top = (int) Math.ceil(verticalCenter + shape.radiusV() - .5);
        var face = site.face();
        double normalShift = site.shiftX() * face.offsetX + site.shiftZ() * face.offsetZ;
        adjacentLayer = !site.mounted() && Math.abs(normalShift) == .5 ? (int) (2 * normalShift) : 0;
    }

    public int radiusX(int depth) {
        if (floating != null) return floating.radius(0, site.x());
        if (site.face().offsetX != 0) return Math.max(depth, Math.abs(adjacentLayer));
        return ux == 0 ? Math.max(-bottom, top) : span;
    }

    public int radiusZ(int depth) {
        if (floating != null) return floating.radius(2, site.z());
        if (site.face().offsetZ != 0) return Math.max(depth, Math.abs(adjacentLayer));
        return uz == 0 ? Math.max(-bottom, top) : span;
    }

    public int minY() {
        return floating == null ? site.y() : floating.min[1];
    }

    public int height() {
        if (floating != null) return floating.max[1] - floating.min[1] + 1;
        return site.horizontal() ? 1 : top + 1;
    }

    private static double distance(double delta, double inverse) {
        double nearest = Math.max(0, Math.abs(delta) - .5) * inverse;
        return nearest * nearest;
    }

    private boolean covers(int x, int y, int z) {
        if (floating != null) return floating.covers(x, y, z);
        int dx = x - site.x(), dy = y - site.y(), dz = z - site.z();
        var face = site.face();
        int layer = dx * face.offsetX + dy * face.offsetY + dz * face.offsetZ;
        if (layer != 0 && layer != adjacentLayer) return false;
        int i = dx * ux + dz * uz;
        int j = dx * site.up().offsetX + dy * site.up().offsetY + dz * site.up().offsetZ;
        return j >= bottom && j <= top
            && distance(i - horizontalCenter, invWidth) + distance(j - verticalCenter, invHeight) < 1 - 1e-10;
    }

    public boolean visit(Visitor visitor) {
        if (floating != null) return floating.visit(visitor);
        var up = site.up();
        var face = site.face();
        for (int j = bottom; j <= top; j++) {
            double vertical = distance(j - verticalCenter, invHeight);
            for (int i = -span; i <= span; i++) {
                if (vertical + distance(i - horizontalCenter, invWidth) >= 1 - 1e-10) continue;
                int x = site.x() + i * ux + j * up.offsetX;
                int y = site.y() + j * up.offsetY;
                int z = site.z() + i * uz + j * up.offsetZ;
                if (!visitor.visit(x, y, z)) return false;
                if (adjacentLayer != 0
                    && !visitor.visit(x + adjacentLayer * face.offsetX, y, z + adjacentLayer * face.offsetZ))
                    return false;
            }
        }
        return true;
    }

    public boolean overlaps(DoorFootprint other) {
        if (site.dimension() != other.site.dimension()
            || Math.abs(site.x() - other.site.x()) > radiusX(1) + other.radiusX(1)
            || Math.abs(site.z() - other.site.z()) > radiusZ(1) + other.radiusZ(1)) return false;
        if (site.mounted() && other.site.mounted()
            && site.face()
                .getOpposite() == other.site.face()
            && Math.abs(frame.signedDistance(other.frame.origin())) < 1e-7) {
            var n = other.site.face();
            return !visit((x, y, z) -> !other.covers(x + n.offsetX, y + n.offsetY, z + n.offsetZ));
        }
        return !visit((x, y, z) -> !other.covers(x, y, z));
    }

    private static class Floating {

        private static final double EPSILON = 1e-8;
        private final Vec3D center, normal, u, v;
        private final int[] min = new int[3];
        private final int[] max = new int[3];

        private Floating(Frame3D frame, double radiusU, double radiusV) {
            center = frame.origin();
            normal = frame.normal();
            u = frame.axisU()
                .mul(radiusU);
            v = frame.axisV()
                .mul(radiusV);
            for (int i = 0; i < 3; i++) {
                double extent = Math.max(EPSILON, Math.hypot(u.get(i), v.get(i)) - EPSILON);
                min[i] = (int) Math.floor(center.get(i) - extent);
                max[i] = (int) Math.floor(center.get(i) + extent);
            }
        }

        private int radius(int axis, int origin) {
            return Math.max(origin - min[axis], max[axis] - origin);
        }

        private boolean visit(Visitor visitor) {
            int k = normal.dominantAxis(), a = (k + 1) % 3, b = (k + 2) % 3;
            double da = normal.get(a) / normal.get(k), db = normal.get(b) / normal.get(k);
            double reach = (Math.abs(da) + Math.abs(db)) * .5 + EPSILON;
            for (int i = min[a]; i <= max[a]; i++) {
                double plane = center.get(k) - da * (i + .5 - center.get(a));
                for (int j = min[b]; j <= max[b]; j++) {
                    double middle = plane - db * (j + .5 - center.get(b));
                    int first = Math.max(min[k], (int) Math.floor(middle - reach));
                    int last = Math.min(max[k], (int) Math.floor(middle + reach));
                    for (int h = first; h <= last; h++) {
                        int x = k == 0 ? h : a == 0 ? i : j;
                        int y = k == 1 ? h : a == 1 ? i : j;
                        int z = k == 2 ? h : a == 2 ? i : j;
                        if (covers(x, y, z) && !visitor.visit(x, y, z)) return false;
                    }
                }
            }
            return true;
        }

        private boolean covers(int x, int y, int z) {
            if (x < min[0] || x > max[0] || y < min[1] || y > max[1] || z < min[2] || z > max[2]) return false;
            var delta = new Vec3D(x + .5 - center.x(), y + .5 - center.y(), z + .5 - center.z());
            if (delta.maxAbsComponent() <= .5 + EPSILON) return true;
            for (int axis = 0; axis < 3; axis++) {
                double offset = delta.get(axis);
                if (Math.abs(offset) <= .5 + EPSILON) continue;
                if (crossesFace(delta, axis, offset - Math.copySign(.5, offset))) return true;
            }
            return false;
        }

        /*
         * A ray from the ellipse center enters the cell through a near face. Clip that face's chord to the cell.
         */
        private boolean crossesFace(Vec3D delta, int axis, double offset) {
            double a = u.get(axis), b = v.get(axis);
            double squared = a * a + b * b;
            if (offset * offset >= squared) return false;
            double end = Math.sqrt(squared - offset * offset) / squared;
            double start = -end;
            for (int j = 0; j < 3; j++) {
                if (j == axis) continue;
                double distance = delta.get(j) - (a * u.get(j) + b * v.get(j)) * offset / squared;
                double slope = a * v.get(j) - b * u.get(j);
                if (Math.abs(slope) < 1e-12) {
                    if (Math.abs(distance) > .5 + EPSILON) return false;
                    continue;
                }
                double middle = distance / slope;
                double half = .5 / Math.abs(slope);
                start = Math.max(start, middle - half);
                end = Math.min(end, middle + half);
                if (start >= end) return false;
            }
            return true;
        }
    }
}
