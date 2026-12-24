// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.core.geom;

public record RectShape(Rect2D rect) implements Shape2D {

    public static final String KIND = "rect";

    public static RectShape centered(double width, double height) {
        return new RectShape(Rect2D.centered(width, height));
    }

    @Override
    public String kind() {
        return KIND;
    }

    @Override
    public boolean contains(double u, double v) {
        return rect.contains(u, v);
    }

    @Override
    public Rect2D bounds() {
        return rect;
    }

    @Override
    public double area() {
        return rect.area();
    }

    @Override
    public double[] triangles() {
        double a = rect.minU(), b = rect.minV(), c = rect.maxU(), d = rect.maxV();
        return new double[] { a, b, c, b, c, d, a, b, c, d, a, d };
    }

    @Override
    public boolean overlaps(Rect2D other) {
        return rect.overlaps(other);
    }

    @Override
    public RectShape scaled(double su, double sv) {
        return new RectShape(rect.scaled(su, sv));
    }

    @Override
    public RectShape translated(double du, double dv) {
        return new RectShape(rect.translated(du, dv));
    }

    @Override
    public boolean isRectangular() {
        return true;
    }
}
