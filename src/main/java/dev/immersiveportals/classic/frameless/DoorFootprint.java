package dev.immersiveportals.classic.frameless;

import dev.immersiveportals.classic.core.math.Frame3D;

public class DoorFootprint {

    @FunctionalInterface
    public interface Visitor {

        boolean visit(int x, int y, int z);
    }

    private final DoorSite site;
    private final Frame3D frame;
    private final double invWidth;
    private final double invHeight;
    private final double verticalCenter;
    private final int span;
    private final int bottom;
    private final int top;
    private final int ux;
    private final int uz;

    public DoorFootprint(DoorSite site, DoorSettings settings, boolean centered) {
        this.site = site;
        frame = site.frame(settings, centered);
        var shape = site.shape(settings, centered, false);
        invWidth = 1 / shape.radiusU();
        invHeight = 1 / shape.radiusV();
        verticalCenter = site.horizontal() ? 0
            : frame.origin()
                .y() - site.y()
                - .5;
        span = (int) Math.ceil(shape.radiusU() - .5);
        bottom = site.horizontal() ? (int) Math.floor(.5 - shape.radiusV()) : 0;
        top = (int) Math.ceil(verticalCenter + shape.radiusV() - .5);
        ux = (int) frame.axisU()
            .x();
        uz = (int) frame.axisU()
            .z();
    }

    public int radiusX(int depth) {
        return site.face().offsetX != 0 ? depth : ux == 0 ? top : span;
    }

    public int radiusZ(int depth) {
        return site.face().offsetZ != 0 ? depth : uz == 0 ? top : span;
    }

    public int height() {
        return site.horizontal() ? 1 : top + 1;
    }

    private static double distance(double delta, double inverse) {
        double nearest = Math.max(0, Math.abs(delta) - .5) * inverse;
        return nearest * nearest;
    }

    private boolean covers(int x, int y, int z) {
        int dx = x - site.x(), dy = y - site.y(), dz = z - site.z();
        var face = site.face();
        if (dx * face.offsetX + dy * face.offsetY + dz * face.offsetZ != 0) return false;
        int i = dx * ux + dz * uz;
        int j = dx * site.up().offsetX + dy * site.up().offsetY + dz * site.up().offsetZ;
        return j >= bottom && j <= top && distance(i, invWidth) + distance(j - verticalCenter, invHeight) < 1 - 1e-10;
    }

    public boolean visit(Visitor visitor) {
        var up = site.up();
        for (int j = bottom; j <= top; j++) {
            double vertical = distance(j - verticalCenter, invHeight);
            for (int i = -span; i <= span; i++) {
                if (vertical + distance(i, invWidth) >= 1 - 1e-10) continue;
                if (!visitor.visit(
                    site.x() + i * ux + j * up.offsetX,
                    site.y() + j * up.offsetY,
                    site.z() + i * uz + j * up.offsetZ)) return false;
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
}
