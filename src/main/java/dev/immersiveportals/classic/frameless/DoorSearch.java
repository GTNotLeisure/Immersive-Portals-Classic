package dev.immersiveportals.classic.frameless;

import java.util.UUID;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.ForgeDirection;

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

    private DoorSite counterpart(WorldServer world, WorldServer target) {
        double ratio = world.provider.getMovementFactor() / target.provider.getMovementFactor();
        if (!(ratio > 0) || !Double.isFinite(ratio)) return null;
        int x = limit(
            source.base()
                .x() * ratio),
            z = limit(
                source.base()
                    .z() * ratio);
        int y = Math.max(2, Math.min(source.y(), target.getActualHeight() - settings.height() - 3));
        if (source.horizontal()) {
            return new DoorSite(dimension, x, y, z, ForgeDirection.UP, source.up(), true);
        }
        return new DoorSite(
            dimension,
            x,
            y,
            z,
            source.face()
                .getOpposite(),
            ForgeDirection.UP,
            false);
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
            var origin = counterpart(player.getServerForPlayer(), target);
            if (origin == null) return finish(Status.WORLD);
            candidates = new DoorCandidates(origin, SEARCH_RADIUS, VERTICAL);
        }
        do {
            var candidate = candidates.current();
            if (candidate == null) return finish(Status.BLOCKED);
            if (candidates.columnStart() && !ready(candidate, deadline)) return false;
            if (candidate.y() >= 1 && candidate.y() + settings.height() + 2 < target.getActualHeight()) {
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
