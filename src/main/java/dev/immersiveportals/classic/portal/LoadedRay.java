package dev.immersiveportals.classic.portal;

import net.minecraft.util.MathHelper;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.world.World;

import dev.immersiveportals.classic.core.math.Vec3D;

public record LoadedRay(MovingObjectPosition hit, boolean complete) {

    public interface Coverage {

        boolean ipclassic$hasSection(int x, int y, int z);
    }

    public static LoadedRay trace(World world, Vec3D start, Vec3D end) {
        double cut = loaded(world, start, end);
        if (cut <= 0) return new LoadedRay(null, false);
        var target = cut >= 1 ? end : start.lerp(end, Math.max(0, cut - 1e-6));
        // Vanilla stops after 200 voxel transitions, even when the remaining path is loaded.
        int pieces = Math.max(1, (int) Math.ceil(start.distanceTo(target) / 96));
        var from = start;
        for (int i = 1; i <= pieces; i++) {
            var to = i == pieces ? target : start.lerp(target, (double) i / pieces);
            var hit = world.func_147447_a(PortalRay.vector(from), PortalRay.vector(to), false, true, false);
            if (hit != null) return new LoadedRay(hit, true);
            from = to;
        }
        return new LoadedRay(null, cut >= 1);
    }

    public static boolean present(World world, int x, int y, int z) {
        if (y < 0 || y > 255) return false;
        return section(world, x >> 4, y >> 4, z >> 4);
    }

    private static boolean section(World world, int x, int y, int z) {
        if (world instanceof Coverage coverage) return coverage.ipclassic$hasSection(x, y, z);
        var provider = world.getChunkProvider();
        return provider.chunkExists(x, z) && (!world.isRemote || !provider.provideChunk(x, z)
            .isEmpty());
    }

    private static int column(double coord) {
        return MathHelper.floor_double(coord) >> 4;
    }

    private static double border(double start, double delta, int column) {
        return delta == 0 ? Double.POSITIVE_INFINITY : (16.0 * (column + (delta > 0 ? 1 : 0)) - start) / delta;
    }

    public static double loaded(World world, Vec3D start, Vec3D end) {
        if (!start.isFinite() || !end.isFinite() || start.distanceSquaredTo(end) > 1024 * 1024) return 0;
        int x = column(start.x()), y = column(start.y()), z = column(start.z());
        int ex = column(end.x()), ey = world instanceof Coverage ? column(end.y()) : y, ez = column(end.z());
        int sx = Integer.compare(ex, x), sy = Integer.compare(ey, y), sz = Integer.compare(ez, z);
        if (!section(world, x, y, z)) return 0;
        double dx = end.x() - start.x(), dy = end.y() - start.y(), dz = end.z() - start.z();
        while (x != ex || y != ey || z != ez) {
            double tx = x == ex ? Double.POSITIVE_INFINITY : border(start.x(), dx, x);
            double ty = y == ey ? Double.POSITIVE_INFINITY : border(start.y(), dy, y);
            double tz = z == ez ? Double.POSITIVE_INFINITY : border(start.z(), dz, z);
            double entry = Math.min(tx, Math.min(ty, tz));
            // Include adjacent cells at tied boundaries, irrespective of vanilla's axis order.
            int axes = (tx <= entry + 1e-10 ? 1 : 0) | (ty <= entry + 1e-10 ? 2 : 0) | (tz <= entry + 1e-10 ? 4 : 0);
            for (int mask = axes; mask != 0; mask = (mask - 1) & axes) {
                if (!section(
                    world,
                    x + ((mask & 1) != 0 ? sx : 0),
                    y + ((mask & 2) != 0 ? sy : 0),
                    z + ((mask & 4) != 0 ? sz : 0))) return Math.max(0, Math.min(Math.nextDown(1.0), entry));
            }
            if ((axes & 1) != 0) x += sx;
            if ((axes & 2) != 0) y += sy;
            if ((axes & 4) != 0) z += sz;
        }
        return 1;
    }
}
