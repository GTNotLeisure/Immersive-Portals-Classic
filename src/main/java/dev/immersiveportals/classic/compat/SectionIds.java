package dev.immersiveportals.classic.compat;

import java.util.Arrays;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.world.chunk.NibbleArray;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import com.falsepattern.endlessids.config.GeneralConfig;
import com.falsepattern.endlessids.constants.ExtendedConstants;
import com.falsepattern.endlessids.mixin.helpers.SubChunkBlockHook;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.mixins.early.AccessorPortalNibbleArray;

public class SectionIds {

    private static final boolean EXTENDED = Mods.EndlessIDs.isModLoaded();
    /*
     * Palettized exports temporary copies through the EndlessIDs hooks and maintains counts with its own palette.
     */
    private static final boolean DIRECT = EXTENDED && !Mods.Palettized.isModLoaded();
    private static final byte[] ZEROES = new byte[2048];
    private static volatile boolean disabled;

    public static int metadataLimit() {
        return EXTENDED ? extendedMetadataLimit() : 15;
    }

    @Optional.Method(modid = Mods.Id.ENDLESS_IDS)
    private static int extendedMetadataLimit() {
        return GeneralConfig.extendBlockItem && SubChunkBlockHook.class.isAssignableFrom(ExtendedBlockStorage.class)
            ? (1 << ExtendedConstants.bitsPerMetadata) - 1
            : 15;
    }

    public static int effectBits() {
        return EXTENDED ? extendedEffectBits() : 12;
    }

    @Optional.Method(modid = Mods.Id.ENDLESS_IDS)
    private static int extendedEffectBits() {
        return GeneralConfig.extendBlockItem ? ExtendedConstants.bitsPerID : 12;
    }

    private final byte[] low;
    private final byte[] middle;
    private final byte[] high;
    private final byte[] top;
    private final byte[] metaLow;
    private final byte[] metaHigh;
    private final byte[] metaTop;

    private SectionIds(byte[] low, NibbleArray middle, NibbleArray high, byte[] top, NibbleArray metaLow,
        NibbleArray metaHigh, byte[] metaTop) {
        this.low = low;
        this.middle = middle == null ? null : middle.data;
        this.high = high == null ? null : high.data;
        this.top = top;
        this.metaLow = metaLow.data;
        this.metaHigh = metaHigh == null ? null : metaHigh.data;
        this.metaTop = metaTop;
    }

    /**
     * A 2048-byte nibble array can still have a different Y or Z stride.
     */
    public static boolean packed(NibbleArray array) {
        return array != null && array.getClass() == NibbleArray.class
            && array.data != null
            && array.data.length == 2048
            && array instanceof AccessorPortalNibbleArray layout
            && layout.ipclassic$depthBits() == 4
            && layout.ipclassic$depthBitsPlusFour() == 8;
    }

    public static SectionIds read(ExtendedBlockStorage storage) {
        if (!DIRECT || disabled || storage == null || storage.getClass() != ExtendedBlockStorage.class) return null;
        try {
            return extended(storage);
        } catch (RuntimeException | LinkageError unavailable) {
            disabled = true;
            return null;
        }
    }

    @Optional.Method(modid = Mods.Id.ENDLESS_IDS)
    private static SectionIds extended(ExtendedBlockStorage storage) {
        if (!(storage instanceof SubChunkBlockHook layers)) return null;
        var low = layers.eid$getB1();
        var middle = layers.eid$getB2Low();
        var high = layers.eid$getB2High();
        var top = layers.eid$getB3();
        var metaLow = layers.eid$getM1Low();
        var metaHigh = layers.eid$getM1High();
        var metaTop = layers.eid$getM2();
        if (low == null || low.length != 4096
            || middle != null && !packed(middle)
            || high != null && (middle == null || !packed(high))
            || top != null && (high == null || top.length != 4096)
            || !packed(metaLow)
            || metaHigh != null && !packed(metaHigh)
            || metaTop != null && (metaHigh == null || metaTop.length != 4096)) return null;
        return new SectionIds(low, middle, high, top, metaLow, metaHigh, metaTop);
    }

    protected boolean sameBlocks(SectionIds other) {
        return other != null && Arrays.equals(low, other.low)
            && Arrays.equals(middle, other.middle)
            && Arrays.equals(high, other.high)
            && Arrays.equals(top, other.top)
            && Arrays.equals(metaLow, other.metaLow)
            && Arrays.equals(metaHigh, other.metaHigh)
            && Arrays.equals(metaTop, other.metaTop);
    }

    public boolean defaultMetadata() {
        return metaHigh == null && Arrays.equals(metaLow, ZEROES);
    }

    /*
     * Only a complete scan of the current layers can rule out a block type. Unmapped IDs need native handling.
     */
    public boolean mayContain(Class<? extends Block> type) {
        if (type == null || Blocks.air == null || type.isInstance(Blocks.air) || Block.getBlockById(0) != Blocks.air)
            return true;
        long previous = 0;
        for (int y = 0; y < 16; y++) {
            if (emptyLayer(y)) continue;
            int start = y << 7;
            int changes = 0;
            for (int pair = start; pair < start + 128; pair++) {
                long value = packedIds(pair);
                if (value == 0 || value == previous) continue;
                previous = value;
                changes++;
                int even = (int) (value >>> 32), odd = (int) value;
                if (matches(even, type) || odd != even && matches(odd, type)) return true;
            }
            /*
             * If every pair needed a fresh lookup, let the native scan handle the rest of this section.
             */
            if (changes == 128) return true;
        }
        return false;
    }

    private static boolean matches(int id, Class<? extends Block> type) {
        if (id == 0) return false;
        var block = Block.getBlockById(id);
        return block == null || block == Blocks.air || type.isInstance(block);
    }

    /*
     * A zero low byte is not necessarily air. Check the same 16 x 16 slice in every present ID layer.
     */
    public boolean emptyLayer(int y) {
        int start = y * 256, pair = y * 128;
        if (!Arrays.equals(low, start, start + 256, ZEROES, 0, 256)) return false;
        if (middle == null) return true;
        if (!Arrays.equals(middle, pair, pair + 128, ZEROES, 0, 128)) return false;
        if (high == null) return true;
        if (!Arrays.equals(high, pair, pair + 128, ZEROES, 0, 128)) return false;
        return top == null || Arrays.equals(top, start, start + 256, ZEROES, 0, 256);
    }

    /*
     * The two 24-bit IDs share one byte in each nibble layer. Keep the even cell in the high word.
     */
    public long packedIds(int pair) {
        int index = pair * 2;
        int even = low[index] & 255;
        int odd = low[index + 1] & 255;
        if (middle != null) {
            int bits = middle[pair] & 255;
            even |= (bits & 15) << 8;
            odd |= (bits & 240) << 4;
            if (high != null) {
                bits = high[pair] & 255;
                even |= (bits & 15) << 12;
                odd |= (bits & 240) << 8;
                if (top != null) {
                    even |= (top[index] & 255) << 16;
                    odd |= (top[index + 1] & 255) << 16;
                }
            }
        }
        return (long) even << 32 | odd;
    }

    /**
     * Pack two adjacent cells in network order, with the even cell in the high word.
     */
    public int packedMetadata(int pair) {
        int low = metaLow[pair] & 255;
        int high = metaHigh == null ? 0 : metaHigh[pair] & 255;
        int packed = (low & 15) << 16 | low >>> 4 | (high & 15) << 20 | high & 240;
        if (metaTop != null) packed |= metaTop[pair * 2] << 24 | (metaTop[pair * 2 + 1] & 255) << 8;
        return packed;
    }

    public int metadata(int index) {
        int cell = index >>> 1, shift = (index & 1) << 2;
        int meta = (metaLow[cell] >>> shift) & 15;
        if (metaHigh == null) return meta;
        meta |= ((metaHigh[cell] >>> shift) & 15) << 4;
        return metaTop == null ? meta : meta | (metaTop[index] & 255) << 8;
    }

    public int get(int index) {
        int id = low[index] & 255;
        if (middle == null) return id;
        int cell = index >>> 1, shift = (index & 1) << 2;
        id |= ((middle[cell] >>> shift) & 15) << 8;
        if (high == null) return id;
        id |= ((high[cell] >>> shift) & 15) << 12;
        return top == null ? id : id | (top[index] & 255) << 16;
    }
}
