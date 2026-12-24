package dev.immersiveportals.classic.core.geom;

public record AnnulusShape(Rect2D bounds, double innerRatio) implements Shape2D {

    public static final String KIND = "ring";
    public static final int SEGMENTS = 96;

    public AnnulusShape {
        if (!(innerRatio > 0 && innerRatio < 1
            && bounds.width() > 0
            && bounds.height() > 0
            && Double.isFinite(bounds.area()))) throw new IllegalArgumentException("Invalid annulus");
    }

    public static AnnulusShape centered(double width, double height, double innerRatio) {
        return new AnnulusShape(Rect2D.centered(width, height), innerRatio);
    }

    @Override
    public String kind() {
        return KIND;
    }

    @Override
    public boolean contains(double u, double v) {
        double r2 = normalizedSquared(u - bounds.centerU(), v - bounds.centerV());
        return r2 >= innerRatio * innerRatio - 1e-12 && r2 <= 1 + 1e-12;
    }

    private double normalizedSquared(double x, double y) {
        x = 2 * x / bounds.width();
        y = 2 * y / bounds.height();
        return x * x + y * y;
    }

    @Override
    public boolean overlaps(Rect2D other) {
        if (!bounds.overlaps(other)) return false;
        double x = Math.abs(other.centerU() - bounds.centerU());
        double y = Math.abs(other.centerV() - bounds.centerV());
        double a = .5 * other.width(), b = .5 * other.height();
        return normalizedSquared(Math.max(0, x - a), Math.max(0, y - b)) < 1
            && normalizedSquared(x + a, y + b) > innerRatio * innerRatio;
    }

    @Override
    public double area() {
        return bounds.area() * (Math.PI * .25) * (1 - innerRatio * innerRatio);
    }

    /**
     * Closest distance to either rim. Solve the normal equation in the first quadrant.
     */
    public double distanceTo(double u, double v) {
        double x = Math.abs(u - bounds.centerU()), y = Math.abs(v - bounds.centerV());
        double norm = normalizedSquared(x, y);
        double scale = norm > 1 ? .5 : norm < innerRatio * innerRatio ? .5 * innerRatio : 0;
        if (scale == 0) return 0;
        if (bounds.width() >= bounds.height())
            return ellipseDistance(x, y, bounds.width() * scale, bounds.height() * scale);
        return ellipseDistance(y, x, bounds.height() * scale, bounds.width() * scale);
    }

    private static double ellipseDistance(double x, double y, double a, double b) {
        if (a == b) return Math.abs(Math.hypot(x, y) - a);
        if (x == 0) return Math.abs(y - b);
        double diff = a * a - b * b;
        if (y == 0) {
            double cos = Math.min(1, a * x / diff);
            return Math.hypot(x - a * cos, b * Math.sqrt(1 - cos * cos));
        }
        double lo = b * y, hi = a * x + lo;
        for (int i = 0; i < 44; i++) {
            double t = (lo + hi) * .5;
            double m = a * x / (t + diff), n = b * y / t;
            if (m * m + n * n > 1) lo = t;
            else hi = t;
        }
        return Math.hypot(x - a * a * x / (hi + diff), y - b * b * y / hi);
    }

    public double[] contour(boolean inner) {
        var path = new double[SEGMENTS * 2];
        double radius = inner ? innerRatio : 1;
        double a = .5 * radius * bounds.width(), b = .5 * radius * bounds.height();
        for (int i = 0; i < SEGMENTS; i++) {
            double theta = 2 * Math.PI * i / SEGMENTS;
            path[2 * i] = bounds.centerU() + a * Math.cos(theta);
            path[2 * i + 1] = bounds.centerV() + b * Math.sin(theta);
        }
        return path;
    }

    @Override
    public double[] triangles() {
        var vertices = new double[SEGMENTS * 12];
        var outer = contour(false);
        var inner = contour(true);
        for (int i = 0; i < SEGMENTS; i++) {
            int a = 2 * i, b = 2 * ((i + 1) % SEGMENTS);
            int k = i * 12;
            System.arraycopy(outer, a, vertices, k, 2);
            System.arraycopy(outer, b, vertices, k + 2, 2);
            System.arraycopy(inner, b, vertices, k + 4, 2);
            System.arraycopy(outer, a, vertices, k + 6, 2);
            System.arraycopy(inner, b, vertices, k + 8, 2);
            System.arraycopy(inner, a, vertices, k + 10, 2);
        }
        return vertices;
    }

    @Override
    public int triangleCount() {
        return SEGMENTS * 2;
    }

    @Override
    public AnnulusShape scaled(double su, double sv) {
        return new AnnulusShape(bounds.scaled(su, sv), innerRatio);
    }

    @Override
    public AnnulusShape translated(double du, double dv) {
        return new AnnulusShape(bounds.translated(du, dv), innerRatio);
    }
}
