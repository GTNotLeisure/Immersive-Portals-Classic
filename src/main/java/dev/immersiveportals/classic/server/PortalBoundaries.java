package dev.immersiveportals.classic.server;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import net.minecraft.block.Block;
import net.minecraft.block.BlockRailBase;
import net.minecraft.init.Blocks;
import net.minecraft.util.MathHelper;
import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.fluids.BlockFluidClassic;

import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.api.PortalGroup;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.math.Box3D;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.GroupRole;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;
import dev.immersiveportals.classic.server.PortalFluids.Step;
import dev.immersiveportals.classic.travel.NetherPortals;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

public class PortalBoundaries {

    private static final int ACCESS = PortalFlags.VISIBLE | PortalFlags.TELEPORTABLE | PortalFlags.INTERACTABLE;
    private static final Int2ObjectOpenHashMap<Long2ObjectOpenHashMap<Column>> COLUMNS = new Int2ObjectOpenHashMap<>();
    private static final Map<UUID, List<Boundary>> INDEXED = new HashMap<>();
    private static final Map<Cell, State> WATCHED = new HashMap<>();
    private static final Set<Cell> CHANGED = new LinkedHashSet<>();
    private static final Set<Cell> WAKE = new LinkedHashSet<>();
    private static final Set<Cell> DEFERRED = new LinkedHashSet<>();
    private static final ArrayDeque<Strip> SCANS = new ArrayDeque<>();
    private static PortalRegistry current;
    private static long revision;
    private static boolean enabled;
    private static boolean railPower;
    private static boolean columnsChanged;
    private static volatile Thread server;

    private PortalBoundaries() {}

    private record Edge(long version, Cell target, ForgeDirection side, Block block, int metadata, boolean ready) {}

    private record State(Block block, int metadata, boolean ready, List<Edge> edges) {}

    private record Boundary(int dimension, PortalFace face, Box3D bounds, PortalSnapshot surface, boolean receiving) {

        private boolean scan() {
            return face.role() == GroupRole.PRIMARY || face.role() == GroupRole.REVERSE
                || receiving && face.portal()
                    .hasFlag(PortalFlags.FLIP_BACKFACE);
        }

        private boolean contains(int x, int y, int z) {
            return x + .5 >= bounds.minX() && x + .5 <= bounds.maxX()
                && y + .5 >= bounds.minY()
                && y + .5 <= bounds.maxY()
                && z + .5 >= bounds.minZ()
                && z + .5 <= bounds.maxZ();
        }

        private double crossing(Vec3D from, Vec3D to) {
            return surface.crossingFraction(from, to, 1e-8);
        }
    }

    private static class Column extends ArrayList<Boundary> {
    }

    private static Column column(int dimension, int cx, int cz) {
        var index = COLUMNS.get(dimension);
        return index == null ? null : index.get(ChunkCoordIntPair.chunkXZ2Int(cx, cz));
    }

    public static boolean nearby(WorldServer world, int x, int y, int z) {
        return nearbyColumn(world, x, y, z) != null;
    }

    public static PortalRegistry weatherRegistry() {
        return Thread.currentThread() == server ? current : null;
    }

    private static Column nearbyColumn(WorldServer world, int x, int y, int z) {
        if (Thread.currentThread() != server || !enabled
            || !PortalConfig.useThroughPortals
            || world == null
            || world.provider == null
            || world.captureBlockSnapshots
            || world.restoringBlockSnapshots) return null;
        if (current.revision() != revision) synchronize(current);
        if (COLUMNS.isEmpty()) return null;
        var column = column(world.provider.dimensionId, x >> 4, z >> 4);
        if (column == null) return null;
        for (var edge : column) if (edge.contains(x, y, z)) return column;
        return null;
    }

    public static Step resolve(WorldServer world, int x, int y, int z, ForgeDirection direction, boolean receive) {
        if (direction == null || direction == ForgeDirection.UNKNOWN) return null;
        var column = nearbyColumn(world, x, y, z);
        if (column == null) return null;
        var from = new Vec3D(x + .5, y + .5, z + .5);
        var vector = new Vec3D(direction.offsetX, direction.offsetY, direction.offsetZ);
        var to = from.add(vector);
        Boundary chosen = null;
        double nearest = Double.POSITIVE_INFINITY;
        for (var edge : column) {
            if (!edge.contains(x, y, z)) continue;
            double fraction = edge.crossing(from, to);
            if (!Double.isFinite(fraction)) continue;
            if (fraction < nearest - 1e-7) {
                chosen = edge;
                nearest = fraction;
            } else if (Math.abs(fraction - nearest) <= 1e-7) chosen = null;
        }
        if (!Double.isFinite(nearest)) return null;
        if (chosen == null || !receive && chosen.receiving() || current.revision() != revision)
            return PortalFluids.CLOSED;
        var registry = current;
        long resolvedRevision = revision;
        var face = chosen.face();
        var portal = chosen.surface();
        int dimension = Integer.parseInt(portal.targetDimension());
        if (portal.hasFlag(PortalFlags.CLOSING)
            || (world.provider.dimensionId == -1 || dimension == -1) && !world.func_73046_m()
                .getAllowNether())
            return PortalFluids.CLOSED;
        var warp = portal.warp();
        var out = warp.applyDirection(vector)
            .normalized();
        // Half a cell selects the nearest center beyond the plane. A larger nudge skips near-center fractional gates.
        var aim = warp.applyPoint(from.lerp(to, nearest))
            .addScaled(out, .5 + 1e-8);
        int tx = MathHelper.floor_double(aim.x()), ty = MathHelper.floor_double(aim.y());
        int tz = MathHelper.floor_double(aim.z());
        var here = new Cell(world, x, y, z);
        var there = Cell.findLoaded(dimension, tx, ty, tz);
        if (there == null || here.equals(there) || !here.loaded()) return PortalFluids.CLOSED;
        var target = there.world();
        if (target.captureBlockSnapshots || target.restoringBlockSnapshots
            || !NetherPortals.intact(face.group())
            || !here.permits(there)
            || current != registry
            || registry.revision() != resolvedRevision
            || world.captureBlockSnapshots
            || world.restoringBlockSnapshots
            || target.captureBlockSnapshots
            || target.restoringBlockSnapshots
            || !here.loaded()
            || !there.loaded()) return PortalFluids.CLOSED;
        return new Step(target, tx, ty, tz, PortalFluids.dominantDirection(out), face, chosen.receiving());
    }

    public static void changed(WorldServer world, int x, int y, int z) {
        if (nearby(world, x, y, z)) CHANGED.add(new Cell(world, x, y, z));
    }

    private static Boundary index(PortalFace face, boolean reverse) {
        var portal = face.portal();
        // Use the ordinary inverse aperture for receive-only queries. A segment ending on the exit plane
        // is valid even though the same segment traversed backwards would start exactly on the plane.
        var surface = reverse ? portal.reverse(portal.id()) : portal;
        int dimension = Integer.parseInt(surface.dimension());
        var edge = new Boundary(
            dimension,
            face,
            surface.bounds()
                .inflate(1.00001),
            surface,
            reverse);
        columns(edge, true);
        return edge;
    }

    private static void columns(Boundary edge, boolean add) {
        int dimension = edge.dimension();
        var bounds = edge.bounds();
        var columns = COLUMNS.get(dimension);
        if (columns == null) {
            if (!add) return;
            columns = new Long2ObjectOpenHashMap<>();
            COLUMNS.put(dimension, columns);
        }
        int minX = MathHelper.floor_double(bounds.minX()) >> 4, maxX = MathHelper.floor_double(bounds.maxX()) >> 4;
        int minZ = MathHelper.floor_double(bounds.minZ()) >> 4, maxZ = MathHelper.floor_double(bounds.maxZ()) >> 4;
        var world = DimensionManager.getWorld(dimension);
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                long key = ChunkCoordIntPair.chunkXZ2Int(x, z);
                var column = columns.get(key);
                if (!add) {
                    if (column != null && column.remove(edge) && column.isEmpty()) columns.remove(key);
                    continue;
                }
                if (column == null) {
                    column = new Column();
                    columns.put(key, column);
                }
                column.add(edge);
                if (edge.scan() && world != null && Cell.loadedColumn(world, x, z) != null)
                    SCANS.add(new Strip(world, x, z, edge));
            }
        }
        if (columns.isEmpty()) COLUMNS.remove(dimension);
    }

    private static class Strip {

        private final WorldServer world;
        private final PortalGroup group;
        private final int x0, y0, z0, width, depth, count;
        private int cursor;

        private Strip(WorldServer world, int cx, int cz, Boundary edge) {
            this.world = world;
            group = edge.face()
                .group();
            var bounds = edge.bounds();
            x0 = Math.max(cx << 4, (int) Math.ceil(bounds.minX() - .5));
            z0 = Math.max(cz << 4, (int) Math.ceil(bounds.minZ() - .5));
            y0 = Math.max(0, (int) Math.ceil(bounds.minY() - .5));
            width = Math.min((cx << 4) + 15, MathHelper.floor_double(bounds.maxX() - .5)) - x0 + 1;
            depth = Math.min((cz << 4) + 15, MathHelper.floor_double(bounds.maxZ() - .5)) - z0 + 1;
            int height = Math.min(world.getHeight() - 1, MathHelper.floor_double(bounds.maxY() - .5)) - y0 + 1;
            count = width > 0 && depth > 0 && height > 0 ? width * depth * height : 0;
        }

        private int scan(int budget) {
            int before = cursor;
            var chunk = Cell.loadedColumn(world, x0 >> 4, z0 >> 4);
            if (chunk == null) {
                cursor = count;
                return 1;
            }
            int limit = Math.min(count, cursor + budget);
            for (; cursor < limit; cursor++) {
                int x = x0 + cursor % width;
                int y = y0 + cursor / width / depth;
                int z = z0 + cursor / width % depth;
                var block = chunk.getBlock(x & 15, y, z & 15);
                if (active(block)) CHANGED.add(new Cell(world, x, y, z));
            }
            return Math.max(1, cursor - before);
        }
    }

    public static void chunk(WorldServer world, int cx, int cz, boolean loaded) {
        if (Thread.currentThread() != server) return;
        if (loaded && !DEFERRED.isEmpty()) {
            DEFERRED.removeIf(cell -> {
                if (cell.world() != world || Math.abs((cell.x() >> 4) - cx) > 1 || Math.abs((cell.z() >> 4) - cz) > 1)
                    return false;
                WAKE.add(cell);
                return true;
            });
        }
        /*
         * Deferred native updates above can survive a removed opening, even after its index is empty.
         */
        if (COLUMNS.isEmpty()) return;
        var index = COLUMNS.get(world.provider.dimensionId);
        if (index == null) return;
        var column = index.get(ChunkCoordIntPair.chunkXZ2Int(cx, cz));
        if (column == null) {
            // A native neighbor notification can touch a column beyond the one containing the gate.
            if (!columnsChanged) {
                for (int i = cx - 1; i <= cx + 1; i++) {
                    for (int k = cz - 1; k <= cz + 1; k++) {
                        if (index.containsKey(ChunkCoordIntPair.chunkXZ2Int(i, k))) {
                            columnsChanged = true;
                            return;
                        }
                    }
                }
            }
            return;
        }
        if (loaded) {
            for (var edge : column) if (edge.scan()) SCANS.add(new Strip(world, cx, cz, edge));
        }
        // Several neighboring chunks can load together. Reconsider their settled sources once per tick.
        columnsChanged = true;
    }

    public static void unload(WorldServer world) {
        if (Thread.currentThread() != server) return;
        SCANS.removeIf(strip -> strip.world == world);
        WATCHED.keySet()
            .removeIf(cell -> cell.world() == world);
        CHANGED.removeIf(cell -> cell.world() == world);
        WAKE.removeIf(cell -> cell.world() == world);
        DEFERRED.removeIf(cell -> cell.world() == world);
        columnsChanged = true;
    }

    private static void synchronize(PortalRegistry registry) {
        if (current != registry || enabled != PortalConfig.useThroughPortals) {
            COLUMNS.clear();
            INDEXED.clear();
            SCANS.clear();
            CHANGED.addAll(WATCHED.keySet());
        }
        current = registry;
        revision = registry.revision();
        enabled = PortalConfig.useThroughPortals;
        if (!enabled) return;
        // Keep the scan cursor of every unchanged opening, even while another provider moves a gate each tick.
        boolean removed = INDEXED.entrySet()
            .removeIf(entry -> {
                if (registry.current(
                    entry.getValue()
                        .get(0)
                        .face()))
                    return false;
                for (var edge : entry.getValue()) columns(edge, false);
                return true;
            });
        if (removed) {
            SCANS.removeIf(strip -> !INDEXED.containsKey(strip.group.id()));
            CHANGED.addAll(WATCHED.keySet());
        }
        for (var group : registry.groups()) {
            if (INDEXED.containsKey(group.id()) || !group.primary()
                .hasFlag(ACCESS)
                || group.primary()
                    .hasFlag(PortalFlags.MIRROR)
                || group.primary()
                    .hasFlag(PortalFlags.PLAYER_SPECIFIC))
                continue;
            var edges = new ArrayList<Boundary>(4);
            for (var face : registry.faces(group)) {
                edges.add(index(face, false));
                if (!group.twoWay()) edges.add(index(face, true));
            }
            if (!edges.isEmpty()) INDEXED.put(group.id(), edges);
        }
    }

    public static void tick(PortalRegistry registry, int tick) {
        server = Thread.currentThread();
        if (current != registry || registry.revision() != revision || enabled != PortalConfig.useThroughPortals)
            synchronize(registry);
        if (columnsChanged || tick % 100 == 0) {
            columnsChanged = false;
            CHANGED.addAll(WATCHED.keySet());
        }
        if (railPower != PortalConfig.redstoneThroughPortals) {
            railPower = PortalConfig.redstoneThroughPortals;
            WATCHED.forEach((cell, state) -> { if (state.block() instanceof BlockRailBase) WAKE.add(cell); });
        }
        int budget = 2048;
        while (budget > 0 && !SCANS.isEmpty()) {
            var strip = SCANS.remove();
            budget -= strip.scan(Math.min(256, budget));
            if (strip.cursor < strip.count) SCANS.add(strip);
        }
        if (CHANGED.isEmpty() && WAKE.isEmpty()) return;
        for (var cell : take(CHANGED, 256)) {
            try {
                refresh(cell);
            } catch (RuntimeException | LinkageError failure) {
                PortalSignals.report(cell.world().provider.dimensionId, cell.x(), cell.y(), cell.z(), failure);
            }
        }
        for (var cell : take(WAKE, 256)) {
            try {
                wake(cell);
            } catch (RuntimeException | LinkageError failure) {
                PortalSignals.report(cell.world().provider.dimensionId, cell.x(), cell.y(), cell.z(), failure);
            }
        }
    }

    private static List<Cell> take(Set<Cell> pending, int budget) {
        var result = new ArrayList<Cell>(Math.min(budget, pending.size()));
        var iterator = pending.iterator();
        while (iterator.hasNext() && result.size() < budget) {
            result.add(iterator.next());
            iterator.remove();
        }
        return result;
    }

    private static boolean active(Block block) {
        return block == Blocks.water || block == Blocks.flowing_water
            || block == Blocks.lava
            || block == Blocks.flowing_lava
            || block instanceof BlockFluidClassic
            || block instanceof BlockRailBase;
    }

    private static Block kind(Cell cell) {
        var block = cell.world()
            .getBlock(cell.x(), cell.y(), cell.z());
        if (block == Blocks.flowing_water) return Blocks.water;
        if (block == Blocks.flowing_lava) return Blocks.lava;
        return block;
    }

    private static int level(Cell cell) {
        return cell.world()
            .getBlockMetadata(cell.x(), cell.y(), cell.z());
    }

    private static State state(Cell cell) {
        var world = cell.world();
        if (!nearby(world, cell.x(), cell.y(), cell.z()) || !cell.loaded()) return null;
        var local = kind(cell);
        boolean watch = active(local);
        /*
         * A passive cell only wakes existing fluid or rail neighbors.
         */
        if (!watch && WATCHED.isEmpty()) return null;
        List<Edge> edges = null;
        boolean blocked = false;
        for (var dir : ForgeDirection.VALID_DIRECTIONS) {
            var step = resolve(world, cell.x(), cell.y(), cell.z(), dir, true);
            if (step == null && dir.offsetY == 0 && local instanceof BlockRailBase)
                step = resolve(world, cell.x(), cell.y() + 1, cell.z(), dir, true);
            if (step == null) continue;
            if (step == PortalFluids.CLOSED) {
                blocked = true;
                continue;
            }
            var other = new Cell(step.world(), step.x(), step.y(), step.z());
            if (!watch) {
                if (WATCHED.containsKey(other)) CHANGED.add(other);
                continue;
            }
            if (edges == null) edges = new ArrayList<>(2);
            edges.add(
                new Edge(
                    current.revision(
                        step.face()
                            .group()
                            .id()),
                    other,
                    dir,
                    kind(other),
                    level(other),
                    ready(other)));
        }
        if (!watch || !blocked && edges == null) return null;
        return new State(local, level(cell), ready(cell), edges == null ? List.of() : edges);
    }

    private static void refresh(Cell cell) {
        var state = state(cell);
        var previous = state == null ? WATCHED.remove(cell) : WATCHED.put(cell, state);
        if (Objects.equals(previous, state)) return;
        WAKE.add(cell);
        if (previous != null) wakeNeighbors(cell, previous);
        if (state != null) wakeNeighbors(cell, state);
    }

    private static void wakeNeighbors(Cell origin, State state) {
        for (var edge : state.edges()) {
            var other = edge.target();
            if (!origin.loaded() || !other.loaded() || !origin.permits(other)) continue;
            WAKE.add(other);
            if (state.block() instanceof BlockRailBase && edge.side().offsetY == 0) {
                WAKE.add(other.step(ForgeDirection.UP, 1));
                WAKE.add(other.step(ForgeDirection.DOWN, 1));
            }
        }
    }

    private static boolean ready(Cell cell) {
        return PortalSignals.ready(cell.world(), cell.x(), cell.y(), cell.z());
    }

    private static void wake(Cell cell) {
        var world = cell.world();
        if (!cell.loaded() || world.captureBlockSnapshots || world.restoringBlockSnapshots) return;
        int x = cell.x(), y = cell.y(), z = cell.z();
        var block = world.getBlock(x, y, z);
        if (!active(block)) return;
        if (!ready(cell)) {
            DEFERRED.add(cell);
            return;
        }
        DEFERRED.remove(cell);
        if (block instanceof BlockRailBase rail) {
            rail.new Rail(world, x, y, z).func_150655_a(world.isBlockIndirectlyGettingPowered(x, y, z), false);
            world.notifyBlockOfNeighborChange(x, y, z, Blocks.rail);
        } else if (block == Blocks.water || block == Blocks.lava) {
            world.notifyBlockOfNeighborChange(x, y, z, block);
        } else
            if (block == Blocks.flowing_water || block == Blocks.flowing_lava || block instanceof BlockFluidClassic) {
                world.scheduleBlockUpdate(x, y, z, block, block.tickRate(world));
            }
    }

    public static void clear() {
        server = null;
        current = null;
        enabled = false;
        columnsChanged = false;
        railPower = false;
        COLUMNS.clear();
        INDEXED.clear();
        SCANS.clear();
        CHANGED.clear();
        WATCHED.clear();
        WAKE.clear();
        DEFERRED.clear();
    }
}
