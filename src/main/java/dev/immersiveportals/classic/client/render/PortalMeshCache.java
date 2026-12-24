package dev.immersiveportals.classic.client.render;

import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ChunkProviderClient;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.chunk.Chunk;

import com.gtnewhorizons.angelica.dynamiclights.DynamicLights;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.api.client.RenderViews;
import dev.immersiveportals.classic.api.client.ViewInfo;
import dev.immersiveportals.classic.client.ClientPortals;
import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.client.RemoteBlocks;
import dev.immersiveportals.classic.client.render.PortalRemoteLod.Visibility;
import dev.immersiveportals.classic.compat.ColumnChanges;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.plan.LoadPlan;
import dev.immersiveportals.classic.core.plan.LoadPlanner;
import dev.immersiveportals.classic.core.plan.ViewCone;
import dev.immersiveportals.classic.core.portal.GroupRole;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;
import dev.immersiveportals.classic.portal.PortalRay;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

public class PortalMeshCache implements AutoCloseable {

    private static final int MAX_SECTIONS = 4096;
    private static final int IDLE_FRAMES = 180;
    private static final int ARRIVAL_BUILD_RADIUS = 2;
    private static final int SHADOW_RECEIVERS = 4;
    private static final int SHADOW_STEPS = 6;
    private static final long PREPARATION_RESERVE = 750_000L;
    private static final ThreadLocal<WorldFrame> WORLD_FRAME = ThreadLocal.withInitial(WorldFrame::new);

    private final Map<Section, Entry> cache = new LinkedHashMap<>(128, 0.75f, true);
    private final ArrayDeque<PortalSectionMesh> retired = new ArrayDeque<>();
    private final Long2ObjectOpenHashMap<LocalColumn> localColumns = new Long2ObjectOpenHashMap<>();
    private final PortalTerrain terrain;
    private final CandidateBatch batch = new CandidateBatch(MAX_SECTIONS);
    private final CandidateOrder candidateOrder = new CandidateOrder();
    private final Map<PortalSnapshot, CutView> cuts = new IdentityHashMap<>();
    private final Map<Section, Retained> horizon = new LinkedHashMap<>();
    private final Map<Section, WeakReference<Chunk>> liveEdges = new LinkedHashMap<>();
    private final ArrivalColumns arrivalColumns = new ArrivalColumns();
    private int edgeRadius;
    private final Long2ObjectOpenHashMap<NativeColumn> settled = new Long2ObjectOpenHashMap<>();
    private final Set<TileEntity> landingTiles = Collections.newSetFromMap(new IdentityHashMap<>());
    private Vec3D lastArrival;
    private LocalLanding localLanding;
    private long landingFrame;
    private long captureFrame;
    private final PortalDistantTerrain distant = new PortalDistantTerrain();
    private final PortalWorldUpdates updates = new PortalWorldUpdates(this);
    private SectionUpdate notifying;
    private WorldClient world;
    private WeakReference<WorldClient> idleWorld;
    private Thread renderThread;
    private boolean watchingWorld;
    private boolean dynamicLights;
    private volatile boolean invalidateLocal;
    private long frame;
    private PortalRemoteLod visibilitySource;
    private long visibilityGeneration;
    private long bytes;
    private long activeBytes;
    private int activeSections;
    private double distanceLimit = Double.POSITIVE_INFINITY;
    private long deadline;
    private boolean compiled;
    private boolean budgetSpent;
    private boolean open;
    private Section refresh;
    private Section nextRefresh;
    private ReturnView preparing;
    private ReturnView returning;
    private ReturnView revisiting;

    public static class WorldFrame implements AutoCloseable {

        private int depth;
        private PortalMeshCache cache;

        private WorldFrame() {}

        @Override
        public void close() {
            if (--depth != 0) return;
            var active = cache;
            cache = null;
            if (active == null) return;
            try {
                active.endFrame();
            } catch (RuntimeException | LinkageError failure) {
                ImmersivePortals.LOG.warn("Unable to retire portal meshes at the end of the world frame", failure);
            }
        }
    }

    public static WorldFrame worldFrame() {
        var current = WORLD_FRAME.get();
        current.depth++;
        return current;
    }

    private record Section(int dimension, int x, int y, int z) {

        private static Section at(String dimension, Vec3D point) {
            return new Section(
                Integer.parseInt(dimension),
                (int) Math.floor(point.x()) >> 4,
                (int) Math.floor(point.y()) >> 4,
                (int) Math.floor(point.z()) >> 4);
        }

        private double distance(Vec3D point) {
            double dx = (x << 4) + 8.0 - point.x();
            double dy = (y << 4) + 8.0 - point.y();
            double dz = (z << 4) + 8.0 - point.z();
            return dx * dx + dy * dy + dz * dz;
        }

        private List<Section> neighbors(Vec3D point, int radius) {
            var cells = new ArrayList<Section>(3 * (2 * radius + 1) * (2 * radius + 1));
            for (int dy = -1; dy <= 1; dy++) {
                if (y + dy < 0 || y + dy > 15) continue;
                for (int dx = -radius; dx <= radius; dx++) {
                    for (int dz = -radius; dz <= radius; dz++) {
                        cells.add(new Section(dimension, x + dx, y + dy, z + dz));
                    }
                }
            }
            cells.sort(Comparator.comparingDouble(cell -> cell.distance(point)));
            return cells;
        }
    }

    private static class Candidate {

        private final int index;
        private Section section;
        private IBlockAccess blocks;
        private long revision;
        private double distance;

        private Candidate(int index) {
            this.index = index;
        }

        private Candidate(Section section, IBlockAccess blocks, long revision, double distance) {
            this(-1);
            this.section = section;
            this.blocks = blocks;
            this.revision = revision;
            this.distance = distance;
        }
    }

    private static class CandidateBatch implements AutoCloseable {

        private final Candidate[] slots;
        private final List<Candidate> sorted = new ArrayList<>();
        private boolean active;

        private CandidateBatch(int capacity) {
            slots = new Candidate[capacity];
        }

        /*
         * Reuse scan slots independently of sort order and isolate nested renders.
         */
        private CandidateBatch acquire() {
            if (active) return new CandidateBatch(0);
            active = true;
            return this;
        }

        private Candidate next(int dimension, int x, int y, int z) {
            int index = sorted.size();
            var candidate = index < slots.length ? slots[index] : null;
            if (candidate == null) {
                candidate = new Candidate(index);
                if (index < slots.length) slots[index] = candidate;
            }
            var key = candidate.section;
            if (key == null || key.x() != x || key.y() != y || key.z() != z || key.dimension() != dimension)
                candidate.section = new Section(dimension, x, y, z);
            return candidate;
        }

        private void add(Candidate candidate, IBlockAccess blocks, long revision, Vec3D exit) {
            candidate.distance = candidate.section.distance(exit);
            candidate.revision = revision;
            candidate.blocks = blocks;
            sorted.add(candidate);
        }

        @Override
        public void close() {
            for (int i = 0, n = Math.min(sorted.size(), slots.length); i < n; i++) slots[i].blocks = null;
            sorted.clear();
            active = false;
        }
    }

    /*
     * The projected camera and the player's feet can occupy neighboring columns at a tilted entrance.
     */
    private static class Preview extends ArrayList<PortalSectionMesh> {

        private final Visibility owner;
        private final PortalSectionMesh[] nearest = new PortalSectionMesh[4];
        private int samples;
        private boolean submitted;

        private Preview(int count, Visibility owner) {
            super(count);
            this.owner = owner;
        }

        private void record(PortalSectionMesh mesh) {
            if (samples == nearest.length || !mesh.hasOpaque()) return;
            for (int i = 0; i < samples; i++) {
                var previous = nearest[i];
                if (previous.sectionX() == mesh.sectionX() && previous.sectionZ() == mesh.sectionZ()) return;
            }
            nearest[samples++] = mesh;
        }
    }

    protected static void drawViewOpaque(List<PortalSectionMesh> meshes, Vec3D eye) {
        PortalSectionMesh.drawOpaque(meshes, eye, null);
        if (meshes instanceof Preview preview) preview.submitted = true;
    }

    protected void presented(UUID face, List<PortalSectionMesh> meshes) {
        if (meshes instanceof Preview preview && preview.submitted && preview.samples != 0)
            distant.presented(face, preview.owner, preview.nearest, preview.samples);
    }

    private static class CandidateOrder {

        private static final boolean TRACE = Boolean.getBoolean("ipclassic.debugTransfer");
        private final double[][] distances = new double[3][];
        private final int[][] swaps = new int[distances.length][];
        private final int[] sizes = new int[distances.length];
        private final double[] first = new double[distances.length];
        private int next;
        private long eligible;
        private long reused;
        private long reordered;

        /*
         * Equal distance sequences have the same stable permutation, even for different worlds and revisions.
         */
        private void sort(List<Candidate> candidates, boolean arriving) {
            int size = candidates.size();
            if (size < 2) return;
            if (arriving || size < 96 || size > MAX_SECTIONS) {
                sort(candidates);
                return;
            }
            if (TRACE) eligible++;
            int slot = -1;
            double head = candidates.get(0).distance;
            for (int i = 0; i < sizes.length; i++) {
                if (Double.compare(first[i], head) != 0) continue;
                if (sizes[i] == -size) slot = i;
                if (sizes[i] != size || !matches(distances[i], candidates)) continue;
                if (TRACE) {
                    reused++;
                    reordered += size;
                }
                int[] order = swaps[i];
                for (int j = 0; j < size; j++) {
                    if (order[j] != j) Collections.swap(candidates, j, order[j]);
                }
                return;
            }
            /*
             * A negative size marks a first sighting. Skip building a permutation for a one-off view.
             */
            if (slot < 0) {
                sizes[next] = -size;
                first[next] = head;
                next = (next + 1) % sizes.length;
                sort(candidates);
                return;
            }
            if (distances[slot] == null || distances[slot].length < size) {
                int capacity = Integer.highestOneBit(size - 1) << 1;
                distances[slot] = new double[capacity];
                swaps[slot] = new int[capacity];
            }
            double[] keys = distances[slot];
            for (int i = 0; i < size; i++) keys[i] = candidates.get(i).distance;
            sort(candidates);
            int[] order = swaps[slot];
            for (int i = 0; i < size; i++) {
                int source = candidates.get(i).index;
                /*
                 * Earlier swaps moved each displaced input to a later slot. Follow it to its current position.
                 */
                while (source < i) source = order[source];
                order[i] = source;
            }
            sizes[slot] = size;
        }

        private static boolean matches(double[] keys, List<Candidate> candidates) {
            for (int i = 0; i < candidates.size(); i++) {
                if (Double.compare(keys[i], candidates.get(i).distance) != 0) return false;
            }
            return true;
        }

        private static void sort(List<Candidate> candidates) {
            candidates.sort((left, right) -> Double.compare(left.distance, right.distance));
        }
    }

    private static class ReturnView {

        private final PortalFace entrance;
        private final PortalSnapshot reverse;
        private final PortalSnapshot back;
        private final Section center;
        private final Section target;
        private Vec3D origin;
        private final boolean thirdPerson;
        private final List<Section> sections;
        private final List<Section> incoming;
        private final Set<Section> departed = new HashSet<>();
        private Vec3D targetEye;
        private Vec3D landingPoint;
        private boolean atDoorway;
        private int nextLanding;
        private int cursor;
        private int remaining;
        private boolean nearSource;
        private boolean preferDeparture;
        private long until;

        private ReturnView(PortalFace entrance, Section center, Section target, Vec3D entry, Vec3D exit,
            boolean thirdPerson) {
            this.entrance = entrance;
            this.center = center;
            this.target = target;
            this.origin = entry;
            this.thirdPerson = thirdPerson;
            incoming = target.neighbors(exit, 1);
            /*
             * The landing column must be complete before the native renderer can take over at the player's feet.
             */
            incoming.sort(Comparator.comparingInt(section -> inLandingColumn(section) ? 0 : 1));
            boolean primary = entrance.role() == GroupRole.PRIMARY || entrance.role() == GroupRole.BACKFACE;
            reverse = member(entrance, primary ? GroupRole.REVERSE : GroupRole.PRIMARY);
            back = member(entrance, primary ? GroupRole.REVERSE_BACKFACE : GroupRole.BACKFACE);
            boolean oneWay = !entrance.group()
                .twoWay();
            if (reverse == null && back == null && !(thirdPerson && oneWay)) {
                sections = List.of();
            } else if (wideReturn()) {
                int reach = Math.max(radius(), Math.min(4, PortalConfig.remoteRadius));
                sections = center.neighbors(entry, reach);
                sections.removeIf(key -> !nearSourceColumn(key) && !onSourceSide(key));
            } else sections = center.neighbors(entry, radius());
        }

        private boolean wideReturn() {
            return thirdPerson && !local()
                && reverse != null
                && !entrance.portal()
                    .curved();
        }

        private boolean nearSourceColumn(Section key) {
            return Math.abs(key.x() - center.x()) <= radius() && Math.abs(key.z() - center.z()) <= radius();
        }

        private boolean onSourceSide(Section key) {
            var plane = entrance.portal()
                .plane();
            var normal = plane.normal();
            double extent = 8 * (Math.abs(normal.x()) + Math.abs(normal.y()) + Math.abs(normal.z()));
            return plane.signedDistance(new Vec3D((key.x() << 4) + 8, (key.y() << 4) + 8, (key.z() << 4) + 8))
                >= -extent;
        }

        private boolean reusable(Section key, Entry entry) {
            int reach = Math.min(PortalConfig.remoteRadius, 6);
            return wideReturn() && key.dimension() == center.dimension()
                && Math.abs(key.x() - center.x()) <= reach
                && Math.abs(key.z() - center.z()) <= reach
                && Math.abs(key.y() - center.y()) <= 2
                && !entry.dirty
                && !entry.relight
                && !entry.mesh.tileDependent()
                && !entry.mesh.hasTiles()
                && entry.mesh.hasContents()
                && entry.mesh.materialsCurrent()
                && onSourceSide(key);
        }

        private int radius() {
            return thirdPerson ? 2 : 1;
        }

        private static PortalSnapshot member(PortalFace face, GroupRole role) {
            var member = ClientPortals.face(
                face.group()
                    .id(),
                role);
            return member == null || !member.portal()
                .hasFlag(PortalFlags.VISIBLE) ? null : member.portal();
        }

        private boolean includes(PortalSnapshot portal) {
            return portal != null
                && (reverse == portal || back == portal || PortalCameraExit.matches(entrance, portal));
        }

        private boolean local() {
            return center.dimension() == target.dimension();
        }

        private boolean warmDistance() {
            return !local() && !sections.isEmpty() && PortalDistantTerrain.distanceChunks() > 0;
        }

        private boolean inLandingColumn(Section section) {
            return section.x() == target.x() && section.z() == target.z();
        }

        private static boolean nearColumn(Section section, Vec3D point) {
            return Math.abs((section.x() << 4) + 8 - point.x()) <= 9
                && Math.abs((section.z() << 4) + 8 - point.z()) <= 9;
        }

        private boolean nearEntrance(Section section) {
            return nearColumn(section, origin) && Math.abs((section.y() << 4) + 8 - origin.y()) <= 10;
        }

        private boolean entranceLayer(Section section) {
            return section.x() == center.x() && section.z() == center.z() && nearEntrance(section);
        }

        private boolean returningThrough(UUID face) {
            return face != null && current()
                && (reverse != null && face.equals(reverse.id()) || back != null && face.equals(back.id()));
        }

        private boolean valid() {
            return PortalConfig.prepareDimensions && PortalConfig.seamlessTravel && until > System.nanoTime();
        }

        private boolean current() {
            return ClientPortals.face(
                entrance.group()
                    .id(),
                entrance.role()) == entrance;
        }

        private boolean matches(UUID face) {
            if (face == null || !current()) return false;
            if (entrance.portal()
                .id()
                .equals(face)) return true;
            if (!entrance.group()
                .twoSided()) return false;
            var opposite = switch (entrance.role()) {
                case PRIMARY -> GroupRole.BACKFACE;
                case BACKFACE -> GroupRole.PRIMARY;
                case REVERSE -> GroupRole.REVERSE_BACKFACE;
                case REVERSE_BACKFACE -> GroupRole.REVERSE;
            };
            var other = member(entrance, opposite);
            return other != null && face.equals(other.id());
        }
    }

    private static class CutMesh {

        private final PortalSectionMesh mesh;
        private long lastFrame;

        private CutMesh(PortalSectionMesh mesh) {
            this.mesh = mesh;
        }
    }

    private static class CutView implements AutoCloseable {

        private static final int KEEP_FRAMES = 36;
        private final PortalCutFaces faces;
        private final Map<Entry, CutMesh> sections = new IdentityHashMap<>();
        private long bytes;
        private long touched;

        private CutView(PortalSnapshot portal) {
            faces = new PortalCutFaces(portal);
        }

        private boolean prepare(Candidate candidate, Entry source, long frame) {
            touched = frame;
            var cut = sections.get(source);
            boolean created = cut == null;
            if (cut == null) {
                var key = candidate.section;
                int x = key.x() << 4, y = key.y() << 4, z = key.z() << 4;
                if (source.sourceRevision != candidate.revision || source.dirty || !faces.intersects(x, y, z))
                    return false;
                cut = new CutMesh(new PortalSectionMesh(candidate.blocks, faces, x, y, z));
                sections.put(source, cut);
                if (source.cuts == null) source.cuts = new ArrayList<>(1);
                source.cuts.add(this);
                bytes += cut.mesh.bytes();
            }
            cut.lastFrame = frame;
            return created;
        }

        private void append(Entry source, List<PortalSectionMesh> output, long frame) {
            var cut = sections.get(source);
            if (cut == null) return;
            cut.lastFrame = frame;
            if (cut.mesh.hasContents()) output.add(cut.mesh);
        }

        private void release(Entry source) {
            var cut = sections.remove(source);
            if (cut == null) return;
            bytes -= cut.mesh.bytes();
            cut.mesh.close();
        }

        private boolean finish(long frame, boolean pressure) {
            sections.entrySet()
                .removeIf(item -> {
                    var cut = item.getValue();
                    if (frame - cut.lastFrame <= (pressure ? 0 : KEEP_FRAMES)) return false;
                    var source = item.getKey();
                    source.cuts.remove(this);
                    if (source.cuts.isEmpty()) source.cuts = null;
                    bytes -= cut.mesh.bytes();
                    cut.mesh.close();
                    return true;
                });
            return sections.isEmpty() && (pressure || frame - touched > KEEP_FRAMES);
        }

        @Override
        public void close() {
            sections.forEach((source, cut) -> {
                source.cuts.remove(this);
                if (source.cuts.isEmpty()) source.cuts = null;
                cut.mesh.close();
            });
            sections.clear();
            bytes = 0;
        }
    }

    private static class Entry {

        private final PortalSectionMesh mesh;
        private long revision;
        private long sourceRevision;
        private final boolean local;
        private Visibility owner;
        private Set<Visibility> shared;
        private List<CutView> cuts;
        private boolean dirty;
        private boolean relight;
        private boolean neighborOnly;
        private boolean departed;
        private long returnRevision;
        private long lastFrame;
        private long preparedFrame;
        private double distance;

        private Entry(PortalSectionMesh mesh, long revision, long sourceRevision, boolean local) {
            this.mesh = mesh;
            this.revision = revision;
            this.sourceRevision = sourceRevision;
            this.local = local;
        }

        private void record(Visibility view) {
            if (local || view == null || view == owner) return;
            if (owner == null) owner = view;
            else {
                if (shared == null) shared = new HashSet<>();
                shared.add(view);
            }
        }

        private boolean withdrawn() {
            if (owner == null) return false;
            if (shared != null) shared.removeIf(view -> !view.valid());
            if (owner.valid()) return false;
            if (shared == null || shared.isEmpty()) return true;
            var owners = shared.iterator();
            owner = owners.next();
            owners.remove();
            return false;
        }
    }

    /*
     * Full column packets also invalidate neighboring edges. Leave the remote cache order intact.
     */
    private static class LocalColumn {

        private final Entry[] entries = new Entry[16];
        private WeakReference<Chunk> source;
        private int levels;

        private void invalidate(int mask, boolean neighbor) {
            for (int dirty = levels & mask; dirty != 0; dirty &= dirty - 1) {
                var entry = entries[Integer.numberOfTrailingZeros(dirty)];
                entry.neighborOnly = neighbor && (!entry.dirty || entry.neighborOnly);
                entry.dirty = true;
            }
        }
    }

    private static class NativeColumn extends WeakReference<Chunk> {

        private int submitted;

        private NativeColumn(Chunk chunk) {
            super(chunk);
        }
    }

    private static class LocalLanding extends WeakReference<Chunk> {

        private final Vec3D point;
        private int levels;
        private int promoted;

        private LocalLanding(Vec3D point, Chunk chunk, int levels) {
            super(chunk);
            this.point = point;
            this.levels = levels;
        }
    }

    private record Retained(long revision, boolean local) {

        private boolean matches(Entry entry) {
            return entry.sourceRevision == revision && entry.local == local && !entry.departed;
        }

        private boolean current(Entry entry, int id) {
            return local && revision == id
                && entry != null
                && matches(entry)
                && (!entry.dirty || entry.neighborOnly)
                && entry.mesh.materialsCurrent();
        }
    }

    /*
     * Share column lookups for one camera traversal, then release all live chunk references.
     */
    private static class ArrivalColumns implements AutoCloseable {

        private final ColumnView[] slots = new ColumnView[32 * 32];
        private final List<ColumnView> used = new ArrayList<>();
        private boolean active;

        private ArrivalColumns acquire() {
            var scan = active ? new ArrivalColumns() : this;
            scan.active = true;
            return scan;
        }

        private ColumnView get(int x, int z) {
            int slot = (x & 31) << 5 | z & 31;
            var column = slots[slot];
            if (column == null) slots[slot] = column = new ColumnView();
            if (!column.active || column.x != x || column.z != z) {
                if (!column.active) used.add(column);
                column.active = true;
                column.x = x;
                column.z = z;
                column.visible = -1;
                column.localLevels = -1;
                column.pending = 0;
                column.chunk = null;
            }
            return column;
        }

        @Override
        public void close() {
            for (int i = 0; i < used.size(); i++) {
                var column = used.get(i);
                column.active = false;
                column.chunk = null;
            }
            used.clear();
            active = false;
        }
    }

    private static class ColumnView {

        private boolean active;
        private int x, z;
        private int visible;
        private int localLevels;
        private int pending;
        private Chunk chunk;

        private boolean visible(PortalCamera camera, int level) {
            if (visible < 0) visible = camera.visibleSections(ViewCone.UNBOUNDED, x << 4, z << 4, 0xffff);
            return (visible & 1 << level) != 0;
        }

        private Chunk chunk(ChunkProviderClient provider) {
            if (chunk == null) chunk = provider.provideChunk(x, z);
            return chunk;
        }

        private boolean hasLocal(Long2ObjectOpenHashMap<LocalColumn> columns, int level) {
            if (localLevels < 0) {
                var local = columns.get(LoadPlan.key(x, z));
                localLevels = local == null ? 0 : local.levels;
            }
            return (localLevels & 1 << level) != 0;
        }
    }

    public record Statistics(int sections, int cuts, long terrainBytes, long cutBytes) {

        public static final Statistics EMPTY = new Statistics(0, 0, 0, 0);
    }

    public Statistics statistics() {
        int count = 0;
        long allocated = 0;
        for (var view : cuts.values()) {
            allocated += view.bytes;
            for (var cut : view.sections.values()) if (cut.mesh.hasContents()) count++;
        }
        return new Statistics(cache.size(), count, bytes, allocated);
    }

    public PortalMeshCache(PortalTerrain terrain) {
        this.terrain = terrain;
    }

    public void approach(PortalFace face, Vec3D eye) {
        if (face == null || face.portal()
            .hasFlag(PortalFlags.CLOSING)
            || !face.portal()
                .hasFlag(PortalFlags.VISIBLE | PortalFlags.TELEPORTABLE)) {
            preparing = null;
            return;
        }
        var portal = face.portal();
        var warp = portal.warp();
        var targetEye = warp.applyPoint(eye);
        var surface = LoadPlanner.closestExitPoint(portal, targetEye);
        var origin = warp.inverse()
            .applyPoint(surface);
        var normal = portal.normalAt(origin);
        var exit = LoadPlanner.sectionFocus(
            surface,
            warp.applyDirection(normal)
                .negate());
        var entry = LoadPlanner.sectionFocus(origin, normal);
        var center = Section.at(portal.dimension(), entry);
        var target = Section.at(portal.targetDimension(), exit);
        boolean thirdPerson = Minecraft.getMinecraft().gameSettings.thirdPersonView != 0;
        if (preparing == null || preparing.entrance != face
            || preparing.thirdPerson != thirdPerson
            || !preparing.center.equals(center)
            || !preparing.target.equals(target)) {
            preparing = new ReturnView(face, center, target, entry, exit, thirdPerson);
        }
        preparing.origin = entry;
        preparing.targetEye = targetEye;
        preparing.landingPoint = exit;
        boolean near = portal.distanceTo(eye) <= 3;
        if (thirdPerson && near && !preparing.nearSource) preparing.cursor = 0;
        preparing.nearSource = near;
        preparing.atDoorway = thirdPerson || near;
        preparing.nextLanding = 0;
        preparing.until = System.nanoTime() + 1_500_000_000L;
        preparing.remaining = preparing.sections.size();
    }

    private boolean currentApproach(WorldClient current) {
        var view = preparing;
        return view != null && view.center.dimension() == current.provider.dimensionId
            && PortalConfig.renderPortals
            && PortalConfig.renderBudgetMs * 1_000_000 > PREPARATION_RESERVE
            && view.valid()
            && view.current();
    }

    protected boolean approaching(WorldClient current) {
        return currentApproach(current) && cache.size() < MAX_SECTIONS * 3 / 4
            && bytes < ((long) PortalConfig.terrainCacheMiB << 20) * 3 / 4;
    }

    /**
     * Reuse delivered sections when walking backwards or falling past the camera.
     */
    private Candidate nextLanding(WorldClient current, ReturnView view, boolean atDoorway) {
        if (view.nextLanding >= view.incoming.size()) return null;
        if (!atDoorway && view.preferDeparture && view.remaining > 0) return null;
        if (view.local()) {
            return atDoorway ? null : nextLocalLanding(current, view);
        }
        var blocks = terrain.blocks(view.target.dimension());
        if (blocks == null) return null;
        for (int i = view.nextLanding; i < view.incoming.size(); i++) {
            var key = view.incoming.get(i);
            if (atDoorway && !ReturnView.nearColumn(key, view.landingPoint)) continue;
            long revision = terrain.revision(key.dimension(), key.x(), key.y(), key.z());
            if (revision == 0) {
                /*
                 * Retry a missing column or height as soon as its packet arrives, without blocking its neighbors.
                 */
                if (blocks instanceof RemoteBlocks remote && (!remote.hasColumn(key.x(), key.z())
                    || (remote.pendingSections(key.x(), key.z()) & 1 << key.y()) != 0)) continue;
            } else {
                var cached = cache.get(key);
                /*
                 * The departing camera and a visible destination may use different lighting.
                 */
                if (cached == null || cached.local
                    || cached.dirty
                    || cached.withdrawn()
                    || cached.sourceRevision != revision
                    || cached.revision != terrain.meshRevision(key.dimension(), key.x(), key.y(), key.z(), revision)
                    || !cached.mesh.generationCurrent()
                    || atDoorway && !cached.mesh.materialsCurrent())
                    return new Candidate(key, blocks, revision, key.distance(view.targetEye));
            }
            if (i == view.nextLanding) view.nextLanding++;
        }
        return null;
    }

    private Candidate nextLocalLanding(WorldClient current, ReturnView view) {
        while (view.nextLanding < view.incoming.size()) {
            var key = view.incoming.get(view.nextLanding);
            int y = key.y() << 4;
            var chunk = current.getChunkFromChunkCoords(key.x(), key.z());
            if (!chunk.isEmpty() && !chunk.getAreLevelsEmpty(y, y + 15)) {
                int id = System.identityHashCode(chunk);
                var cached = cache.get(key);
                if (cached != null && !cached.local && horizon.containsKey(key)) {
                    view.nextLanding++;
                    continue;
                }
                if (!readyLocal(cached, id)) return new Candidate(key, current, id, key.distance(view.targetEye));
                cached.preparedFrame = frame;
            }
            view.nextLanding++;
        }
        return null;
    }

    private static boolean readyLocal(Entry entry, int id) {
        return entry != null && entry.local
            && !entry.departed
            && entry.sourceRevision == id
            && !entry.dirty
            && !entry.relight
            && entry.mesh.materialsCurrent();
    }

    /*
     * The selected root already has its destination lighting. Warm one missing height even when other views are busy.
     */
    private void prepareDoorway(PortalSnapshot boundary) {
        var view = preparing;
        if (view == null || !view.atDoorway
            || view.entrance.portal() != boundary
            || compiled
            || budgetSpent
            || RenderViews.depth() != 1
            || PortalHandoff.pendingFace() != null
            || !approaching(world)) return;
        var candidate = nextLanding(world, view, true);
        if (candidate == null || System.nanoTime() + PREPARATION_RESERVE >= deadline) return;
        bakeLanding(candidate);
    }

    private void bakeLanding(Candidate candidate) {
        var entry = resolve(candidate, Request.PREPARE);
        if (entry != null && !entry.local && entry.sourceRevision == candidate.revision)
            entry.record(visibility(false));
    }

    private void prepareLanding(ReturnView view, Candidate candidate) {
        if (compiled || budgetSpent || System.nanoTime() + PREPARATION_RESERVE >= deadline) return;
        var portal = view.entrance.portal();
        RenderViews.enter(new ViewInfo(1, portal, portal.targetDimension(), view.targetEye, true));
        try {
            bakeLanding(candidate);
            view.preferDeparture = view.thirdPerson;
        } finally {
            RenderViews.exit();
        }
    }

    protected boolean prepareOffscreen(WorldClient current) {
        if (!approaching(current)) return false;
        if (open && (compiled || budgetSpent || System.nanoTime() + PREPARATION_RESERVE >= deadline)) return true;
        var view = preparing;
        var candidate = nextLanding(current, view, false);
        if (candidate == null && (!view.atDoorway || view.remaining == 0 && !view.warmDistance())) return true;
        long limit = System.nanoTime() + (long) (PortalConfig.renderBudgetMs * 1_000_000);
        try (var ignored = new PortalRenderState()) {
            beginFrame(current, limit);
            try {
                if (candidate != null) prepareLanding(view, candidate);
                else prepareDeparture(view);
            } finally {
                endFrame();
            }
        }
        return true;
    }

    public void prepareReturn() {
        if (!open || compiled
            || budgetSpent
            || !approaching(world)
            || System.nanoTime() + PREPARATION_RESERVE >= deadline) return;
        var view = preparing;
        if (PortalHandoff.pendingFace() == null) {
            var candidate = nextLanding(world, view, false);
            if (candidate != null) {
                prepareLanding(view, candidate);
                return;
            }
        }
        prepareDeparture(view);
    }

    private void prepareDeparture(ReturnView view) {
        view.preferDeparture = false;
        boolean prioritizeDistance = view.thirdPerson && (frame & 3) == 0 && view.warmDistance();
        if (prioritizeDistance
            && distant.prepareReturn(view.center.x(), view.center.y(), view.center.z(), view.radius())) return;
        var source = view.local() ? null : terrain.blocks(view.center.dimension());
        int checks = view.thirdPerson && view.nearSource ? 12 : 4;
        for (int i = 0; i < checks && view.remaining > 0; i++) {
            if (System.nanoTime() + PREPARATION_RESERVE >= deadline) return;
            view.remaining--;
            var key = view.sections.get(view.cursor);
            view.cursor = (view.cursor + 1) % view.sections.size();
            var chunk = departureChunk(key);
            if (chunk == null) continue;
            var cached = cache.get(key);
            /*
             * Keep a live arrival draw intact. A hidden snapshot can yield to its populated source column.
             */
            boolean retained = cached != null && !cached.local && horizon.containsKey(key);
            if (retained && (PortalHandoff.pending() || cached.lastFrame >= frame - 1)) continue;
            int id = System.identityHashCode(chunk);
            boolean ready = readyLocal(cached, id);
            if (!retained && !ready
                && source instanceof RemoteBlocks blocks
                && (cached == null || cached.lastFrame < frame - 1)) {
                long version = blocks.revision(key.x(), key.y(), key.z());
                if (version != 0) {
                    var candidate = new Candidate(key, blocks, version, key.distance(view.origin));
                    var prepared = resolve(candidate, Request.PREPARE);
                    if (prepared == null || compiled) return;
                    if (!prepareCut(view.reverse, candidate, prepared) && !prepareCut(view.back, candidate, prepared))
                        continue;
                    return;
                }
            }
            var candidate = new Candidate(key, world, id, key.distance(view.origin));
            if (!ready) {
                var prepared = resolve(candidate, Request.PREPARE);
                if (prepared == null) return;
                if (retained) retain(key, prepared);
            } else {
                cached.preparedFrame = frame;
                if (view.local()
                    || !prepareCut(view.reverse, candidate, cached) && !prepareCut(view.back, candidate, cached))
                    continue;
            }
            view.cursor = (view.cursor + view.sections.size() - 1) % view.sections.size();
            view.remaining++;
            return;
        }
        if (!prioritizeDistance && view.warmDistance() && System.nanoTime() + PREPARATION_RESERVE < deadline)
            distant.prepareReturn(view.center.x(), view.center.y(), view.center.z(), view.radius());
    }

    private boolean prepareCut(PortalSnapshot portal, Candidate candidate, Entry source) {
        return portal != null && cuts.computeIfAbsent(portal, CutView::new)
            .prepare(candidate, source, frame);
    }

    private Chunk departureChunk(Section key) {
        var chunk = world.getChunkFromChunkCoords(key.x(), key.z());
        int y = key.y() << 4;
        if (chunk.isEmpty() || !chunk.isChunkLoaded || !chunk.isTerrainPopulated || chunk.getAreLevelsEmpty(y, y + 15))
            return null;
        return chunk;
    }

    /*
     * A busy destination can spend every frame's budget before the source floor gets a turn.
     */
    private boolean prepareEntrance(ReturnView view) {
        var source = terrain.blocks(view.center.dimension());
        Candidate refresh = null;
        for (var key : view.sections) {
            if (!view.nearEntrance(key)) continue;
            var entry = cache.get(key);
            if (entry != null && !entry.local && horizon.containsKey(key)) continue;
            var chunk = departureChunk(key);
            if (chunk == null) continue;
            int id = System.identityHashCode(chunk);
            if (readyLocal(entry, id)) {
                entry.preparedFrame = frame;
                continue;
            }
            long version = source instanceof RemoteBlocks blocks ? blocks.revision(key.x(), key.y(), key.z()) : 0;
            if (version != 0 && entry != null
                && !entry.local
                && !entry.dirty
                && entry.sourceRevision == version
                && entry.mesh.materialsCurrent()
                && !entry.withdrawn()) {
                entry.preparedFrame = frame;
                continue;
            }
            if (System.nanoTime() + PREPARATION_RESERVE >= deadline) return true;
            var candidate = new Candidate(
                key,
                version == 0 ? world : source,
                version == 0 ? id : version,
                key.distance(view.origin));
            if (entry != null && entry.local
                && entry.sourceRevision == id
                && !entry.departed
                && entry.mesh.materialsCurrent()
                && (!entry.dirty || entry.neighborOnly)) {
                if (refresh == null) refresh = candidate;
                continue;
            }
            resolve(candidate, Request.PREPARE);
            if (compiled) return true;
        }
        if (refresh != null) {
            resolve(refresh, Request.PREPARE);
            return true;
        }
        return false;
    }

    private void refreshDeparture(ReturnView view) {
        if (!view.thirdPerson || !view.nearSource || PortalHandoff.pendingFace() != null || !currentApproach(world))
            return;
        boolean chained = !view.local() && lastArrival != null
            && PortalHandoff.showActors(view.center.dimension())
            && (returning == null || !returning.includes(view.entrance.portal()));
        if (!view.local() && !chained && prepareEntrance(view)) return;
        if (!chained && localColumns.isEmpty() || !approaching(world)) return;
        for (var key : view.sections) {
            if (Math.abs(key.x() - view.center.x()) > 1 || Math.abs(key.z() - view.center.z()) > 1) continue;
            var column = localColumns.get(LoadPlan.key(key.x(), key.z()));
            var entry = column == null ? null : column.entries[key.y()];
            if (entry == null ? !chained : !entry.dirty && !entry.relight || entry.departed) continue;
            var chunk = departureChunk(key);
            if (chunk == null) continue;
            if (System.nanoTime() + PREPARATION_RESERVE >= deadline) return;
            int id = System.identityHashCode(chunk);
            var prepared = resolve(new Candidate(key, world, id, key.distance(view.origin)), Request.PREPARE);
            if (prepared != null && (chained || horizon.containsKey(key))) retain(key, prepared);
            return;
        }
    }

    private boolean returningActive() {
        return returning != null && (PortalCameraExit.holds(returning.entrance) && returning.current()
            || returning.valid() && (returning.matches(PortalHandoff.terrainFace())
                || returning.returningThrough(PortalHandoff.pendingFace())));
    }

    protected boolean preparingThirdPerson() {
        return preparing != null && preparing.thirdPerson;
    }

    public boolean hasReturn(PortalSnapshot portal) {
        return returning != null && returning.includes(portal) && returningActive();
    }

    private boolean hasDepartureMesh(Section key) {
        var entry = cache.get(key);
        return entry != null && entry.departed
            && !entry.dirty
            && entry.mesh.materialsCurrent()
            && entry.mesh.hasContents();
    }

    private void appendReturn(ReturnView view, PortalCamera camera, ViewCone cone, List<PortalSectionMesh> visible,
        CutView cut, SectionReadiness readiness, PortalLodPlan lod) {
        var remote = terrain.blocks(view.center.dimension());
        var retained = view.departed.iterator();
        while (retained.hasNext()) {
            var key = retained.next();
            var entry = cache.get(key);
            if (entry == null || !entry.departed) {
                retained.remove();
                continue;
            }
            int x = key.x(), y = key.y(), z = key.z();
            /*
             * Keep solid geometry until its replacement is ready. Air and withdrawal retire it immediately.
             */
            var blocks = remote instanceof RemoteBlocks snapshot ? snapshot : null;
            if (entry.returnRevision != 0 && (blocks == null || !blocks.sameSubscription(x, z, entry.returnRevision)))
                entry.dirty = true;
            if (!entry.dirty && blocks != null && blocks.ipclassic$hasSection(x, y, z)) {
                if ((blocks.occupiedSections(x, z) & 1 << y) == 0) entry.dirty = true;
                else if (entry.returnRevision == 0) {
                    entry.returnRevision = blocks.revision(x, y, z);
                    entry.mesh.staticTiles()
                        .clear();
                }
            }
            if (entry.dirty) {
                if (entry.lastFrame != frame) {
                    cache.remove(key);
                    release(entry);
                    retained.remove();
                }
                continue;
            }
            if (!entry.mesh.materialsCurrent()) continue;
            int bx = x << 4, by = y << 4, bz = z << 4;
            if (!camera.intersects(bx, by, bz, bx + 16, by + 16, bz + 16)
                || !cone.mayContain(bx, by, bz, bx + 16, by + 16, bz + 16)) continue;
            if (readiness != null && nativeOwns(key, readiness, null)) continue;
            if (lod != null && !lod.coverSection(x, y, z)) continue;
            if (entry.lastFrame != frame) use(entry, entry.mesh.distanceSquared(camera.eye()));
            if (cut != null) cut.append(entry, visible, frame);
            if (entry.mesh.hasContents()) visible.add(entry.mesh);
        }
    }

    private void retireReturn(ReturnView view) {
        for (var key : view.departed) {
            var entry = cache.get(key);
            if (entry == null || !entry.departed) continue;
            cache.remove(key);
            release(entry);
        }
    }

    public void beginFrame(WorldClient currentWorld, long deadline) {
        var scope = WORLD_FRAME.get();
        if (scope.cache == this && open && world == currentWorld) return;
        if (world != currentWorld) {
            var approach = world == null ? preparing : null;
            if (PortalHandoff.pending() || idleWorld != null && idleWorld.get() == currentWorld) detachWorld();
            else close();
            if (approach != null && approach.center.dimension() == currentWorld.provider.dimensionId
                && approach.valid()
                && approach.current()) preparing = approach;
            idleWorld = null;
            world = currentWorld;
            renderThread = Thread.currentThread();
        }
        if (returning != null && !returningActive()) {
            retireReturn(returning);
            returning = null;
        }
        if (lastArrival != null && !PortalHandoff.terrainPending()) {
            lastArrival = null;
            releaseHorizon(frame);
            settled.clear();
        }
        if (localLanding != null && !PortalHandoff.pending()) localLanding = null;
        if (revisiting != null && (!revisiting.valid() || revisiting.center.dimension() != world.provider.dimensionId
            || !revisiting.returningThrough(PortalHandoff.terrainFace()))) {
            retireReturn(revisiting);
            revisiting = null;
        }
        var remote = terrain.distant();
        boolean replaced = visibilitySource != remote;
        if (replaced || remote != null && visibilityGeneration != remote.generation()) {
            visibilitySource = remote;
            visibilityGeneration = remote == null ? 0 : remote.generation();
            boolean localArrival = PortalHandoff.changingDimension() && !PortalHandoff.transferringView();
            cache.entrySet()
                .removeIf(item -> {
                    var entry = item.getValue();
                    if (entry.local || !replaced && !entry.withdrawn()) return false;
                    horizon.remove(item.getKey());
                    release(entry, localArrival);
                    return true;
                });
        }
        if (invalidateLocal) {
            invalidateLocal = false;
            for (var column : localColumns.values()) column.invalidate(0xffff, false);
        }
        if (Mods.angelicaRenderer()) updateLightMode();
        frame++;
        activeSections = 0;
        activeBytes = 0;
        this.deadline = deadline;
        compiled = false;
        budgetSpent = false;
        refresh = nextRefresh;
        nextRefresh = null;
        open = true;
        if (scope.depth > 0 && scope.cache == null) scope.cache = this;
        distant.beginFrame(world, deadline, remote);
        if (preparing != null && RenderViews.depth() == 0) refreshDeparture(preparing);
    }

    public List<PortalSectionMesh> visible(int dimension, Vec3D exit, PortalCamera camera, ViewCone cone, int radius) {
        return visible(dimension, exit, camera, cone, radius, null, null, null, null);
    }

    public List<PortalSectionMesh> visible(int dimension, Vec3D exit, PortalCamera camera, ViewCone cone, int radius,
        PortalSnapshot boundary) {
        return visible(dimension, exit, camera, cone, radius, boundary, false);
    }

    public List<PortalSectionMesh> visible(int dimension, Vec3D exit, PortalCamera camera, ViewCone cone, int radius,
        PortalSnapshot boundary, boolean crossing) {
        if (!crossing && boundary != null) prepareDoorway(boundary);
        var cut = boundary == null || crossing ? null : cuts.computeIfAbsent(boundary, CutView::new);
        var eye = crossing && boundary != null ? Section.at(boundary.targetDimension(), camera.eye()) : null;
        return visible(dimension, exit, camera, cone, radius, null, cut, hasReturn(boundary) ? returning : null, eye);
    }

    public List<PortalSectionMesh> arriving(Vec3D focus, PortalCamera camera, int radius) {
        return arriving(focus, camera, radius, new SectionReadiness(world));
    }

    protected List<PortalSectionMesh> arriving(Vec3D focus, PortalCamera camera, int radius,
        SectionReadiness readiness) {
        landingTiles.clear();
        if (focus == null) {
            releaseHorizon(frame - 1);
            var visible = new ArrayList<PortalSectionMesh>(liveEdges.size());
            try (var columns = arrivalColumns.acquire()) {
                appendEdges(camera, readiness, visible, false, columns);
            }
            PortalSectionMesh.sortVisible(visible, camera.eye());
            return visible;
        }
        boolean pending = PortalHandoff.pending();
        if (lastArrival != focus) {
            if (lastArrival == null && PortalHandoff.transferringView()) {
                distant.arrive(PortalHandoff.terrainFace());
                landingFrame = frame;
            }
            lastArrival = focus;
            horizon.clear();
            liveEdges.clear();
            edgeRadius = 0;
            settled.clear();
            if (pending) captureFrame = frame;
        }
        if (!pending) {
            var visible = new ArrayList<PortalSectionMesh>(horizon.size());
            if (edgeRadius == 0) captureEdges(camera.eye());
            try (var columns = arrivalColumns.acquire()) {
                appendEdges(camera, readiness, visible, true, columns);
                appendHorizon(camera, radius, readiness, visible, null, null, columns);
            }
            PortalSectionMesh.sortVisible(visible, camera.eye());
            return visible;
        }
        return visible(
            world.provider.dimensionId,
            focus,
            camera,
            ViewCone.UNBOUNDED,
            radius,
            readiness,
            null,
            revisiting,
            null);
    }

    protected boolean prepared(UUID face, int target, Vec3D point, double width) {
        if (!(terrain.blocks(target) instanceof RemoteBlocks blocks) || terrain.distant() != visibilitySource)
            return false;
        double half = width * .5;
        int x0 = (int) Math.floor(point.x() - half) >> 4, x1 = (int) Math.floor(point.x() + half) >> 4;
        int z0 = (int) Math.floor(point.z() - half) >> 4, z1 = (int) Math.floor(point.z() + half) >> 4;
        int y = (int) Math.floor(point.y()) >> 4;
        if (y < 0 || y > 15 || x1 - x0 > 2 || z1 - z0 > 2) return false;
        int levels = (7 << y >>> 1) & 0xffff;
        for (int x = x0; x <= x1; x++) {
            for (int z = z0; z <= z1; z++) {
                if (!preparedColumn(blocks, target, x, z, levels)) return false;
            }
        }
        return distant.prepared(face, target) || distant.freshPreview(face, target, preview -> {
            if (!preview.hasOpaque()) return false;
            int sx = preview.sectionX(), sy = preview.sectionY(), sz = preview.sectionZ();
            if (sx < x0 || sx > x1 || sz < z0 || sz > z1 || (blocks.occupiedSections(sx, sz) & levels & 1 << sy) == 0)
                return false;
            var entry = cache.get(new Section(target, sx, sy, sz));
            return entry != null && entry.mesh == preview;
        });
    }

    private boolean preparedColumn(RemoteBlocks blocks, int target, int x, int z, int levels) {
        if (!blocks.hasColumn(x, z)) return false;
        if ((blocks.pendingSections(x, z) & levels) != 0) return false;
        for (int occupied = blocks.occupiedSections(x, z) & levels; occupied != 0; occupied &= occupied - 1) {
            int height = Integer.numberOfTrailingZeros(occupied);
            var entry = cache.get(new Section(target, x, height, z));
            if (entry == null || entry.local
                || entry.dirty
                || entry.withdrawn()
                || entry.sourceRevision != blocks.revision(x, height, z)
                || !entry.mesh.materialsCurrent()) return false;
        }
        return true;
    }

    protected boolean hasDistantArrival() {
        return distant.hasArrival();
    }

    protected boolean hasLiveEdges() {
        return (!liveEdges.isEmpty() || !horizon.isEmpty()) && PortalConfig.renderPortals
            && PortalConfig.seamlessTravel;
    }

    /*
     * After a one-way entrance expires, only the populated player column can support the transition.
     */
    protected Vec3D localPoint(Minecraft client) {
        if (!PortalConfig.seamlessTravel || !PortalHandoff.changingDimension() || PortalHandoff.transferringView())
            return null;
        var target = client.theWorld;
        int dimension = target.provider.dimensionId;
        var point = PortalHandoff.destinationPoint(dimension);
        if (point == null || PortalHandoff.awaitingPosition(dimension)
            || localLanding != null && localLanding.point == point && localLanding.levels == 0) return null;
        var player = client.thePlayer;
        if (player == null || player.worldObj != target
            || player.dimension != dimension
            || player.isDead
            || player != client.renderViewEntity) return null;
        int x = (int) Math.floor(point.x()) >> 4, z = (int) Math.floor(point.z()) >> 4;
        if ((int) Math.floor(player.posX) >> 4 != x || (int) Math.floor(player.posZ) >> 4 != z) {
            if (localLanding != null && localLanding.point == point) localLanding.levels = 0;
            return null;
        }
        return point;
    }

    protected List<PortalSectionMesh> localMeshes(Vec3D point, PortalCamera camera, SectionReadiness readiness) {
        landingTiles.clear();
        horizon.clear();
        liveEdges.clear();
        var provider = world.getChunkProvider();
        if (provider == null || provider.getClass() != ChunkProviderClient.class) return List.of();
        int x = (int) Math.floor(point.x()) >> 4, z = (int) Math.floor(point.z()) >> 4;
        int y = (int) Math.floor(point.y()) >> 4;
        if (y < 0 || y > 15) return List.of();
        var chunk = provider.provideChunk(x, z);
        if (chunk == null || chunk.isEmpty()
            || chunk.worldObj != world
            || chunk.xPosition != x
            || chunk.zPosition != z
            || !chunk.isChunkLoaded
            || !chunk.isTerrainPopulated) return List.of();
        long id = LoadPlan.key(x, z);
        boolean starting = localLanding == null || localLanding.point != point;
        if (starting || localLanding.get() != chunk) {
            var nativeColumn = settled.get(id);
            int eye = (int) Math.floor(
                camera.eye()
                    .y())
                >> 4;
            int levels = eye == y + 1 && y < 15 ? 3 << y : 3 << y >>> 1;
            if (nativeColumn != null && nativeColumn.get() == chunk) levels &= ~nativeColumn.submitted;
            localLanding = new LocalLanding(point, chunk, levels);
        }
        int revision = System.identityHashCode(chunk);
        /*
         * Only the first live landing can complete the floor and eye sections together.
         */
        boolean pair = starting && !compiled && !budgetSpent;
        List<PortalSectionMesh> visible = null;
        for (int mask = localLanding.levels; mask != 0; mask &= mask - 1) {
            int level = Integer.numberOfTrailingZeros(mask);
            int bit = 1 << level;
            if (readiness.ready(x, level, z, chunk)) {
                localLanding.levels &= ~bit;
                continue;
            }
            if (readiness.collectMissingTiles(landingTiles)) continue;
            if ((localLanding.promoted & bit) == 0 && readiness.promoteInitialBuild(x, level, z))
                localLanding.promoted |= bit;
            if (invalidateLocal
                || !camera.intersects(x << 4, level << 4, z << 4, (x + 1) << 4, (level + 1) << 4, (z + 1) << 4))
                continue;
            /*
             * The entrance may have supplied the only mesh. Rebuild from the player's own populated column.
             */
            var key = new Section(world.provider.dimensionId, x, level, z);
            var entry = resolve(
                new Candidate(key, world, revision, key.distance(point)),
                pair && visible != null ? Request.LANDING_PAIR : Request.ARRIVAL);
            if (entry == null || !entry.local || entry.dirty && !entry.neighborOnly || invalidateLocal) continue;
            var column = localColumns.get(id);
            if (column == null || column.source == null
                || column.source.get() != chunk
                || column.entries[level] != entry) continue;
            readiness.collectLocalTiles(entry.mesh, landingTiles);
            if (!entry.mesh.hasContents()) continue;
            if (visible == null) visible = new ArrayList<>(2);
            visible.add(entry.mesh);
        }
        if (visible == null) return List.of();
        PortalSectionMesh.sortVisible(visible, camera.eye());
        return visible;
    }

    protected Set<TileEntity> landingTiles() {
        return landingTiles;
    }

    protected List<PortalSectionMesh> arrivingDistant(PortalCamera camera, PortalOcclusion.Landing occlusion) {
        return distant.arriving(camera, occlusion);
    }

    /*
     * Occlusion does not transfer a submitted section back to the snapshot. A replacement chunk starts fresh.
     */
    private boolean nativeOwns(Section key, SectionReadiness readiness, Chunk chunk) {
        if (chunk == null) chunk = world.getChunkFromChunkCoords(key.x(), key.z());
        long id = LoadPlan.key(key.x(), key.z());
        var column = settled.get(id);
        if (column != null && column.get() != chunk) {
            settled.remove(id);
            column = null;
        }
        if (chunk == null || chunk.isEmpty()) return false;
        int level = 1 << key.y();
        if (column != null && (column.submitted & level) != 0) return true;
        if (!readiness.ready(key.x(), key.y(), key.z(), chunk)) return readiness.collectMissingTiles(landingTiles);
        horizon.remove(key);
        if (readiness.emptySection()) return true;
        if (column == null) {
            column = new NativeColumn(chunk);
            settled.put(id, column);
        }
        column.submitted |= level;
        return true;
    }

    private Visibility visibility(boolean arriving) {
        var history = terrain.distant();
        if (history == null) return null;
        if (!arriving) return history.visibility(RenderViews.path());
        var face = PortalHandoff.terrainFace();
        return face == null ? null : history.visibility(List.of(face));
    }

    private List<PortalSectionMesh> visible(int dimension, Vec3D exit, PortalCamera camera, ViewCone cone, int radius,
        SectionReadiness readiness, CutView cut, ReturnView retained, Section eye) {
        try (var inputs = batch.acquire()) {
            return visible(dimension, exit, camera, cone, radius, readiness, cut, retained, eye, inputs);
        }
    }

    private List<PortalSectionMesh> visible(int dimension, Vec3D exit, PortalCamera camera, ViewCone cone, int radius,
        SectionReadiness readiness, CutView cut, ReturnView retained, Section eye, CandidateBatch inputs) {
        boolean arriving = readiness != null;
        boolean localMove = arriving && !PortalHandoff.changingDimension();
        var candidates = inputs.sorted;
        IBlockAccess remote = terrain.blocks(dimension);
        boolean local = dimension == world.provider.dimensionId;
        int cx = (int) Math.floor(exit.x()) >> 4;
        int cy = (int) Math.floor(exit.y()) >> 4;
        int cz = (int) Math.floor(exit.z()) >> 4;
        int search = arriving ? Math.min(ARRIVAL_BUILD_RADIUS, radius) : radius;
        int low = Math.max(0, cy - search);
        int high = Math.min(15, cy + search);
        var lod = arriving ? null
            : distant.plan(dimension, cx, cz, radius, terrain.hasSky(dimension), retained != null);
        if (!local && remote == null && lod == null && retained == null) return List.of();
        int levels = low <= high ? (0xffff << low) & (0xffff >>> (15 - high)) : 0;
        if (lod != null) lod.limitHeight(levels);
        var snapshots = remote instanceof RemoteBlocks blocks ? blocks : null;
        var owner = remote == null ? null : visibility(arriving);
        List<PortalSectionMesh> captured = null;
        if (arriving && captureFrame == frame) {
            captured = new ArrayList<>(Math.min(cache.size(), 1024));
            captureHorizon(dimension, exit, radius, camera, readiness, captured, owner);
        }
        for (int sx = cx - search; sx <= cx + search; sx++) {
            for (int sz = cz - search; sz <= cz + search; sz++) {
                // In 1.7.10 ChunkProviderClient.chunkExists always returns true, even for EmptyChunk.
                Chunk chunk = local ? world.getChunkFromChunkCoords(sx, sz) : null;
                boolean loaded = chunk != null && !chunk.isEmpty();
                if (!loaded && (remote == null || !terrain.hasColumn(dimension, sx, sz))) continue;
                if (lod != null) {
                    if (!loaded && snapshots != null) lod.coverPending(sx, sz, snapshots.pendingSections(sx, sz));
                    else lod.cover(sx, sz);
                }
                int visibleLevels = !loaded && snapshots != null ? levels & snapshots.occupiedSections(sx, sz) : levels;
                if (arriving && loaded) {
                    var column = settled.get(LoadPlan.key(sx, sz));
                    if (column != null && column.get() == chunk) visibleLevels &= ~column.submitted;
                }
                if (visibleLevels == 0) continue;
                int x = sx << 4;
                int z = sz << 4;
                for (int remaining = camera.visibleSections(cone, x, z, visibleLevels); remaining
                    != 0; remaining &= remaining - 1) {
                    int sy = Integer.numberOfTrailingZeros(remaining);
                    int y = sy << 4;
                    if (loaded && !arriving && chunk.getAreLevelsEmpty(y, y + 15)) {
                        continue;
                    }
                    var candidate = inputs.next(dimension, sx, sy, sz);
                    if (arriving && nativeOwns(candidate.section, readiness, chunk)) continue;
                    /*
                     * A second entrance can already have a live preview while the first subscription drains.
                     */
                    long snapshot = !loaded || arriving ? terrain.revision(dimension, sx, sy, sz) : 0;
                    if (snapshot == 0 && (!loaded || arriving && chunk.getAreLevelsEmpty(y, y + 15))) continue;
                    int id = loaded ? System.identityHashCode(chunk) : 0;
                    var held = loaded && snapshot != 0 && !localMove ? horizon.get(candidate.section) : null;
                    boolean useLocal = loaded && (snapshot == 0
                        || chunk.isTerrainPopulated && (localMove ? readyLocal(cache.get(candidate.section), id)
                            : held != null && held.current(cache.get(candidate.section), id)));
                    long revision = useLocal ? id : snapshot;
                    inputs.add(candidate, useLocal ? world : remote, revision, exit);
                }
            }
        }
        // Fill holes around the exit first, independent of how far the transformed eye is from it.
        candidateOrder.sort(candidates, arriving);
        if (!arriving && refresh != null && refresh.dimension() == dimension && !budgetSpent) {
            for (var candidate : candidates) {
                if (!refresh.equals(candidate.section)) continue;
                refresh = null;
                resolve(candidate, arriving);
                break;
            }
        }
        var preview = !arriving && !local && lod != null && owner != null && RenderViews.depth() == 1
            ? new Preview(
                candidates.size() + Math.min(
                    64,
                    PortalDistantTerrain.statistics()
                        .remote()),
                owner)
            : null;
        List<PortalSectionMesh> meshes = captured != null ? captured
            : preview != null ? preview : new ArrayList<>(candidates.size() + (arriving ? horizon.size() : 0));
        for (Candidate candidate : candidates) {
            var entry = resolve(candidate, arriving);
            /*
             * A third-person eye can already be through the next portal while the landing uses this frame's build.
             */
            if (entry == null && budgetSpent
                && (eye != null && eye.equals(candidate.section) || !arriving && retained != null
                    && retained.entranceLayer(candidate.section)
                    && !hasDepartureMesh(candidate.section))) {
                entry = resolve(candidate, Request.CAMERA);
            }
            if (entry == null && lod != null) {
                var key = candidate.section;
                lod.pendingSection(key.x(), key.y(), key.z());
                continue;
            }
            if (entry != null) {
                if (entry.sourceRevision == candidate.revision) {
                    entry.record(owner);
                    if (preview != null && !entry.local && !entry.dirty) preview.record(entry.mesh);
                }
                if (cut != null) {
                    cut.prepare(candidate, entry, frame);
                    cut.append(entry, meshes, frame);
                }
                if (!entry.mesh.hasContents()) continue;
                /*
                 * The new world's column can arrive before its preview or before the native tile list.
                 */
                if (arriving && entry.local) readiness.collectLocalTiles(entry.mesh, landingTiles);
                meshes.add(entry.mesh);
                /*
                 * A late near bake was absent from the capture at arrival. Retain its exact revision until upload.
                 */
                if (arriving && entry.sourceRevision == candidate.revision) retain(candidate.section, entry);
                // The budget may leave a previous mesh visible until a later frame.
                if (lod != null && !local && !entry.local && entry.sourceRevision == candidate.revision) {
                    var key = candidate.section;
                    distant.observe(dimension, key.x(), key.y(), key.z(), candidate.revision, candidate.blocks, owner);
                }
            }
        }
        if (arriving && captured == null) {
            try (var columns = arrivalColumns.acquire()) {
                appendHorizon(camera, radius, readiness, meshes, exit, owner, columns);
            }
        }
        /*
         * Return meshes also own near cells. Include them before requesting distant replacements.
         */
        if (retained != null) appendReturn(retained, camera, cone, meshes, cut, readiness, lod);
        if (lod != null) distant.append(lod, camera, cone, meshes, retained != null);
        PortalSectionMesh.sortVisible(meshes, camera.eye());
        return meshes;
    }

    /**
     * Nearby walls or a roof can shade the exit even when the camera cannot see them.
     */
    public List<PortalSectionMesh> shadowCasters(int dimension, Vec3D exit, int radius,
        List<PortalSectionMesh> visible) {
        if (visible.isEmpty()) return visible;
        int cx = (int) Math.floor(exit.x()) >> 4;
        int cy = (int) Math.floor(exit.y()) >> 4;
        int cz = (int) Math.floor(exit.z()) >> 4;
        int reach = Math.min(1, radius);
        boolean local = dimension == world.provider.dimensionId;
        IBlockAccess remote = terrain.blocks(dimension);
        var owner = remote == null ? null : visibility(false);
        // The plane through a wall is visible only to this eye. It is not a physical shadow caster.
        var casters = visible;
        for (var mesh : visible) {
            if (!mesh.cut()) continue;
            casters = new ArrayList<>(visible);
            casters.removeIf(PortalSectionMesh::cut);
            break;
        }
        for (int x = cx - reach; x <= cx + reach; x++) {
            for (int z = cz - reach; z <= cz + reach; z++) {
                Chunk chunk = local ? world.getChunkFromChunkCoords(x, z) : null;
                boolean loaded = chunk != null && !chunk.isEmpty();
                if (!loaded && (remote == null || !terrain.hasColumn(dimension, x, z))) continue;
                int low = Math.max(0, cy - reach);
                int high = Math.min(15, cy + (x == cx && z == cz ? radius : Math.min(radius, 2)));
                if (low > high) continue;
                int levels = (0xffff << low) & (0xffff >>> (15 - high));
                if (!loaded && remote instanceof RemoteBlocks blocks) levels &= blocks.occupiedSections(x, z);
                for (; levels != 0; levels &= levels - 1) {
                    int y = Integer.numberOfTrailingZeros(levels);
                    if (loaded && chunk.getAreLevelsEmpty(y << 4, (y << 4) + 15)) continue;
                    long revision = loaded ? System.identityHashCode(chunk) : terrain.revision(dimension, x, y, z);
                    if (!loaded && revision == 0) continue;
                    var section = new Section(dimension, x, y, z);
                    var cached = cache.get(section);
                    // A nearby second camera can see a wall outside this camera's aperture. It still casts here.
                    if (cached != null && cached.lastFrame == frame && visible.contains(cached.mesh)) continue;
                    double dx = (x << 4) + 8.0 - exit.x();
                    double dy = (y << 4) + 8.0 - exit.y();
                    double dz = (z << 4) + 8.0 - exit.z();
                    /*
                     * Even an outdated caster must not spend the guaranteed first build after the deadline.
                     */
                    boolean reuse = budgetSpent || System.nanoTime() + PREPARATION_RESERVE >= deadline;
                    if (reuse && cached == null) continue;
                    var candidate = new Candidate(
                        section,
                        loaded ? world : remote,
                        revision,
                        dx * dx + dy * dy + dz * dz);
                    var entry = reuse && cached.lastFrame != frame ? useCached(candidate, cached, loaded)
                        : resolve(candidate, false);
                    if (entry == null) continue;
                    if (entry.sourceRevision == revision) entry.record(owner);
                    if (!entry.mesh.hasContents()) continue;
                    if (casters == visible) casters = new ArrayList<>(visible);
                    casters.add(entry.mesh);
                }
            }
        }
        return casters;
    }

    /**
     * Probe cached casters while the isolated shadow pass has the destination light direction.
     */
    protected static void cachedShadows(PortalShaderView.View view, Vec3D light, double distance, int radius,
        List<PortalSectionMesh> output) {
        var active = WORLD_FRAME.get().cache;
        if (active == null || !active.open || active.world == null || active.renderThread != Thread.currentThread())
            return;
        double axis = light.maxAbsComponent();
        if (!(axis > 0) || !Double.isFinite(axis) || !(distance > 0) || !Double.isFinite(distance)) return;
        var node = view.node();
        var exit = LoadPlanner.streamingFocus(node.portal(), node.eyeInTarget());
        int cx = (int) Math.floor(exit.x()) >> 4;
        int cy = (int) Math.floor(exit.y()) >> 4;
        int cz = (int) Math.floor(exit.z()) >> 4;
        int dimension = view.dimension();
        boolean local = dimension == active.world.provider.dimensionId;
        var remote = !local && active.terrain.blocks(dimension) instanceof RemoteBlocks blocks ? blocks : null;
        var owner = remote == null ? null : active.visibility(false);
        if (!local && (owner == null || !owner.valid() || active.visibilitySource != active.terrain.distant())) return;
        var step = light.div(axis);
        int steps = Math.min(SHADOW_STEPS, (int) Math.ceil(distance * axis / 16));
        int remaining = SHADOW_RECEIVERS;
        var visible = view.meshes();
        for (int i = 0; i < Math.min(16, visible.size()); i++) {
            var receiver = visible.get(i);
            if (!receiver.terrainSection() || !receiver.generationCurrent()) continue;
            for (int n = 1; n <= steps; n++) {
                int x = receiver.sectionX() + (int) Math.floor(0.5 + n * step.x());
                int y = receiver.sectionY() + (int) Math.floor(0.5 + n * step.y());
                int z = receiver.sectionZ() + (int) Math.floor(0.5 + n * step.z());
                if (y < 0 || y > 15
                    || Math.abs(x - cx) > radius
                    || Math.abs(y - cy) > radius
                    || Math.abs(z - cz) > radius) break;
                var entry = active.cache.get(new Section(dimension, x, y, z));
                if (entry == null || entry.local != local
                    || entry.dirty
                    || entry.departed
                    || !entry.mesh.terrainSection()
                    || !entry.mesh.sameMaterials(receiver)) continue;
                /*
                 * Sibling cameras can use the same section in different shadow maps within one frame.
                 */
                boolean inUse = entry.lastFrame == active.frame;
                if (inUse && (view.shadowCasters()
                    .contains(entry.mesh) || output.contains(entry.mesh))) continue;
                if (entry.local) {
                    if (!active.currentChunk(entry, x, z)) continue;
                } else if (remote == null
                    || (entry.owner != owner && (entry.shared == null || !entry.shared.contains(owner)))
                    || !remote.hasColumn(x, z)
                    || remote.revision(x, y, z) != entry.sourceRevision
                    || remote.meshRevision(x, y, z) != entry.revision) continue;
                if (!inUse) active.use(entry, entry.mesh.distanceSquared(exit));
                output.add(entry.mesh);
            }
            if (--remaining == 0) break;
        }
    }

    private boolean currentChunk(Entry entry, int x, int z) {
        /*
         * Only the native client provider guarantees a lookup without generating chunks.
         */
        var provider = world.getChunkProvider();
        if (invalidateLocal || provider == null || provider.getClass() != ChunkProviderClient.class) return false;
        var chunk = provider.provideChunk(x, z);
        return chunk != null && !chunk.isEmpty() && System.identityHashCode(chunk) == entry.sourceRevision;
    }

    /*
     * Submit distant sections during capture and leave the immediate area to the landing search.
     */
    private void captureHorizon(int dimension, Vec3D exit, int radius, PortalCamera camera, SectionReadiness readiness,
        List<PortalSectionMesh> visible, Visibility owner) {
        int cx = (int) Math.floor(exit.x()) >> 4;
        int cy = (int) Math.floor(exit.y()) >> 4;
        int cz = (int) Math.floor(exit.z()) >> 4;
        boolean localMove = !PortalHandoff.changingDimension();
        for (var item : cache.entrySet()) {
            var key = item.getKey();
            var entry = item.getValue();
            if (key.dimension() != dimension || !entry.mesh.hasContents()) continue;
            int ring = Math.max(Math.abs(key.x() - cx), Math.max(Math.abs(key.y() - cy), Math.abs(key.z() - cz)));
            if (ring > radius || !entry.mesh.materialsCurrent()) continue;
            if (entry.local) {
                /*
                 * The last local portal draw can be ahead of the main camera's new visibility graph.
                 */
                if (!localMove || entry.departed
                    || entry.lastFrame < frame - 1
                    || entry.dirty && !entry.neighborOnly
                    || !currentChunk(entry, key.x(), key.z())) continue;
            } else {
                long revision = terrain.revision(dimension, key.x(), key.y(), key.z());
                if (revision == 0
                    || revision != entry.sourceRevision && (!(terrain.blocks(dimension) instanceof RemoteBlocks blocks)
                        || !blocks.canReuseMesh(key.x(), key.y(), key.z(), entry.sourceRevision)))
                    continue;
            }
            if (ring > ARRIVAL_BUILD_RADIUS) {
                int x = key.x() << 4, y = key.y() << 4, z = key.z() << 4;
                if (camera.intersects(x, y, z, x + 16, y + 16, z + 16)
                    && !drawRetained(key, entry, exit, readiness, visible, owner, null)) continue;
            }
            horizon.put(key, new Retained(entry.sourceRevision, entry.local));
        }
    }

    private boolean drawRetained(Section key, Entry entry, Vec3D center, SectionReadiness readiness,
        List<PortalSectionMesh> visible, Visibility owner, ColumnView column) {
        if (column == null || (column.pending & 1 << key.y()) == 0) {
            if (readiness.ready(key.x(), key.y(), key.z(), column == null ? null : column.chunk)) return false;
            if (readiness.collectMissingTiles(landingTiles)) return true;
        }
        if (column != null && !entry.local
            && terrain.blocks(key.dimension()) instanceof RemoteBlocks live
            && live.hasColumn(key.x(), key.z())) {
            long revision = live.revision(key.x(), key.y(), key.z());
            if (revision != entry.sourceRevision || entry.revision != live.meshRevision(key.x(), key.y(), key.z())) {
                var next = resolve(new Candidate(key, live, revision, key.distance(center)), Request.ARRIVAL);
                if (next == null) return true;
                if (next != entry) {
                    next.record(entry.owner);
                    next.shared = entry.shared;
                    retain(key, next);
                    entry = next;
                }
            }
        }
        if (entry.local) readiness.collectLocalTiles(entry.mesh, landingTiles);
        if (entry.lastFrame != frame) use(entry, entry.mesh.distanceSquared(center));
        entry.record(owner);
        visible.add(entry.mesh);
        return true;
    }

    private void retain(Section key, Entry entry) {
        var previous = horizon.get(key);
        if (previous == null || !previous.matches(entry))
            horizon.put(key, new Retained(entry.sourceRevision, entry.local));
    }

    /*
     * Keep only last frame's live sections until their first native submission. Remote authority ends here.
     */
    private void releaseHorizon(long previous) {
        if (horizon.isEmpty()) return;
        if (edgeRadius == 0) edgeRadius = Minecraft.getMinecraft().gameSettings.renderDistanceChunks;
        for (var item : horizon.entrySet()) {
            var retained = item.getValue();
            if (!retained.local()) continue;
            var key = item.getKey();
            var column = localColumns.get(LoadPlan.key(key.x(), key.z()));
            if (column == null || column.source == null) continue;
            var entry = column.entries[key.y()];
            if (entry == null || entry.lastFrame < previous || !retained.matches(entry)) continue;
            liveEdges.put(key, column.source);
        }
        horizon.clear();
    }

    /*
     * Only previously visible edges can outlast the native renderer's missing outer neighbors.
     */
    private void captureEdges(Vec3D eye) {
        edgeRadius = Minecraft.getMinecraft().gameSettings.renderDistanceChunks;
        if (edgeRadius <= ARRIVAL_BUILD_RADIUS || !PortalConfig.seamlessTravel) return;
        int cx = (int) Math.floor(eye.x()) >> 4;
        int cz = (int) Math.floor(eye.z()) >> 4;
        for (var key : horizon.keySet()) {
            if (Math.max(Math.abs(key.x() - cx), Math.abs(key.z() - cz)) == edgeRadius) liveEdges.put(key, null);
        }
        if (!distant.hasArrival()) return;
        for (int i = -edgeRadius; i < edgeRadius; i++) {
            addExposed(cx + i, cz - edgeRadius);
            addExposed(cx - i, cz + edgeRadius);
            addExposed(cx - edgeRadius, cz - i);
            addExposed(cx + edgeRadius, cz + i);
        }
    }

    private void addExposed(int x, int z) {
        for (int levels = distant.exposedLevels(x, z); levels != 0; levels &= levels - 1) {
            var key = new Section(world.provider.dimensionId, x, Integer.numberOfTrailingZeros(levels), z);
            liveEdges.put(key, null);
        }
    }

    /*
     * Build replacements from populated client chunks within the normal frame budget.
     */
    private void appendEdges(PortalCamera camera, SectionReadiness readiness, List<PortalSectionMesh> visible,
        boolean accepting, ArrivalColumns columns) {
        if (liveEdges.isEmpty()) return;
        var provider = world.getChunkProvider();
        if (!hasLiveEdges() || provider == null
            || provider.getClass() != ChunkProviderClient.class
            || edgeRadius != Minecraft.getMinecraft().gameSettings.renderDistanceChunks) {
            liveEdges.clear();
            return;
        }
        var eye = camera.eye();
        int cx = (int) Math.floor(eye.x()) >> 4;
        int cz = (int) Math.floor(eye.z()) >> 4;
        Map.Entry<Section, WeakReference<Chunk>> deferred = null;
        Chunk deferredChunk = null;
        var iterator = liveEdges.entrySet()
            .iterator();
        while (iterator.hasNext()) {
            var item = iterator.next();
            var key = item.getKey();
            var bound = item.getValue();
            int x = key.x(), y = key.y(), z = key.z();
            int ring = Math.max(Math.abs(x - cx), Math.abs(z - cz));
            if (key.dimension() != world.provider.dimensionId || ring > edgeRadius
                || bound == null && (!accepting || ring != edgeRadius)) {
                iterator.remove();
                continue;
            }
            var column = columns.get(x, z);
            var chunk = column.chunk((ChunkProviderClient) provider);
            if (chunk == null || chunk.isEmpty()
                || !chunk.isChunkLoaded
                || !chunk.isTerrainPopulated
                || chunk.worldObj != world
                || chunk.xPosition != x
                || chunk.zPosition != z) {
                if (bound != null) iterator.remove();
                continue;
            }
            if (!column.visible(camera, y)) {
                if (!accepting) iterator.remove();
                continue;
            }
            if (readiness.ready(x, y, z, chunk)) {
                iterator.remove();
                horizon.remove(key);
                continue;
            }
            if (bound == null && !readiness.untrackedColumn()) {
                iterator.remove();
                continue;
            }
            if (readiness.collectMissingTiles(landingTiles)) continue;
            column.pending |= 1 << y;
            /*
             * After the reserved build, only existing meshes can contribute additional unbound edges.
             */
            if (bound == null && (deferred != null || compiled || budgetSpent) && !column.hasLocal(localColumns, y))
                continue;
            var entry = edgeEntry(key, chunk);
            boolean replacement = bound != null && (entry == null || !entry.neighborOnly);
            if (!replacement && deferred == null
                && (entry == null || entry.dirty || entry.relight)
                && !compiled
                && !budgetSpent) {
                deferred = item;
                deferredChunk = chunk;
                continue;
            }
            appendEdge(item, chunk, entry, eye, readiness, visible, replacement);
        }
        if (deferred != null) {
            var key = deferred.getKey();
            if (provider.provideChunk(key.x(), key.z()) != deferredChunk || !deferredChunk.isChunkLoaded
                || !deferredChunk.isTerrainPopulated) return;
            appendEdge(deferred, deferredChunk, edgeEntry(key, deferredChunk), eye, readiness, visible, true);
        }
    }

    private Entry edgeEntry(Section key, Chunk chunk) {
        var entry = cache.get(key);
        return entry != null && entry.local
            && !entry.departed
            && entry.sourceRevision == System.identityHashCode(chunk)
            && entry.mesh.materialsCurrent() ? entry : null;
    }

    private void appendEdge(Map.Entry<Section, WeakReference<Chunk>> item, Chunk chunk, Entry entry, Vec3D eye,
        SectionReadiness readiness, List<PortalSectionMesh> visible, boolean allowBuild) {
        var key = item.getKey();
        var bound = item.getValue();
        boolean replaced = bound != null && bound.get() != chunk;
        /*
         * A full packet replaces all heights at once. Spend the remaining frame budget on previously drawn levels.
         */
        if (allowBuild && (entry == null || entry.dirty || entry.relight)
            && (!compiled || replaced)
            && !budgetSpent
            && System.nanoTime() < deadline) {
            entry = resolve(new Candidate(key, world, System.identityHashCode(chunk), key.distance(eye)), false);
        }
        if (entry == null || invalidateLocal || entry.dirty && (bound == null || !entry.neighborOnly)) return;
        if (bound == null || replaced) {
            var column = localColumns.get(LoadPlan.key(key.x(), key.z()));
            if (column == null || column.source == null || column.source.get() != chunk) return;
            item.setValue(column.source);
            horizon.remove(key);
        }
        if (entry.lastFrame != frame) use(entry, key.distance(eye));
        if (entry.mesh.hasContents()) visible.add(entry.mesh);
        readiness.collectLocalTiles(entry.mesh, landingTiles);
    }

    /*
     * Only a live subscription can update the retained mesh before its first native submission.
     */
    private void appendHorizon(PortalCamera camera, int radius, SectionReadiness readiness,
        List<PortalSectionMesh> visible, Vec3D exit, Visibility owner, ArrivalColumns columns) {
        var center = exit == null ? camera.eye() : exit;
        int cx = (int) Math.floor(center.x()) >> 4;
        int cy = (int) Math.floor(center.y()) >> 4;
        int cz = (int) Math.floor(center.z()) >> 4;
        var provider = world.getChunkProvider();
        var nativeProvider = provider != null && provider.getClass() == ChunkProviderClient.class
            && world.getClass() == WorldClient.class ? (ChunkProviderClient) provider : null;
        horizon.entrySet()
            .removeIf(item -> {
                var key = item.getKey();
                if (key.dimension() != world.provider.dimensionId || Math.abs(key.x() - cx) > radius
                    || Math.abs(key.z() - cz) > radius) return true;
                /*
                 * Explicit air must also retire a hidden near mesh before deferred subscription removal.
                 */
                var retained = item.getValue();
                if (!retained.local() && (exit != null || terrain.hasColumn(key.dimension(), key.x(), key.z()))) {
                    long revision = terrain.revision(key.dimension(), key.x(), key.y(), key.z());
                    if (revision == 0 || revision != retained.revision()
                        && (!(terrain.blocks(key.dimension()) instanceof RemoteBlocks live)
                            || !live.sameSubscription(key.x(), key.z(), retained.revision())))
                        return true;
                }
                /*
                 * The landing search already submitted near sections. Keep their buffers for late native uploads.
                 */
                if (exit != null && Math.abs(key.x() - cx) <= ARRIVAL_BUILD_RADIUS
                    && Math.abs(key.y() - cy) <= ARRIVAL_BUILD_RADIUS
                    && Math.abs(key.z() - cz) <= ARRIVAL_BUILD_RADIUS) return false;
                var column = columns.get(key.x(), key.z());
                if (!column.visible(camera, key.y())) return !cache.containsKey(key);
                var entry = cache.get(key);
                if (entry == null || !retained.matches(entry) || !entry.mesh.materialsCurrent()) return true;
                if (nativeProvider != null) column.chunk(nativeProvider);
                if (entry.local) {
                    if (entry.dirty && !entry.neighborOnly || invalidateLocal) return true;
                    if (nativeProvider == null) {
                        if (!currentChunk(entry, key.x(), key.z())) return true;
                    } else if (column.chunk == null || column.chunk.isEmpty()
                        || System.identityHashCode(column.chunk) != entry.sourceRevision) return true;
                }
                return !drawRetained(key, entry, center, readiness, visible, owner, column);
            });
        if (exit == null && horizon.isEmpty() && !distant.hasArrival()) PortalHandoff.invalidateHorizon();
    }

    private enum Request {
        VIEW,
        CAMERA,
        ARRIVAL,
        LANDING_PAIR,
        PREPARE
    }

    private Entry resolve(Candidate candidate, boolean arriving) {
        return resolve(candidate, arriving ? Request.ARRIVAL : Request.VIEW);
    }

    private Entry resolve(Candidate candidate, Request request) {
        boolean arriving = request == Request.ARRIVAL || request == Request.LANDING_PAIR;
        Section section = candidate.section;
        boolean local = candidate.blocks == world;
        Entry entry = cache.get(section);
        if (entry == null && !arriving && candidate.distance >= distanceLimit) return null;
        if (entry != null && entry.lastFrame == frame) {
            // Other views may still need this mesh for their translucent pass.
            if (!sameSource(candidate, entry, local)) return null;
            entry.distance = Math.min(entry.distance, candidate.distance);
            return entry.mesh.materialsCurrent() ? entry : null;
        }
        /*
         * Skip neighbor checks after the deadline but still verify material and ownership.
         */
        if (budgetSpent && request != Request.CAMERA) return useCached(candidate, entry, local);
        /*
         * Keep the fallback during neighbor rebuilds only while its own chunk and data are unchanged.
         */
        if (arriving && entry != null
            && entry.local == local
            && !entry.departed
            && (frame == landingFrame || local && !entry.relight)
            && (!local || !entry.dirty || entry.neighborOnly)
            && entry.mesh.materialsCurrent()
            && (entry.sourceRevision == candidate.revision
                || !local && frame == landingFrame && sameSource(candidate, entry, false))) {
            return use(entry, candidate.distance);
        }
        if (local && !watchingWorld) {
            world.addWorldAccess(updates);
            watchingWorld = true;
        }
        long revision = local ? candidate.revision
            : terrain.meshRevision(section.dimension(), section.x(), section.y(), section.z(), candidate.revision);
        boolean stale = entry == null || entry.departed
            || entry.dirty
            || entry.relight
            || entry.revision != revision
            || entry.sourceRevision != candidate.revision
            || entry.local != local
            || !entry.mesh.materialsCurrent();
        /*
         * Reserve the first build for a real gap. Other cameras share the same first-frame allowance.
         */
        if (stale) {
            if (compiled && (frame == landingFrame || System.nanoTime() >= deadline)) {
                budgetSpent = true;
                if (request != Request.LANDING_PAIR && request != Request.CAMERA)
                    return useCached(candidate, entry, local);
            }
            compiled = true;
            PortalSectionMesh mesh = new PortalSectionMesh(
                candidate.blocks,
                section.x() << 4,
                section.y() << 4,
                section.z() << 4,
                entry == null ? null : entry.mesh);
            if (entry != null) {
                release(entry);
            }
            bytes += mesh.bytes();
            entry = new Entry(mesh, revision, candidate.revision, local);
            cache.put(section, entry);
            if (local) track(section, entry);
        }
        if (request == Request.PREPARE) {
            entry.preparedFrame = frame;
            return entry;
        }
        return useCached(candidate, entry, local);
    }

    private Entry useCached(Candidate candidate, Entry entry, boolean local) {
        if (entry == null || !entry.mesh.materialsCurrent() || !sameSource(candidate, entry, local)) return null;
        return use(entry, candidate.distance);
    }

    private boolean sameSource(Candidate candidate, Entry entry, boolean local) {
        if (entry.departed || entry.local != local) return false;
        if (entry.sourceRevision == candidate.revision) return true;
        /*
         * Rebuild stale multipart geometry and cut faces first next frame to respect this frame's budget.
         */
        var key = candidate.section;
        if (local || !(candidate.blocks instanceof RemoteBlocks blocks)) return false;
        if (entry.mesh.hasContents() && blocks.canReuseMesh(key.x(), key.y(), key.z(), entry.sourceRevision))
            return true;
        if (nextRefresh == null && blocks.sameSubscription(key.x(), key.z(), entry.sourceRevision)) nextRefresh = key;
        return false;
    }

    private Entry use(Entry entry, double distance) {
        entry.lastFrame = frame;
        entry.distance = distance;
        activeBytes += entry.mesh.bytes();
        activeSections++;
        return entry;
    }

    private void track(Section section, Entry entry) {
        long key = LoadPlan.key(section.x(), section.z());
        var column = localColumns.get(key);
        if (column == null) {
            column = new LocalColumn();
            localColumns.put(key, column);
        }
        var provider = world.getChunkProvider();
        if (provider != null && provider.getClass() == ChunkProviderClient.class) {
            var chunk = provider.provideChunk(section.x(), section.z());
            if (column.source == null || column.source.get() != chunk) {
                if (column.source != null) column.invalidate(0xffff, false);
                column.source = new WeakReference<>(chunk);
            }
        }
        column.entries[section.y()] = entry;
        column.levels |= 1 << section.y();
    }

    private void untrack(Entry entry) {
        var mesh = entry.mesh;
        long key = LoadPlan.key(mesh.sectionX(), mesh.sectionZ());
        var column = localColumns.get(key);
        int y = mesh.sectionY();
        if (column == null || column.entries[y] != entry) return;
        column.entries[y] = null;
        column.levels &= ~(1 << y);
        if (column.levels == 0) localColumns.remove(key);
    }

    /*
     * The client replaces the chunk object even on a repeated full packet. Reuse only proven live terrain.
     */
    private int replaceColumn(int x, int z) {
        var column = localColumns.get(LoadPlan.key(x, z));
        if (column == null || column.source == null || invalidateLocal) return 0xffff;
        var previous = column.source.get();
        var provider = world.getChunkProvider();
        if (previous == null || previous.worldObj != world || provider.getClass() != ChunkProviderClient.class)
            return 0xffff;
        var current = provider.provideChunk(x, z);
        if (current == null || current == previous
            || current.worldObj != world
            || current.isEmpty()
            || !current.isChunkLoaded
            || !current.isTerrainPopulated
            || current.xPosition != x
            || current.zPosition != z) return 0xffff;
        int changed = ColumnChanges.changedSections(previous, current);
        int candidates = column.levels & ~changed;
        if (candidates == 0) return 0xffff;
        int dimension = world.provider.dimensionId;
        int previousId = System.identityHashCode(previous);
        int currentId = System.identityHashCode(current);
        var source = new WeakReference<>(current);
        int kept = 0;
        for (int mask = candidates; mask != 0; mask &= mask - 1) {
            int y = Integer.numberOfTrailingZeros(mask);
            var entry = column.entries[y];
            if (entry.departed || entry.sourceRevision != previousId
                || entry.dirty && !entry.neighborOnly
                || entry.mesh.tileDependent()
                || !entry.mesh.materialsCurrent()) continue;
            var key = new Section(dimension, x, y, z);
            var bound = liveEdges.get(key);
            if (bound == null || bound.get() != previous) continue;
            entry.sourceRevision = currentId;
            entry.revision = currentId;
            liveEdges.put(key, source);
            horizon.remove(key);
            kept |= 1 << y;
        }
        if (kept == 0) return 0xffff;
        column.source = source;
        column.invalidate(column.levels & ~kept, false);
        return changed;
    }

    protected SectionUpdate sectionUpdate(Chunk chunk, int sections, int extra) {
        if (Thread.currentThread() != renderThread || liveEdges.isEmpty()
            || invalidateLocal
            || chunk == null
            || chunk.getClass() != Chunk.class
            || chunk.worldObj != world
            || !chunk.isChunkLoaded
            || !chunk.isTerrainPopulated
            || chunk.heightMap == null
            || chunk.heightMap.length != 256) return null;
        /*
         * Network packets carry signed shorts. A local connection can keep all sixteen bits unsigned.
         */
        if (sections < Short.MIN_VALUE || sections > 0xffff || extra < Short.MIN_VALUE || extra > 0xffff) return null;
        int mask = (sections | extra) & 0xffff;
        if (mask == 0 || mask == 0xffff) return null;
        var column = localColumns.get(LoadPlan.key(chunk.xPosition, chunk.zPosition));
        if (column == null || column.source == null || column.source.get() != chunk) return null;
        return new SectionUpdate(chunk, mask);
    }

    public class SectionUpdate implements AutoCloseable {

        private final Chunk source;
        private final int mask;
        private final int[] heights;
        private final int minimum;
        private SectionUpdate previous;
        private boolean consumed;

        private SectionUpdate(Chunk source, int mask) {
            this.source = source;
            this.mask = mask;
            heights = source.heightMap.clone();
            minimum = source.heightMapMinimum;
        }

        public SectionUpdate enter(WorldClient target) {
            if (Thread.currentThread() != renderThread || world != target
                || target != source.worldObj
                || consumed
                || notifying == this) return null;
            previous = notifying;
            notifying = this;
            return this;
        }

        private int take(int x, int z) {
            if (consumed || x != source.xPosition || z != source.zPosition) return 0xffff;
            consumed = true;
            if (!source.isChunkLoaded || !source.isTerrainPopulated
                || source.worldObj != world
                || source.heightMapMinimum != minimum
                || !Arrays.equals(heights, source.heightMap)) return 0xffff;
            var provider = world.getChunkProvider();
            if (provider == null || provider.getClass() != ChunkProviderClient.class
                || provider.provideChunk(x, z) != source) return 0xffff;
            var column = localColumns.get(LoadPlan.key(x, z));
            return column != null && column.source != null && column.source.get() == source ? mask : 0xffff;
        }

        @Override
        public void close() {
            if (notifying != this) return;
            notifying = previous;
            previous = null;
            consumed = true;
        }
    }

    protected void lightChanged(WorldClient source, int x, int y, int z) {
        if (world != source || Thread.currentThread() != renderThread || localColumns.isEmpty()) return;
        var column = localColumns.get(LoadPlan.key(x, z));
        if (column != null && column.entries[y] != null) column.entries[y].relight = true;
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private void updateLightMode() {
        boolean enabled = DynamicLights.isEnabled();
        if (enabled == dynamicLights) return;
        dynamicLights = enabled;
        if (localColumns.isEmpty()) return;
        var lights = DynamicLights.get();
        if (!lights.hasLightSources()) return;
        var columns = localColumns.long2ObjectEntrySet()
            .fastIterator();
        while (columns.hasNext()) {
            var item = columns.next();
            var column = item.getValue();
            int x = LoadPlan.keyX(item.getLongKey()) << 4, z = LoadPlan.keyZ(item.getLongKey()) << 4;
            for (int mask = column.levels; mask != 0; mask &= mask - 1) {
                int y = Integer.numberOfTrailingZeros(mask);
                var entry = column.entries[y];
                if (!entry.relight && !lights.getSourcesForChunk(x, y << 4, z)
                    .isEmpty()) entry.relight = true;
            }
        }
    }

    public void invalidate(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        invalidate(minX, minY, minZ, maxX, maxY, maxZ, false);
    }

    protected void invalidateRender(int x, int y, int z) {
        invalidate(x, y, z, x, y, z, true);
    }

    private void invalidate(int minX, int minY, int minZ, int maxX, int maxY, int maxZ, boolean renderUpdate) {
        // Some lighting mods can invalidate regions on a worker. Never mutate the LRU off-thread.
        if (Thread.currentThread() != renderThread) {
            invalidateLocal = true;
            return;
        }
        if (localColumns.isEmpty() || world == null || maxY < -1 || minY > 256 || minY > maxY) return;
        int x0 = (int) ((minX - 1L) >> 4);
        int z0 = (int) ((minZ - 1L) >> 4);
        int x1 = (int) ((maxX + 1L) >> 4);
        int z1 = (int) ((maxZ + 1L) >> 4);
        int y0 = minY <= 0 ? 0 : (minY - 1) >> 4;
        int y1 = maxY >= 255 ? 15 : (maxY + 1) >> 4;
        int levels = (0xffff << y0) & (0xffff >>> (15 - y1));
        if (x1 - x0 > 8 || z1 - z0 > 8) {
            var iterator = localColumns.long2ObjectEntrySet()
                .fastIterator();
            while (iterator.hasNext()) {
                var item = iterator.next();
                int x = LoadPlan.keyX(item.getLongKey()), z = LoadPlan.keyZ(item.getLongKey());
                if (x >= x0 && x <= x1 && z >= z0 && z <= z1) item.getValue()
                    .invalidate(levels, false);
            }
            return;
        }
        boolean whole = minY == 0 && maxY == 256
            && (minX & 15) == 0
            && (minZ & 15) == 0
            && maxX == minX + 15
            && maxZ == minZ + 15;
        int packet = 0xffff;
        if (whole && !liveEdges.isEmpty()) {
            if (notifying != null) packet = notifying.take(minX >> 4, minZ >> 4);
            else {
                packet = replaceColumn(minX >> 4, minZ >> 4);
                if (packet == 0) return;
                levels &= packet | packet << 1 | packet >>> 1;
            }
        }
        for (int x = x0; x <= x1; x++) {
            for (int z = z0; z <= z1; z++) {
                var column = localColumns.get(LoadPlan.key(x, z));
                if (column == null) continue;
                boolean adjacent = x != minX >> 4 || z != minZ >> 4;
                if (liveEdges.isEmpty() || !renderUpdate && (adjacent || packet == 0xffff)) {
                    column.invalidate(levels, whole && adjacent);
                    continue;
                }
                int direct = whole ? packet : adjacent || minY < 0 || minY > 255 ? 0 : 1 << (minY >> 4);
                column.invalidate(direct, false);
                /*
                 * Only a live edge from the same column can retain its mesh while lighting is rebuilt.
                 */
                for (int mask = column.levels & levels & ~direct; mask != 0; mask &= mask - 1) {
                    int y = Integer.numberOfTrailingZeros(mask);
                    var entry = column.entries[y];
                    if (entry.dirty) continue;
                    var bound = liveEdges.get(new Section(world.provider.dimensionId, x, y, z));
                    var source = bound == null ? null : bound.get();
                    column.invalidate(1 << y, source != null && column.source != null && column.source.get() == source);
                }
            }
        }
    }

    public void endFrame() {
        if (!open || WORLD_FRAME.get().cache == this) return;
        open = false;
        landingTiles.clear();
        releaseRetired();
        distant.endFrame();
        long capacity = (long) PortalConfig.terrainCacheMiB << 20;
        long allocated = bytes;
        for (var cut : cuts.values()) allocated += cut.bytes;
        boolean pressure = allocated >= capacity * 7 / 8 || cache.size() >= MAX_SECTIONS;
        cuts.entrySet()
            .removeIf(item -> {
                boolean warm = !pressure
                    && (preparing != null && preparing.until > System.nanoTime() && preparing.includes(item.getKey())
                        || returning != null && returning.includes(item.getKey()));
                return !warm && item.getValue()
                    .finish(frame, pressure);
            });
        for (var cut : cuts.values()) capacity -= cut.bytes;
        capacity = Math.max(0, capacity);
        // Reopen the distant range when the visible set changes. A little headroom keeps
        // a stationary view from compiling the same rejected section on every frame.
        if (activeBytes < capacity * 7 / 8 && activeSections < MAX_SECTIONS * 7 / 8) {
            distanceLimit = Double.POSITIVE_INFINITY;
        }

        // Retire unused meshes only after every view's translucent pass has finished.
        Iterator<Map.Entry<Section, Entry>> iterator = cache.entrySet()
            .iterator();
        while (iterator.hasNext()) {
            var item = iterator.next();
            Entry entry = item.getValue();
            if (entry.lastFrame == frame) {
                /*
                 * The first pass walked the cache without moving its submitted entries to the LRU tail.
                 */
                if (captureFrame == frame) continue;
                break;
            }
            if (bytes <= capacity && cache.size() <= MAX_SECTIONS
                && frame - Math.max(entry.lastFrame, entry.preparedFrame) <= IDLE_FRAMES) break;
            if (!pressure && !horizon.isEmpty()) {
                var retained = horizon.get(item.getKey());
                if (retained != null && retained.matches(entry)) continue;
            }
            release(entry);
            iterator.remove();
        }
        if (bytes > capacity || cache.size() > MAX_SECTIONS) trimVisible(capacity);
    }

    private void trimVisible(long capacity) {
        // Candidates are visited nearest first. LRU would repeatedly evict the floor at
        // the exit once a single visible scene fills the cache. Prefer the least recent
        // view, then the section farthest from every exit that used it this frame.
        var entries = new ArrayList<>(cache.entrySet());
        entries.sort(
            Comparator.<Map.Entry<Section, Entry>>comparingLong(item -> item.getValue().lastFrame)
                .thenComparingDouble(item -> -item.getValue().distance));
        for (var item : entries) {
            if (bytes <= capacity && cache.size() <= MAX_SECTIONS) break;
            var entry = item.getValue();
            if (entry.lastFrame == frame) distanceLimit = Math.min(distanceLimit, entry.distance);
            cache.remove(item.getKey());
            release(entry);
        }
    }

    private void release(Entry entry) {
        release(entry, false);
    }

    private void release(Entry entry, boolean deferBuffers) {
        if (entry.local && !entry.departed) untrack(entry);
        if (entry.cuts != null) {
            for (var view : entry.cuts) view.release(entry);
            entry.cuts = null;
        }
        bytes -= entry.mesh.bytes();
        if (deferBuffers && entry.mesh.bytes() > 0) {
            /*
             * Drop tiles now and keep the shared index buffer through the landing upload.
             */
            entry.mesh.tiles()
                .clear();
            entry.mesh.staticTiles()
                .clear();
            retired.addLast(entry.mesh);
        } else entry.mesh.close();
    }

    private void releaseRetired() {
        while (!retired.isEmpty()) retired.removeLast()
            .close();
    }

    /*
     * A short visit can end before the next approach poll. Rebind existing meshes to the confirmed entrance only.
     */
    private ReturnView departureView() {
        var face = PortalHandoff.pendingFace();
        if (face == null || invalidateLocal || !PortalHandoff.transferringView() || !PortalConfig.prepareDimensions)
            return null;
        int dimension = world.provider.dimensionId;
        if (preparing != null && preparing.center.dimension() == dimension
            && preparing.valid()
            && preparing.matches(face)) return preparing;
        var client = Minecraft.getMinecraft();
        var player = client.thePlayer;
        if (player == null || player.worldObj != world
            || client.gameSettings.thirdPersonView == 0
            || !PortalConfig.renderPortals
            || localColumns.isEmpty()) return null;
        var eye = PortalRay.eye(player);
        for (var candidate : ClientPortals.nearby(dimension, eye, 5)) {
            var portal = candidate.portal();
            if (!face.equals(portal.id())
                || PortalHandoff.destinationPoint(Integer.parseInt(portal.targetDimension())) == null) continue;
            approach(candidate, eye);
            return preparing;
        }
        return null;
    }

    public void detachWorld() {
        open = false;
        refresh = null;
        nextRefresh = null;
        var scope = WORLD_FRAME.get();
        if (scope.cache == this) scope.cache = null;
        releaseRetired();
        lastArrival = null;
        localLanding = null;
        landingTiles.clear();
        liveEdges.clear();
        edgeRadius = 0;
        settled.clear();
        distant.detachWorld();
        if (watchingWorld) {
            world.removeWorldAccess(updates);
            watchingWorld = false;
        }
        var view = world == null ? null : departureView();
        if (world != null) {
            preparing = null;
            revisiting = returning != null && returning.valid()
                && PortalHandoff.transferringView()
                && returning.returningThrough(PortalHandoff.pendingFace()) ? returning : null;
            returning = null;
            if (view != null) {
                if (view.thirdPerson && !view.local() && !view.sections.isEmpty()) returning = view;
                for (var key : view.sections) {
                    var entry = cache.get(key);
                    if (entry == null || !entry.local || entry.departed) continue;
                    var chunk = world.getChunkFromChunkCoords(key.x(), key.z());
                    int id = System.identityHashCode(chunk);
                    if (chunk.isEmpty() || entry.sourceRevision != id) continue;
                    if (entry.dirty) {
                        /*
                         * A neighboring bulk packet can arrive between the last draw and the next respawn.
                         */
                        var held = horizon.get(key);
                        var column = localColumns.get(LoadPlan.key(key.x(), key.z()));
                        if (!view.thirdPerson || held == null
                            || !held.current(entry, id)
                            || column == null
                            || column.source == null
                            || column.source.get() != chunk
                            || !chunk.isChunkLoaded
                            || !chunk.isTerrainPopulated) continue;
                        entry.dirty = false;
                        entry.neighborOnly = false;
                    }
                    entry.mesh.detachTiles(chunk);
                    if (entry.mesh.hasContents() || entry.cuts != null) {
                        entry.departed = true;
                        view.departed.add(key);
                        returning = view;
                    }
                }
                view.until = System.nanoTime() + 2_000_000_000L;
            }
            localColumns.clear();
            cache.entrySet()
                .removeIf(item -> {
                    var entry = item.getValue();
                    if (!entry.local) return false;
                    var key = item.getKey();
                    if (entry.departed) {
                        if (returning != null && returning.departed.contains(key)
                            || revisiting != null && revisiting.departed.contains(key)) return false;
                    } else if (returning != null && returning.reusable(key, entry)
                        && currentChunk(entry, key.x(), key.z())) {
                            /*
                             * Reuse baked terrain without keeping the old world alive.
                             */
                            entry.departed = true;
                            returning.departed.add(key);
                            return false;
                        }
                    release(entry);
                    return true;
                });
        }
        horizon.clear();
        cuts.entrySet()
            .removeIf(item -> {
                if (returning != null && returning.includes(item.getKey())) return false;
                item.getValue()
                    .close();
                return true;
            });
        world = null;
        renderThread = null;
        invalidateLocal = false;
        distanceLimit = Double.POSITIVE_INFINITY;
    }

    /**
     * Release all GL resources while keeping the inverse portal's CPU terrain available on this connection.
     */
    public void idle() {
        if (hasLiveEdges()) {
            distant.idle();
            return;
        }
        if (world != null) idleWorld = new WeakReference<>(world);
        detachWorld();
        distant.idle();
        releaseAll();
    }

    private void releaseAll() {
        visibilitySource = null;
        visibilityGeneration = 0;
        preparing = null;
        returning = null;
        revisiting = null;
        cuts.values()
            .forEach(CutView::close);
        cuts.clear();
        cache.values()
            .forEach(this::release);
        cache.clear();
        localColumns.clear();
        bytes = 0;
    }

    @Override
    public void close() {
        idleWorld = null;
        detachWorld();
        distant.close();
        releaseAll();
    }
}
