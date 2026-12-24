// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.core.geom;

public record Rect2D(double minU, double minV, double maxU, double maxV) {

    public Rect2D {
        if (!(maxU >= minU) || !(maxV >= minV)) {
            throw new IllegalArgumentException("inverted rect " + minU + "," + minV + " → " + maxU + "," + maxV);
        }
    }

    public static Rect2D centered(double width, double height) {
        return new Rect2D(-width * 0.5, -height * 0.5, width * 0.5, height * 0.5);
    }

    public double width() {
        return maxU - minU;
    }

    public double height() {
        return maxV - minV;
    }

    public double area() {
        return width() * height();
    }

    public double centerU() {
        return (minU + maxU) * 0.5;
    }

    public double centerV() {
        return (minV + maxV) * 0.5;
    }

    public boolean contains(double u, double v) {
        return u >= minU && u <= maxU && v >= minV && v <= maxV;
    }

    public boolean overlaps(Rect2D o) {
        return minU < o.maxU && maxU > o.minU && minV < o.maxV && maxV > o.minV;
    }

    public Rect2D union(Rect2D o) {
        return new Rect2D(
            Math.min(minU, o.minU),
            Math.min(minV, o.minV),
            Math.max(maxU, o.maxU),
            Math.max(maxV, o.maxV));
    }

    public Rect2D scaled(double su, double sv) {
        double a = minU * su, b = maxU * su, c = minV * sv, d = maxV * sv;
        return new Rect2D(Math.min(a, b), Math.min(c, d), Math.max(a, b), Math.max(c, d));
    }

    public Rect2D translated(double du, double dv) {
        return new Rect2D(minU + du, minV + dv, maxU + du, maxV + dv);
    }

    public Rect2D inflate(double d) {
        return new Rect2D(minU - d, minV - d, maxU + d, maxV + d);
    }
}
