package dev.immersiveportals.classic.client.model;

import java.util.ArrayList;

import org.lwjgl.opengl.GL11;

import dev.immersiveportals.classic.client.render.Vortex;

public class LauncherLens {

    private record Cell(int index, double x0, double x1, double y0, double y1, double radius, double angle) {}

    private final int sx;
    private final int sy;
    private final int stride;
    private final Cell[] cells;
    private final double[] depth;
    private final int[] color;
    private double sampledAt = -1;

    public LauncherLens(int sx, int sy) {
        this.sx = sx;
        this.sy = sy;
        // A zero-depth border keeps all four neighbour lookups inside the array.
        stride = 2 * sx + 3;
        depth = new double[stride * (2 * sy + 3)];
        color = new int[depth.length];
        var samples = new ArrayList<Cell>();
        for (int y = -sy; y <= sy; y++) {
            double v = (double) y / sy;
            for (int x = -sx; x <= sx; x++) {
                double u = (double) x / sx;
                double r2 = u * u + v * v;
                if (r2 > 1.03) continue;
                int index = (y + sy + 1) * stride + x + sx + 1;
                samples.add(
                    new Cell(
                        index,
                        (x - .5) / sx,
                        (x + .5) / sx,
                        (y - .5) / sy,
                        (y + .5) / sy,
                        Math.sqrt(r2),
                        Math.atan2(v, u)));
            }
        }
        cells = samples.toArray(Cell[]::new);
    }

    public boolean matches(int x, int y) {
        return sx == x && sy == y;
    }

    private void sample(double seconds) {
        double spin = seconds * 2.2;
        for (var cell : cells) {
            int i = cell.index();
            double r = cell.radius() / Vortex.lensRadius(cell.angle(), spin);
            if (r > 1) {
                depth[i] = 0;
                continue;
            }
            depth[i] = .2 + .8 * Math.sqrt(1 - r * r);
            color[i] = Vortex.tint(r, cell.angle(), spin, seconds, 10);
        }
        sampledAt = seconds;
    }

    public void render(double seconds, double opacity) {
        if (sampledAt != seconds) sample(seconds);
        GL11.glBegin(GL11.GL_QUADS);
        for (var cell : cells) {
            int i = cell.index();
            double z = depth[i];
            if (z <= 0) continue;
            int tint = color[i];
            double x0 = cell.x0(), x1 = cell.x1(), y0 = cell.y0(), y1 = cell.y1();
            Vortex.color(tint, .55, opacity);
            GL11.glVertex3d(x0, y0, -z);
            GL11.glVertex3d(x0, y1, -z);
            GL11.glVertex3d(x1, y1, -z);
            GL11.glVertex3d(x1, y0, -z);
            Vortex.color(tint, 1, opacity);
            GL11.glVertex3d(x0, y0, z);
            GL11.glVertex3d(x1, y0, z);
            GL11.glVertex3d(x1, y1, z);
            GL11.glVertex3d(x0, y1, z);
            if (z > depth[i - 1] || z > depth[i + 1]) {
                Vortex.color(tint, .70, opacity);
                side(x0, y1, x0, y0, z, depth[i - 1]);
                side(x1, y0, x1, y1, z, depth[i + 1]);
            }
            if (z > depth[i - stride]) {
                Vortex.color(tint, .50, opacity);
                side(x0, y0, x1, y0, z, depth[i - stride]);
            }
            if (z > depth[i + stride]) {
                Vortex.color(tint, .85, opacity);
                side(x1, y1, x0, y1, z, depth[i + stride]);
            }
        }
        GL11.glEnd();
    }

    private static void side(double ax, double ay, double bx, double by, double z, double neighbor) {
        if (neighbor >= z) return;
        // Only the two exposed lips survive where another column occupies the centre.
        if (neighbor > 0) {
            band(ax, ay, bx, by, -z, -neighbor);
            band(ax, ay, bx, by, neighbor, z);
        } else {
            band(ax, ay, bx, by, -z, z);
        }
    }

    private static void band(double ax, double ay, double bx, double by, double from, double to) {
        GL11.glVertex3d(ax, ay, from);
        GL11.glVertex3d(bx, by, from);
        GL11.glVertex3d(bx, by, to);
        GL11.glVertex3d(ax, ay, to);
    }
}
