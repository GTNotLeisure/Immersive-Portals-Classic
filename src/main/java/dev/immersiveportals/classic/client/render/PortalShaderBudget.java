package dev.immersiveportals.classic.client.render;

public class PortalShaderBudget {

    private PortalShaderBudget() {}

    public static int limit(int total, int free, int resident, int configured, int maxTextureSize) {
        int automatic = total > 0 ? Math.min(2048, total / 5) : maxTextureSize >= 16384 ? 640 : 384;
        int limit = configured > 0 ? configured : automatic;
        if (free < 0) return limit;
        // Keep room for the host, Voxy and other mods. Include our existing allocations in the total
        // to avoid reducing the budget a second time when the driver reports less free memory.
        int reserve = Math.max(384, Math.min(1024, total / 8));
        return Math.max(0, Math.min(limit, resident + free - reserve));
    }

    public static int estimate(int width, int height, int shadow) {
        // Double-buffered color targets, depth copies, output, and a separate fixed-size shadow atlas.
        long screenBytes = 192L * width * height;
        long shadowBytes = 32L * shadow * shadow;
        return 32 + (int) ((screenBytes + shadowBytes + 0xfffff) >> 20);
    }

    public static int shift(int width, int height, int shadow, int remaining, int maxTextureSize, int minimum) {
        if (shadow > maxTextureSize) return -1;
        for (int shift = minimum; shift <= 2; shift++) {
            int w = width >> shift, h = height >> shift;
            if (w < 16 || h < 16) break;
            if (w <= maxTextureSize && h <= maxTextureSize && estimate(w, h, shadow) <= remaining) return shift;
        }
        return -1;
    }

    public static class Sizing {

        private int current = -1;
        private int pending = -1;
        private long since;

        public int accept(int shift, long now, boolean immediate) {
            if (current < 0 || current == shift || immediate) {
                pending = -1;
                return current = shift;
            }
            if (pending != shift) {
                pending = shift;
                since = now;
            }
            if (now - since >= (shift < current ? 100_000_000L : 350_000_000L)) {
                current = shift;
                pending = -1;
            }
            return current;
        }
    }
}
