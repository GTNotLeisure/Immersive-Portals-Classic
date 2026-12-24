package dev.immersiveportals.classic.server;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiPredicate;

import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.event.world.ChunkEvent;
import net.minecraftforge.event.world.WorldEvent;

import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalChangeEvent;
import dev.immersiveportals.classic.api.PortalConnections;
import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.api.PortalGroup;
import dev.immersiveportals.classic.api.PortalLinkProvider;
import dev.immersiveportals.classic.api.PortalLinkProvider.Binding;
import dev.immersiveportals.classic.api.PortalLinkProvider.Endpoint;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.api.PortalRegistry.Watch;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.BlockPassage;
import dev.immersiveportals.classic.core.portal.GroupRole;
import dev.immersiveportals.classic.core.portal.PortalFlags;

public class PortalTileLinks {

    private static final List<PortalLinkProvider> PROVIDERS = new CopyOnWriteArrayList<>();
    private static final int VALIDATIONS = 64;
    private static final int SCANS = 4;
    private static final int CELLS = 128;
    private static final int CANDIDATES = 8;
    private static final int ACCESS = PortalFlags.VISIBLE | PortalFlags.TELEPORTABLE | PortalFlags.INTERACTABLE;
    private final Map<Key, Active> links = new LinkedHashMap<>(16, 0.75f, true);
    private final Set<Active> validating = Collections.newSetFromMap(new IdentityHashMap<>(2));
    private final PriorityQueue<Scan> scans = new PriorityQueue<>(
        Comparator.comparingLong(Scan::due)
            .thenComparingLong(Scan::order));
    private long revision = -1;
    private long order;
    private long now;
    private PortalRegistry current;

    /*
     * Provider and tile lifetimes are independent of mod-defined equality and mutable machine state.
     */
    private record Key(PortalLinkProvider provider, Endpoint source) {

        @Override
        public boolean equals(Object other) {
            return other instanceof Key key && provider == key.provider
                && source.world() == key.source.world()
                && source.tile() == key.source.tile()
                && source.side() == key.source.side();
        }

        @Override
        public int hashCode() {
            int hash = 31 * System.identityHashCode(provider) + System.identityHashCode(source.world());
            hash = 31 * hash + System.identityHashCode(source.tile());
            return 31 * hash + source.side()
                .ordinal();
        }
    }

    private record Active(PortalFace face, Endpoint target, Cell entry, Cell exit, Binding binding, Watch watch,
        boolean structure) {}

    private record Scan(PortalFace face, ForgeDirection side, int x, int y, int z, int width, int height, int depth,
        long cursor, long due, long order) {

        private long size() {
            return (long) width * height * depth;
        }

        private Scan advance(long next, long now, long order) {
            boolean done = next >= size();
            return new Scan(face, side, x, y, z, width, height, depth, done ? 0 : next, now + (done ? 10 : 1), order);
        }
    }

    public static synchronized void register(PortalLinkProvider provider) {
        Objects.requireNonNull(provider, "provider");
        for (var registered : PROVIDERS) {
            if (registered == provider) return;
        }
        PROVIDERS.add(provider);
    }

    public void tick(PortalRegistry registry, int tick) {
        if (PROVIDERS.isEmpty()) return;
        if (!PortalConfig.useThroughPortals || registry.groups()
            .isEmpty()) {
            if (revision != -1) clear();
            return;
        }
        if (current != null && current != registry) clear();
        now++;
        if (registry.revision() != revision) rebuild(registry);
        // Access order rotates the reviewed entries. No provider callback runs with a live map iterator.
        int checks = Math.min(VALIDATIONS, links.size());
        for (int i = 0; i < checks && !links.isEmpty(); i++) {
            var key = links.keySet()
                .iterator()
                .next();
            var active = links.get(key);
            if (!valid(key, active) && links.remove(key, active)) release(active);
        }
        for (int i = 0; i < SCANS && !scans.isEmpty()
            && scans.peek()
                .due() <= now; i++) {
            var scan = scans.remove();
            long next = discover(scan);
            if (current == registry && registry.current(scan.face())) scans.add(scan.advance(next, now, order++));
        }
    }

    private void rebuild(PortalRegistry registry) {
        current = registry;
        revision = registry.revision();
        scans.clear();
        for (var group : registry.groups()) schedule(group);
        removeWhere((key, link) -> !registry.current(link.face()));
    }

    private void schedule(PortalGroup group) {
        var primary = group.primary();
        if (!group.twoWay() || !primary.hasFlag(ACCESS)
            || primary.hasFlag(PortalFlags.MIRROR)
            || primary.hasFlag(PortalFlags.CLOSING)
            || primary.hasFlag(PortalFlags.PLAYER_SPECIFIC)
            || Math.abs(primary.scale() - 1) > 1.0e-6) return;
        for (var face : current.faces(group)) {
            if (face.role() != GroupRole.PRIMARY && face.role() != GroupRole.BACKFACE) continue;
            var portal = face.portal();
            boolean structures = !portal.dimension()
                .equals(portal.targetDimension()) && PortalConnections.rotation(face) != null;
            for (var side : ForgeDirection.VALID_DIRECTIONS) {
                var area = PortalNeighbors.candidates(portal, side);
                var step = new Vec3D(side.offsetX, side.offsetY, side.offsetZ);
                if (structures && BlockPassage.canSeparate(portal, step)) {
                    var cut = portal.bounds()
                        .expandTowards(step.mul(-1))
                        .inflate(1.0e-8);
                    area = area == null ? cut : area.union(cut);
                }
                if (area == null) continue;
                int x = (int) Math.ceil(area.minX() - 0.5);
                int y = Math.max(0, (int) Math.ceil(area.minY() - 0.5));
                int z = (int) Math.ceil(area.minZ() - 0.5);
                int width = (int) Math.floor(area.maxX() - 0.5) - x + 1;
                int height = Math.min(255, (int) Math.floor(area.maxY() - 0.5)) - y + 1;
                int depth = (int) Math.floor(area.maxZ() - 0.5) - z + 1;
                if (width > 0 && height > 0 && depth > 0)
                    scans.add(new Scan(face, side, x, y, z, width, height, depth, 0, now, order++));
            }
        }
    }

    // Keep only integer positions across ticks. An unloaded column and its tiles can be reclaimed immediately.
    private long discover(Scan scan) {
        var registry = current;
        var face = scan.face();
        var group = face.group();
        var world = PortalStreaming.tickets()
            .liveWorld(group.dimension());
        if (world == null) return scan.size();
        long cursor = scan.cursor();
        long end = Math.min(scan.size(), cursor + CELLS);
        int examined = 0;
        int cx = Integer.MIN_VALUE, cz = Integer.MIN_VALUE;
        boolean empty = false;
        while (cursor < end && examined < CANDIDATES) {
            long index = cursor++;
            int x = scan.x() + (int) (index % scan.width());
            int z = scan.z() + (int) (index / scan.width() % scan.depth());
            /*
             * Empty columns cannot run provider callbacks. Keep the normal cursor and cell budget.
             */
            if (cx != x >> 4 || cz != z >> 4) {
                cx = x >> 4;
                cz = z >> 4;
                var column = Cell.loadedColumn(world, cx, cz);
                empty = column == null || column.chunkTileEntityMap.isEmpty();
            }
            if (empty) continue;
            int y = scan.y() + (int) (index / scan.width() / scan.depth());
            var entry = new Cell(world, x, y, z);
            var tile = entry.tile();
            if (tile == null) continue;
            examined++;
            var source = new Endpoint(world, tile, scan.side());
            for (var providers = PROVIDERS.iterator(); providers.hasNext();) {
                var provider = providers.next();
                var key = new Key(provider, source);
                if (links.containsKey(key)) continue;
                if (current != registry || !registry.current(face)) return scan.size();
                try {
                    connect(key, entry, face);
                } catch (RuntimeException | LinkageError error) {
                    ImmersivePortals.LOG.warn(
                        "Portal connection failed for {}",
                        provider.getClass()
                            .getName(),
                        error);
                }
                if (providers.hasNext() && entry.tile() != tile) break;
            }
        }
        return cursor;
    }

    /*
     * A declining provider can change the port. Resolve again before binding the next one.
     */
    private void connect(Key key, Cell entry, PortalFace face) {
        var registry = current;
        if (registry == null) return;
        long version = registry.revision();
        var source = key.source();
        var provider = key.provider();
        var route = PortalConnections.open(entry.world(), entry.x(), entry.y(), entry.z(), source.side());
        boolean structure = route == null;
        if (structure && provider.structureEndpoint(source)) route = PortalConnections.structure(entry, source.side());
        if (route == null || route.face() != face) return;
        var exit = new Cell(route.world(), route.x(), route.y(), route.z());
        var remote = exit.tile();
        if (remote == null) return;
        var target = new Endpoint(
            route.world(),
            remote,
            route.direction()
                .getOpposite());
        if (structure) {
            if (!provider.structureEndpoint(target)) return;
            var checked = PortalConnections.structure(entry, source.side());
            if (!route.sameRoute(checked)) return;
        }
        if (entry.tile() != source.tile() || exit.tile() != remote
            || current != registry
            || registry.revision() != version
            || !registry.current(face)) return;
        var binding = provider.connect(source, target);
        if (binding == null) return;
        /*
         * A merge can replace a tile or rebuild the opening before this link is registered.
         */
        var watch = current == registry && registry.current(face)
            ? registry.watch(face.group(), () -> expire(key, binding))
            : null;
        var active = new Active(face, target, entry, exit, binding, watch, structure);
        if (!valid(key, active) || links.putIfAbsent(key, active) != null) release(active);
    }

    private void expire(Key key, Binding binding) {
        var active = links.get(key);
        if (active != null && active.binding() == binding && links.remove(key, active)) release(active);
    }

    private boolean valid(Key key, Active link) {
        var registry = current;
        if (registry == null) return false;
        /*
         * A provider can add a nearby gate from inside valid(). The outer check owns the final route decision.
         */
        if (!validating.add(link)) return true;
        try {
            long version = registry.revision();
            var source = key.source();
            var route = match(source, link);
            if (route == null) return false;
            if (link.structure() && (!key.provider()
                .structureEndpoint(source)
                || !key.provider()
                    .structureEndpoint(link.target())
                || !unchanged(source, link))) return false;
            if (registry.revision() != version) {
                if (!route.sameRoute(match(source, link))) return false;
                version = registry.revision();
            }
            if (!link.binding()
                .valid(route) || !unchanged(source, link) || current != registry) return false;
            return registry.revision() == version || route.sameRoute(match(source, link));
        } catch (RuntimeException | LinkageError error) {
            ImmersivePortals.LOG.warn("Failed to validate a portal connection", error);
            return false;
        } finally {
            validating.remove(link);
        }
    }

    private static boolean unchanged(Endpoint source, Active active) {
        return active.watch() != null && active.watch()
            .active()
            && active.entry()
                .tile() == source.tile()
            && active.exit()
                .tile()
                == active.target()
                    .tile()
            && PortalRegistry.get(source.world())
                .current(active.face());
    }

    private static PortalConnections.Link match(Endpoint source, Active active) {
        if (!unchanged(source, active)) return null;
        var entry = active.entry();
        var exit = active.exit();
        var link = active.structure() ? PortalConnections.structure(entry, source.side())
            : PortalConnections.open(entry.world(), entry.x(), entry.y(), entry.z(), source.side());
        return link != null && link.face() == active.face()
            && link.world() == exit.world()
            && link.x() == exit.x()
            && link.y() == exit.y()
            && link.z() == exit.z()
            && link.direction()
                .getOpposite()
                == active.target()
                    .side() ? link : null;
    }

    @SubscribeEvent
    public void changed(PortalChangeEvent event) {
        if (current != event.registry) return;
        // Preserve pending work for all other openings. Frequent edits must not starve the end of the queue.
        if (revision + 1 == current.revision()) {
            revision = current.revision();
            if (event.previous != null) scans.removeIf(
                scan -> scan.face()
                    .group() == event.previous);
            if (event.current != null) schedule(event.current);
        }
        if (links.isEmpty() || event.current == null) return;
        /**
         * Watches already disconnected the retired group. New faces can also obstruct unrelated routes.
         */
        var added = event.registry.faces(event.current);
        removeWhere((key, link) -> (nearby(added, link.entry()) || nearby(added, link.exit())) && !valid(key, link));
    }

    /*
     * Include the whole-block search used by structure endpoints, even for non-interactable blockers.
     */
    private static boolean nearby(List<PortalFace> faces, Cell cell) {
        String dimension = Integer.toString(cell.world().provider.dimensionId);
        var center = new Vec3D(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5);
        for (var face : faces) {
            if (face.portal()
                .dimension()
                .equals(dimension)
                && face.portal()
                    .distanceTo(center) <= 1.25)
                return true;
        }
        return false;
    }

    @SubscribeEvent
    public void unload(ChunkEvent.Unload event) {
        if (event.world.isRemote || links.isEmpty()) return;
        /*
         * Most departing columns touch no links. Defer allocation and extension code until after the scan.
         */
        List<Active> retired = null;
        var entries = links.entrySet()
            .iterator();
        while (entries.hasNext()) {
            var entry = entries.next();
            var link = entry.getValue();
            if (!inChunk(
                link.entry(),
                entry.getKey()
                    .source()
                    .side(),
                event)
                && !inChunk(
                    link.exit(),
                    link.target()
                        .side(),
                    event))
                continue;
            entries.remove();
            if (retired == null) retired = new ArrayList<>();
            retired.add(link);
        }
        if (retired != null) retired.forEach(PortalTileLinks::release);
    }

    private static boolean inChunk(Cell cell, ForgeDirection side, ChunkEvent.Unload event) {
        if (cell.world() != event.world) return false;
        var chunk = event.getChunk();
        /*
         * Both the machine and the clear cell at its port must remain resident.
         */
        return cell.x() >> 4 == chunk.xPosition && cell.z() >> 4 == chunk.zPosition
            || (cell.x() + side.offsetX) >> 4 == chunk.xPosition && (cell.z() + side.offsetZ) >> 4 == chunk.zPosition;
    }

    @SubscribeEvent
    public void unload(WorldEvent.Unload event) {
        if (event.world.isRemote || links.isEmpty()) return;
        removeWhere(
            (key, link) -> key.source()
                .world() == event.world
                || link.target()
                    .world() == event.world);
    }

    // Drop ownership before invoking provider code. Reentrant unload notifications must never release a link twice.
    private void removeWhere(BiPredicate<Key, Active> remove) {
        for (var key : List.copyOf(links.keySet())) {
            var link = links.get(key);
            if (link != null && remove.test(key, link) && links.remove(key, link)) release(link);
        }
    }

    private static void release(Active active) {
        if (active.watch() != null) active.watch()
            .close();
        try {
            active.binding()
                .disconnect();
        } catch (RuntimeException | LinkageError error) {
            ImmersivePortals.LOG.warn("Failed to disconnect a portal endpoint", error);
        }
    }

    public void clear() {
        removeWhere((key, link) -> true);
        scans.clear();
        revision = -1;
        current = null;
        order = 0;
        now = 0;
    }
}
