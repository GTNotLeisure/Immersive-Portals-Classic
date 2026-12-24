package dev.immersiveportals.classic.server;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.block.Block;
import net.minecraft.block.BlockRailBase;
import net.minecraft.block.BlockRedstoneWire;
import net.minecraft.init.Blocks;
import net.minecraft.util.Direction;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.util.ForgeDirection;

import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalConnections.Link;
import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.api.PortalStructure;
import dev.immersiveportals.classic.config.PortalConfig;

public class PortalSignals {

    private record Cell(int dimension, int x, int y, int z, ForgeDirection side) {

        private WorldServer loaded() {
            var world = DimensionManager.getWorld(dimension);
            return ready(world, x, y, z) ? world : null;
        }
    }

    private record Signal(Cell other, long power, Block source, PortalFace face) {}

    /*
     * An added face or a replaced world can invalidate a route while the original face still exists.
     */
    private record Revision(PortalRegistry registry, long portals, long worlds) {

        private static Revision capture(WorldServer world) {
            var registry = PortalRegistry.get(world);
            return new Revision(
                registry,
                registry.revision(),
                PortalStreaming.tickets()
                    .worldRevision());
        }

        private boolean current(WorldServer world, int x, int y, int z, ForgeDirection side, Link link) {
            if (registry.revision() == portals && PortalStreaming.tickets()
                .worldRevision() == worlds) return true;
            return link.sameRoute(PortalNeighbors.open(world, x, y, z, side));
        }
    }

    private static final Map<Cell, Signal> LINKS = new LinkedHashMap<>();
    private static final Map<Cell, Block> PENDING = new LinkedHashMap<>();
    private static boolean reading;
    private static boolean connecting;
    private static boolean deliver;
    private static long nextWarning;

    private PortalSignals() {}

    public static int power(WorldServer world, int x, int y, int z, int side, boolean strong) {
        if (!PortalConfig.redstoneThroughPortals || !PortalNeighbors.active()
            || reading
            || connecting
            || side < 0
            || side > 5) return 0;
        var direction = ForgeDirection.getOrientation(side);
        int sx = x - direction.offsetX, sy = y - direction.offsetY, sz = z - direction.offsetZ;
        var link = PortalNeighbors.open(world, sx, sy, sz, direction);
        if (link == null || !ready(link.world(), link.x(), link.y(), link.z())) return 0;
        reading = true;
        try {
            // Vanilla dust switches off its own weak output while sampling neighbors and reads adjacent
            // dust levels directly. A horizontal step through a portal still consumes one level.
            if (!strong && direction.offsetY == 0
                && link.direction().offsetY == 0
                && !Blocks.redstone_wire.canProvidePower()
                && world.getBlock(sx, sy, sz) == Blocks.redstone_wire
                && link.world()
                    .getBlock(link.x(), link.y(), link.z()) == Blocks.redstone_wire)
                return Math.max(
                    0,
                    link.world()
                        .getBlockMetadata(link.x(), link.y(), link.z()) - 1);
            int target = link.direction()
                .ordinal();
            var revision = Revision.capture(world);
            int power = strong ? link.world()
                .isBlockProvidingPowerTo(link.x(), link.y(), link.z(), target)
                : link.world()
                    .getIndirectPowerLevelTo(link.x(), link.y(), link.z(), target);
            return power != 0 && revision.current(world, sx, sy, sz, direction, link) ? power : 0;
        } catch (RuntimeException | LinkageError failure) {
            report(link.world().provider.dimensionId, link.x(), link.y(), link.z(), failure);
            return 0;
        } finally {
            reading = false;
        }
    }

    /**
     * Query the remote wire connection with the exit's horizontal direction, including sided modded sources.
     * A native power callback may need this query while sampling a wire, so guard it independently.
     */
    public static boolean connectsAcross(WorldServer world, int x, int y, int z, ForgeDirection direction,
        boolean rail) {
        if (!PortalConfig.redstoneThroughPortals || !PortalNeighbors.active() || connecting || direction == null)
            return false;
        var link = PortalNeighbors.open(world, x, y, z, direction);
        if (link == null || !ready(link.world(), link.x(), link.y(), link.z())) return false;
        if (rail) return link.world()
            .getBlock(link.x(), link.y(), link.z()) instanceof BlockRailBase;
        if (direction.offsetY != 0 || link.direction().offsetY != 0) return false;
        connecting = true;
        try {
            int side = Direction.facingToDirection[link.direction()
                .ordinal()];
            var revision = Revision.capture(world);
            return BlockRedstoneWire.isPowerProviderOrWire(link.world(), link.x(), link.y(), link.z(), side)
                && revision.current(world, x, y, z, direction, link);
        } catch (RuntimeException | LinkageError failure) {
            report(link.world().provider.dimensionId, link.x(), link.y(), link.z(), failure);
            return false;
        } finally {
            connecting = false;
        }
    }

    public static void report(int dimension, int x, int y, int z, Throwable failure) {
        long now = System.nanoTime();
        if (nextWarning != 0 && now - nextWarning < 0) return;
        nextWarning = now + 10_000_000_000L;
        ImmersivePortals.LOG
            .warn("Unable to resolve portal neighbor in dimension {} at ({}, {}, {})", dimension, x, y, z, failure);
    }

    public static boolean ready(WorldServer world, int x, int y, int z) {
        if (world == null || y < 0
            || y >= world.getHeight()
            || world.captureBlockSnapshots
            || world.restoringBlockSnapshots) return false;
        return new PortalStructure.Cell(world, x, y, z).loadedWithNeighbors();
    }

    private static long sample(WorldServer world, Cell source) {
        int side = source.side()
            .getOpposite()
            .ordinal();
        reading = true;
        try {
            int strong = world.isBlockProvidingPowerTo(source.x(), source.y(), source.z(), side);
            if (!ready(world, source.x(), source.y(), source.z())) return 0;
            int weak = world.getIndirectPowerLevelTo(source.x(), source.y(), source.z(), side);
            return (long) strong << 32 | Integer.toUnsignedLong(weak);
        } finally {
            reading = false;
        }
    }

    public static void update(int dimension, int x, int y, int z, ForgeDirection side) {
        if (!PortalNeighbors.active() || reading || connecting) return;
        try {
            refresh(dimension, x, y, z, side);
        } catch (RuntimeException | LinkageError failure) {
            report(dimension, x, y, z, failure);
            disconnect(new Cell(dimension, x, y, z, side));
        }
    }

    private static void refresh(int dimension, int x, int y, int z, ForgeDirection side) {
        var world = DimensionManager.getWorld(dimension);
        if (!ready(world, x, y, z) || world.isAirBlock(x, y, z)) {
            if (!LINKS.isEmpty()) disconnect(new Cell(dimension, x, y, z, side));
            return;
        }
        var a = new Cell(dimension, x, y, z, side);
        var link = PortalNeighbors.open(world, x, y, z, side);
        if (link == null || !ready(link.world(), link.x(), link.y(), link.z())) {
            disconnect(a);
            return;
        }
        var other = link.world();
        var revision = Revision.capture(world);
        if (other.isAirBlock(link.x(), link.y(), link.z()) || !revision.current(world, x, y, z, side, link)
            || !ready(world, x, y, z)
            || !ready(other, link.x(), link.y(), link.z())) {
            disconnect(a);
            return;
        }
        var b = new Cell(
            other.provider.dimensionId,
            link.x(),
            link.y(),
            link.z(),
            link.direction()
                .getOpposite());
        var local = world.getBlock(x, y, z);
        var remote = other.getBlock(b.x(), b.y(), b.z());
        boolean dust = side.offsetY == 0 && b.side().offsetY == 0
            && local == Blocks.redstone_wire
            && remote == Blocks.redstone_wire;
        long fromA = dust ? world.getBlockMetadata(x, y, z) : sample(world, a);
        /*
         * A modded power callback can retire the opening or unload either endpoint.
         */
        if (!revision.current(world, x, y, z, side, link) || !ready(other, b.x(), b.y(), b.z())) {
            disconnect(a);
            return;
        }
        long fromB = dust ? other.getBlockMetadata(b.x(), b.y(), b.z()) : sample(other, b);
        if (fromA == 0 && fromB == 0 || !revision.current(world, x, y, z, side, link)
            || !ready(world, x, y, z)
            || !ready(other, b.x(), b.y(), b.z())
            || world.getBlock(x, y, z) != local
            || other.getBlock(b.x(), b.y(), b.z()) != remote) {
            disconnect(a);
            return;
        }
        record(a, b, fromB, remote, link.face());
        record(b, a, fromA, local, link.face());
    }

    private static void record(Cell cell, Cell other, long power, Block source, PortalFace face) {
        var previous = LINKS.get(cell);
        if (previous != null && (!previous.other()
            .equals(other)
            || previous.face()
                .group() != face.group())) {
            disconnect(cell);
            previous = null;
        }
        if (previous != null && previous.power() == power && previous.source() == source) return;
        LINKS.put(cell, new Signal(other, power, source, face));
        if (previous == null) {
            if (power != 0) notify(cell, source);
        } else if (previous.power() != power || power != 0 && previous.source() != source) {
            notify(cell, power == 0 ? previous.source() : source);
        }
    }

    private static void disconnect(Cell cell) {
        var previous = LINKS.remove(cell);
        if (previous == null) return;
        if (previous.power() != 0) notify(cell, previous.source());
        var other = LINKS.get(previous.other());
        if (other == null || !other.other()
            .equals(cell)) return;
        LINKS.remove(previous.other());
        if (other.power() != 0) notify(previous.other(), other.source());
    }

    private static void notify(Cell cell, Block cause) {
        /*
         * Defer modded power callbacks until no live link iterator exists.
         */
        PENDING.put(cell, cause);
        deliver = true;
    }

    public static void invalidate(PortalRegistry registry) {
        // Registry edits elsewhere must not pulse every live circuit.
        LINKS.entrySet()
            .removeIf(entry -> {
                var signal = entry.getValue();
                if (registry != null && registry.current(signal.face())) return false;
                if (signal.power() != 0) notify(entry.getKey(), signal.source());
                return true;
            });
    }

    public static void unload(WorldServer world) {
        if (world == null) return;
        int dimension = world.provider.dimensionId;
        var current = DimensionManager.getWorld(dimension);
        if (current != null && current != world) return;
        List<Cell> stale = null;
        for (var cell : LINKS.keySet()) {
            if (cell.dimension() == dimension) {
                if (stale == null) stale = new ArrayList<>();
                stale.add(cell);
            }
        }
        if (stale != null) {
            for (var cell : stale) disconnect(cell);
        }
        PENDING.keySet()
            .removeIf(cell -> cell.dimension() == dimension);
    }

    public static void chunksChanged() {
        if (!PENDING.isEmpty()) deliver = true;
    }

    public static void reconnect() {
        if (!deliver) return;
        deliver = false;
        // A neighbor callback can change the registry or enqueue this cell again. Deliver each old key at most once.
        for (var cell : new ArrayList<>(PENDING.keySet())) {
            var world = DimensionManager.getWorld(cell.dimension());
            if (world == null) continue;
            /*
             * Ending a Forge snapshot does not post a chunk load. Retry the pending notification next tick.
             */
            if (world.captureBlockSnapshots || world.restoringBlockSnapshots) {
                deliver = true;
                continue;
            }
            if (!ready(world, cell.x(), cell.y(), cell.z())) continue;
            var cause = PENDING.remove(cell);
            if (cause == null) continue;
            try {
                var source = cause.canProvidePower() ? cause : Blocks.redstone_block;
                if (cell.loaded() == world && !world.isAirBlock(cell.x(), cell.y(), cell.z()))
                    world.notifyBlockOfNeighborChange(cell.x(), cell.y(), cell.z(), source);
            } catch (RuntimeException | LinkageError failure) {
                report(cell.dimension(), cell.x(), cell.y(), cell.z(), failure);
            }
        }
    }

    public static void clear() {
        reading = connecting = deliver = false;
        nextWarning = 0;
        LINKS.clear();
        PENDING.clear();
    }
}
