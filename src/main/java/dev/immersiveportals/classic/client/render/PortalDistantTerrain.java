package dev.immersiveportals.classic.client.render;

import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Predicate;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.world.IBlockAccess;

import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.client.RenderViews;
import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.client.RemoteBlocks;
import dev.immersiveportals.classic.client.render.PortalLodPlan.Coverage;
import dev.immersiveportals.classic.client.render.PortalLodPlan.Request;
import dev.immersiveportals.classic.client.render.PortalLodPlan.Section;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.compat.roxy.RoxyHierarchy;
import dev.immersiveportals.classic.compat.roxy.RoxyLodSource;
import dev.immersiveportals.classic.compat.roxy.RoxyLodSource.Tile;
import dev.immersiveportals.classic.compat.roxy.RoxyWorldPreparation;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.plan.LoadPlan;
import dev.immersiveportals.classic.core.plan.ViewCone;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;

public class PortalDistantTerrain implements AutoCloseable {

    private static final int QUEUE_LIMIT = 6;
    private static final int PREFETCH_SCAN = QUEUE_LIMIT * 4;
    private static final long CACHE_BYTES = 64L * 1024 * 1024;
    private static final int CACHE_SECTIONS = 1536;
    private static final int DETAIL_RADIUS = 16;
    private static final int CLOSE_REGION_LIMIT = 16;
    private static final long VIEW_LIFETIME = 500_000_000L;
    private static final boolean TRACE = Boolean.getBoolean("ipclassic.debugTransfer");
    private static volatile Statistics statistics = new Statistics(0, 0, 0, 0, 0, 0, 0);
    private static boolean reported;
    private static boolean reportedHistory;

    private final Map<Section, Entry> cache = new LinkedHashMap<>(128, 0.75f, true);
    private final Map<UUID, View> views = new HashMap<>();
    private View arrival;
    private final Set<Entry> shared = new HashSet<>();
    private final ArrayDeque<Read> pending = new ArrayDeque<>();
    private final List<PortalSectionMesh> retired = new ArrayList<>();
    private volatile RoxyLodSource source;
    private WeakReference<RoxyLodSource> preview;
    private WeakReference<NetHandlerPlayClient> connection;
    private PortalRemoteLod remote;
    private long generation;
    private RemoteRead remoteRead;
    private ExecutorService worker;
    private int dimension;
    private boolean sky;
    private int distance;
    private int uploads;
    private int drawn;
    private int crossDimension;
    private int farthest;
    private long reads;
    private long deadline;
    private long frame;
    private long now;
    private long bytes;
    private boolean saveSource;
    private boolean retainedPreview;
    private ReturnPlan sourcePlan;
    private int returnCursor;
    private int nextRead;

    private record Read(Section section, Entry entry, RoxyLodSource reader, boolean sky, long close, boolean detailed,
        CompletableFuture<Tile> result) {}

    private record RemoteRead(Section section, long revision, long hidden, CompletableFuture<Tile> result) {}

    private record Covered(Section section, long revision, long columns, boolean sky, PortalRemoteLod.Changes changes,
        long stamp) {}

    public record Statistics(int visible, int remote, int farthestChunks, int uploads, int pending, long reads,
        long bytes) {}

    public static Statistics statistics() {
        return statistics;
    }

    private static class Visit extends WeakReference<PortalSectionMesh> {

        private final Section section;
        private final Coverage mask;
        private final long revision;
        private final PortalRemoteLod.Changes changes;
        private final long[] occupied;
        private long stamp;
        private int distance;
        private long seen;

        private Visit(Section section, PortalSectionMesh mesh, Coverage mask, Entry entry, PortalRemoteLod remote) {
            super(mesh);
            this.section = section;
            this.mask = mask;
            revision = entry.remoteRevision;
            occupied = entry.occupied;
            changes = revision == 0 ? remote.changes(section) : null;
            stamp = changes == null ? 0 : changes.version();
        }

        private boolean current(PortalRemoteLod remote) {
            if (changes == null) return revision == remote.revision(section, 0);
            if (!changes.current(stamp, mask, occupied)) return false;
            stamp = changes.version();
            return true;
        }
    }

    private static class View {

        private final Map<Section, Visit> tiles = new LinkedHashMap<>(32, 0.75f, true);
        private final List<Covered> covered = new ArrayList<>();
        private final Visit[] nearby = new Visit[4];
        private int samples;
        private final PortalRemoteLod.Visibility owner;
        private long seen;
        private final List<WeakReference<PortalSectionMesh>> presented = new ArrayList<>(4);
        private int submitted;
        private WeakReference<RoxyLodSource> emptyPreview;

        private View(PortalRemoteLod remote, UUID face) {
            owner = remote.visibility(List.of(face));
        }

        private boolean valid(PortalRemoteLod remote) {
            return remote != null && remote.owns(owner);
        }

        /*
         * History follows its individual path. Database tiles keep their per-section change checks.
         */
        private boolean discardRevoked(PortalRemoteLod remote) {
            if (!valid(remote)) return true;
            tiles.values()
                .removeIf(visit -> visit.revision != 0 && !remote.current(visit.section, visit.revision));
            return false;
        }

        private void begin(long now) {
            seen = now;
            submitted = 0;
            emptyPreview = null;
            covered.clear();
            var oldest = tiles.values()
                .iterator();
            while (oldest.hasNext() && now - oldest.next().seen > VIEW_LIFETIME) oldest.remove();
        }

        private boolean missing(Request request, Entry entry, RoxyLodSource reader, boolean sky,
            PortalRemoteLod remote) {
            if (entry == null || !entry.missingFrom(reader, sky)) return false;
            if (entry.remoteRevision == 0) return entry.tile == null;
            var section = request.section();
            long hidden = request.hidden();
            if (!remote.covered(section, entry.remoteRevision, hidden, owner, sky)) return false;
            var changes = remote.changes(section);
            covered.add(new Covered(section, entry.remoteRevision, hidden, sky, changes, changes.version()));
            return true;
        }

        private void record(Request request, PortalSectionMesh mesh, Coverage mask, Entry entry,
            PortalRemoteLod remote) {
            var section = request.section();
            var visit = tiles.get(section);
            if (visit == null || visit.get() != mesh || visit.revision != entry.remoteRevision) {
                visit = new Visit(section, mesh, mask, entry, remote);
                tiles.put(section, visit);
                if (tiles.size() > CACHE_SECTIONS) tiles.remove(
                    tiles.keySet()
                        .iterator()
                        .next());
            }
            if (samples > 0 && nearby[0].seen != seen) samples = 0;
            if (samples < nearby.length) nearby[samples++] = visit;
            visit.seen = seen;
            visit.distance = request.distance();
        }

        /*
         * Prefer the latest view when a root crosses a level boundary.
         */
        private void select(int dimension, PortalRemoteLod remote) {
            if (tiles.isEmpty() || tiles.values()
                .iterator()
                .next().seen == seen) return;
            var roots = new Long2IntOpenHashMap();
            var visits = tiles.values()
                .toArray(Visit[]::new);
            for (int i = visits.length - 1; i >= 0; i--) {
                var visit = visits[i];
                var section = visit.section;
                var mesh = visit.get();
                if (section.dimension() != dimension || mesh == null
                    || !mesh.hasContents()
                    || !mesh.materialsCurrent()
                    || !visit.current(remote)) {
                    tiles.remove(section);
                    continue;
                }
                int shift = 4 - section.level();
                long root = LoadPlan.key(section.x() >> shift, section.z() >> shift);
                int mask = switch (section.level()) {
                    case 4 -> -1;
                    case 3 -> 255 << ((section.x() & 1) * 8 + (section.z() & 1) * 16);
                    default -> 1 << ((section.x() & 2) * 4 + (section.z() & 2) * 8
                        + (section.x() & 1)
                        + (section.z() & 1) * 2
                        + section.y() * 4);
                };
                int occupied = roots.get(root);
                if ((mask & occupied) != 0) tiles.remove(section);
                else roots.put(root, occupied | mask);
            }
        }
    }

    private static class Entry {

        private Tile tile;
        private Tile replacement;
        private long close;
        private boolean detailed;
        private WeakReference<RoxyLodSource> preview;
        private boolean previewSky;
        private boolean missing;
        private long remoteRevision;
        private PortalSectionMesh surface;
        // Simultaneous entrances can expose different heights of the same tile.
        private Map<Coverage, PortalSectionMesh> meshes = Map.of();
        private long[] occupied;
        private Coverage previous;
        private Coverage masked;
        private int views;
        private long retryAt;
        private long uploadAfter;
        private int distance;
        private int evictedDistance;
        private boolean pending;
        private long lastFrame;
        private long arrivalFrame = -1;

        private boolean missingFrom(RoxyLodSource reader, boolean sky) {
            return missing && !pending && previewSky == sky && preview != null && preview.get() == reader;
        }

        private void use(long frame, int distance) {
            if (lastFrame != frame) {
                views = 0;
                this.distance = distance;
            } else this.distance = Math.min(this.distance, distance);
            views++;
            lastFrame = frame;
        }

        private int faceBytes() {
            return faceBytes(tile) + faceBytes(replacement);
        }

        private static int faceBytes(Tile data) {
            return data == null ? 0
                : data.faces().length * (data.regions() == null ? Long.BYTES : Long.BYTES + Short.BYTES);
        }

        private int size() {
            int total = faceBytes();
            if (surface != null) total += surface.bytes();
            for (var mesh : meshes.values()) total += mesh.bytes();
            return total;
        }

        private void releaseMeshes() {
            meshes.values()
                .forEach(PortalSectionMesh::close);
            meshes = Map.of();
            if (surface != null) surface.close();
            surface = null;
            occupied = null;
            previous = masked = null;
        }

        private boolean matches(Tile next) {
            return tile != null && next != null
                && tile.palette() == next.palette()
                && Arrays.equals(tile.faces(), next.faces())
                && Arrays.equals(tile.regions(), next.regions());
        }

        private Coverage mask(Request request) {
            var view = request.coverage();
            if (request.section()
                .level() != 2) return view;
            if (view.equals(previous)) return masked;
            previous = view;
            /*
             * Level-two faces stay inside one section. Fully hidden tiles need neither a VBO nor a cache promotion.
             */
            if (occupied == null) occupied = PortalLodGeometry.occupancy(tile);
            if (!view.exposes(occupied)) return masked = null;
            masked = new Coverage(
                view.a() & occupied[0],
                view.b() & occupied[1],
                view.c() & occupied[2],
                view.d() & occupied[3],
                view.e() & occupied[4],
                view.f() & occupied[5],
                view.g() & occupied[6],
                view.h() & occupied[7]);
            return masked;
        }

    }

    public static int distanceChunks() {
        return Mods.roxyTerrain() ? RoxyLodSource.distanceChunks() : 0;
    }

    public void beginFrame(WorldClient world, long deadline) {
        beginFrame(world, deadline, null);
    }

    public void beginFrame(WorldClient world, long deadline, PortalRemoteLod remote) {
        uploads = drawn = crossDimension = farthest = 0;
        saveSource = false;
        retainedPreview = false;
        var network = Minecraft.getMinecraft()
            .getNetHandler();
        if (network == null) {
            if (connection != null) close();
            return;
        }
        if (connection == null || connection.get() != network) {
            if (connection != null) close();
            connection = new WeakReference<>(network);
        }
        this.deadline = deadline;
        frame++;
        now = System.nanoTime();
        if (!PortalHandoff.terrainPending()) arrival = null;
        if (!views.isEmpty() && !PortalHandoff.transferringView()) {
            views.values()
                .removeIf(view -> now - view.seen > VIEW_LIFETIME || !view.valid(this.remote));
        }
        distance = distanceChunks();
        dimension = world.provider.dimensionId;
        sky = !world.provider.hasNoSky;
        var active = distance == 0 ? null : RoxyLodSource.current(world, source);
        if (active != source) {
            /*
             * A seamless unload already detached its reader. An in-place runtime replacement has no handoff.
             */
            if (source != null) {
                close();
                connection = new WeakReference<>(network);
            } else detachSource();
            source = active;
        }
        if (source == null && !PortalHandoff.transferringView()) remote = null;
        if (this.remote != remote) {
            releaseRemote();
            this.remote = remote;
            if (remote != null) generation = remote.generation();
        } else if (remote != null && generation != remote.generation()) {
            releaseRevoked();
            generation = remote.generation();
        }
        try {
            if (remote != null) {
                remote.beginFrame(deadline);
                finishRemote();
            }
            while (!pending.isEmpty() && pending.peek()
                .result()
                .isDone()) {
                var job = pending.remove();
                Entry entry = job.entry();
                entry.pending = false;
                // Revocation can retire a history tile while a native replacement is in flight.
                if (cache.get(job.section()) != entry || !job.reader()
                    .available()
                    || job.reader() != source && RoxyWorldPreparation.preview(
                        job.section()
                            .dimension())
                        != job.reader())
                    continue;
                Tile tile;
                try {
                    tile = job.result()
                        .join();
                } catch (CompletionException failure) {
                    if (job.reader() == source) throw failure;
                    job.reader()
                        .stopPreview(failure.getCause());
                    continue;
                }
                reads++;
                entry.missing = tile != null && tile.missing();
                if (tile != null && tile.faces().length == 0) tile = null;
                if (job.reader() == source) entry.preview = null;
                else {
                    if (preview == null || preview.get() != job.reader()) preview = new WeakReference<>(job.reader());
                    entry.preview = preview;
                    entry.previewSky = job.sky();
                }
                entry.retryAt = now + (tile == null ? 2_000_000_000L : 8_000_000_000L);
                entry.close = job.close();
                entry.detailed = job.detailed();
                // A missing database section may still have usable, independently authorized history.
                if (tile == null && (entry.tile == null || entry.remoteRevision != 0) || entry.matches(tile)) continue;
                if (tile != null && entry.surface != null && entry.remoteRevision == 0) {
                    entry.replacement = tile;
                    bytes += Entry.faceBytes(tile);
                    continue;
                }
                bytes -= entry.size();
                entry.releaseMeshes();
                entry.remoteRevision = 0;
                entry.tile = tile;
                bytes += entry.size();
            }
        } catch (CompletionException failure) {
            disable(failure.getCause());
        }
    }

    public void observe(int target, int x, int y, int z, long revision, IBlockAccess blocks,
        PortalRemoteLod.Visibility owner) {
        if (source == null || remote == null || target == dimension || !(blocks instanceof RemoteBlocks view)) return;
        remote.observe(target, x, y, z, revision, view, owner);
    }

    public void observe(int target, int x, int y, int z, long revision, IBlockAccess blocks) {
        if (remote != null) observe(target, x, y, z, revision, blocks, remote.visibility(RenderViews.path()));
    }

    public PortalLodPlan plan(int target, int x, int z, int radius) {
        return plan(target, x, z, radius, target == dimension ? sky : target == 0);
    }

    public PortalLodPlan plan(int target, int x, int z, int radius, boolean targetSky) {
        return plan(target, x, z, radius, targetSky, false);
    }

    protected PortalLodPlan plan(int target, int x, int z, int radius, boolean targetSky, boolean returning) {
        if (distance <= 0 || source == null && (!returning || target == dimension || !PortalHandoff.transferringView()))
            return null;
        if (target != dimension) saveSource = true;
        return new PortalLodPlan(target, x, z, radius, targetSky);
    }

    private record ReturnPlan(int x, int y, int z, int radius, int distance, List<Request> requests) {}

    private void planSource(int cx, int cy, int cz, int radius) {
        var plan = new PortalLodPlan(dimension, cx, cz, radius, sky);
        if (radius > 0) {
            for (int x = cx - radius; x <= cx + radius; x++) {
                for (int z = cz - radius; z <= cz + radius; z++) plan.cover(x, z, cy - 1, cy + 1);
            }
        }
        sourcePlan = new ReturnPlan(cx, cy, cz, radius, distance, plan.visible(distance, null, ViewCone.UNBOUNDED));
        nextRead = returnCursor = 0;
    }

    /*
     * The old world's reader will close on departure. Bake one cached tile after the visible and near work.
     */
    protected boolean prepareReturn(int cx, int cy, int cz, int radius) {
        if (source == null || distance <= 0 || bytes >= CACHE_BYTES * 3 / 4) return false;
        saveSource = true;
        if (uploads != 0) return false;
        try {
            if (sourcePlan == null || sourcePlan.x != cx
                || sourcePlan.y != cy
                || sourcePlan.z != cz
                || sourcePlan.radius != radius
                || sourcePlan.distance != distance) planSource(cx, cy, cz, radius);
            var requests = sourcePlan.requests;
            int count = Math.min(requests.size(), PREFETCH_SCAN);
            for (int i = 0; i < count; i++) {
                var request = requests.get(returnCursor);
                returnCursor = (returnCursor + 1) % requests.size();
                var entry = cache.get(request.section());
                if (entry == null || entry.remoteRevision != 0 || entry.tile == null || entry.pending) continue;
                if (entry.replacement != null && entry.lastFrame != frame && System.nanoTime() < deadline) {
                    replace(entry, request);
                    if (uploads != 0) return true;
                }
                var mask = entry.mask(request);
                if (mask == null) continue;
                var mesh = entry.surface != null ? entry.surface : entry.meshes.get(mask);
                if (mesh != null && mesh.materialsCurrent()) continue;
                if (System.nanoTime() < deadline) upload(entry, request.section(), mask);
                return uploads != 0;
            }
        } catch (RuntimeException | LinkageError failure) {
            disable(failure);
        }
        return false;
    }

    private boolean finerHistory(Section section) {
        if (!remote.containsFiner(section)) return false;
        var saved = cache.get(section);
        return saved == null || saved.tile == null;
    }

    private View directView() {
        if (!PortalConfig.seamlessTravel || remote == null || RenderViews.depth() != 1) return null;
        var face = RenderViews.current()
            .portal()
            .id();
        var view = views.get(face);
        if (view == null || !view.valid(remote)) {
            view = new View(remote, face);
            views.put(face, view);
        }
        view.begin(now);
        return view;
    }

    /*
     * The four closest submitted tiles usually answer before a scan of the full view is needed.
     */
    protected boolean prepared(UUID face, int target) {
        var view = views.get(face);
        if (view == null || !view.valid(remote)) return false;
        long time = System.nanoTime();
        for (int i = 0; i < view.samples; i++) {
            if (prepared(view.nearby[i], target, time)) return true;
        }
        /*
         * Edits at the exit can invalidate all four near samples without losing the rest of the same view.
         */
        for (var visit : view.tiles.values()) if (prepared(visit, target, time)) return true;
        return false;
    }

    private boolean prepared(Visit visit, int target, long time) {
        var section = visit.section;
        if (section.dimension() != target || time - visit.seen > VIEW_LIFETIME || !visit.current(remote)) return false;
        var mesh = visit.get();
        if (mesh == null || !mesh.hasContents() || !mesh.materialsCurrent()) return false;
        var entry = cache.get(section);
        return entry != null && entry.remoteRevision == visit.revision && entry.meshes.get(visit.mask) == mesh;
    }

    /*
     * An empty first visit requires a near mesh composed through the same authorized entrance.
     */
    protected void presented(UUID face, PortalRemoteLod.Visibility owner, PortalSectionMesh[] meshes, int count) {
        var view = views.get(face);
        if (view == null || view.seen != now || view.owner != owner || !view.tiles.isEmpty() || !view.valid(remote))
            return;
        var saved = view.presented;
        for (int i = 0; i < count; i++) {
            if (i == saved.size()) saved.add(new WeakReference<>(meshes[i]));
            else if (saved.get(i)
                .get() != meshes[i]) saved.set(i, new WeakReference<>(meshes[i]));
        }
        view.submitted = count;
    }

    protected boolean freshPreview(UUID face, int target, Predicate<PortalSectionMesh> accepts) {
        var view = views.get(face);
        if (view == null || !view.valid(remote) || System.nanoTime() - view.seen > VIEW_LIFETIME) return false;
        var reader = view.emptyPreview == null ? null : view.emptyPreview.get();
        boolean fresh = RoxyWorldPreparation.freshDestination(target);
        boolean empty = reader != null && settled(reader)
            && RoxyWorldPreparation.preparedPreview(target, reader)
            && stillCovered(view, reader, target);
        if (TRACE) ImmersivePortals.LOG.info(
            "Portal arrival view dimension={} near={} tiles={} fresh={} empty={} covered={}",
            target,
            view.submitted,
            view.tiles.size(),
            fresh,
            empty,
            view.covered.size());
        if (!fresh && !empty || !view.tiles.isEmpty()) return false;
        for (int i = 0; i < view.submitted; i++) {
            var mesh = view.presented.get(i)
                .get();
            if (mesh != null && accepts.test(mesh)) return true;
        }
        return false;
    }

    /*
     * Recheck each covered request at handoff after any intervening edits, eviction or revocation.
     */
    private boolean stillCovered(View view, RoxyLodSource reader, int target) {
        for (var item : view.covered) {
            if (item.section()
                .dimension() != target
                || item.changes()
                    .version() != item.stamp())
                return false;
            var entry = cache.get(item.section());
            if (entry == null || entry.remoteRevision != item.revision()
                || !entry.missingFrom(reader, item.sky())
                || !remote.covered(item.section(), item.revision(), item.columns(), view.owner, item.sky()))
                return false;
        }
        return true;
    }

    private boolean settled(RoxyLodSource reader) {
        if (remoteRead != null) return false;
        for (var job : pending) {
            if (job.reader() == reader) return false;
        }
        return true;
    }

    protected void arrive(UUID face) {
        var view = views.remove(face);
        views.clear();
        arrival = view != null && view.valid(remote) ? view : null;
        if (arrival != null) arrival.select(dimension, remote);
    }

    protected boolean hasArrival() {
        if (arrival != null && (!arrival.valid(remote) || arrival.tiles.isEmpty()
            || PortalHandoff.pending() && !PortalHandoff.transferringView())) arrival = null;
        return arrival != null;
    }

    /*
     * Remember only exposed edge coordinates. A live local column must supply the actual mesh.
     */
    protected int exposedLevels(int x, int z) {
        if (arrival == null) return 0;
        long column = 1L << ((x & 7) | (z & 7) << 3);
        int levels = 0;
        for (int base = 0; base < 16; base += 8) {
            var visit = arrival.tiles.get(new Section(dimension, 2, x >> 3, base >> 3, z >> 3));
            if (visit == null || visit.occupied == null || !visit.current(remote)) continue;
            var mesh = visit.get();
            if (mesh == null || !mesh.hasContents() || !mesh.materialsCurrent()) continue;
            var entry = cache.get(visit.section);
            if (entry == null || entry.remoteRevision != visit.revision || entry.meshes.get(visit.mask) != mesh)
                continue;
            for (int i = 0; i < 8; i++) {
                if ((visit.occupied[i] & ~visit.mask.layer(i) & column) != 0) levels |= 1 << (base + i);
            }
        }
        return levels;
    }

    /*
     * The native pass must see the real main depth first. Only the VBOs visible through this opening may follow it.
     */
    protected List<PortalSectionMesh> arriving(PortalCamera camera, PortalOcclusion.Landing occlusion) {
        if (!hasArrival()) return List.of();
        var visible = new ArrayList<PortalSectionMesh>();
        var iterator = arrival.tiles.entrySet()
            .iterator();
        while (iterator.hasNext()) {
            var item = iterator.next();
            var section = item.getKey();
            var visit = item.getValue();
            var mesh = visit.get();
            if (section.dimension() != dimension || mesh == null
                || !mesh.hasContents()
                || !mesh.materialsCurrent()
                || !visit.current(remote)) {
                iterator.remove();
                continue;
            }
            int size = section.size();
            int x = section.x() * size, y = section.y() * size, z = section.z() * size;
            if (!camera.intersects(x, y, z, x + size, Math.min(256, y + size), z + size)) continue;
            var entry = cache.get(section);
            if (entry == null || entry.remoteRevision != visit.revision || entry.meshes.get(visit.mask) != mesh) {
                iterator.remove();
                continue;
            }
            entry.arrivalFrame = frame;
            boolean uploaded = RoxyHierarchy.ready(dimension, section.level(), section.x(), section.y(), section.z());
            if (!occlusion.visible(mesh, uploaded)) continue;
            entry.use(frame, visit.distance);
            visible.add(mesh);
            drawn++;
            farthest = Math.max(farthest, (int) Math.sqrt(visit.distance));
        }
        PortalSectionMesh.sortVisible(visible, camera.eye());
        return visible;
    }

    public void append(PortalLodPlan plan, PortalCamera camera, ViewCone cone, List<PortalSectionMesh> visible) {
        append(plan, camera, cone, visible, false);
    }

    protected void append(PortalLodPlan plan, PortalCamera camera, ViewCone cone, List<PortalSectionMesh> visible,
        boolean returning) {
        if (distance <= 0) return;
        try {
            boolean local = plan.dimension() == dimension;
            boolean cached = source == null;
            if (cached && (!returning || local || !PortalHandoff.transferringView())) return;
            boolean history = !cached && !local && remote != null && remote.hasHistory(plan.dimension());
            var reader = local || cached ? source : RoxyWorldPreparation.preview(plan.dimension());
            var view = local ? null : directView();
            var requests = plan.visible(distance, camera, cone, history ? this::finerHistory : null);
            boolean empty = view != null && reader != null && view.tiles.isEmpty() && !requests.isEmpty();
            var eye = camera.eye();
            int cx = (int) Math.floor(eye.x()) >> 4;
            int cy = (int) Math.floor(eye.y()) >> 4;
            int cz = (int) Math.floor(eye.z()) >> 4;
            for (var request : requests) {
                var entry = request(request, reader, plan.sky(), cx, cy, cz);
                if (empty && !view.missing(request, entry, reader, plan.sky(), remote)) empty = false;
                /*
                 * History retained across a quick return belongs only to remote views.
                 */
                if ((local || cached) && entry != null && entry.remoteRevision != 0) continue;
                if (!local && (entry == null || entry.tile == null || entry.remoteRevision != 0)) {
                    if (!history) continue;
                    long revision = remote.revision(request.section(), request.hidden());
                    if (revision == 0) continue;
                    empty = false;
                    entry = fallback(request, entry, revision);
                }
                if (entry == null || entry.tile == null || entry.tile.faces().length == 0) continue;
                if (entry.replacement != null && entry.lastFrame != frame && !cached && canUpload())
                    replace(entry, request);
                var mask = entry.mask(request);
                if (mask == null) continue;
                entry.use(frame, request.distance());
                var mesh = entry.meshes.get(mask);
                if (mesh == null && entry.surface != null && entry.surface.materialsCurrent()) {
                    mesh = variant(entry, mask);
                }
                if (mesh == null || !mesh.materialsCurrent()) {
                    boolean deferred = now < entry.uploadAfter && entry.distance >= entry.evictedDistance
                        && bytes > CACHE_BYTES * 3 / 4;
                    // A saturated near-terrain budget must still allow occasional distant uploads.
                    if (cached || deferred || !canUpload()) {
                        continue;
                    }
                    mesh = upload(entry, request.section(), mask);
                }
                if (mesh.hasContents()) {
                    visible.add(mesh);
                    if (view != null) view.record(request, mesh, mask, entry, remote);
                    drawn++;
                    if (!local) crossDimension++;
                    farthest = Math.max(farthest, (int) Math.sqrt(request.distance()));
                    if (entry.remoteRevision != 0 && !reportedHistory) {
                        reportedHistory = true;
                        ImmersivePortals.LOG
                            .info("Drawing previously visible portal terrain at up to {} chunks", distance);
                    } else if (entry.remoteRevision == 0 && !reported) {
                        reported = true;
                        ImmersivePortals.LOG.info("Drawing Voxy terrain through portals at up to {} chunks", distance);
                    }
                }
            }
            if (empty && settled(reader) && preview != null && preview.get() == reader) view.emptyPreview = preview;
        } catch (RuntimeException | LinkageError failure) {
            disable(failure);
        }
    }

    private ExecutorService worker() {
        if (worker == null) {
            worker = Executors.newSingleThreadExecutor(action -> {
                Thread thread = new Thread(action, "Portal distant terrain");
                thread.setDaemon(true);
                return thread;
            });
        }
        return worker;
    }

    private static long closeRegions(Section section, int cx, int cy, int cz) {
        int x = cx - (section.x() << 3);
        int y = cy - (section.y() << 3);
        int z = cz - (section.z() << 3);
        long mask = 0;
        for (int dy = Math.max(0, (y - 1) >> 1); dy <= Math.min(3, (y + 1) >> 1); dy++) {
            for (int dz = Math.max(0, (z - 1) >> 1); dz <= Math.min(3, (z + 1) >> 1); dz++) {
                for (int dx = Math.max(0, (x - 1) >> 1); dx <= Math.min(3, (x + 1) >> 1); dx++)
                    mask |= 1L << (dx | dz << 2 | dy << 4);
            }
        }
        return mask;
    }

    private Entry request(Request request, RoxyLodSource reader, boolean hasSky, int cx, int cy, int cz) {
        var section = request.section();
        Entry entry = cache.get(section);
        // A destination read leaves room for one history job on the shared worker.
        if (reader == null || queued() >= (reader == source ? QUEUE_LIMIT : QUEUE_LIMIT - 1)) return entry;
        if (entry == null) {
            entry = new Entry();
            cache.put(section, entry);
        }
        if (entry.pending || entry.arrivalFrame == frame || entry.replacement != null) return entry;
        boolean detailed = section.level() == 2
            && (request.distance() <= DETAIL_RADIUS * DETAIL_RADIUS || entry.detailed);
        long nearby = detailed ? closeRegions(section, cx, cy, cz) : 0;
        long combined = nearby | entry.close;
        boolean fits = Long.bitCount(combined) <= CLOSE_REGION_LIMIT;
        boolean refine = detailed && (!entry.detailed || combined != entry.close && fits);
        /*
         * A borrowed database has no writer before handoff. Its empty reads are stable too.
         */
        if (!refine && reader != source && entry.preview != null && entry.preview.get() == reader) {
            if (entry.previewSky == hasSky) return entry;
        } else if (!refine && entry.retryAt > now && (reader != source || entry.preview == null)) return entry;
        if (reader != source && entry.retryAt == 0
            && !retainedPreview
            && cache.size() < CACHE_SECTIONS
            && bytes < CACHE_BYTES * 3 / 4) {
            retainedPreview = true;
            RoxyWorldPreparation.retainPreview(reader);
        }
        entry.pending = true;
        var active = source;
        var previous = entry.remoteRevision == 0 ? entry.tile : null;
        long close = fits ? combined : nearby;
        pending.add(new Read(section, entry, reader, hasSky, close, detailed, CompletableFuture.supplyAsync(() -> {
            if (source != active || !reader.available()) return null;
            if (detailed) return reader.readDetailed(section.x(), section.y(), section.z(), hasSky, close, previous);
            return reader.read(section.level(), section.x(), section.y(), section.z(), hasSky);
        }, worker())));
        return entry;
    }

    private int queued() {
        return pending.size() + (remoteRead == null ? 0 : 1);
    }

    /**
     * A cached Voxy tile takes priority. At most one history tile can occupy the shared worker.
     */
    private Entry fallback(Request request, Entry entry, long revision) {
        var section = request.section();
        if (entry != null && entry.remoteRevision >= revision && entry.tile != null) return entry;
        if (remoteRead == null && queued() < QUEUE_LIMIT && (entry == null || now >= entry.uploadAfter)) {
            remoteRead = new RemoteRead(
                section,
                remote.revision(section, 0),
                request.hidden(),
                CompletableFuture.supplyAsync(remote.snapshot(section), worker()));
        }
        return null;
    }

    private void finishRemote() {
        if (remoteRead == null || !remoteRead.result()
            .isDone()) return;
        var job = remoteRead;
        remoteRead = null;
        long revision = remote.revision(job.section(), job.hidden());
        if (revision == 0 || revision > job.revision() || !remote.current(job.section(), job.revision())) return;
        var entry = cache.computeIfAbsent(job.section(), ignored -> new Entry());
        if (entry.tile != null && entry.remoteRevision == 0) return;
        var tile = job.result()
            .join();
        entry.remoteRevision = job.revision();
        if (entry.matches(tile)) return;
        bytes -= entry.size();
        entry.releaseMeshes();
        entry.tile = tile;
        bytes += entry.size();
    }

    private void releaseRemote() {
        views.clear();
        arrival = null;
        if (remote == null) return;
        remote = null;
        releaseRevoked();
    }

    private void releaseRevoked() {
        if (remote != null) {
            views.values()
                .removeIf(view -> view.discardRevoked(remote));
            if (arrival != null && (arrival.discardRevoked(remote) || arrival.tiles.isEmpty())) arrival = null;
        }
        if (remoteRead != null && (remote == null || !remote.current(remoteRead.section(), remoteRead.revision()))) {
            remoteRead.result()
                .cancel(false);
            remoteRead = null;
        }
        cache.entrySet()
            .removeIf(item -> {
                var entry = item.getValue();
                if (entry.remoteRevision == 0 || remote != null && remote.current(item.getKey(), entry.remoteRevision))
                    return false;
                bytes -= entry.size();
                retired.addAll(entry.meshes.values());
                if (entry.surface != null) retired.add(entry.surface);
                entry.meshes = Map.of();
                shared.remove(entry);
                return true;
            });
    }

    private boolean canUpload() {
        return uploads < 2 && (System.nanoTime() < deadline || uploads == 0 && (frame & 3) == 0);
    }

    /*
     * Keep serving the old surface until this frame can upload its replacement, including both render passes.
     */
    private void replace(Entry entry, Request request) {
        bytes -= Entry.faceBytes(entry.tile);
        entry.tile = entry.replacement;
        entry.replacement = null;
        entry.occupied = null;
        entry.previous = entry.masked = null;
        var mask = entry.mask(request);
        if (mask != null) upload(entry, request.section(), mask);
        else retireSurface(entry);
    }

    private void retireSurface(Entry entry) {
        if (entry.surface == null) return;
        retire(entry.surface);
        entry.surface = null;
        retired.addAll(entry.meshes.values());
        entry.meshes.clear();
    }

    private PortalSectionMesh upload(Entry entry, Section section, Coverage mask) {
        int size = section.size();
        boolean dynamic = section.level() == 2;
        var geometry = new PortalLodGeometry(entry.tile, 1 << section.level(), mask, dynamic);
        var mesh = new PortalSectionMesh(geometry, section.x() * size, section.y() * size, section.z() * size);
        uploads++;
        bytes += mesh.bytes();
        if (dynamic) {
            retireSurface(entry);
            entry.surface = mesh;
            return variant(entry, mask);
        }
        if (entry.meshes.isEmpty()) entry.meshes = new LinkedHashMap<>(4, 0.75f, true);
        retire(entry.meshes.put(mask, mesh));
        return mesh;
    }

    private PortalSectionMesh variant(Entry entry, Coverage mask) {
        var mesh = new PortalSectionMesh(entry.surface, mask);
        if (entry.meshes.isEmpty()) entry.meshes = new LinkedHashMap<>(4, 0.75f, true);
        entry.meshes.put(mask, mesh);
        if (entry.meshes.size() > 2) shared.add(entry);
        return mesh;
    }

    private void retire(PortalSectionMesh old) {
        if (old != null) {
            bytes -= old.bytes();
            // The previous view may still need this mesh in its deferred translucent pass.
            retired.add(old);
        }
    }

    private boolean trimVariants(Entry entry) {
        int keep = entry.lastFrame == frame ? Math.max(2, Math.min(PortalConfig.maxViews, entry.views)) : 2;
        if (entry.meshes.size() <= keep) return entry.meshes.size() <= 2;
        var variants = entry.meshes.values()
            .iterator();
        while (entry.meshes.size() > keep) {
            retire(variants.next());
            variants.remove();
        }
        return entry.meshes.size() <= 2;
    }

    public void endFrame() {
        shared.removeIf(this::trimVariants);
        for (var old : retired) old.close();
        retired.clear();
        // Keep the source terrain available to the inverse portal, without reopening the old world's database.
        if (saveSource && source != null && queued() < QUEUE_LIMIT) {
            var viewer = Minecraft.getMinecraft().renderViewEntity;
            if (viewer != null) {
                int x = (int) Math.floor(viewer.posX) >> 4;
                int y = (int) Math.floor(viewer.posY) >> 4;
                int z = (int) Math.floor(viewer.posZ) >> 4;
                if (sourcePlan == null || sourcePlan.distance != distance
                    || Math.abs(sourcePlan.x - x) > 1
                    || Math.abs(sourcePlan.z - z) > 1) planSource(x, 0, z, 0);
                var requests = sourcePlan.requests;
                // Continue the round robin next frame even when every visited tile is already fresh.
                for (int i = 0, count = Math.min(PREFETCH_SCAN, requests.size()); i < count; i++) {
                    request(requests.get(nextRead), source, sky, x, y, z);
                    nextRead = (nextRead + 1) % requests.size();
                    if (queued() >= QUEUE_LIMIT) break;
                }
            }
        }
        if (bytes > CACHE_BYTES || cache.size() > CACHE_SECTIONS) trim();
        statistics = new Statistics(drawn, crossDimension, farthest, uploads, queued(), reads, bytes);
    }

    /**
     * All deferred draws have finished, so even visible meshes can yield space to closer terrain.
     */
    private void trim() {
        var candidates = new ArrayList<>(cache.entrySet());
        long faces = 0;
        for (var entry : cache.values()) faces += entry.faceBytes();
        candidates.sort(
            Comparator.<Map.Entry<Section, Entry>>comparingLong(item -> item.getValue().lastFrame)
                .thenComparingInt(item -> -item.getValue().distance));
        for (var item : candidates) {
            if (bytes <= CACHE_BYTES && cache.size() <= CACHE_SECTIONS) return;
            var entry = item.getValue();
            bytes -= entry.size();
            shared.remove(entry);
            entry.releaseMeshes();
            if (!entry.pending && (cache.size() > CACHE_SECTIONS || entry.lastFrame != frame)) {
                faces -= entry.faceBytes();
                cache.remove(item.getKey());
            } else {
                // Avoid rebuilding a distant tile every frame while the same nearer geometry is still visible.
                entry.uploadAfter = now + 2_000_000_000L;
                entry.evictedDistance = entry.distance;
                // Leave room for near GPU geometry even on a map with dense voxel data.
                if (faces > CACHE_BYTES / 2) {
                    faces -= entry.faceBytes();
                    entry.tile = null;
                    entry.replacement = null;
                    entry.preview = null;
                    entry.retryAt = entry.uploadAfter;
                }
                bytes += entry.faceBytes();
            }
        }
    }

    private void disable(Throwable failure) {
        detachSource();
        releaseRemote();
        RoxyLodSource.disable(failure);
    }

    public void detachWorld() {
        detachSource();
        arrival = null;
        if (!PortalHandoff.transferringView()) releaseRemote();
    }

    private void detachSource() {
        source = null;
        preview = null;
        sourcePlan = null;
        for (var job : pending) {
            job.result()
                .cancel(false);
            job.entry().pending = false;
        }
        pending.clear();
    }

    public void idle() {
        detachSource();
        releaseRemote();
        shared.clear();
        if (worker != null) worker.shutdown();
        worker = null;
        bytes = 0;
        cache.values()
            .removeIf(entry -> {
                entry.releaseMeshes();
                if (entry.tile == null) return true;
                entry.uploadAfter = 0;
                bytes += entry.size();
                return false;
            });
        for (var old : retired) old.close();
        retired.clear();
        statistics = new Statistics(0, 0, 0, 0, 0, reads, bytes);
    }

    @Override
    public void close() {
        idle();
        connection = null;
        cache.clear();
        bytes = 0;
        reads = 0;
        statistics = new Statistics(0, 0, 0, 0, 0, 0, 0);
    }
}
