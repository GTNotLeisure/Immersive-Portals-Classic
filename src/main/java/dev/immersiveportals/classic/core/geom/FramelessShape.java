package dev.immersiveportals.classic.core.geom;

public record FramelessShape(Rect2D bounds, int range, boolean centered, boolean mounted, boolean exitMounted)
    implements Shape2D {

    public static final String KIND = "frameless";
    public static final int LONG_RANGE = 120;
    public static final double ADMISSION = .85;
    private static final int SEGMENTS = 96;

    public FramelessShape {
        if (!(bounds.width() > 0 && bounds.height() > 0 && Double.isFinite(bounds.area()))
            || range != LONG_RANGE && (range < 3 || range > 12)) throw new IllegalArgumentException("Invalid envelope");
    }

    public static FramelessShape doorway(double width, double height, int range, boolean centered, boolean mounted,
        boolean exitMounted) {
        return new FramelessShape(
            Rect2D.centered(width + 3, centered ? height + 3 : height * 1.24),
            range,
            centered,
            mounted,
            exitMounted);
    }

    public double radiusU() {
        return bounds.width() * .5;
    }

    public double radiusV() {
        return bounds.height() * .5;
    }

    public double radiusN() {
        return mounted ? 0 : Math.max(2, Math.min(5, .65 * Math.min(radiusU(), 1.35 * radiusV())));
    }

    public double bottom() {
        return centered ? -radiusV() : -radiusV() * (.42 / .62);
    }

    public double depthFactor(double relativeV) {
        if (centered || mounted) return 1;
        double t = Math.max(0, Math.min(1, (relativeV + .70) / .45));
        return .30 + .70 * t * t * (3 - 2 * t);
    }

    @Override
    public String kind() {
        return KIND;
    }

    @Override
    public boolean contains(double u, double v) {
        double dy = v - bounds.centerV();
        if (dy < bottom() - 1e-8) return false;
        double x = (u - bounds.centerU()) / radiusU(), y = dy / radiusV();
        return x * x + y * y <= ADMISSION * ADMISSION + 1e-12;
    }

    @Override
    public boolean overlaps(Rect2D other) {
        double cx = bounds.centerU(), cy = bounds.centerV();
        double floor = cy + bottom();
        if (other.maxV() <= floor || !bounds.overlaps(other)) return false;
        double u = Math.max(other.minU(), Math.min(other.maxU(), cx));
        double v = Math.max(other.minV(), Math.min(other.maxV(), cy));
        return contains(u, v);
    }

    private double startAngle() {
        return centered ? -Math.PI * .5 : Math.asin(bottom() / (ADMISSION * radiusV()));
    }

    @Override
    public double area() {
        double angle = Math.PI - 2 * startAngle();
        return radiusU() * radiusV() * ADMISSION * ADMISSION * (angle - Math.sin(angle)) * .5;
    }

    public double[] contour() {
        double start = startAngle();
        int n = centered ? SEGMENTS : SEGMENTS + 1;
        double[] vertices = new double[2 * n];
        for (int i = 0; i < n; i++) {
            double theta = start + i * (Math.PI - 2 * start) / SEGMENTS;
            vertices[2 * i] = bounds.centerU() + radiusU() * ADMISSION * Math.cos(theta);
            vertices[2 * i + 1] = bounds.centerV() + radiusV() * ADMISSION * Math.sin(theta);
        }
        return vertices;
    }

    @Override
    public double[] triangles() {
        var outline = contour();
        var mesh = new double[outline.length * 3];
        for (int i = 0; i < outline.length; i += 2) {
            int k = i * 3, j = (i + 2) % outline.length;
            mesh[k] = bounds.centerU();
            mesh[k + 1] = bounds.centerV();
            mesh[k + 2] = outline[i];
            mesh[k + 3] = outline[i + 1];
            mesh[k + 4] = outline[j];
            mesh[k + 5] = outline[j + 1];
        }
        return mesh;
    }

    @Override
    public int triangleCount() {
        return centered ? SEGMENTS : SEGMENTS + 1;
    }

    @Override
    public FramelessShape scaled(double su, double sv) {
        return new FramelessShape(bounds.scaled(su, sv), range, centered, mounted, exitMounted);
    }

    @Override
    public FramelessShape forExit(double scale) {
        return new FramelessShape(bounds.scaled(-scale, scale), range, centered, exitMounted, mounted);
    }

    @Override
    public FramelessShape translated(double du, double dv) {
        return new FramelessShape(bounds.translated(du, dv), range, centered, mounted, exitMounted);
    }
}
