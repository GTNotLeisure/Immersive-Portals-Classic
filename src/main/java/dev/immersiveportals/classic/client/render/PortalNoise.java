package dev.immersiveportals.classic.client.render;

public class PortalNoise {

    private static final ThreadLocal<PortalNoise> EDGES = ThreadLocal.withInitial(PortalNoise::new);
    private final Lattice coarse = new Lattice();
    private final Lattice fine = new Lattice();

    private PortalNoise() {}

    public static double smooth(double value) {
        double x = Math.max(0, Math.min(1, value));
        return x * x * (3 - 2 * x);
    }

    public static double cell(int a, int b, int c) {
        int h = a * 754391 + b * 19349663 + c * 83492791;
        h = (h ^ h >>> 16) * 0x7feb352d;
        h = (h ^ h >>> 15) * 0x846ca68b;
        return ((h ^ h >>> 16) >>> 8) * (1.0 / 16777216);
    }

    private static double row(int a, int b, int c, double f) {
        double x = cell(a, b, c);
        return x + (cell(a + 1, b, c) - x) * f;
    }

    private static double plane(int a, int b, int c, double x, double y) {
        double p = row(a, b, c, x);
        return p + (row(a, b + 1, c, x) - p) * y;
    }

    public static double field(double x, double y, double z) {
        int a = (int) Math.floor(x), b = (int) Math.floor(y), c = (int) Math.floor(z);
        double u = smooth(x - a), v = smooth(y - b);
        double p = plane(a, b, c, u, v);
        return p + (plane(a, b, c + 1, u, v) - p) * smooth(z - c);
    }

    private static class Lattice {

        private final double[] corners = new double[8];
        private boolean ready;
        private int x;
        private int y;
        private int z;

        private double sample(double u, double v, double w) {
            int a = (int) Math.floor(u), b = (int) Math.floor(v), c = (int) Math.floor(w);
            if (!ready || x != a || y != b || z != c) {
                for (int i = 0; i < corners.length; i++) {
                    corners[i] = cell(a + (i & 1), b + (i >> 1 & 1), c + (i >> 2));
                }
                ready = true;
                x = a;
                y = b;
                z = c;
            }
            double du = smooth(u - a), dv = smooth(v - b);
            double low = plane(0, du, dv);
            return low + (plane(4, du, dv) - low) * smooth(w - c);
        }

        private double plane(int index, double u, double v) {
            double near = corners[index] + (corners[index + 1] - corners[index]) * u;
            double far = corners[index + 2] + (corners[index + 3] - corners[index + 2]) * u;
            return near + (far - near) * v;
        }
    }

    public static double edgeRadius(double x, double y, double z, double seconds) {
        var noise = EDGES.get();
        double coarse = noise.coarse.sample(.55 * x, .55 * y + .30 * seconds, .55 * z);
        double fine = noise.fine.sample(2.1 * x, 2.1 * y - .60 * seconds, 2.1 * z);
        return .70 + .21 * coarse + .09 * fine;
    }
}
