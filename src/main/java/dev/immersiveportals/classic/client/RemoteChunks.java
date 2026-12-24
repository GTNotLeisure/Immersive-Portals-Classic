package dev.immersiveportals.classic.client;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import net.minecraft.block.Block;
import net.minecraft.client.multiplayer.ChunkProviderClient;
import net.minecraft.entity.Entity;
import net.minecraft.init.Blocks;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.biome.BiomeGenBase;
import net.minecraft.world.biome.WorldChunkManager;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import cpw.mods.fml.common.Optional;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.core.plan.LoadPlan;
import dev.immersiveportals.classic.net.SectionData;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

@SideOnly(Side.CLIENT)
public class RemoteChunks extends ChunkProviderClient {

    private final RemoteBlocks snapshot;
    private final Thread owner = Thread.currentThread();
    private final Long2ObjectOpenHashMap<Column> columns = new Long2ObjectOpenHashMap<>();
    private final Long2ObjectOpenHashMap<View> views = new Long2ObjectOpenHashMap<>();
    private final List<View> occupied = new ArrayList<>();

    protected RemoteChunks(RemoteBlocks snapshot) {
        super(snapshot);
        this.snapshot = snapshot;
    }

    /*
     * A worker can hold an isolated Chunk across frames. Reopening its coordinates creates a different token.
     */
    protected static class Column {

        private volatile Image image;

        protected SectionData section(int level) {
            var current = image;
            return current == null ? null : current.section(level);
        }
    }

    protected static class Image {

        private final SectionData[] sections;
        private final SectionData biomes;
        private final int occupied;
        private final int pending;

        private Image(SectionData[] sections, SectionData biomes, int occupied, int pending) {
            this.sections = sections.clone();
            this.biomes = biomes;
            this.occupied = occupied & ~pending;
            this.pending = pending;
        }

        protected boolean received(int level) {
            return level >= 0 && level < 16 && (pending & 1 << level) == 0;
        }

        protected boolean receivedAll(int levels) {
            return (pending & levels) == 0;
        }

        protected SectionData section(int level) {
            return received(level) ? sections[level] : null;
        }

        protected BiomeGenBase biome(int x, int z, BiomeGenBase fallback) {
            return biomes == null ? fallback : biomes.biome((z & 15) << 4 | x & 15);
        }

        /*
         * A worker cannot call a world-aware opacity hook which may read or construct a live tile.
         */
        protected int height(int x, int z, boolean precipitation) {
            int cell = RemoteBlocks.index(x, 0, z);
            for (int mask = occupied; mask != 0;) {
                int level = 31 - Integer.numberOfLeadingZeros(mask);
                mask ^= 1 << level;
                var data = sections[level];
                for (int y = 15; y >= 0; y--) {
                    var block = data.block(y << 8 | cell);
                    if (block == Blocks.air) continue;
                    if (precipitation) {
                        if (level == 0 && y == 0) break;
                        var material = block.getMaterial();
                        if (!material.blocksMovement() && !material.isLiquid()) continue;
                    } else if (block.getLightOpacity() == 0) continue;
                    return (level << 4) + y + 1;
                }
            }
            return precipitation ? -1 : 0;
        }

        protected boolean visible(int x, int y, int z) {
            if (y < 0) return false;
            if (y >= 256) return true;
            int level = y >> 4;
            return pending >>> level == 0 && (occupied >>> level == 0 || y >= height(x, z, false));
        }

        private int light(int x, int y, int z, boolean sky) {
            if (!received(y >> 4)) return 0;
            var data = sections[y >> 4];
            if (data != null) return data.brightness(RemoteBlocks.index(x, y, z), 0);
            return sky && visible(x, y, z) ? 15 << 20 : 0;
        }
    }

    protected boolean onOwner() {
        return owner == Thread.currentThread();
    }

    private Column published(long key) {
        synchronized (columns) {
            return columns.get(key);
        }
    }

    protected Image image(int x, int z) {
        var column = published(LoadPlan.key(x, z));
        return column == null ? null : column.image;
    }

    @Override
    public boolean chunkExists(int x, int z) {
        return onOwner() ? snapshot.subscribed(x, z) : published(LoadPlan.key(x, z)) != null;
    }

    @Override
    public Chunk provideChunk(int x, int z) {
        long key = LoadPlan.key(x, z);
        if (!onOwner()) {
            var column = published(key);
            return column == null ? super.provideChunk(x, z) : new View(snapshot, x, z, column, null);
        }
        /*
         * A ChunkCache may request a missing column directly. Its first packet must invalidate that read too.
         */
        if (!snapshot.subscribed(x, z)) return super.provideChunk(x, z);
        var column = columns.get(key);
        if (column == null) return super.provideChunk(x, z);
        var view = views.get(key);
        if (view == null) {
            view = new View(snapshot, x, z, column, owner);
            views.put(key, view);
            for (var actor : snapshot.loadedEntityList) {
                if (actor.chunkCoordX == x && actor.chunkCoordZ == z) index(view, actor);
            }
            snapshot.indexTiles(x, z, view.chunkTileEntityMap);
        }
        return view;
    }

    @Override
    public Chunk loadChunk(int x, int z) {
        return provideChunk(x, z);
    }

    @Override
    public void unloadChunk(int x, int z) {}

    @Override
    public int getLoadedChunkCount() {
        if (onOwner()) return snapshot.columnCount();
        synchronized (columns) {
            return columns.size();
        }
    }

    protected void changed(long key, SectionData[] sections, SectionData biomes, int occupied, int pending) {
        var column = columns.get(key);
        var next = new Image(sections, biomes, occupied, pending);
        if (column == null) {
            column = new Column();
            column.image = next;
            synchronized (columns) {
                columns.put(key, column);
            }
        } else column.image = next;
        if (views.isEmpty()) return;
        var view = views.get(key);
        if (view != null) view.refresh();
    }

    /*
     * Only columns already requested by native readers need an entity index.
     */
    protected void indexActors() {
        if (views.isEmpty()) return;
        for (var view : occupied) view.clearActors();
        occupied.clear();
        for (var actor : snapshot.loadedEntityList) {
            var view = views.get(LoadPlan.key(actor.chunkCoordX, actor.chunkCoordZ));
            if (view != null) index(view, actor);
        }
    }

    @SuppressWarnings("unchecked")
    private void index(View view, Entity actor) {
        if (view.actorLevels == 0) occupied.add(view);
        view.actorLevels |= 1 << actor.chunkCoordY;
        view.hasEntities = true;
        view.entityLists[actor.chunkCoordY].add(actor);
    }

    protected void forget(long key) {
        synchronized (columns) {
            var column = columns.remove(key);
            if (column != null) column.image = null;
        }
        if (views.isEmpty()) return;
        var view = views.remove(key);
        if (view != null) {
            if (view.actorLevels != 0) occupied.remove(view);
            view.detach();
        }
    }

    protected void clear() {
        synchronized (columns) {
            for (var column : columns.values()) column.image = null;
            columns.clear();
        }
        for (var view : views.values()) view.detach();
        views.clear();
        occupied.clear();
    }

    /*
     * ChunkCache stores the returned Chunk. A withdrawn view must stay inert after the same coordinates reopen.
     */
    private static class View extends Chunk {

        private volatile RemoteBlocks snapshot;
        private final Thread owner;
        private final Column column;
        private int actorLevels;
        private Image storageImage;
        private boolean storageSky;

        private View(RemoteBlocks snapshot, int x, int z, Column column, Thread owner) {
            super(snapshot, x, z);
            this.snapshot = snapshot;
            this.owner = owner;
            this.column = column;
            refresh();
        }

        private void refresh() {
            var current = column.image;
            isChunkLoaded = current != null;
            field_150815_m = isLightPopulated = isTerrainPopulated = current != null && current.pending == 0;
        }

        private boolean onOwner() {
            return owner == Thread.currentThread() && snapshot != null && column.image != null;
        }

        private void clearActors() {
            for (; actorLevels != 0; actorLevels &= actorLevels - 1)
                entityLists[Integer.numberOfTrailingZeros(actorLevels)].clear();
            hasEntities = false;
        }

        private synchronized void detach() {
            snapshot = null;
            clearActors();
            isChunkLoaded = field_150815_m = isTerrainPopulated = isLightPopulated = false;
            chunkTileEntityMap.clear();
            clearStorage(super.getBlockStorageArray());
        }

        private void clearStorage(ExtendedBlockStorage[] rows) {
            for (var row : rows) if (row instanceof RemoteSection section) section.detach();
            Arrays.fill(rows, null);
            storageImage = null;
        }

        private int worldX(int local) {
            return (xPosition << 4) + (local & 15);
        }

        private int worldZ(int local) {
            return (zPosition << 4) + (local & 15);
        }

        @Override
        public boolean isEmpty() {
            return column == null || column.image == null;
        }

        @Override
        public boolean func_150802_k() {
            var image = column == null ? null : column.image;
            return image != null && image.pending == 0;
        }

        @Override
        public boolean getAreLevelsEmpty(int low, int high) {
            var image = column == null ? null : column.image;
            return image == null || (image.occupied & RemoteBlocks.levels(low, high)) == 0;
        }

        @Override
        public int getTopFilledSegment() {
            var image = column == null ? null : column.image;
            int levels = image == null ? 0 : image.occupied;
            return levels == 0 ? 0 : (31 - Integer.numberOfLeadingZeros(levels)) << 4;
        }

        /*
         * A native reader checking one level must not unpack every block in the column.
         */
        @Override
        public synchronized ExtendedBlockStorage[] getBlockStorageArray() {
            var rows = super.getBlockStorageArray();
            var current = column == null ? null : column.image;
            var world = snapshot;
            if (current == null || world == null) {
                if (storageImage != null) clearStorage(rows);
                return rows;
            }
            boolean sky = world.hasSky();
            if (storageImage == current && storageSky == sky) return rows;
            for (int level = 0; level < 16; level++) {
                var data = current.section(level);
                if (storageImage != null && storageSky == sky && storageImage.section(level) == data) continue;
                if (rows[level] instanceof RemoteSection old) old.detach();
                rows[level] = data == null ? null : new RemoteSection(column, level, sky, data);
            }
            storageImage = current;
            storageSky = sky;
            return rows;
        }

        @Override
        public Block getBlock(int x, int y, int z) {
            var data = column == null ? null : column.section(y >> 4);
            return data == null ? Blocks.air : data.block(RemoteBlocks.index(x, y, z));
        }

        @Override
        public int getBlockMetadata(int x, int y, int z) {
            var data = column == null ? null : column.section(y >> 4);
            return data == null ? 0 : data.metadata(RemoteBlocks.index(x, y, z));
        }

        @Override
        public TileEntity func_150806_e(int x, int y, int z) {
            return onOwner() ? snapshot.getTileEntity(worldX(x), y, worldZ(z)) : null;
        }

        @Override
        public TileEntity getTileEntityUnsafe(int x, int y, int z) {
            return onOwner() ? snapshot.existingTile(worldX(x), y, worldZ(z)) : null;
        }

        @Override
        public BiomeGenBase getBiomeGenForWorldCoords(int x, int z, WorldChunkManager manager) {
            var world = snapshot;
            var image = column == null ? null : column.image;
            return image == null || world == null ? BiomeGenBase.plains : image.biome(x, z, world.defaultBiome());
        }

        private static int biomeId(Image image, BiomeGenBase fallback, int cell) {
            return image == null || fallback == null ? -1 : image.biome(cell, cell >> 4, fallback).biomeID;
        }

        @Override
        public byte[] getBiomeArray() {
            byte[] result = new byte[256];
            var world = snapshot;
            var image = column == null ? null : column.image;
            var fallback = world == null ? null : world.defaultBiome();
            for (int i = 0; i < result.length; i++) {
                int id = biomeId(image, fallback, i);
                result[i] = id >= 0 && id < 255 ? (byte) id : -1;
            }
            return result;
        }

        @Optional.Method(modid = Mods.Id.ENDLESS_IDS)
        public short[] getBiomeShortArray() {
            short[] result = new short[256];
            var world = snapshot;
            var image = column == null ? null : column.image;
            var fallback = world == null ? null : world.defaultBiome();
            for (int i = 0; i < result.length; i++) result[i] = (short) biomeId(image, fallback, i);
            return result;
        }

        @Override
        public int getSavedLightValue(EnumSkyBlock kind, int x, int y, int z) {
            if (onOwner()) return snapshot.getSavedLightValue(kind, worldX(x), y, worldZ(z));
            return (light(x, y, z) >> (kind == EnumSkyBlock.Sky ? 20 : 4)) & 15;
        }

        private int light(int x, int y, int z) {
            var world = snapshot;
            var image = column == null ? null : column.image;
            return world == null || image == null ? 0 : image.light(x, y, z, world.hasSky());
        }

        @Override
        public int getBlockLightValue(int x, int y, int z, int darkening) {
            if (onOwner()) return snapshot.blockLight(worldX(x), y, worldZ(z), darkening);
            int packed = light(x, y, z);
            return Math.max((packed >> 20) - darkening, packed >> 4 & 15);
        }

        @Override
        public int func_150808_b(int x, int y, int z) {
            if (onOwner()) return snapshot.getBlockLightOpacity(worldX(x), y, worldZ(z));
            return getBlock(x, y, z).getLightOpacity();
        }

        @Override
        public int getHeightValue(int x, int z) {
            if (onOwner()) return snapshot.getHeightValue(worldX(x), worldZ(z));
            var image = column == null ? null : column.image;
            return image == null ? 0 : image.height(x, z, false);
        }

        @Override
        public boolean canBlockSeeTheSky(int x, int y, int z) {
            if (onOwner()) return snapshot.canBlockSeeTheSky(worldX(x), y, worldZ(z));
            var image = column == null ? null : column.image;
            return image != null && image.visible(x, y, z);
        }

        @Override
        public int getPrecipitationHeight(int x, int z) {
            if (onOwner()) return snapshot.getPrecipitationHeight(worldX(x), worldZ(z));
            var image = column == null ? null : column.image;
            return image == null ? -1 : image.height(x, z, true);
        }

        /*
         * No world events, block updates or entity ownership changes originate from a render view.
         */
        @Override
        public boolean func_150807_a(int x, int y, int z, Block block, int metadata) {
            return false;
        }

        @Override
        public boolean setBlockMetadata(int x, int y, int z, int metadata) {
            return false;
        }

        @Override
        public void setLightValue(EnumSkyBlock kind, int x, int y, int z, int light) {}

        @Override
        public void addTileEntity(TileEntity tile) {}

        @Override
        public void func_150812_a(int x, int y, int z, TileEntity tile) {}

        @Override
        public void removeTileEntity(int x, int y, int z) {}

        @Override
        public void removeInvalidTileEntity(int x, int y, int z) {
            if (onOwner()) super.removeInvalidTileEntity(x, y, z);
        }

        @Override
        public void addEntity(Entity entity) {}

        @Override
        public void removeEntityAtIndex(Entity entity, int index) {}

        @Override
        public void onChunkLoad() {}

        @Override
        public void onChunkUnload() {}

        @Override
        public void populateChunk(IChunkProvider source, IChunkProvider generator, int x, int z) {}

        @Override
        public void func_150804_b(boolean deferred) {}

        @Override
        public void func_150809_p() {}

        @Override
        public void enqueueRelightChecks() {}

        @Override
        public void resetRelightChecks() {}

        @Override
        public void generateHeightMap() {}

        @Override
        public void generateSkylightMap() {}

        @Override
        public void setStorageArrays(ExtendedBlockStorage[] sections) {}

        @Override
        public void setBiomeArray(byte[] biomes) {}

        @Optional.Method(modid = Mods.Id.ENDLESS_IDS)
        public void setBiomeShortArray(short[] biomes) {}

        @Override
        public void fillChunk(byte[] data, int levels, int add, boolean replace) {}

        @Override
        public void setChunkModified() {}

        @Override
        public boolean needsSaving(boolean forced) {
            return false;
        }
    }
}
