// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.core.geom;

import java.util.ArrayList;
import java.util.List;

public record RectUnionShape(List<Rect2D> parts, Rect2D bounds) implements Shape2D {

    public static final String KIND = "rect_union";

    public RectUnionShape {
        if (parts.isEmpty()) {
            throw new IllegalArgumentException("empty shape");
        }
        parts = List.copyOf(parts);
        Rect2D actual = parts.get(0);
        for (int i = 1; i < parts.size(); i++) actual = actual.union(parts.get(i));
        if (!actual.equals(bounds)) throw new IllegalArgumentException("Inconsistent union bounds");
    }

    public static RectUnionShape of(List<Rect2D> parts) {
        Rect2D b = parts.get(0);
        for (int i = 1; i < parts.size(); i++) {
            b = b.union(parts.get(i));
        }
        return new RectUnionShape(parts, b);
    }

    @Override
    public String kind() {
        return KIND;
    }

    @Override
    public boolean contains(double u, double v) {
        if (!bounds.contains(u, v)) {
            return false;
        }
        for (Rect2D r : parts) {
            if (r.contains(u, v)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public double area() {
        double a = 0;
        for (Rect2D r : parts) {
            a += r.area();
        }
        return a;
    }

    @Override
    public double[] triangles() {
        double[] out = new double[parts.size() * 12];
        int i = 0;
        for (Rect2D r : parts) {
            double a = r.minU(), b = r.minV(), c = r.maxU(), d = r.maxV();
            out[i++] = a;
            out[i++] = b;
            out[i++] = c;
            out[i++] = b;
            out[i++] = c;
            out[i++] = d;
            out[i++] = a;
            out[i++] = b;
            out[i++] = c;
            out[i++] = d;
            out[i++] = a;
            out[i++] = d;
        }
        return out;
    }

    @Override
    public boolean overlaps(Rect2D rect) {
        if (!bounds.overlaps(rect)) {
            return false;
        }
        for (Rect2D r : parts) {
            if (r.overlaps(rect)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public RectUnionShape scaled(double su, double sv) {
        List<Rect2D> out = new ArrayList<>(parts.size());
        for (Rect2D r : parts) {
            out.add(r.scaled(su, sv));
        }
        return new RectUnionShape(out, bounds.scaled(su, sv));
    }

    @Override
    public RectUnionShape translated(double du, double dv) {
        List<Rect2D> out = new ArrayList<>(parts.size());
        for (Rect2D r : parts) {
            out.add(r.translated(du, dv));
        }
        return new RectUnionShape(out, bounds.translated(du, dv));
    }

    @Override
    public boolean isRectangular() {
        return parts.size() == 1;
    }
}
