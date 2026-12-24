// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.core.frame;

import dev.immersiveportals.classic.core.geom.CellMask2D;

public record FrameTemplate(CellMask2D interior, PlaneAxis axis, boolean includeCorners) {

    @FunctionalInterface
    public interface CellVisitor {

        void visit(int a, int b);
    }

    public static FrameTemplate of(FrameScan scan, boolean includeCorners) {
        return new FrameTemplate(scan.interior(), scan.axis(), includeCorners);
    }

    public int width() {
        return interior.width();
    }

    public int height() {
        return interior.height();
    }

    public FrameTemplate reoriented(PlaneAxis newAxis) {
        return new FrameTemplate(interior, newAxis, includeCorners);
    }

    public FrameTemplate rotatedInPlane() {
        return new FrameTemplate(interior.rotatedCcw(), axis, includeCorners);
    }

    public FrameTemplate mirrored() {
        return new FrameTemplate(interior.mirroredU(), axis, includeCorners);
    }

    public void forEachInteriorCell(CellVisitor visitor) {
        for (int j = 0; j < interior.height(); j++) {
            for (int i = 0; i < interior.width(); i++) {
                if (interior.get(i, j)) {
                    visitor.visit(i, j);
                }
            }
        }
    }

    public void forEachFrameCell(CellVisitor visitor) {
        for (int j = -1; j <= interior.height(); j++) {
            for (int i = -1; i <= interior.width(); i++) {
                if (interior.get(i, j)) {
                    continue;
                }
                boolean side = interior.get(i + 1, j) || interior.get(i - 1, j)
                    || interior.get(i, j + 1)
                    || interior.get(i, j - 1);
                boolean diag = includeCorners && (interior.get(i + 1, j + 1) || interior.get(i + 1, j - 1)
                    || interior.get(i - 1, j + 1)
                    || interior.get(i - 1, j - 1));
                if (side || diag) {
                    visitor.visit(i, j);
                }
            }
        }
    }

    public int bottomRow() {
        for (int j = 0; j < interior.height(); j++) {
            for (int i = 0; i < interior.width(); i++) {
                if (interior.get(i, j)) {
                    return j;
                }
            }
        }
        return 0;
    }
}
