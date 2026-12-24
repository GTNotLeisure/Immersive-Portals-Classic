// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.core.geom;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;

public class CellMask2D {

    private final int width;
    private final int height;
    private final BitSet bits;

    public CellMask2D(int width, int height) {
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("mask size " + width + "x" + height);
        }
        this.width = width;
        this.height = height;
        this.bits = new BitSet(width * height);
    }

    public static CellMask2D filled(int width, int height) {
        CellMask2D m = new CellMask2D(width, height);
        m.bits.set(0, width * height);
        return m;
    }

    public int width() {
        return width;
    }

    public int height() {
        return height;
    }

    public boolean get(int x, int y) {
        return x >= 0 && y >= 0 && x < width && y < height && bits.get(y * width + x);
    }

    public void set(int x, int y, boolean value) {
        if (x < 0 || y < 0 || x >= width || y >= height) {
            throw new IndexOutOfBoundsException(x + "," + y);
        }
        bits.set(y * width + x, value);
    }

    public int count() {
        return bits.cardinality();
    }

    public boolean isFullRectangle() {
        return count() == width * height;
    }

    public CellMask2D rotatedCcw() {
        CellMask2D r = new CellMask2D(height, width);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                if (get(x, y)) {
                    r.set(height - 1 - y, x, true);
                }
            }
        }
        return r;
    }

    public CellMask2D mirroredU() {
        CellMask2D r = new CellMask2D(width, height);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                if (get(x, y)) {
                    r.set(width - 1 - x, y, true);
                }
            }
        }
        return r;
    }

    public CellMask2D mirroredV() {
        CellMask2D r = new CellMask2D(width, height);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                if (get(x, y)) {
                    r.set(x, height - 1 - y, true);
                }
            }
        }
        return r;
    }

    public List<int[]> greedyRectangles() {
        BitSet used = new BitSet(width * height);
        List<int[]> out = new ArrayList<>();
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                if (!get(x, y) || used.get(y * width + x)) {
                    continue;
                }
                int w = 1;
                while (x + w < width && get(x + w, y) && !used.get(y * width + x + w)) {
                    w++;
                }
                int h = 1;
                outer: while (y + h < height) {
                    for (int k = 0; k < w; k++) {
                        if (!get(x + k, y + h) || used.get((y + h) * width + x + k)) {
                            break outer;
                        }
                    }
                    h++;
                }
                for (int yy = y; yy < y + h; yy++) {
                    used.set(yy * width + x, yy * width + x + w);
                }
                out.add(new int[] { x, y, w, h });
            }
        }
        return out;
    }

    public Shape2D toShape(double originU, double originV) {
        if (count() == 0) {
            throw new IllegalStateException("empty mask");
        }
        List<int[]> rects = greedyRectangles();
        if (rects.size() == 1) {
            int[] r = rects.get(0);
            return new RectShape(
                new Rect2D(r[0] - originU, r[1] - originV, r[0] + r[2] - originU, r[1] + r[3] - originV));
        }
        List<Rect2D> parts = new ArrayList<>(rects.size());
        for (int[] r : rects) {
            parts.add(new Rect2D(r[0] - originU, r[1] - originV, r[0] + r[2] - originU, r[1] + r[3] - originV));
        }
        return RectUnionShape.of(parts);
    }

    public Shape2D toCenteredShape() {
        return toShape(width * 0.5, height * 0.5);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof CellMask2D m && m.width == width && m.height == height && m.bits.equals(bits);
    }

    @Override
    public int hashCode() {
        return (width * 31 + height) * 31 + bits.hashCode();
    }
}
