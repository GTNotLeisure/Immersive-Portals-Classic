package dev.immersiveportals.classic.core.math;

import java.util.ArrayList;
import java.util.List;

public class TransformedBox {

    private final Box3D source;
    private final Box3D bounds;
    private final Warp inverse;
    private final List<Axis> axes;

    public TransformedBox(Box3D source, Warp forward) {
        this.source = source;
        this.bounds = forward.applyBox(source);
        this.inverse = forward.inverse();
        this.axes = separatingAxes(source, forward);
    }

    public Box3D bounds() {
        return bounds;
    }

    public Warp inverse() {
        return inverse;
    }

    /*
     * The two aligned tests cover the six face normals. Only oblique edge pairs need a further separating axis.
     */
    public Box3D project(Box3D body) {
        if (!bounds.intersects(body)) return null;
        if (!axes.isEmpty()) {
            var point = body.center();
            var half = body.halfExtents();
            for (var axis : axes) if (axis.separates(point, half)) return null;
        }
        var result = inverse.applyBox(body);
        return source.intersects(result) ? result : null;
    }

    private record Axis(Vec3D direction, double center, double radius) {

        private boolean separates(Vec3D point, Vec3D half) {
            double extent = Math.abs(direction.x()) * half.x() + Math.abs(direction.y()) * half.y()
                + Math.abs(direction.z()) * half.z();
            return Math.abs(direction.dot(point) - center) >= radius + extent;
        }
    }

    private static List<Axis> separatingAxes(Box3D area, Warp warp) {
        var rotation = warp.orthogonal();
        var center = warp.applyPoint(area.center());
        var half = area.halfExtents()
            .mul(warp.scale());
        List<Axis> axes = null;
        for (int i = 0; i < 3; i++) {
            var edge = rotation.column(i);
            if (edge.maxAbsComponent() >= 1 - 1e-14) continue;
            for (int j = 0; j < 3; j++) {
                var axis = edge.cross(Vec3D.unit(j));
                if (axis.lengthSquared() <= 1e-20) continue;
                double extent = 0;
                for (int k = 0; k < 3; k++) {
                    extent += half.get(k) * Math.abs(axis.dot(rotation.column(k)));
                }
                if (axes == null) axes = new ArrayList<>(9);
                axes.add(new Axis(axis, axis.dot(center), extent));
            }
        }
        return axes == null ? List.of() : axes;
    }
}
