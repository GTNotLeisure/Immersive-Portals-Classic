package dev.immersiveportals.classic.client.render;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.lwjgl.opengl.GL11;

import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.editor.PlacementSpace.Cell;

public class ObstructionGuide {

    private static final double EXTENT = .506;
    private static final int RED = 0xff4638;
    private static List<Cell> previous = List.of();
    private static ObstructionGuide cached;
    private final List<Face> faces = new ArrayList<>();
    private final List<Edge> edges = new ArrayList<>();

    private record Face(Vec3D center, int axis, double halfU, double halfV) {}

    private record Edge(Vec3D from, Vec3D to) {}

    public static ObstructionGuide of(List<Cell> cells) {
        if (cached == null || !previous.equals(cells)) {
            previous = List.copyOf(cells);
            cached = new ObstructionGuide(previous);
        }
        return cached;
    }

    public ObstructionGuide(List<Cell> cells) {
        var occupied = new HashSet<>(cells);
        var corners = new HashSet<Vec3D>();
        for (int i = 0; i < 3; i++) {
            var a = Vec3D.unit(i);
            var b = Vec3D.unit((i + 1) % 3);
            var tangent = Vec3D.unit((i + 2) % 3);
            corners.clear();
            for (var cell : occupied) {
                var c = new Vec3D(cell.x() + .5, cell.y() + .5, cell.z() + .5);
                for (int sign = -1; sign <= 1; sign += 2) {
                    var first = a.mul(sign);
                    boolean adjacent = occupied.contains(offset(cell, first));
                    if (!adjacent) face(occupied, cell, c.addScaled(first, EXTENT), first, i);
                    for (int other = -1; other <= 1; other += 2) {
                        var second = b.mul(other);
                        boolean beside = occupied.contains(offset(cell, second));
                        if (adjacent != beside) continue;
                        boolean inner = adjacent && !occupied.contains(offset(cell, first.add(second)));
                        if (adjacent && !inner) continue;
                        if (!adjacent && sign < 0 && occupied.contains(offset(cell, first.add(second)))) continue;
                        corners.add(
                            c.addScaled(first, EXTENT)
                                .addScaled(second, EXTENT));
                    }
                }
            }
            for (var corner : corners) {
                if (corners.contains(corner.sub(tangent))) continue;
                var end = corner;
                while (corners.contains(end.add(tangent))) end = end.add(tangent);
                edges.add(new Edge(corner.addScaled(tangent, -EXTENT), end.addScaled(tangent, EXTENT)));
            }
        }
    }

    private void face(Set<Cell> occupied, Cell cell, Vec3D center, Vec3D normal, int axis) {
        var u = Vec3D.unit(axis == 0 ? 1 : 0);
        var v = Vec3D.unit(axis == 2 ? 1 : 2);
        double left = extent(occupied, cell, normal, u.negate());
        double right = extent(occupied, cell, normal, u);
        double low = extent(occupied, cell, normal, v.negate());
        double high = extent(occupied, cell, normal, v);
        var point = center.addScaled(u, (right - left) * .5)
            .addScaled(v, (high - low) * .5);
        faces.add(new Face(point, axis, (right + left) * .5, (high + low) * .5));
    }

    private static double extent(Set<Cell> occupied, Cell cell, Vec3D normal, Vec3D along) {
        var neighbor = offset(cell, along);
        if (!occupied.contains(neighbor)) return EXTENT;
        return occupied.contains(offset(neighbor, normal)) ? 1 - EXTENT : .5;
    }

    private static Cell offset(Cell cell, Vec3D delta) {
        return new Cell(cell.x() + (int) delta.x(), cell.y() + (int) delta.y(), cell.z() + (int) delta.z());
    }

    private static void color(double alpha) {
        GL11.glColor4f((RED >>> 16) / 255F, (RED >> 8 & 255) / 255F, (RED & 255) / 255F, (float) (alpha / 255));
    }

    public void fill(WorldGuide guide, double time, double opacity) {
        color((51 + 11 * Math.sin(time * 4.2)) * opacity);
        GL11.glBegin(GL11.GL_QUADS);
        for (var face : faces) {
            var p = face.center;
            quad(guide, p.x(), p.y(), p.z(), face.axis, face.halfU, face.halfV);
        }
        GL11.glEnd();
    }

    public void outline(WorldGuide guide, Vec3D eye, double time, double opacity) {
        double alpha = (204 + 36 * Math.sin(time * 4.2)) * opacity;
        lines(guide, eye, alpha);
        GL11.glDisable(GL11.GL_DEPTH_TEST);
        try {
            lines(guide, eye, alpha * .22);
        } finally {
            GL11.glEnable(GL11.GL_DEPTH_TEST);
        }
    }

    private void lines(WorldGuide guide, Vec3D eye, double alpha) {
        color(alpha);
        GL11.glBegin(GL11.GL_QUADS);
        for (var edge : edges) guide.ribbon(edge.from, edge.to, eye, .035);
        GL11.glEnd();
    }

    public static void quad(WorldGuide guide, Vec3D c, int axis, double half) {
        quad(guide, c.x(), c.y(), c.z(), axis, half);
    }

    public static void quad(WorldGuide guide, double x, double y, double z, int axis, double half) {
        quad(guide, x, y, z, axis, half, half);
    }

    private static void quad(WorldGuide guide, double x, double y, double z, int axis, double u, double v) {
        switch (axis) {
            case 0 -> {
                guide.point(x, y - u, z - v);
                guide.point(x, y - u, z + v);
                guide.point(x, y + u, z + v);
                guide.point(x, y + u, z - v);
            }
            case 1 -> {
                guide.point(x - u, y, z - v);
                guide.point(x + u, y, z - v);
                guide.point(x + u, y, z + v);
                guide.point(x - u, y, z + v);
            }
            default -> {
                guide.point(x - u, y - v, z);
                guide.point(x + u, y - v, z);
                guide.point(x + u, y + v, z);
                guide.point(x - u, y + v, z);
            }
        }
    }
}
