// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.core.geom;

public interface Shape2D {

    String kind();

    boolean contains(double u, double v);

    Rect2D bounds();

    double area();

    double[] triangles();

    boolean overlaps(Rect2D rect);

    Shape2D scaled(double su, double sv);

    Shape2D translated(double du, double dv);

    default Shape2D forExit(double scale) {
        return scaled(-scale, scale);
    }

    default boolean isRectangular() {
        return false;
    }

    default int triangleCount() {
        return triangles().length / 6;
    }
}
