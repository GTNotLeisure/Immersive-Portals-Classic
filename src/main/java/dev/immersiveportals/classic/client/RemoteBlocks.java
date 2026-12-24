package dev.immersiveportals.classic.client;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.Entity;
import net.minecraft.entity.effect.EntityLightningBolt;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.LongHashMap;
import net.minecraft.world.ChunkPosition;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.WorldProvider;
import net.minecraft.world.biome.BiomeGenBase;
import net.minecraftforge.common.util.ForgeDirection;

import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalTileVisuals;
import dev.immersiveportals.classic.client.render.PortalRenderAccess;
import dev.immersiveportals.classic.client.render.SceneEffects;
import dev.immersiveportals.classic.core.plan.LoadPlan;
import dev.immersiveportals.classic.net.SceneAppearance;
import dev.immersiveportals.classic.net.SceneMessage.Actor;
import dev.immersiveportals.classic.net.SceneMessage.Atmosphere;
import dev.immersiveportals.classic.net.SectionData;
import dev.immersiveportals.classic.net.TileDescriptions;
import dev.immersiveportals.classic.net.TileEventMessage.Change;
import dev.immersiveportals.classic.portal.LoadedRay;

public class RemoteBlocks extends SnapshotWorld implements LoadedRay.Coverage {

    private static class Column {

        private final long subscription;
        private int pending;
        private int occupied;
        private short[] columnReads;
        private SectionData biomes;
        private final SectionData[] sections = new SectionData[16];
        private final RemoteTiles[] tiles = new RemoteTiles[16];
        private Map<ChunkPosition, TileEntity> tileIndex;
        private final long[] versions = new long[16];
        private final long[] meshes = new long[16];
        private long[] retiredTiles;
        private short[] precipitation;
        private short[] heights;

        private Column(long subscription, int pending) {
            this.subscription = subscription;
            this.pending = pending;
        }

        private void retire(int section, long revision) {
            if (retiredTiles == null) retiredTiles = new long[16];
            retiredTiles[section] = revision;
        }
    }

    private static final Set<Class<?>> FAILED_EVENTS = new HashSet<>();
    private static final int WINDOW = 32;
    private static final int MASK = WINDOW - 1;
    private LongHashMap columns = new LongHashMap();
    private final long[] recentKeys = new long[WINDOW * WINDOW];
    private final Column[] recentColumns = new Column[WINDOW * WINDOW];
    private Column focus;
    private int focusX;
    private int focusY;
    private int focusZ;
    private SectionData activeSection;
    private Block[] activeBlocks;
    private final short[] occupiedRows = new short[256];
    private Set<TileEntity> animating = Collections.newSetFromMap(new IdentityHashMap<>());
    private Set<TileEntity> advancing = Collections.newSetFromMap(new IdentityHashMap<>());
    private final SceneActors actors = new SceneActors(this);
    private final SceneLights lights = new SceneLights();
    private long removalRevision;
    private final int dimension;
    private volatile Atmosphere sky;
    private EntityLightningBolt lightning;

    public RemoteBlocks(int dimension) {
        super(dimension, dimension == 0);
        this.dimension = dimension;
    }

    @Override
    protected RemoteChunks createChunkProvider() {
        return new RemoteChunks(this);
    }

    private RemoteChunks chunks() {
        return (RemoteChunks) chunkProvider;
    }

    protected void indexActors() {
        chunks().indexActors();
    }

    protected int columnCount() {
        return columns.getNumHashElements();
    }

    protected boolean subscribed(int x, int z) {
        observeColumn(x, z);
        return hasColumn(x, z);
    }

    /*
     * Keep the chunk's native map implementation and publish only tiles that have already been decoded.
     */
    protected void indexTiles(int x, int z, Map<ChunkPosition, TileEntity> index) {
        var column = column(x, z);
        if (column == null) return;
        column.tileIndex = index;
        for (int level = 0; level < column.tiles.length; level++) {
            var tiles = column.tiles[level];
            if (tiles != null) tiles.publish(this, x << 4, level << 4, z << 4, index);
        }
    }

    protected void releaseColumns() {
        chunks().clear();
        actors.release();
        lights.clear();
        columns = new LongHashMap();
        Arrays.fill(recentColumns, null);
        focus = null;
        activeSection = null;
        activeBlocks = null;
        animating.clear();
        advancing.clear();
    }

    public Atmosphere atmosphere() {
        return sky;
    }

    public boolean hasSky() {
        var current = sky;
        return current == null ? dimension == 0 : current.sky();
    }

    public long time() {
        return sky == null ? 6000 : sky.time();
    }

    public float rain() {
        return sky == null ? 0 : sky.rain();
    }

    public SceneActors actors() {
        return actors;
    }

    /**
     * A render-only weather effect. It never joins either world's weather list or receives an update tick.
     */
    public EntityLightningBolt lightning() {
        var point = sky == null ? null : sky.lightning();
        if (point == null) return null;
        if (lightning == null) lightning = new EntityLightningBolt(this, point.x(), point.y(), point.z());
        return lightning;
    }

    @Override
    public Entity getEntityByID(int id) {
        if (actors == null || !chunks().onOwner()) return null;
        var actor = actors.entity(id);
        return actor != null && !actor.isDead
            && actor.worldObj == this
            && actor.dimension == dimension
            && actor.getEntityId() == id ? actor : null;
    }

    @Override
    public EntityPlayer getPlayerEntityByName(String name) {
        return actors != null && chunks().onOwner() ? super.getPlayerEntityByName(name) : null;
    }

    @Override
    public EntityPlayer func_152378_a(UUID id) {
        return actors != null && chunks().onOwner() ? super.func_152378_a(id) : null;
    }

    @Override
    public EntityPlayer getClosestPlayer(double x, double y, double z, double range) {
        return actors != null && chunks().onOwner() ? super.getClosestPlayer(x, y, z, range) : null;
    }

    @Override
    public EntityPlayer getClosestVulnerablePlayer(double x, double y, double z, double range) {
        return actors != null && chunks().onOwner() ? super.getClosestVulnerablePlayer(x, y, z, range) : null;
    }

    public void scene(Atmosphere atmosphere, List<Actor> updates) {
        scene(atmosphere, updates, Map.of());
    }

    public void scene(Atmosphere atmosphere, List<Actor> updates, Map<Integer, SceneAppearance> appearances) {
        if (atmosphere.lightning() == null || !atmosphere.lightning()
            .equals(sky == null ? null : sky.lightning())) lightning = null;
        sky = atmosphere;
        applyAtmosphere(atmosphere);
        actors.accept(updates, appearances);
    }

    public void update(long key, int section, SectionData data, long revision) {
        update(key, section, data, revision, TileDescriptions.EMPTY);
    }

    public void update(long key, int section, SectionData data, long revision, byte[] tiles) {
        update(key, section, data, revision, tiles, 0);
    }

    public boolean update(long key, int section, SectionData data, long revision, byte[] tiles, int pending) {
        int cx = LoadPlan.keyX(key), cz = LoadPlan.keyZ(key);
        var column = column(cx, cz);
        boolean fresh = column == null;
        if (fresh) {
            column = new Column(revision, pending);
            columns.add(tableKey(key), column);
            recentColumns[slot(cx, cz)] = column;
        }
        int bit = 1 << section;
        boolean pendingHeight = (column.pending & bit) != 0;
        column.pending &= ~bit;
        boolean solid = data != null && data.hasBlocks();
        column.occupied = solid ? column.occupied | bit : column.occupied & ~bit;
        var previous = column.sections[section];
        if (data != null && data.sameContents(previous)) data = previous;
        if (column == focus && section == focusY >> 4 && data != previous) activeSection = null;
        var priorBiomes = column.biomes;
        if (solid) {
            column.biomes = data;
        } else if (column.occupied == 0) {
            column.biomes = null;
        } else if (previous == priorBiomes) {
            var remaining = column.sections[Integer.numberOfTrailingZeros(column.occupied)];
            if (remaining.sameBiomes(priorBiomes)) column.biomes = remaining;
        }
        boolean changedBiomes = solid && priorBiomes != null && !data.sameBiomes(priorBiomes);
        if ((priorBiomes == null) != (column.biomes == null)) {
            changedBiomes = !usesDefaultBiome(priorBiomes == null ? column.biomes : priorBiomes);
        }
        if (column.precipitation != null && data != previous) Arrays.fill(column.precipitation, (short) 0);
        var oldTiles = column.tiles[section];
        var descriptions = solid ? RemoteTiles.update(oldTiles, tiles) : null;
        if (!fresh && !pendingHeight && !changedBiomes && data == previous && descriptions == oldTiles) return false;
        if (column.heights != null && (data != previous || descriptions != oldTiles))
            Arrays.fill(column.heights, (short) 0);
        if (oldTiles != descriptions) {
            boolean retain = oldTiles != null && descriptions != null
                && data == previous
                && !pendingHeight
                && !changedBiomes
                && descriptions.inherit(this, oldTiles, data, cx << 4, section << 4, cz << 4);
            if (!retain && previous != null) column.retire(section, revision);
        } else if (oldTiles != null && oldTiles.endRetention()) {
            column.retire(section, revision);
        }
        if (changedBiomes) invalidateNeighbors(key, 0xffff, revision);
        else if (data != previous && (data == null || !data.sameBorder(previous)))
            invalidateNeighbors(key, (bit | bit >>> 1 | bit << 1) & 0xffff, revision);
        else invalidateNeighbors(key, 0, revision, section, RemoteTiles.affectedNeighbors(oldTiles, descriptions));
        boolean refreshTiles = column.tileIndex != null && (descriptions != oldTiles || data != previous);
        if (refreshTiles && oldTiles != null) oldTiles.unpublish(column.tileIndex);
        column.tiles[section] = descriptions;
        column.sections[section] = data;
        column.versions[section] = solid ? revision : 0;
        column.meshes[section] = revision;
        if (fresh || pendingHeight || data != previous || column.biomes != priorBiomes)
            chunks().changed(key, column.sections, column.biomes, column.occupied, column.pending);
        if (refreshTiles && descriptions != null)
            descriptions.publish(this, cx << 4, section << 4, cz << 4, column.tileIndex);
        return fresh || changedBiomes;
    }

    // RenderBlocks samples diagonals too. Push changes on arrival instead of hashing neighbors for every view.
    private void invalidateNeighbors(long key, int levels, long revision) {
        invalidateNeighbors(key, levels, revision, 0, 0);
    }

    private void invalidateNeighbors(long key, int levels, long revision, int section, int affected) {
        int cx = LoadPlan.keyX(key);
        int cz = LoadPlan.keyZ(key);
        for (int x = cx - 1; x <= cx + 1; x++) {
            for (int z = cz - 1; z <= cz + 1; z++) {
                var column = column(x, z);
                if (column == null) continue;
                int mask = levels;
                if (affected != 0) {
                    int vertical = affected >>> (3 * neighbor(x - cx, z - cz)) & 7;
                    mask |= vertical << section >>> 1 & 0xffff;
                }
                if (mask != 0 && (x != cx || z != cz) && column.heights != null) Arrays.fill(column.heights, (short) 0);
                if (mask == 0xffff) Arrays.fill(column.meshes, revision);
                else {
                    if (column.columnReads != null) mask |= column.columnReads[neighbor(cx - x, cz - z)] & 0xffff;
                    for (; mask != 0; mask &= mask - 1) column.meshes[Integer.numberOfTrailingZeros(mask)] = revision;
                }
            }
        }
    }

    /*
     * Remember which neighboring column each mesh sampled. A distant roof change only affects its readers.
     */
    private void observeColumn(int cx, int cz) {
        if (activeSection == null) return;
        int dx = cx - (focusX >> 4), dz = cz - (focusZ >> 4);
        if (dx < -1 || dx > 1 || dz < -1 || dz > 1) return;
        int slot = neighbor(dx, dz);
        int bit = 1 << (focusY >> 4);
        if (focus.columnReads != null && (focus.columnReads[slot] & bit) != 0) return;
        var client = Minecraft.getMinecraft();
        if (client == null || PortalRenderAccess.snapshot(client.theWorld) != this) return;
        if (focus.columnReads == null) focus.columnReads = new short[9];
        focus.columnReads[slot] |= (short) bit;
    }

    private static int neighbor(int dx, int dz) {
        return (dx + 1) * 3 + dz + 1;
    }

    public long meshRevision(int x, int y, int z) {
        var column = column(x, z);
        return column == null || y < 0 || y > 15 ? 0 : column.meshes[y];
    }

    protected SceneLights lights() {
        return lights;
    }

    protected void lightChanged(int x, int y, int z) {
        var column = column(x, z);
        if (column != null && column.versions[y] != 0) column.meshes[y] = --removalRevision;
    }

    public boolean forget(long key) {
        return forget(key, --removalRevision);
    }

    public boolean forget(long key, long revision) {
        var removed = columns.remove(tableKey(key));
        boolean empty = columns.getNumHashElements() == 0;
        if (removed != null) {
            chunks().forget(key);
            if (focus == removed) {
                focus = null;
                activeSection = null;
            }
            int slot = slot(LoadPlan.keyX(key), LoadPlan.keyZ(key));
            if (recentKeys[slot] == key) recentColumns[slot] = null;
            if (!empty) invalidateNeighbors(key, 0xffff, revision);
        }
        return empty;
    }

    public boolean hasColumn(int x, int z) {
        return chunks().onOwner() ? column(x, z) != null : chunks().image(x, z) != null;
    }

    public boolean sameSubscription(int x, int z, long revision) {
        var current = column(x, z);
        return current != null && revision >= current.subscription;
    }

    protected void retirePreview(int x, int y, int z, RemoteTiles expected) {
        var current = column(x >> 4, z >> 4);
        int section = y >> 4;
        if (current != null && current.tiles[section] == expected) current.retire(section, current.versions[section]);
    }

    public boolean canReuseMesh(int x, int y, int z, long revision) {
        var current = column(x, z);
        return current != null && revision >= current.subscription
            && y >= 0
            && y < 16
            && (current.retiredTiles == null || revision >= current.retiredTiles[y]);
    }

    public int occupiedSections(int x, int z) {
        var current = column(x, z);
        return current == null ? 0 : current.occupied;
    }

    public int pendingSections(int x, int z) {
        var current = column(x, z);
        return current == null ? 0 : current.pending;
    }

    public long revision(int x, int y, int z) {
        if (y < 0 || y > 15) return 0;
        var column = column(x, z);
        return column == null ? 0 : column.versions[y];
    }

    private static int slot(int x, int z) {
        return (x & MASK) * WINDOW + (z & MASK);
    }

    private static long tableKey(long key) {
        /*
         * Multiplication by an odd number preserves distinct keys before LongHashMap folds X and Z together.
         */
        return key * 0x9E3779B97F4A7C15L;
    }

    private Column column(int x, int z) {
        long key = LoadPlan.key(x, z);
        int slot = slot(x, z);
        if (recentKeys[slot] == key) return recentColumns[slot];
        var column = (Column) columns.getValueByKey(tableKey(key));
        recentKeys[slot] = key;
        recentColumns[slot] = column;
        return column;
    }

    /**
     * Return the immutable snapshot at section coordinates, including sections containing only light.
     */
    public SectionData sectionData(int x, int y, int z) {
        if (y < 0 || y > 15) return null;
        if (!chunks().onOwner()) {
            var image = chunks().image(x, z);
            return image == null ? null : image.section(y);
        }
        var current = column(x, z);
        return current == null || (current.pending & 1 << y) != 0 ? null : current.sections[y];
    }

    public SectionData focusSection(int x, int y, int z) {
        if (y < 0 || y > 15) return null;
        focus = column(x, z);
        focusX = x << 4;
        focusY = y << 4;
        focusZ = z << 4;
        var section = focus == null ? null : focus.sections[y];
        if (section != activeSection) {
            activeSection = null;
            if (section != null && section.hasBlocks()) {
                if (activeBlocks == null) activeBlocks = new Block[4096];
                section.resolveBlocks(activeBlocks, occupiedRows);
                activeSection = section;
            }
        }
        return section;
    }

    public int occupiedRow(SectionData expected, int row) {
        if (expected == null) return 0;
        return activeSection == expected ? occupiedRows[row] & 0xffff : 0xffff;
    }

    public Block focusedBlock(SectionData expected, int cell) {
        if (expected == null) return Blocks.air;
        return activeSection == expected ? activeBlocks[cell] : expected.block(cell);
    }

    private SectionData section(int x, int y, int z) {
        if (y < 0 || y >= 256) return null;
        if (focus != null && (((x ^ focusX) | (z ^ focusZ)) & ~15) == 0) return focus.sections[y >> 4];
        var neighbor = column(x >> 4, z >> 4);
        return neighbor == null ? null : neighbor.sections[y >> 4];
    }

    protected static int index(int x, int y, int z) {
        return ((y & 15) << 8) | ((z & 15) << 4) | (x & 15);
    }

    private boolean focused(int x, int y, int z) {
        return activeSection != null && (((x ^ focusX) | (y ^ focusY) | (z ^ focusZ)) & ~15) == 0;
    }

    @Override
    public Block getBlock(int x, int y, int z) {
        if (!chunks().onOwner()) {
            var data = sectionData(x >> 4, y >> 4, z >> 4);
            return data == null ? Blocks.air : data.block(index(x, y, z));
        }
        if (focused(x, y, z)) return activeBlocks[index(x, y, z)];
        var data = section(x, y, z);
        return data == null ? Blocks.air : data.block(index(x, y, z));
    }

    @Override
    public int getHeightValue(int x, int z) {
        if (!chunks().onOwner()) {
            var image = chunks().image(x >> 4, z >> 4);
            return image == null ? 0 : image.height(x, z, false);
        }
        observeColumn(x >> 4, z >> 4);
        var column = column(x >> 4, z >> 4);
        if (column == null || column.occupied == 0) return 0;
        return height(column, x, z);
    }

    @Override
    public int getChunkHeightMapMinimum(int x, int z) {
        int cx = x >> 4, cz = z >> 4;
        if (!chunks().onOwner()) {
            var image = chunks().image(cx, cz);
            if (image == null) return 0;
            int minimum = 256;
            for (int i = 0; i < 256 && minimum > 0; i++)
                minimum = Math.min(minimum, image.height(i & 15, i >> 4, false));
            return minimum;
        }
        observeColumn(cx, cz);
        var column = column(cx, cz);
        if (column == null || column.occupied == 0) return 0;
        if (column.heights == null) column.heights = new short[257];
        if (column.heights[256] != 0) return column.heights[256] - 1;
        column.heights[256] = 1;
        int minimum = 256;
        for (int i = 0; i < 256 && minimum > 0; i++)
            minimum = Math.min(minimum, height(column, cx << 4 | i & 15, cz << 4 | i >> 4));
        column.heights[256] = (short) (minimum + 1);
        return minimum;
    }

    @Override
    public int getBlockLightOpacity(int x, int y, int z) {
        if (y < 0 || y >= 256) return 0;
        var block = getBlock(x, y, z);
        return chunks().onOwner() ? block.getLightOpacity(this, x, y, z) : block.getLightOpacity();
    }

    private int height(Column column, int x, int z) {
        if (column.heights == null) column.heights = new short[257];
        int cell = index(x, 0, z);
        int cached = column.heights[cell];
        if (cached != 0) return cached - 1;
        /*
         * Forge opacity can depend on the block entity or query the sky again at this same position.
         */
        column.heights[cell] = 1;
        for (int mask = column.occupied; mask != 0;) {
            int section = 31 - Integer.numberOfLeadingZeros(mask);
            mask ^= 1 << section;
            var data = column.sections[section];
            for (int local = 15; local >= 0; local--) {
                var block = data.block(local << 8 | cell);
                int y = section << 4 | local;
                if (block == Blocks.air || block.getLightOpacity(this, x, y, z) == 0) continue;
                column.heights[cell] = (short) (y + 2);
                return y + 1;
            }
        }
        return 0;
    }

    @Override
    public boolean canBlockSeeTheSky(int x, int y, int z) {
        if (y < 0) return false;
        if (!chunks().onOwner()) {
            var image = chunks().image(x >> 4, z >> 4);
            return image != null && image.visible(x, y, z);
        }
        observeColumn(x >> 4, z >> 4);
        var column = column(x >> 4, z >> 4);
        if (column == null || y < 256 && column.pending >>> (y >> 4) != 0) return false;
        return y >= 256 || column.occupied >>> (y >> 4) == 0 || y >= height(column, x, z);
    }

    /*
     * Rain stops at solid or liquid materials, independently of the light opacity height map.
     */
    @Override
    public int getPrecipitationHeight(int x, int z) {
        if (!chunks().onOwner()) {
            var image = chunks().image(x >> 4, z >> 4);
            return image == null ? -1 : image.height(x, z, true);
        }
        observeColumn(x >> 4, z >> 4);
        var column = column(x >> 4, z >> 4);
        if (column == null) return -1;
        if (column.precipitation == null) column.precipitation = new short[256];
        int cell = index(x, 0, z);
        int height = column.precipitation[cell];
        if (height != 0) return height;
        for (int mask = column.occupied; mask != 0;) {
            int section = 31 - Integer.numberOfLeadingZeros(mask);
            mask ^= 1 << section;
            var data = column.sections[section];
            for (int y = 15; y >= (section == 0 ? 1 : 0); y--) {
                var material = data.block(y << 8 | cell)
                    .getMaterial();
                if (material.blocksMovement() || material.isLiquid()) {
                    height = (section << 4) + y + 1;
                    column.precipitation[cell] = (short) height;
                    return height;
                }
            }
        }
        column.precipitation[cell] = -1;
        return -1;
    }

    @Override
    public int getBlockMetadata(int x, int y, int z) {
        if (!chunks().onOwner()) {
            var data = sectionData(x >> 4, y >> 4, z >> 4);
            return data == null ? 0 : data.metadata(index(x, y, z));
        }
        if (focused(x, y, z)) return activeSection.metadata(index(x, y, z));
        var data = section(x, y, z);
        return data == null ? 0 : data.metadata(index(x, y, z));
    }

    @Override
    public int getLightBrightnessForSkyBlocks(int x, int y, int z, int minimum) {
        int packed = light(x, Math.max(0, y), z, true);
        return (packed & 0xf00000) | Math.max(minimum << 4, packed & 0xf0);
    }

    private int light(int x, int y, int z, boolean neighbors) {
        int cell = index(x, y, z);
        if (!chunks().onOwner()) {
            if (y < 0) return 0;
            if (y >= 256) return hasSky() ? 15 << 20 : 0;
            var image = chunks().image(x >> 4, z >> 4);
            if (image == null) return 0;
            var data = image.section(y >> 4);
            if (data == null) return hasSky() && image.visible(x, y, z) ? 15 << 20 : 0;
            if (!neighbors || !data.block(cell)
                .getUseNeighborBrightness()) return data.brightness(cell, 0);
        } else if (focused(x, y, z)) {
            if (!neighbors || !activeBlocks[cell].getUseNeighborBrightness()) return activeSection.brightness(cell, 0);
        } else {
            var data = section(x, y, z);
            if (data == null) {
                if (!hasSky() || y < 0) return 0;
                if (y >= 256) return 15 << 20;
                observeColumn(x >> 4, z >> 4);
                var column = column(x >> 4, z >> 4);
                if (column == null || column.pending >>> (y >> 4) != 0) return 0;
                if (column.occupied >>> (y >> 4) == 0) return 15 << 20;
                return y >= height(column, x, z) ? 15 << 20 : 0;
            }
            if (!neighbors || !data.block(cell)
                .getUseNeighborBrightness()) return data.brightness(cell, 0);
        }
        // Vanilla takes the two maxima independently for stairs, slabs and similar blocks.
        int value = light(x, Math.min(255, y + 1), z, false);
        value = brighter(value, light(x - 1, y, z, false));
        value = brighter(value, light(x + 1, y, z, false));
        value = brighter(value, light(x, y, z - 1, false));
        return brighter(value, light(x, y, z + 1, false));
    }

    private static int brighter(int left, int right) {
        return Math.max(left & 0xf00000, right & 0xf00000) | Math.max(left & 0xf0, right & 0xf0);
    }

    @Override
    public int getSkyBlockTypeBrightness(EnumSkyBlock kind, int x, int y, int z) {
        return (light(x, Math.max(0, y), z, true) >> (kind == EnumSkyBlock.Sky ? 20 : 4)) & 15;
    }

    @Override
    public int getFullBlockLightValue(int x, int y, int z) {
        return blockLight(x, y, z, 0);
    }

    protected int blockLight(int x, int y, int z, int darkening) {
        int packed = light(x, Math.min(255, y), z, false);
        return Math.max((packed >> 20) - darkening, (packed >> 4) & 15);
    }

    @Override
    public int getBlockLightValue_do(int x, int y, int z, boolean neighbors) {
        int packed = light(x, Math.min(255, y), z, neighbors && y < 256);
        return Math.max((packed >> 20) - skylightSubtracted, (packed >> 4) & 15);
    }

    @Override
    public BiomeGenBase getBiomeGenForCoords(int x, int z) {
        if (!chunks().onOwner()) {
            var image = chunks().image(x >> 4, z >> 4);
            return image == null ? defaultBiome() : image.biome(x, z, defaultBiome());
        }
        var column = column(x >> 4, z >> 4);
        if (column != null && column.biomes != null) return column.biomes.biome(index(x, 0, z));
        return defaultBiome();
    }

    private boolean usesDefaultBiome(SectionData data) {
        var fallback = defaultBiome();
        for (int i = 0; i < 256; i++) if (data.biome(i) != fallback) return false;
        return true;
    }

    protected BiomeGenBase defaultBiome() {
        return dimension == 1 ? BiomeGenBase.sky : hasSky() ? BiomeGenBase.plains : BiomeGenBase.hell;
    }

    @Override
    public boolean isAirBlock(int x, int y, int z) {
        return getBlock(x, y, z).isAir(this, x, y, z);
    }

    @Override
    public boolean isBlockNormalCubeDefault(int x, int y, int z, boolean fallback) {
        if (!blockExists(x, y, z)) return fallback;
        return getBlock(x, y, z).isNormalCube(this, x, y, z);
    }

    @Override
    public boolean isSideSolid(int x, int y, int z, ForgeDirection side, boolean fallback) {
        if (y < 0 || y >= 256) return fallback;
        if (!chunks().onOwner()) {
            var image = chunks().image(x >> 4, z >> 4);
            if (image == null || !image.received(y >> 4)) return fallback;
            var data = image.section(y >> 4);
            return data != null && data.block(index(x, y, z))
                .isSideSolid(this, x, y, z, side);
        }
        var column = column(x >> 4, z >> 4);
        if (column == null || (column.pending & 1 << (y >> 4)) != 0) return fallback;
        return getBlock(x, y, z).isSideSolid(this, x, y, z, side);
    }

    @Override
    public TileEntity getTileEntity(int x, int y, int z) {
        var tiles = tileSection(x, y, z);
        return tiles == null ? null : tiles.get(this, index(x, y, z), x, y, z);
    }

    protected TileEntity existingTile(int x, int y, int z) {
        var tiles = tileSection(x, y, z);
        return tiles == null ? null : tiles.existing(this, index(x, y, z), x, y, z);
    }

    protected RemoteTiles tileSection(int x, int y, int z) {
        if (y < 0 || y > 255 || !chunks().onOwner()) return null;
        if (!focused(x, y, z)) observeColumn(x >> 4, z >> 4);
        var column = column(x >> 4, z >> 4);
        return column == null || (column.pending & 1 << (y >> 4)) != 0 ? null : column.tiles[y >> 4];
    }

    public void animate(TileEntity tile) {
        animating.add(tile);
    }

    /** The isolated renderer advances animation fields only. Even a moving piston never runs a world tick. */
    public void tickVisuals() {
        lights.tick(this);
        if (animating.isEmpty()) return;
        var empty = advancing;
        advancing = animating;
        animating = empty;
        for (var tile : advancing) {
            try {
                if (tile.isInvalid() || tile.getWorldObj() != this
                    || getTileEntity(tile.xCoord, tile.yCoord, tile.zCoord) != tile) continue;
                if (PortalTileVisuals.animate(tile)) animate(tile);
            } catch (RuntimeException | LinkageError failure) {
                warn(tile.getClass(), failure);
            }
        }
        advancing.clear();
    }

    public void tileEvent(Change change, long revision) {
        int x = change.x(), y = change.y(), z = change.z();
        var block = getBlock(x, y, z);
        if (Block.getIdFromBlock(block) != change.blockId() || getBlockMetadata(x, y, z) != change.metadata()) return;
        try {
            if (block == Blocks.noteblock) {
                var client = Minecraft.getMinecraft();
                if (ClientPortals.terrain()
                    .loadedWorld(client, dimension, x, y, z) == this)
                    SceneEffects.nativeEffect(
                        this,
                        () -> block.onBlockEventReceived(this, x, y, z, change.event(), change.value()));
                return;
            }
            var tile = getTileEntity(x, y, z);
            if (tile == null || tile.isInvalid()) return;
            SceneEffects.nativeEffect(this, () -> tile.receiveClientEvent(change.event(), change.value()));
            animate(tile);
            // Only boundary cells can change the mesh in another section.
            for (int cx = (x - 1) >> 4; cx <= (x + 1) >> 4; cx++) {
                for (int cz = (z - 1) >> 4; cz <= (z + 1) >> 4; cz++) {
                    var column = column(cx, cz);
                    if (column == null) continue;
                    if (column.heights != null) Arrays.fill(column.heights, (short) 0);
                    for (int cy = Math.max(0, (y - 1) >> 4); cy <= Math.min(15, (y + 1) >> 4); cy++)
                        column.meshes[cy] = revision;
                }
            }
        } catch (RuntimeException | LinkageError failure) {
            warn(block.getClass(), failure);
        }
    }

    private static void warn(Class<?> type, Throwable failure) {
        if (FAILED_EVENTS.add(type))
            ImmersivePortals.LOG.warn("Unable to apply a portal tile animation for {}", type.getName(), failure);
    }

    @Override
    public void spawnParticle(String name, double x, double y, double z, double vx, double vy, double vz) {
        SceneEffects.spawn(this, name, x, y, z, vx, vy, vz);
    }

    @Override
    public boolean ipclassic$hasSection(int x, int y, int z) {
        if (!chunks().onOwner()) {
            var image = chunks().image(x, z);
            return image != null && (y < 0 || y > 15 || image.received(y));
        }
        observeColumn(x, z);
        var column = column(x, z);
        return column != null && (y < 0 || y > 15 || (column.pending & 1 << y) == 0);
    }

    @Override
    public boolean blockExists(int x, int y, int z) {
        return y >= 0 && y <= 255 && ipclassic$hasSection(x >> 4, y >> 4, z >> 4);
    }

    protected static int levels(int low, int high) {
        if (low > high || high < 0 || low >= 256) return 0;
        return (0xffff << (Math.max(0, low) >> 4)) & (0xffff >>> (15 - (Math.min(255, high) >> 4)));
    }

    @Override
    public boolean checkChunksExist(int x, int y, int z, int endX, int endY, int endZ) {
        int levels = levels(y, endY);
        if (levels == 0 || x > endX || z > endZ) return false;
        boolean owner = chunks().onOwner();
        for (int cx = x >> 4; cx <= endX >> 4; cx++) {
            for (int cz = z >> 4; cz <= endZ >> 4; cz++) {
                if (owner) {
                    observeColumn(cx, cz);
                    var column = column(cx, cz);
                    if (column == null || (column.pending & levels) != 0) return false;
                } else {
                    var image = chunks().image(cx, cz);
                    if (image == null || !image.receivedAll(levels)) return false;
                }
            }
        }
        return true;
    }

    @Override
    public long getWorldTime() {
        return time();
    }

    @Override
    public long getTotalWorldTime() {
        var current = sky;
        return current == null ? 0 : current.ticks();
    }

    @Override
    public float getCelestialAngle(float partialTick) {
        var current = sky;
        return current == null ? super.getCelestialAngle(partialTick) : current.angle();
    }

    @Override
    public int getMoonPhase() {
        var current = sky;
        return current == null ? super.getMoonPhase() : current.moon();
    }

    @Override
    public float getCurrentMoonPhaseFactorBody() {
        var factors = WorldProvider.moonPhaseFactors;
        return factors[Math.floorMod(getMoonPhase(), factors.length)];
    }

    @Override
    public int getSavedLightValue(EnumSkyBlock kind, int x, int y, int z) {
        int light = light(x, Math.max(0, Math.min(255, y)), z, false);
        return (light >> (kind == EnumSkyBlock.Sky ? 20 : 4)) & 15;
    }

    /*
     * Snapshot tiles use streamed lighting and never dispatch neighbor updates during decoding.
     */
    @Override
    public boolean updateLightByType(EnumSkyBlock kind, int x, int y, int z) {
        return false;
    }

    @Override
    public void func_147453_f(int x, int y, int z, Block block) {}

    @Override
    public int isBlockProvidingPowerTo(int x, int y, int z, int direction) {
        return getBlock(x, y, z).isProvidingStrongPower(this, x, y, z, direction);
    }

    @Override
    public int getHeight() {
        return 256;
    }

    @Override
    public boolean extendedLevelsInChunkCache() {
        return false;
    }
}
