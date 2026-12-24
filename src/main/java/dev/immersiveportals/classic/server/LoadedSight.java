package dev.immersiveportals.classic.server;

import net.minecraft.util.MathHelper;
import net.minecraft.world.WorldServer;

import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.portal.PortalRay;

public class LoadedSight {

    private static final double LIMIT = 29999984;
    private static final double CORNER_EPSILON = 1e-7;

    private LoadedSight() {}

    public static boolean loaded(WorldServer world, Vec3D start, Vec3D end, double reach) {
        if (!start.isFinite() || !end.isFinite()
            || !(reach >= 0 && reach <= 128)
            || start.distanceSquaredTo(end) > reach * reach
            || Math.abs(start.x()) >= LIMIT
            || Math.abs(start.z()) >= LIMIT
            || Math.abs(end.x()) >= LIMIT
            || Math.abs(end.z()) >= LIMIT) return false;
        int x = MathHelper.floor_double(start.x()) >> 4, z = MathHelper.floor_double(start.z()) >> 4;
        if (Cell.loadedColumn(world, x, z) == null) return false;
        int lastX = MathHelper.floor_double(end.x()) >> 4, lastZ = MathHelper.floor_double(end.z()) >> 4;
        if (x == lastX && z == lastZ) return true;
        int sx = Integer.compare(lastX, x), sz = Integer.compare(lastZ, z);
        double dx = end.x() - start.x(), dz = end.z() - start.z();
        double minimum = Math.min(Math.abs(dx), Math.abs(dz));
        while (x != lastX || z != lastZ) {
            double tx = x == lastX ? Double.POSITIVE_INFINITY : ((sx > 0 ? x + 1 : x) * 16.0 - start.x()) / dx;
            double tz = z == lastZ ? Double.POSITIVE_INFINITY : ((sz > 0 ? z + 1 : z) * 16.0 - start.z()) / dz;
            if (x != lastX && z != lastZ && Math.abs(tx - tz) * minimum <= CORNER_EPSILON) {
                // Floating point rounding in the native voxel walk can visit either edge of a corner.
                if (Cell.loadedColumn(world, x + sx, z) == null || Cell.loadedColumn(world, x, z + sz) == null)
                    return false;
                x += sx;
                z += sz;
            } else if (tx < tz) x += sx;
            else z += sz;
            if (Cell.loadedColumn(world, x, z) == null) return false;
        }
        return true;
    }

    public static boolean clear(WorldServer world, Vec3D start, Vec3D end, double reach) {
        if (!loaded(world, start, end, reach)) return false;
        // A 128-block diagonal can cross more than vanilla's 200 voxel boundaries.
        if (Math.abs(start.x() - end.x()) + Math.abs(start.y() - end.y()) + Math.abs(start.z() - end.z()) > 190) {
            var middle = start.lerp(end, .5);
            if (world.rayTraceBlocks(PortalRay.vector(start), PortalRay.vector(middle)) != null
                || !loaded(world, middle, end, reach)) return false;
            start = middle;
        }
        return world.rayTraceBlocks(PortalRay.vector(start), PortalRay.vector(end)) == null;
    }
}
