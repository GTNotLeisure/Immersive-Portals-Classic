// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.core.frame;

import dev.immersiveportals.classic.core.geom.CellMask2D;
import dev.immersiveportals.classic.core.geom.Shape2D;
import dev.immersiveportals.classic.core.math.Frame3D;
import dev.immersiveportals.classic.core.math.Vec3D;

public record FrameScan(PlaneAxis axis, int minA, int minB, int plane, CellMask2D interior) {

    public int width() {
        return interior.width();
    }

    public int height() {
        return interior.height();
    }

    public Vec3D center() {
        double a = minA + interior.width() * 0.5;
        double b = minB + interior.height() * 0.5;
        double c = plane + 0.5;
        return new Vec3D(
            axis == PlaneAxis.X ? c : a,
            axis == PlaneAxis.Y ? c : b,
            axis == PlaneAxis.X ? a : (axis == PlaneAxis.Y ? b : c));
    }

    public Frame3D surfaceFrame() {
        return new Frame3D(center(), axis.axisA(), axis.axisB());
    }

    public Shape2D surfaceShape() {
        return interior.toCenteredShape();
    }

    public boolean containsWorld(int x, int y, int z) {
        return axis.c(x, y, z) == plane && interior.get(axis.a(x, y, z) - minA, axis.b(x, y, z) - minB);
    }
}
