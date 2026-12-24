package dev.immersiveportals.classic.frameless;

import java.util.UUID;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.ForgeDirection;

import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.frameless.DoorReply.Status;
import dev.immersiveportals.classic.server.PlacementColumns;
import dev.immersiveportals.classic.server.PortalStreaming;

public class DoorSearch implements AutoCloseable {

    private static final int SEARCH_RADIUS = 12;
    private static final int VERTICAL = 36;
    private PlacementColumns columns;
    private final DoorSite source;
    private final DoorSettings settings;
    private final int dimension;
    private final UUID ignored;
    private DoorCandidates candidates;
    private int minY;
    private int maxY;
    private DoorSite result;
    private boolean done;
    private Status status = Status.BUSY;

    public DoorSearch(DoorSite site, DoorSettings settings, int dimension, UUID ignored) {
        this.source = site;
        this.settings = settings;
        this.dimension = dimension;
        this.ignored = ignored;
    }

    public DoorSite site() {
        return result;
    }

    public Status status() {
        return status;
    }

    private boolean ready(DoorSite site, long deadline) {
        var footprint = new DoorFootprint(site, settings, DoorSite.centered(source, site));
        int rx = footprint.radiusX(0), rz = footprint.radiusZ(0);
        int dx = site.face().offsetX * 2, dz = site.face().offsetZ * 2;
        return columns.ready(
            site.x() - rx + Math.min(0, dx),
            site.z() - rz + Math.min(0, dz),
            site.x() + rx + Math.max(0, dx),
            site.z() + rz + Math.max(0, dz),
            deadline);
    }

    private DoorSite counterpart(WorldServer world, WorldServer target, int grid) {
        double ratio = world.provider.getMovementFactor() / target.provider.getMovementFactor();
        if (!(ratio > 0) || !Double.isFinite(ratio)) return null;
        var base = source.base();
        var point = base.mul(ratio);
        int x = limit(point.x()), z = limit(point.z());
        if (source.floating()) {
            var frame = source.frame(settings, true)
                .reversed()
                .movedTo(new Vec3D(x + .5, base.y(), z + .5));
            var site = DoorAim.snap(DoorSite.floating(dimension, frame), point, grid);
            var footprint = new DoorFootprint(site, settings, true);
            int below = site.y() - footprint.minY();
            minY = below + 1;
            maxY = target.getActualHeight() - footprint.height() + below - 1;
            if (minY > maxY) return null;
            int y = Math.max(minY, Math.min(site.y(), maxY));
            return site.offset(0, y - site.y(), 0);
        }
        minY = 1;
        maxY = target.getActualHeight() - settings.height() - 3;
        int y = Math.max(2, Math.min(source.y(), maxY));
        var site = source.horizontal() ? new DoorSite(dimension, x, y, z, ForgeDirection.UP, source.up(), true)
            : new DoorSite(
                dimension,
                x,
                y,
                z,
                source.face()
                    .getOpposite(),
                ForgeDirection.UP,
                false);
        return DoorAim.snap(site, point, grid);
    }

    private static int limit(double value) {
        return (int) Math.floor(Math.max(-29998900, Math.min(29998900, value)));
    }

    public boolean step(EntityPlayerMP player, long deadline) {
        if (done) return true;
        if (!DoorAccess.enabled(dimension)) return finish(Status.WORLD);
        if (columns != null && !columns.active()) return finish(Status.WORLD);
        var target = PortalStreaming.tickets()
            .prepareWorld(dimension);
        if (target == null) return false;
        if (columns == null) columns = new PlacementColumns(target);
        if (candidates == null) {
            var stack = player.getHeldItem();
            int grid = DoorTool.isTuner(stack) ? 2 : DoorTool.grid(stack);
            var origin = counterpart(player.getServerForPlayer(), target, grid);
            if (origin == null) return finish(Status.WORLD);
            candidates = new DoorCandidates(origin, SEARCH_RADIUS, VERTICAL);
        }
        do {
            var candidate = candidates.current();
            if (candidate == null) return finish(Status.BLOCKED);
            if (candidates.columnStart() && !ready(candidate, deadline)) return false;
            if (candidate.y() >= minY && candidate.y() <= maxY) {
                if (target.blockExists(candidate.x(), candidate.y(), candidate.z()) && eligible(target, candidate)
                    && DoorAccess.inspect(player, candidate, settings, DoorSite.centered(source, candidate), ignored)
                        == Status.OK) {
                    result = candidate;
                    return finish(Status.OK);
                }
            }
            candidates.advance();
        } while (System.nanoTime() - deadline < 0);
        return false;
    }

    private boolean eligible(WorldServer target, DoorSite site) {
        if (site.floating()) return true;
        if (!DoorSpace.standing(target, site.x(), site.y(), site.z())) return false;
        if (site.horizontal()) return DoorSpace.flat(target, site, settings, false);
        var n = site.face();
        for (int i = 1; i <= 2; i++) {
            int x = site.x() + n.offsetX * i, z = site.z() + n.offsetZ * i;
            if (!DoorSpace.standing(target, x, site.y(), z)) return false;
        }
        return true;
    }

    private boolean finish(Status outcome) {
        done = true;
        status = outcome;
        return true;
    }

    @Override
    public void close() {
        if (columns != null) columns.close();
    }
}
