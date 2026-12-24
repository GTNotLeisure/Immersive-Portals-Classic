package dev.immersiveportals.classic.client.render;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.chunk.Chunk;

import org.embeddedt.embeddium.impl.render.chunk.LocalSectionIndex;
import org.embeddedt.embeddium.impl.render.chunk.RenderSection;
import org.embeddedt.embeddium.impl.render.chunk.data.MinecraftBuiltRenderSectionData;
import org.embeddedt.embeddium.impl.render.chunk.lists.ChunkRenderList;
import org.embeddedt.embeddium.impl.render.chunk.lists.SortedRenderLists;
import org.embeddedt.embeddium.impl.render.chunk.map.ChunkTrackerHolder;
import org.embeddedt.embeddium.impl.render.chunk.region.RenderRegion;
import org.embeddedt.embeddium.impl.util.PositionUtil;

import com.gtnewhorizons.angelica.rendering.celeritas.CeleritasWorldRenderer;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.plan.LoadPlan;
import dev.immersiveportals.classic.mixins.early.AccessorPortalEntityPass;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongCollection;

public class SectionReadiness {

    private static final long GRACE_NANOS = 250_000_000L;
    private static final int TRANSLUCENT = 1;
    private static final int TILES = 1 << 16;
    private static final Map<Chunk, long[]> FIRST_UNCERTAIN = new WeakHashMap<>();
    private static boolean unsupported;

    private final WorldClient world;
    private final boolean nativeEntities;
    private Celeritas renderer;
    private List<?> missingTiles;
    private List<?> missingGlobals;
    private boolean missingTerrain;
    private boolean empty;
    private boolean untracked;
    private Long2IntOpenHashMap nativeLayers;
    private Map<Chunk, Integer> pendingColumns;
    private List<PortalStaticTile> localModels;

    public SectionReadiness(WorldClient world) {
        this.world = world;
        /*
         * RenderGlobal can skip the entire entity pass during startup, including Angelica's tile collection.
         */
        var client = Minecraft.getMinecraft();
        nativeEntities = client != null && (!(client.renderGlobal instanceof AccessorPortalEntityPass pass)
            || pass.ipclassic$entityWorld() == world && pass.ipclassic$entityDelay() <= 0);
    }

    private enum Status {
        READY,
        PENDING,
        UNKNOWN
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    protected static Class<?> dependency(int step) {
        return switch (step) {
            case 0 -> Celeritas.class;
            case 1 -> Celeritas.Drawn.class;
            case 2 -> Status.class;
            default -> null;
        };
    }

    /**
     * Coordinates are in sections on all three axes. Call after the main terrain pass.
     */
    public static boolean ready(WorldClient world, int chunkX, int sectionY, int chunkZ) {
        return new SectionReadiness(world).ready(chunkX, sectionY, chunkZ);
    }

    public boolean ready(int chunkX, int sectionY, int chunkZ) {
        return ready(chunkX, sectionY, chunkZ, null);
    }

    protected boolean ready(int chunkX, int sectionY, int chunkZ, Chunk chunk) {
        missingTiles = null;
        missingGlobals = null;
        missingTerrain = false;
        empty = false;
        untracked = false;
        Minecraft client = Minecraft.getMinecraft();
        if (world == null || client == null || !client.func_152345_ab() || client.theWorld != world || sectionY < 0) {
            return false;
        }

        /*
         * ChunkProviderClient.chunkExists also accepts EmptyChunk. A real column can precede fillChunk.
         */
        if (chunk == null) chunk = world.getChunkFromChunkCoords(chunkX, chunkZ);
        if (chunk == null || chunk.worldObj != world
            || chunk.xPosition != chunkX
            || chunk.zPosition != chunkZ
            || chunk.isEmpty()
            || !chunk.isChunkLoaded
            || !chunk.isTerrainPopulated) return false;
        var storage = chunk.getBlockStorageArray();
        if (sectionY >= storage.length) return false;
        empty = storage[sectionY] == null || storage[sectionY].isEmpty();
        if (empty) return true;

        if (!unsupported && (renderer != null || Mods.Angelica.isModLoaded())) {
            try {
                Status status = nativeStatus(chunkX, sectionY, chunkZ);
                if (status == Status.READY) return true;
                if (status == Status.PENDING) {
                    if (missingTiles == null && missingGlobals == null) awaitTiles(chunk, sectionY);
                    if (!FIRST_UNCERTAIN.isEmpty()) {
                        var first = FIRST_UNCERTAIN.get(chunk);
                        if (first != null && sectionY < first.length) first[sectionY] = 0;
                    }
                    return false;
                }
            } catch (LinkageError failure) {
                unsupported = true;
                ImmersivePortals.LOG.warn("Native section readiness unavailable, using timed handoff", failure);
            }
        }

        /*
         * Only renderers without a submission list use the grace period. A replacement chunk starts a new timer.
         */
        long now = System.nanoTime();
        var first = FIRST_UNCERTAIN.get(chunk);
        if (first == null || first.length != storage.length) {
            first = new long[storage.length];
            FIRST_UNCERTAIN.put(chunk, first);
        }
        if (first[sectionY] == 0) first[sectionY] = now;
        if (now - first[sectionY] >= GRACE_NANOS) return true;
        awaitTiles(chunk, sectionY);
        return false;
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private Status nativeStatus(int x, int y, int z) {
        if (renderer == null) renderer = new Celeritas();
        return renderer.status(this, x, y, z);
    }

    protected boolean emptySection() {
        return empty;
    }

    protected boolean untrackedColumn() {
        return untracked;
    }

    protected boolean promoteInitialBuild(int x, int y, int z) {
        if (renderer == null || untracked || unsupported || !Mods.Angelica.isModLoaded()) return false;
        try {
            return promotePending(x, y, z);
        } catch (LinkageError failure) {
            Celeritas.promotionUnavailable = true;
            return false;
        }
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private boolean promotePending(int x, int y, int z) {
        return renderer.promote(world, x, y, z);
    }

    private boolean ownsTiles(int x, int y, int z) {
        return nativeLayers != null && (nativeLayers.get(LoadPlan.key(x, z)) & TILES << y) != 0;
    }

    /*
     * Scan each populated column once while its native tile list is pending.
     */
    private void awaitTiles(Chunk chunk, int level) {
        if (!PortalConfig.renderEntities || chunk.chunkTileEntityMap.isEmpty()
            || !PortalHandoff.changingDimension()
            || ownsTiles(chunk.xPosition, level, chunk.zPosition)) return;
        if (pendingColumns == null) pendingColumns = new IdentityHashMap<>();
        pendingColumns.merge(chunk, 1 << level, (a, b) -> a | b);
    }

    protected void collectLiveTiles(Set<TileEntity> target) {
        if (pendingColumns == null) return;
        var dispatcher = TileEntityRendererDispatcher.instance;
        for (var entry : pendingColumns.entrySet()) {
            var chunk = entry.getKey();
            if (!chunk.isChunkLoaded || !chunk.isTerrainPopulated
                || chunk.worldObj != world
                || world.getChunkFromChunkCoords(chunk.xPosition, chunk.zPosition) != chunk) continue;
            int levels = entry.getValue();
            for (var tile : chunk.chunkTileEntityMap.values()) {
                if (tile == null || tile.yCoord < 0
                    || tile.yCoord >= 256
                    || (levels & 1 << (tile.yCoord >> 4)) == 0
                    || tile.xCoord >> 4 != chunk.xPosition
                    || tile.zCoord >> 4 != chunk.zPosition
                    || tile.isInvalid()
                    || tile.getWorldObj() != world
                    || target.contains(tile)) continue;
                if (dispatcher.hasSpecialRenderer(tile)) target.add(tile);
            }
        }
    }

    protected List<PortalStaticTile> localModels() {
        return localModels == null ? List.of() : localModels;
    }

    protected void collectLocalTiles(PortalSectionMesh mesh, Set<TileEntity> target) {
        if (ownsTiles(mesh.sectionX(), mesh.sectionY(), mesh.sectionZ())) return;
        if (!mesh.staticTiles()
            .isEmpty()) {
            if (localModels == null) localModels = new ArrayList<>();
            localModels.addAll(mesh.staticTiles());
        }
        if (!mesh.tiles()
            .isEmpty()) target.addAll(mesh.tiles());
    }

    /*
     * Carry pending local tiles into the actor pass. Only skip the fallback mesh if terrain is complete.
     */
    protected boolean collectMissingTiles(Set<TileEntity> target) {
        if (missingTiles == null && missingGlobals == null) return false;
        if (missingTiles != null) for (var value : missingTiles) if (value instanceof TileEntity tile) target.add(tile);
        if (missingGlobals != null)
            for (var value : missingGlobals) if (value instanceof TileEntity tile) target.add(tile);
        missingTiles = null;
        missingGlobals = null;
        return !missingTerrain;
    }

    /*
     * Partial submissions are exceptional. Pack the two native layer masks into one word per affected column.
     */
    private void submitted(int x, int y, int z, int layer) {
        if (y < 0 || y > 15) return;
        if (nativeLayers == null) nativeLayers = new Long2IntOpenHashMap();
        long key = LoadPlan.key(x, z);
        nativeLayers.put(key, nativeLayers.get(key) | layer << y);
    }

    protected List<PortalSectionMesh> tileMeshes(List<PortalSectionMesh> visible) {
        return remaining(visible, TILES);
    }

    protected List<PortalSectionMesh> translucentMeshes(List<PortalSectionMesh> visible) {
        return remaining(visible, TRANSLUCENT);
    }

    private List<PortalSectionMesh> remaining(List<PortalSectionMesh> visible, int layer) {
        if (nativeLayers == null) return visible;
        List<PortalSectionMesh> filtered = null;
        for (int i = 0; i < visible.size(); i++) {
            var mesh = visible.get(i);
            int nativeMask = nativeLayers.get(LoadPlan.key(mesh.sectionX(), mesh.sectionZ()));
            if ((nativeMask & layer << mesh.sectionY()) != 0) {
                if (filtered == null) {
                    filtered = new ArrayList<>(visible.size());
                    filtered.addAll(visible.subList(0, i));
                }
            } else if (filtered != null) filtered.add(mesh);
        }
        return filtered == null ? visible : filtered;
    }

    private static class Celeritas {

        private static boolean trackingUnavailable;
        private static boolean promotionUnavailable;

        private static long regionKey(int x, int y, int z) {
            return RenderRegion.key(
                x >> RenderRegion.REGION_WIDTH_SH,
                y >> RenderRegion.REGION_HEIGHT_SH,
                z >> RenderRegion.REGION_LENGTH_SH);
        }

        private static class Drawn {

            private final ChunkRenderList list;
            private BitSet geometry;
            private BitSet tiles;
            private boolean completePasses;

            private Drawn(ChunkRenderList list) {
                this.list = list;
            }

            private static Status status(SectionReadiness readiness, RenderSection section, Drawn drawn, int index,
                SortedRenderLists lists) {
                if (section == null || section.isDisposed() || !section.isBuilt()) return Status.PENDING;
                var built = section.getBuiltContext();
                if (built == null || built == RenderSection.EMPTY_DATA) return Status.PENDING;
                readiness.missingTerrain = built.hasBlockGeometry
                    && (drawn == null || !drawn.geometrySubmitted(readiness, section, index, lists));
                /*
                 * Celeritas submits global block entities separately. Only the culled list depends on this search.
                 */
                if (built instanceof MinecraftBuiltRenderSectionData<?, ?>data) {
                    boolean culled = !data.culledBlockEntities.isEmpty();
                    boolean global = !data.globalBlockEntities.isEmpty();
                    if (culled && (!readiness.nativeEntities || drawn == null || !drawn.tilesSubmitted(index)))
                        readiness.missingTiles = data.culledBlockEntities;
                    if (global && !readiness.nativeEntities) readiness.missingGlobals = data.globalBlockEntities;
                    if (readiness.missingTerrain
                        && (culled && readiness.missingTiles == null || global && readiness.missingGlobals == null))
                        readiness.submitted(section.getChunkX(), section.getChunkY(), section.getChunkZ(), TILES);
                }
                return readiness.missingTerrain || readiness.missingTiles != null || readiness.missingGlobals != null
                    ? Status.PENDING
                    : Status.READY;
            }

            private boolean geometrySubmitted(SectionReadiness readiness, RenderSection section, int index,
                SortedRenderLists lists) {
                var region = list.getRegion();
                if (geometry == null) {
                    geometry = new BitSet(256);
                    byte[] ids = list.getSectionsWithGeometry();
                    for (int i = 0; i < list.getSectionsWithGeometryCount(); i++)
                        geometry.set(Byte.toUnsignedInt(ids[i]));
                    completePasses = lists.getPasses()
                        .containsAll(region.getPasses());
                }
                if (!geometry.get(index)) return false;
                if (completePasses) return true;
                /*
                 * The visibility search captured its pass set before a new layer was uploaded. Check this section only.
                 */
                boolean missing = false;
                boolean translucent = false;
                for (var pass : region.getPasses()) {
                    var storage = region.getStorage(pass);
                    if (storage == null || storage.getSliceMask(index) == 0) continue;
                    if (!lists.hasPass(pass)) missing = true;
                    else if (pass.isReverseOrder()) translucent = true;
                }
                if (missing && translucent)
                    readiness.submitted(section.getChunkX(), section.getChunkY(), section.getChunkZ(), TRANSLUCENT);
                return !missing;
            }

            private boolean tilesSubmitted(int index) {
                if (tiles == null) {
                    tiles = new BitSet(256);
                    var iterator = list.sectionsWithEntitiesIterator();
                    if (iterator != null) {
                        while (iterator.hasNext()) tiles.set(iterator.nextByteAsInt() & 255);
                    }
                }
                return tiles.get(index);
            }
        }

        private Long2ObjectOpenHashMap<Drawn> regions;
        private Long2ObjectOpenHashMap<RenderSection> globals;
        private SortedRenderLists indexed;
        private LongCollection tracked;

        /*
         * Promote only an existing native request before its build starts.
         */
        private boolean promote(WorldClient world, int x, int y, int z) {
            if (promotionUnavailable || tracked == null || regions == null) return false;
            var drawn = regions.get(regionKey(x, y, z));
            if (drawn == null) return false;
            var section = drawn.list.getRegion()
                .getSection(LocalSectionIndex.pack(x, y, z) & 255);
            if (section == null || section.isDisposed()
                || section.isBuilt()
                || section.getBuildCancellationToken() != null
                || section.getPendingUpdate() == null
                || section.getPendingUpdate()
                    .isImportant())
                return false;
            var active = CeleritasWorldRenderer.getInstanceOrNull();
            if (active == null || active.getWorld() != world) return false;
            var manager = active.getRenderSectionManager();
            if (manager == null || manager.isInShadowPass() || manager.getRenderLists() != indexed) return false;
            manager.scheduleRebuild(x, y, z, true);
            return true;
        }

        private Status status(SectionReadiness readiness, int x, int y, int z) {
            var active = CeleritasWorldRenderer.getInstanceOrNull();
            if (active == null) return Status.UNKNOWN;
            if (active.getWorld() != readiness.world) return Status.PENDING;
            var manager = active.getRenderSectionManager();
            if (manager == null || manager.isInShadowPass()) return Status.PENDING;

            /*
             * Upload publishes built data before the asynchronous visibility search publishes its next draw list.
             */
            var lists = manager.getRenderLists();
            if (lists == null) return Status.PENDING;
            if (!trackingUnavailable) {
                try {
                    if (tracked == null && readiness.world instanceof ChunkTrackerHolder holder
                        && holder.sodium$getTracker() != null)
                        tracked = holder.sodium$getTracker()
                            .getReadyChunks();
                    readiness.untracked = tracked != null && !tracked.contains(PositionUtil.packChunk(x, z));
                    /*
                     * No region index is necessary when only the untracked outer edge is outstanding.
                     */
                    if (readiness.untracked && !manager.isSectionVisible(x, y, z)) return Status.PENDING;
                } catch (LinkageError failure) {
                    trackingUnavailable = true;
                    readiness.untracked = false;
                    tracked = null;
                }
            }
            if (indexed != lists) {
                regions = new Long2ObjectOpenHashMap<>(lists.getNumRegions());
                globals = null;
                for (int i = 0; i < lists.getNumRegions(); i++) {
                    var list = lists.getRegion(i);
                    var region = list.getRegion();
                    regions.put(regionKey(region.getChunkX(), region.getChunkY(), region.getChunkZ()), new Drawn(list));
                }
                indexed = lists;
            }
            var drawn = regions.get(regionKey(x, y, z));
            int index = LocalSectionIndex.pack(x, y, z) & 255;
            if (drawn != null) return Drawn.status(
                readiness,
                drawn.list.getRegion()
                    .getSection(index),
                drawn,
                index,
                lists);
            /*
             * Global tiles can be submitted without a visible region. Resolve this uncommon case once per list.
             */
            if (globals == null) {
                var sections = manager.getSectionsWithGlobalEntities();
                globals = new Long2ObjectOpenHashMap<>(sections.size());
                for (var section : sections) {
                    if (section.getBuiltContext() instanceof MinecraftBuiltRenderSectionData<?, ?>data
                        && !data.globalBlockEntities.isEmpty()) {
                        globals.put(
                            RenderRegion.key(section.getChunkX(), section.getChunkY(), section.getChunkZ()),
                            section);
                    }
                }
            }
            return Drawn.status(readiness, globals.get(RenderRegion.key(x, y, z)), null, index, lists);
        }
    }
}
