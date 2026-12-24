// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.core.frame;

import java.util.ArrayList;
import java.util.List;

public record Placement(FrameTemplate template, int minA, int minB, int plane, boolean forced, double score) {

    public List<int[]> interiorCells() {
        List<int[]> out = new ArrayList<>();
        PlaneAxis ax = template.axis();
        template.forEachInteriorCell((a, b) -> out.add(world(ax, minA + a, minB + b, plane)));
        return out;
    }

    public List<int[]> frameCells() {
        List<int[]> out = new ArrayList<>();
        PlaneAxis ax = template.axis();
        template.forEachFrameCell((a, b) -> out.add(world(ax, minA + a, minB + b, plane)));
        return out;
    }

    public List<int[]> clearanceCells() {
        List<int[]> out = new ArrayList<>();
        PlaneAxis ax = template.axis();
        if (ax.isVertical()) {
            template.forEachInteriorCell((a, b) -> {
                for (int d = 1; d <= 2; d++) {
                    out.add(world(ax, minA + a, minB + b, plane + d));
                    out.add(world(ax, minA + a, minB + b, plane - d));
                }
            });
        } else {
            template.forEachInteriorCell((a, b) -> {
                out.add(world(ax, minA + a, minB + b, plane + 1));
                out.add(world(ax, minA + a, minB + b, plane + 2));
            });
        }
        return out;
    }

    public List<int[]> platformCells() {
        List<int[]> out = new ArrayList<>();
        PlaneAxis ax = template.axis();
        if (!ax.isVertical() || !forced) {
            return out;
        }
        int row = template.bottomRow();
        template.forEachInteriorCell((a, b) -> {
            if (b != row) {
                return;
            }
            for (int d = 1; d <= 2; d++) {
                out.add(world(ax, minA + a, minB + b - 1, plane + d));
                out.add(world(ax, minA + a, minB + b - 1, plane - d));
            }
        });
        return out;
    }

    public FrameScan asScan() {
        return new FrameScan(template.axis(), minA, minB, plane, template.interior());
    }

    private static int[] world(PlaneAxis ax, int a, int b, int c) {
        return new int[] { ax.worldX(a, b, c), ax.worldY(a, b, c), ax.worldZ(a, b, c) };
    }
}
