package dev.immersiveportals.classic.server;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.util.MathHelper;
import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.event.world.ChunkEvent;
import net.minecraftforge.event.world.WorldEvent;

import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import dev.immersiveportals.classic.api.PortalConnections;
import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.api.PortalGroup;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.geom.CylinderShape;
import dev.immersiveportals.classic.core.math.Box3D;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

public class PortalNeighbors {

    private static final double EPSILON = 1.0e-6;
    private static final int ACCESS = PortalFlags.VISIBLE | PortalFlags.TELEPORTABLE | PortalFlags.INTERACTABLE;
    private static final List<Surface> SURFACES = new ArrayList<>();
    private static final Map<UUID, List<PortalFace>> INDEXED = new HashMap<>();
    private static final Int2ObjectOpenHashMap<Long2ObjectOpenHashMap<Column>> DIMENSIONS = new Int2ObjectOpenHashMap<>();
    private static volatile Thread server;
    private static PortalRegistry current;
    private static long revision;
    private static boolean redstone;
    private static boolean resolving;
    private static int first;

    private PortalNeighbors() {}

    public static void register() {
        MinecraftForge.EVENT_BUS.register(new PortalNeighbors());
    }

    public static boolean active() {
        return Thread.currentThread() == server && redstone && indexed();
    }

    /*
     * A one-shot transfer can run between a registry edit and the next server tick.
     */
    private static boolean indexed() {
        if (current != null && revision != current.revision()) synchronize(current);
        return !SURFACES.isEmpty();
    }

    public static PortalConnections.Link open(WorldServer world, int x, int y, int z, ForgeDirection direction) {
        if (Thread.currentThread() != server || resolving
            || !PortalConfig.useThroughPortals
            || world == null
            || world.provider == null
            || direction == null
            || direction == ForgeDirection.UNKNOWN
            || !indexed()) return null;
        var column = column(world.provider.dimensionId, x >> 4, z >> 4);
        if (column == null) return null;
        for (Surface surface : column) {
            if (surface.side != direction || !surface.contains(x, y, z)) continue;
            // A modded air or permission check can itself consult the world's power state.
            resolving = true;
            try {
                return PortalConnections.open(world, x, y, z, direction);
            } catch (RuntimeException | LinkageError failure) {
                PortalSignals.report(world.provider.dimensionId, x, y, z, failure);
                return null;
            } finally {
                resolving = false;
            }
        }
        return null;
    }

    public static void changed(WorldServer world, int x, int y, int z) {
        if (Thread.currentThread() != server) return;
        PortalBoundaries.changed(world, x, y, z);
        if (!redstone || SURFACES.isEmpty()) return;
        var column = column(world.provider.dimensionId, x >> 4, z >> 4);
        if (column == null) return;
        for (Surface surface : column) {
            var side = surface.side;
            surface.mark(x, y, z);
            surface.mark(x - side.offsetX, y - side.offsetY, z - side.offsetZ);
        }
    }

    private static Column column(int dimension, int x, int z) {
        var map = DIMENSIONS.get(dimension);
        return map == null ? null : map.get(ChunkCoordIntPair.chunkXZ2Int(x, z));
    }

    @SubscribeEvent
    public void chunk(ChunkEvent event) {
        if (Thread.currentThread() != server || !(event.world instanceof WorldServer world)
            || !(event instanceof ChunkEvent.Load || event instanceof ChunkEvent.Unload)) return;
        int dimension = world.provider.dimensionId;
        var chunk = event.getChunk();
        PortalBoundaries.chunk(world, chunk.xPosition, chunk.zPosition, event instanceof ChunkEvent.Load);
        /*
         * A pending disconnect may outlive the last gate in this dimension.
         */
        PortalSignals.chunksChanged();
        if (!redstone || !DIMENSIONS.containsKey(dimension)) return;
        // Native indirect power on an opaque block can read its six immediate neighbors.
        int x = chunk.xPosition << 4;
        int z = chunk.zPosition << 4;
        for (int cx = chunk.xPosition - 1; cx <= chunk.xPosition + 1; cx++) {
            for (int cz = chunk.zPosition - 1; cz <= chunk.zPosition + 1; cz++) {
                var column = column(dimension, cx, cz);
                if (column == null) continue;
                for (Surface surface : column) {
                    surface.mark(cx, cz, x - 1, 0, z - 1, x + 16, 255, z + 16);
                }
            }
        }
    }

    @SubscribeEvent
    public void unload(WorldEvent.Unload event) {
        if (Thread.currentThread() != server || !(event.world instanceof WorldServer world)) return;
        PortalBoundaries.unload(world);
        PortalSignals.unload(world);
        for (var surface : SURFACES) {
            if (surface.dimension == world.provider.dimensionId) surface.rescan();
        }
        PortalSignals.chunksChanged();
    }

    private static void synchronize(PortalRegistry registry) {
        boolean enabled = PortalConfig.useThroughPortals && PortalConfig.redstoneThroughPortals;
        if (registry != current || revision != registry.revision() || redstone != enabled) {
            boolean rescan = current != registry || redstone != enabled;
            current = registry;
            revision = registry.revision();
            redstone = enabled;
            rebuild(registry, rescan);
            PortalSignals.invalidate(redstone ? registry : null);
        }
    }

    public static void tick(PortalRegistry registry, int tick) {
        if (server != Thread.currentThread()) server = Thread.currentThread();
        PortalPistonBatch.flush();
        synchronize(registry);
        PortalBoundaries.tick(registry, tick);
        if (!redstone || SURFACES.isEmpty()) {
            PortalSignals.reconnect();
            return;
        }
        int budget = 512;
        int count = SURFACES.size();
        /*
         * Native power callbacks can edit the registry and rebuild the surface list mid-scan.
         */
        long pass = revision;
        for (int i = 0; i < count && budget > 0 && pass == revision; i++) {
            if (first >= count) first = 0;
            var surface = SURFACES.get(first++);
            // Claims can change without a block update.
            if (tick - surface.checked >= 100) {
                surface.rescan();
                surface.checked = tick;
            }
            budget -= surface.process(Math.min(128, budget), pass);
        }
        PortalSignals.reconnect();
    }

    public static void clear() {
        PortalPistonBatch.clear();
        server = null;
        current = null;
        redstone = false;
        resolving = false;
        SURFACES.clear();
        INDEXED.clear();
        DIMENSIONS.clear();
        PortalSignals.clear();
        PortalBoundaries.clear();
    }

    private static void rebuild(PortalRegistry registry, boolean rescan) {
        // Preserve the work cursor for unchanged circuits when a different provider edits a gate.
        if (INDEXED.values()
            .removeIf(faces -> {
                if (registry.current(faces.get(0))) return false;
                if (!rescan) obstructed(faces);
                return true;
            })) {
            SURFACES.removeIf(surface -> {
                if (INDEXED.containsKey(surface.group.id())) return false;
                columns(surface, false);
                return true;
            });
        }
        if (rescan) for (var surface : SURFACES) surface.rescan();
        for (var group : registry.groups()) {
            if (INDEXED.containsKey(group.id())) continue;
            var faces = registry.faces(group);
            INDEXED.put(group.id(), faces);
            if (!rescan) obstructed(faces);
            var primary = group.primary();
            if (!group.twoWay() || primary.hasFlag(PortalFlags.PLAYER_SPECIFIC)
                || Math.abs(primary.scale() - 1) > EPSILON) continue;
            for (var face : faces) index(group, face.portal());
        }
    }

    /*
     * Interruptions can come from unlinked faces. Check both old and new bounds plus one cell.
     */
    private static void obstructed(List<PortalFace> faces) {
        if (!redstone || SURFACES.isEmpty()) return;
        for (var face : faces) {
            var portal = face.portal();
            int dimension = Integer.parseInt(portal.dimension());
            if (!DIMENSIONS.containsKey(dimension)) continue;
            var area = portal.bounds()
                .inflate(1);
            int minX = low(area.minX()), maxX = high(area.maxX());
            int minY = low(area.minY()), maxY = high(area.maxY());
            int minZ = low(area.minZ()), maxZ = high(area.maxZ());
            for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
                for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
                    var column = column(dimension, cx, cz);
                    if (column == null) continue;
                    for (var surface : column) {
                        if (surface.group != face.group()) surface.mark(cx, cz, minX, minY, minZ, maxX, maxY, maxZ);
                    }
                }
            }
        }
    }

    /**
     * Candidate source centers for one block step. PortalConnections checks the actual hit and return route.
     */
    public static Box3D candidates(PortalSnapshot portal, ForgeDirection side) {
        if (!portal.hasFlag(ACCESS) || portal.hasFlag(PortalFlags.MIRROR)) return null;
        var facing = new Vec3D(-side.offsetX, -side.offsetY, -side.offsetZ);
        var frame = portal.frame();
        var area = portal.bounds();
        if (portal.shape() instanceof CylinderShape cylinder) {
            // A cardinal normal is possible only along a narrow strip parallel to the cylinder axis.
            if (Math.abs(
                frame.axisV()
                    .dot(facing))
                > Math.sqrt(2 * EPSILON)) return null;
            var bounds = cylinder.bounds();
            double angle = Math.atan2(
                frame.axisU()
                    .dot(facing),
                frame.normal()
                    .dot(facing));
            double u = bounds.centerU() + angle * cylinder.radius();
            double tolerance = Math.abs(cylinder.radius()) * Math.acos(1 - EPSILON);
            if (u < bounds.minU() - tolerance || u > bounds.maxU() + tolerance) return null;
            if (tolerance < bounds.width()) {
                u = Math.max(bounds.minU(), Math.min(bounds.maxU(), u));
                var edge = Box3D.of(portal.surfacePoint(u, bounds.minV()), portal.surfacePoint(u, bounds.maxV()));
                // Both ends of a nearly closed arc can approach the same cardinal direction.
                area = area.inflate(EPSILON)
                    .intersection(edge.inflate(2 * tolerance + EPSILON));
                if (area == null) return null;
            }
        } else if (frame.normal()
            .dot(facing) < 1 - EPSILON) return null;
        // The plane may meet the shared face or the center of an empty frame cell.
        var half = facing.mul(0.5);
        return area.offset(half)
            .expandTowards(half)
            .inflate(EPSILON);
    }

    private static void index(PortalGroup group, PortalSnapshot portal) {
        for (var side : ForgeDirection.VALID_DIRECTIONS) {
            var bounds = candidates(portal, side);
            if (bounds == null) continue;
            int x0 = low(bounds.minX());
            int y0 = Math.max(0, low(bounds.minY()));
            int z0 = low(bounds.minZ());
            int x1 = high(bounds.maxX());
            int y1 = Math.min(255, high(bounds.maxY()));
            int z1 = high(bounds.maxZ());
            if (x1 < x0 || y1 < y0 || z1 < z0) continue;
            var surface = new Surface(group, Integer.parseInt(portal.dimension()), side, x0, y0, z0, x1, y1, z1);
            SURFACES.add(surface);
            columns(surface, true);
        }
    }

    private static void columns(Surface surface, boolean add) {
        var map = DIMENSIONS.get(surface.dimension);
        if (map == null) {
            if (!add) return;
            map = new Long2ObjectOpenHashMap<>();
            DIMENSIONS.put(surface.dimension, map);
        }
        var side = surface.side;
        int cx0 = (surface.x0 + Math.min(side.offsetX, 0)) >> 4;
        int cz0 = (surface.z0 + Math.min(side.offsetZ, 0)) >> 4;
        int cx1 = (surface.x0 + surface.width - 1 + Math.max(side.offsetX, 0)) >> 4;
        int cz1 = (surface.z0 + surface.depth - 1 + Math.max(side.offsetZ, 0)) >> 4;
        for (int cx = cx0; cx <= cx1; cx++) {
            for (int cz = cz0; cz <= cz1; cz++) {
                long key = ChunkCoordIntPair.chunkXZ2Int(cx, cz);
                var column = map.get(key);
                if (!add) {
                    if (column == null) continue;
                    column.remove(surface);
                    if (column.isEmpty()) map.remove(key);
                    continue;
                }
                if (column == null) {
                    column = new Column();
                    map.put(key, column);
                }
                column.add(surface);
            }
        }
        if (map.isEmpty()) DIMENSIONS.remove(surface.dimension);
    }

    private static int low(double value) {
        return (int) Math.ceil(value - 0.5 - EPSILON);
    }

    private static int high(double value) {
        return MathHelper.floor_double(value - 0.5 + EPSILON);
    }

    private static class Column extends ArrayList<Surface> {
    }

    private static class Surface {

        private final PortalGroup group;
        private final int dimension;
        private final ForgeDirection side;
        private final int x0, y0, z0;
        private final int width, height, depth;
        private final BitSet dirty;
        private int checked;
        private int cursor;

        private Surface(PortalGroup group, int dimension, ForgeDirection side, int x0, int y0, int z0, int x1, int y1,
            int z1) {
            this.group = group;
            this.dimension = dimension;
            this.side = side;
            this.x0 = x0;
            this.y0 = y0;
            this.z0 = z0;
            width = x1 - x0 + 1;
            height = y1 - y0 + 1;
            depth = z1 - z0 + 1;
            dirty = new BitSet(width * height * depth);
            rescan();
        }

        private boolean contains(int x, int y, int z) {
            return x >= x0 && x < x0 + width && y >= y0 && y < y0 + height && z >= z0 && z < z0 + depth;
        }

        private void mark(int x, int y, int z) {
            if (contains(x, y, z)) dirty.set(x - x0 + width * (z - z0 + depth * (y - y0)));
        }

        private void mark(int cx, int cz, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
            int x = Math.max(x0, Math.max(minX, cx << 4));
            int x1 = Math.min(x0 + width - 1, Math.min(maxX, (cx << 4) + 15));
            int z = Math.max(z0, Math.max(minZ, cz << 4));
            int z1 = Math.min(z0 + depth - 1, Math.min(maxZ, (cz << 4) + 15));
            int yStart = Math.max(y0, minY);
            int y1 = Math.min(y0 + height - 1, maxY);
            if (x > x1 || z > z1 || yStart > y1) return;
            if (x == x0 && x1 == x0 + width - 1 && z == z0 && z1 == z0 + depth - 1) {
                dirty.set(width * depth * (yStart - y0), width * depth * (y1 - y0 + 1));
                return;
            }
            for (int y = yStart; y <= y1; y++) {
                for (int row = z; row <= z1; row++) {
                    int start = x - x0 + width * (row - z0 + depth * (y - y0));
                    dirty.set(start, start + x1 - x + 1);
                }
            }
        }

        private void rescan() {
            dirty.set(0, width * height * depth);
        }

        private int process(int budget, long pass) {
            if (dirty.isEmpty()) {
                cursor = 0;
                return 0;
            }
            int used = 0;
            int start = cursor;
            boolean wrapped = false;
            while (used < budget && pass == revision) {
                int index = dirty.nextSetBit(cursor);
                /*
                 * Spend leftover budget on new pulses behind the cursor, without sampling a callback twice.
                 */
                if (index < 0 && !wrapped && start > 0) {
                    wrapped = true;
                    index = dirty.nextSetBit(0);
                }
                if (index < 0 || wrapped && index >= start) {
                    cursor = 0;
                    break;
                }
                dirty.clear(index);
                cursor = index + 1;
                PortalSignals.update(
                    dimension,
                    x0 + index % width,
                    y0 + index / width / depth,
                    z0 + index / width % depth,
                    side);
                used++;
            }
            return used;
        }
    }
}
