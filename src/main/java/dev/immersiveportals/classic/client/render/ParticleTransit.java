package dev.immersiveportals.classic.client.render;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.client.particle.EntityFX;
import net.minecraft.util.MathHelper;

import dev.immersiveportals.classic.client.ClientPortals;
import dev.immersiveportals.classic.core.math.Box3D;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;
import dev.immersiveportals.classic.core.portal.Traversal;

public class ParticleTransit {

    private static final Cell[] CELLS = new Cell[256];
    private static final int MAX_CROSSINGS = 8;
    private static boolean active;

    private record Cell(int dimension, int x, int y, int z, Collection<PortalSnapshot> portals) {}

    private ParticleTransit() {}

    public static void invalidate(boolean linked) {
        active = linked;
        Arrays.fill(CELLS, null);
    }

    private static Collection<PortalSnapshot> candidates(int dimension, double x, double y, double z, double dx,
        double dy, double dz) {
        if (Math.abs(dx) > 2 || Math.abs(dy) > 2 || Math.abs(dz) > 2) {
            var start = new Vec3D(x, y, z);
            return ClientPortals.source()
                .portalsIn(Integer.toString(dimension), Box3D.of(start, start.add(new Vec3D(dx, dy, dz))));
        }
        // Nearby fragments usually share one section. Include the possible motion beyond its edges.
        int cx = MathHelper.floor_double(x) >> 4;
        int cy = MathHelper.floor_double(y) >> 4;
        int cz = MathHelper.floor_double(z) >> 4;
        int index = (cx * 73 ^ cy * 151 ^ cz * 199 ^ dimension) & (CELLS.length - 1);
        var cell = CELLS[index];
        if (cell == null || cell.dimension() != dimension || cell.x() != cx || cell.y() != cy || cell.z() != cz) {
            var area = new Box3D(cx * 16 - 2, cy * 16 - 2, cz * 16 - 2, cx * 16 + 18, cy * 16 + 18, cz * 16 + 18);
            var portals = ClientPortals.source()
                .portalsIn(Integer.toString(dimension), area);
            cell = new Cell(dimension, cx, cy, cz, portals.isEmpty() ? List.of() : portals);
            CELLS[index] = cell;
        }
        return cell.portals();
    }

    public static boolean move(EntityFX particle, int dimension, double x, double y, double z) {
        if (!active || particle.isDead) return false;
        double dx = particle.posX - x, dy = particle.posY - y, dz = particle.posZ - z;
        double length = dx * dx + dy * dy + dz * dz;
        if (!(length > 1e-14 && length <= 1024 * 1024)) return false;
        var nearby = candidates(dimension, x, y, z, dx, dy, dz);
        if (nearby.isEmpty()) return false;
        var from = new Vec3D(x, y, z);
        var to = new Vec3D(particle.posX, particle.posY, particle.posZ);
        boolean moved = false;
        for (int step = 0; step < MAX_CROSSINGS; step++) {
            var hit = Traversal
                .firstCrossing(
                    nearby,
                    from,
                    to,
                    p -> !p.hasFlag(PortalFlags.MIRROR) && !p.hasFlag(PortalFlags.CLOSING),
                    0)
                .orElse(null);
            if (hit == null) break;
            var portal = hit.portal();
            var warp = portal.warp();
            var end = warp.applyPoint(to);
            int next = Integer.parseInt(portal.targetDimension());
            var target = ClientPortals.terrain()
                .loadedWorld(
                    Minecraft.getMinecraft(),
                    next,
                    MathHelper.floor_double(end.x()),
                    MathHelper.floor_double(end.y()),
                    MathHelper.floor_double(end.z()));
            if (target == null) break;
            var entry = from.lerp(to, hit.fraction());
            var exit = warp.applyPoint(entry);
            var velocity = warp.applyVector(new Vec3D(particle.motionX, particle.motionY, particle.motionZ));
            particle.setWorld(target);
            particle.dimension = next;
            particle.setPosition(end.x(), end.y(), end.z());
            particle.prevPosX = particle.lastTickPosX = exit.x();
            particle.prevPosY = particle.lastTickPosY = exit.y();
            particle.prevPosZ = particle.lastTickPosZ = exit.z();
            particle.motionX = velocity.x();
            particle.motionY = velocity.y();
            particle.motionZ = velocity.z();
            particle.onGround = false;
            particle.isCollidedHorizontally = false;
            particle.isCollidedVertically = false;
            particle.isCollided = false;
            moved = true;
            if (exit.distanceSquaredTo(end) < 1e-14) break;
            from = exit.lerp(end, 1e-7);
            to = end;
            nearby = candidates(
                next,
                from.x(),
                from.y(),
                from.z(),
                end.x() - from.x(),
                end.y() - from.y(),
                end.z() - from.z());
            if (nearby.isEmpty()) break;
        }
        return moved;
    }
}
