package dev.immersiveportals.classic.client;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.world.chunk.NibbleArray;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import com.falsepattern.endlessids.mixin.helpers.SubChunkBlockHook;

import cpw.mods.fml.common.Optional;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.mixins.early.AccessorPortalSectionCount;
import dev.immersiveportals.classic.net.SectionData;

@SideOnly(Side.CLIENT)
public class RemoteSection extends ExtendedBlockStorage {

    private static final boolean EXTENDED = Mods.EndlessIDs.isModLoaded() && extendedLayout();

    private final RemoteChunks.Column column;
    private final int level;
    private final boolean sky;
    private volatile SectionData data;
    private volatile ExtendedBlockStorage packed;
    private volatile Boolean randomTick;

    protected RemoteSection(RemoteChunks.Column column, int level, boolean sky, SectionData data) {
        super(level << 4, false);
        this.column = column;
        this.level = level;
        this.sky = sky;
        this.data = data;
    }

    private SectionData current() {
        var local = data;
        return local != null && column.section(level) == local ? local : null;
    }

    protected void detach() {
        data = null;
        packed = null;
        randomTick = null;
        if (this instanceof AccessorPortalSectionCount counts) counts.ipclassic$blockCount(0);
    }

    private ExtendedBlockStorage emptyStorage() {
        detach();
        return new ExtendedBlockStorage(getYLocation(), sky);
    }

    private static int index(int x, int y, int z) {
        return (y & 15) << 8 | (z & 15) << 4 | x & 15;
    }

    @Override
    public boolean isEmpty() {
        var current = current();
        return current == null || !current.hasBlocks();
    }

    @Override
    public Block getBlockByExtId(int x, int y, int z) {
        var current = current();
        return current == null ? Blocks.air : current.block(index(x, y, z));
    }

    @Override
    public int getExtBlockMetadata(int x, int y, int z) {
        var current = current();
        return current == null ? 0 : current.metadata(index(x, y, z));
    }

    @Override
    public int getExtBlocklightValue(int x, int y, int z) {
        var current = current();
        return current == null ? 0 : current.brightness(index(x, y, z), 0) >> 4 & 15;
    }

    @Override
    public int getExtSkylightValue(int x, int y, int z) {
        var current = current();
        return current == null || !sky ? 0 : current.brightness(index(x, y, z), 0) >> 20;
    }

    /*
     * A native clone requests the packed rows of just one section. An emptiness test never reaches this path.
     */
    private ExtendedBlockStorage storage() {
        var current = current();
        if (current == null) return emptyStorage();
        var ready = packed;
        if (ready != null) return ready;
        synchronized (this) {
            if (current() != current) return emptyStorage();
            if (packed != null) return packed;
            var result = new ExtendedBlockStorage(getYLocation(), sky);
            int blocks = copy(current, result);
            if (current() != current) return emptyStorage();
            if (this instanceof AccessorPortalSectionCount counts) counts.ipclassic$blockCount(blocks);
            packed = result;
            /*
             * A worker may finish packing after the owner has withdrawn the column. Never revive that section.
             */
            return current() == current ? result : emptyStorage();
        }
    }

    @Override
    public void func_150818_a(int x, int y, int z, Block block) {}

    @Override
    public void setExtBlockMetadata(int x, int y, int z, int metadata) {}

    @Override
    public void setExtBlocklightValue(int x, int y, int z, int light) {}

    @Override
    public void setExtSkylightValue(int x, int y, int z, int light) {}

    private int copy(SectionData current, ExtendedBlockStorage result) {
        int blocks = 0;
        int previousId = 0;
        Block block = Blocks.air;
        boolean populated = current.hasBlocks();
        for (int cell = 0; cell < 4096; cell++) {
            int x = cell & 15, y = cell >> 8, z = cell >> 4 & 15;
            if (populated) {
                int id = current.blockId(cell);
                if (id != previousId) {
                    previousId = id;
                    block = current.block(cell);
                }
                if (block != Blocks.air) {
                    result.func_150818_a(x, y, z, block);
                    int metadata = current.metadata(cell);
                    if (metadata != 0) result.setExtBlockMetadata(x, y, z, metadata);
                    blocks++;
                }
            }
            int light = current.brightness(cell, 0);
            if ((light & 0xf0) != 0) result.setExtBlocklightValue(x, y, z, light >> 4 & 15);
            if (sky && light >= 1 << 20) result.setExtSkylightValue(x, y, z, light >> 20);
        }
        return blocks;
    }

    @Override
    public boolean getNeedsRandomTick() {
        var current = current();
        if (current == null || !current.hasBlocks()) return false;
        var ready = packed;
        if (ready != null) return ready.getNeedsRandomTick();
        var known = randomTick;
        if (known != null) return known;
        int previousId = 0;
        for (int cell = 0; cell < 4096; cell++) {
            int id = current.blockId(cell);
            if (id == previousId) continue;
            previousId = id;
            if (id == 0) continue;
            var block = current.block(cell);
            if (block != Blocks.air && block.getTickRandomly()) {
                randomTick = true;
                return current() == current;
            }
        }
        randomTick = false;
        return false;
    }

    @Override
    public NibbleArray getSkylightArray() {
        return sky ? storage().getSkylightArray() : null;
    }

    @Override
    public NibbleArray getBlocklightArray() {
        return storage().getBlocklightArray();
    }

    @Override
    public NibbleArray getMetadataArray() {
        return EXTENDED ? eid$getM1Low() : storage().getMetadataArray();
    }

    @Override
    public byte[] getBlockLSBArray() {
        return EXTENDED ? eid$getB1() : storage().getBlockLSBArray();
    }

    @Override
    public NibbleArray getBlockMSBArray() {
        return EXTENDED ? eid$getB2Low() : storage().getBlockMSBArray();
    }

    @Override
    public void removeInvalidBlocks() {}

    @Override
    public void setBlockLSBArray(byte[] blocks) {}

    @Override
    public void setBlockMSBArray(NibbleArray blocks) {}

    @Override
    public void setBlockMetadataArray(NibbleArray metadata) {}

    @Override
    public void setBlocklightArray(NibbleArray light) {}

    @Override
    public void setSkylightArray(NibbleArray light) {}

    @Override
    public void clearMSBArray() {}

    @Override
    public NibbleArray createBlockMSBArray() {
        return new NibbleArray(4096, 4);
    }

    @Optional.Method(modid = Mods.Id.ENDLESS_IDS)
    private static boolean extendedLayout() {
        return SubChunkBlockHook.class.isAssignableFrom(ExtendedBlockStorage.class);
    }

    @Optional.Method(modid = Mods.Id.ENDLESS_IDS)
    private SubChunkBlockHook extended() {
        return (SubChunkBlockHook) storage();
    }

    @Optional.Method(modid = Mods.Id.ENDLESS_IDS)
    public int eid$getID(int x, int y, int z) {
        return Block.getIdFromBlock(getBlockByExtId(x, y, z));
    }

    @Optional.Method(modid = Mods.Id.ENDLESS_IDS)
    public int eid$getBlockMask() {
        return extended().eid$getBlockMask();
    }

    @Optional.Method(modid = Mods.Id.ENDLESS_IDS)
    public byte[] eid$getB1() {
        return extended().eid$getB1();
    }

    @Optional.Method(modid = Mods.Id.ENDLESS_IDS)
    public NibbleArray eid$getB2Low() {
        return extended().eid$getB2Low();
    }

    @Optional.Method(modid = Mods.Id.ENDLESS_IDS)
    public NibbleArray eid$getB2High() {
        return extended().eid$getB2High();
    }

    @Optional.Method(modid = Mods.Id.ENDLESS_IDS)
    public byte[] eid$getB3() {
        return extended().eid$getB3();
    }

    @Optional.Method(modid = Mods.Id.ENDLESS_IDS)
    public int eid$getMetadataMask() {
        return extended().eid$getMetadataMask();
    }

    @Optional.Method(modid = Mods.Id.ENDLESS_IDS)
    public NibbleArray eid$getM1Low() {
        return extended().eid$getM1Low();
    }

    @Optional.Method(modid = Mods.Id.ENDLESS_IDS)
    public NibbleArray eid$getM1High() {
        return extended().eid$getM1High();
    }

    @Optional.Method(modid = Mods.Id.ENDLESS_IDS)
    public byte[] eid$getM2() {
        return extended().eid$getM2();
    }
}
