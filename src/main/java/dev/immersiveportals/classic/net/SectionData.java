package dev.immersiveportals.classic.net;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.world.biome.BiomeGenBase;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.compat.SectionIds;

public class SectionData {

    private static final int CELLS = 4096;
    private static final int META = CELLS * 4;
    private static final int LIGHT = META + CELLS * 2;
    private static final int BIOMES = LIGHT + CELLS;
    private static final int LENGTH = BIOMES + 512;
    public static final int MAX_COMPRESSED_BYTES = LENGTH + 256;

    private static final ThreadLocal<Encoder> ENCODERS = new ThreadLocal<>();
    private static final ThreadLocal<Decoder> DECODERS = new ThreadLocal<>();

    public record Encoded(byte[] payload, boolean hasBlocks) {}

    private static class Encoder {

        private final Deflater compressor = new Deflater(Deflater.BEST_SPEED);
        private final byte[] output = new byte[MAX_COMPRESSED_BYTES];
        private final ByteBuffer input = ByteBuffer.allocate(LENGTH);
        private final byte[] light = new byte[CELLS];
        private final long[] palette = new long[128];
        private boolean capturing;
    }

    private static class Decoder {

        private final Inflater inflater = new Inflater();
        private final long[] states = new long[256];
        private final short[] slots = new short[512];
        private final byte[] indices = new byte[CELLS];
        private byte[] output;

        /*
         * Preserve every ID and metadata bit. High diversity sections keep the original wire buffer.
         */
        private SectionData snapshot() {
            Arrays.fill(slots, (short) 0);
            int size = 0;
            long previous = -1;
            int index = 0;
            for (int i = 0; i < CELLS; i++) {
                int id = readId(output, i);
                int meta = unsignedShort(output, META + i * 2);
                long state = (long) meta << 32 | id & 0xffffffffL;
                if (state != previous) {
                    previous = state;
                    int slot = (31 * id + meta) & (slots.length - 1);
                    while ((index = slots[slot] - 1) >= 0 && states[index] != state)
                        slot = (slot + 1) & (slots.length - 1);
                    if (index < 0) {
                        if (size == states.length) {
                            var raw = output;
                            output = null;
                            return new SectionData(raw);
                        }
                        index = size++;
                        states[index] = state;
                        slots[slot] = (short) size;
                    }
                }
                indices[i] = (byte) index;
            }
            var packed = Arrays.copyOf(indices, CELLS + LENGTH - LIGHT);
            System.arraycopy(output, LIGHT, packed, CELLS, LENGTH - LIGHT);
            return new SectionData(packed, Arrays.copyOf(states, size));
        }
    }

    private final byte[] data;
    private final long[] states;
    private final int lightOffset;

    private SectionData(byte[] bytes) {
        this(bytes, null);
    }

    private SectionData(byte[] bytes, long[] states) {
        data = bytes;
        this.states = states;
        lightOffset = states != null ? CELLS : bytes.length == LENGTH ? LIGHT : 0;
    }

    public static SectionData capture(Chunk chunk, int section) {
        return capture(chunk, section, null);
    }

    /**
     * Only the compressed copy leaves this call. Nested captures from a mod callback use private storage.
     */
    public static Encoded captureCompressed(Chunk chunk, int section) {
        var encoder = encoder();
        boolean borrow = !encoder.capturing;
        if (borrow) encoder.capturing = true;
        try {
            var data = capture(chunk, section, borrow ? encoder : null);
            return data == null ? null : new Encoded(data.compress(), data.hasBlocks());
        } finally {
            if (borrow) encoder.capturing = false;
        }
    }

    private static SectionData capture(Chunk chunk, int section, Encoder encoder) {
        var storage = chunk.getBlockStorageArray()[section];
        if (storage == null) return null;
        boolean sky = !chunk.worldObj.provider.hasNoSky;
        if (storage.isEmpty()) {
            var light = captureLight(storage, sky, null, 0, encoder);
            return light == null ? null : new SectionData(light);
        }

        var buffer = encoder == null ? ByteBuffer.allocate(LENGTH) : encoder.input;
        /*
         * Clear only block data. Light and biome samples are always overwritten.
         */
        if (encoder != null) Arrays.fill(buffer.array(), 0, LIGHT, (byte) 0);
        var ids = SectionIds.read(storage);
        boolean populated = ids == null ? captureBlocks(storage, buffer) : captureLayers(ids, buffer, encoder);
        if (!populated) return new SectionData(captureLight(storage, sky, lightBuffer(encoder), 0, encoder));
        captureLight(storage, sky, buffer.array(), LIGHT, encoder);
        var manager = chunk.worldObj.getWorldChunkManager();
        for (int i = 0; i < 256; i++) {
            var biome = chunk.getBiomeGenForWorldCoords(i & 15, i >> 4, manager);
            buffer.putShort(BIOMES + 2 * i, (short) (biome == null ? BiomeGenBase.plains.biomeID : biome.biomeID));
        }
        return new SectionData(buffer.array());
    }

    private static byte[] lightBuffer(Encoder encoder) {
        return encoder == null ? new byte[CELLS] : encoder.light;
    }

    private static int networkId(int stored, long[] palette) {
        if (stored == 0) return 0;
        int slot = (stored ^ stored >>> 7) & (palette.length - 1);
        long cached = palette[slot];
        if ((int) (cached >>> 32) == stored) return (int) cached;
        var block = Block.getBlockById(stored);
        int id = block == null || block == Blocks.air ? 0 : Math.max(0, Block.getIdFromBlock(block));
        palette[slot] = (long) stored << 32 | id;
        return id;
    }

    private static boolean captureLayers(SectionIds ids, ByteBuffer data, Encoder encoder) {
        var palette = encoder == null ? new long[128] : encoder.palette;
        if (encoder != null) Arrays.fill(palette, 0L);
        int occupied = 0;
        long previous = 0;
        long encoded = 0;
        for (int y = 0; y < 16; y++) {
            if (ids.emptyLayer(y)) continue;
            int start = y << 7;
            for (int pair = start; pair < start + 128; pair++) {
                long stored = ids.packedIds(pair);
                if (stored == 0) continue;
                if (stored != previous) {
                    previous = stored;
                    int even = (int) (stored >>> 32), odd = (int) stored;
                    int first = networkId(even, palette);
                    encoded = (long) first << 32 | (even == odd ? first : networkId(odd, palette));
                }
                if (encoded == 0) continue;
                occupied |= 1 << y;
                data.putLong(pair * 8, encoded);
            }
        }
        /*
         * The packet buffer already contains zeroes for air and unmapped registry entries.
         */
        if (occupied == 0 || ids.defaultMetadata()) return occupied != 0;
        for (; occupied != 0; occupied &= occupied - 1) {
            int start = Integer.numberOfTrailingZeros(occupied) << 7;
            for (int pair = start; pair < start + 128; pair++) {
                int metadata = ids.packedMetadata(pair);
                if (metadata == 0) continue;
                if (data.getInt(pair * 8) == 0) metadata &= 0xffff;
                if (data.getInt(pair * 8 + 4) == 0) metadata &= 0xffff0000;
                data.putInt(META + pair * 4, metadata);
            }
        }
        return true;
    }

    private static boolean captureBlocks(ExtendedBlockStorage storage, ByteBuffer data) {
        Block last = null;
        int lastId = 0;
        for (int i = 0; i < CELLS; i++) {
            int x = i & 15, z = (i >> 4) & 15, y = i >> 8;
            var block = storage.getBlockByExtId(x, y, z);
            if (block != Blocks.air && block != null) {
                if (block != last) {
                    last = block;
                    lastId = Block.getIdFromBlock(block);
                }
                data.putInt(4 * i, lastId);
                data.putShort(META + 2 * i, (short) storage.getExtBlockMetadata(x, y, z));
            }
        }
        return last != null;
    }

    private record LightLayers(byte[] block, byte[] sky) {

        private static final boolean NATIVE = !Mods.Lumi.isModLoaded() && !Mods.RPLE.isModLoaded();
        private static volatile boolean unavailable;

        /**
         * Lumi allocates layers in its array getters. RPLE combines channels in the per-cell accessors.
         */
        private static LightLayers read(ExtendedBlockStorage storage, boolean hasSky) {
            if (!NATIVE || unavailable || storage.getClass() != ExtendedBlockStorage.class) return null;
            try {
                var block = storage.getBlocklightArray();
                var sky = hasSky ? storage.getSkylightArray() : null;
                if (!SectionIds.packed(block) || hasSky && !SectionIds.packed(sky)) return null;
                return new LightLayers(block.data, hasSky ? sky.data : null);
            } catch (RuntimeException | LinkageError incompatible) {
                unavailable = true;
                return null;
            }
        }

        private boolean defaults() {
            for (byte value : block) if (value != 0) return false;
            if (sky != null) for (byte value : sky) if (value != -1) return false;
            return true;
        }

        private void write(byte[] target, int offset) {
            for (int i = 0; i < CELLS / 2; i++) {
                int emitted = block[i] & 255;
                int daylight = sky == null ? 0 : sky[i];
                target[offset + 2 * i] = (byte) (daylight << 4 | emitted & 15);
                target[offset + 2 * i + 1] = (byte) (daylight & 240 | emitted >>> 4);
            }
        }
    }

    /**
     * Air sections need a snapshot only when lighting differs from the dimension defaults.
     */
    private static byte[] captureLight(ExtendedBlockStorage storage, boolean sky, byte[] target, int offset,
        Encoder encoder) {
        var layers = LightLayers.read(storage, sky);
        if (layers != null) {
            if (target == null) {
                if (layers.defaults()) return null;
                target = lightBuffer(encoder);
            }
            layers.write(target, offset);
            return target;
        }
        byte fallback = (byte) (sky ? 0xf0 : 0);
        for (int i = 0; i < CELLS; i++) {
            int x = i & 15, y = i >> 8, z = i >> 4 & 15;
            int daylight = sky ? storage.getExtSkylightValue(x, y, z) : 0;
            byte value = (byte) (daylight << 4 | storage.getExtBlocklightValue(x, y, z));
            if (target == null) {
                if (value == fallback) continue;
                target = lightBuffer(encoder);
                if (sky || encoder != null) Arrays.fill(target, 0, i, fallback);
            }
            target[offset + i] = value;
        }
        return target;
    }

    public boolean hasBlocks() {
        return lightOffset != 0;
    }

    public boolean sameContents(SectionData previous) {
        return previous == this
            || previous != null && Arrays.equals(states, previous.states) && Arrays.equals(data, previous.data);
    }

    public boolean sameBiomes(SectionData previous) {
        return previous == this || previous != null && hasBlocks()
            && previous.hasBlocks()
            && Arrays.equals(
                data,
                lightOffset + CELLS,
                data.length,
                previous.data,
                previous.lightOffset + CELLS,
                previous.data.length);
    }

    /**
     * Only the outer shell can influence faces and ambient occlusion in neighboring meshes.
     */
    public boolean sameBorder(SectionData previous) {
        if (previous == this) return true;
        if (previous == null || hasBlocks() != previous.hasBlocks()) return false;
        for (int y = 0; y < 16; y++) {
            for (int z = 0; z < 16; z++) {
                int row = y << 8 | z << 4;
                int step = y == 0 || y == 15 || z == 0 || z == 15 ? 1 : 15;
                for (int x = 0; x < 16; x += step) {
                    int i = row | x;
                    if (data[lightOffset + i] != previous.data[previous.lightOffset + i]) return false;
                    if (hasBlocks() && (idAt(i) != previous.idAt(i) || metadata(i) != previous.metadata(i)))
                        return false;
                }
            }
        }
        return true;
    }

    private int idAt(int cell) {
        return states == null ? readId(data, cell) : (int) states[data[cell] & 255];
    }

    private static int readId(byte[] data, int cell) {
        int at = cell * 4;
        return data[at] << 24 | (data[at + 1] & 255) << 16 | (data[at + 2] & 255) << 8 | data[at + 3] & 255;
    }

    private static int unsignedShort(byte[] data, int at) {
        return (data[at] & 255) << 8 | data[at + 1] & 255;
    }

    public int blockId(int index) {
        return hasBlocks() ? idAt(index) : 0;
    }

    public Block block(int index) {
        return blockById(blockId(index));
    }

    public void resolveBlocks(Block[] target) {
        resolveBlocks(target, null);
    }

    public void resolveBlocks(Block[] target, short[] rows) {
        if (target.length < CELLS) throw new IllegalArgumentException("Expected a complete section");
        if (rows != null && rows.length < CELLS / 16) throw new IllegalArgumentException("Expected 256 section rows");
        if (!hasBlocks()) {
            Arrays.fill(target, 0, CELLS, Blocks.air);
            if (rows != null) Arrays.fill(rows, 0, CELLS / 16, (short) 0);
            return;
        }
        int lastId = 0;
        Block last = Blocks.air;
        for (int row = 0; row < CELLS / 16; row++) {
            int occupied = 0;
            for (int x = 0; x < 16; x++) {
                int cell = row << 4 | x;
                int id = idAt(cell);
                if (id != lastId) {
                    lastId = id;
                    last = blockById(id);
                }
                target[cell] = last;
                if (id != 0) occupied |= 1 << x;
            }
            if (rows != null) rows[row] = (short) occupied;
        }
    }

    private static Block blockById(int id) {
        if (id == 0) return Blocks.air;
        var block = Block.getBlockById(id);
        return block != null ? block : Blocks.air;
    }

    public int metadata(int index) {
        if (states != null) return (int) (states[data[index] & 255] >>> 32);
        return hasBlocks() ? unsignedShort(data, META + 2 * index) : 0;
    }

    public int brightness(int index, int minimum) {
        int value = data[lightOffset + index] & 255;
        return ((value >> 4) << 20) | (Math.max(minimum, value & 15) << 4);
    }

    public BiomeGenBase biome(int index) {
        if (!hasBlocks()) return BiomeGenBase.plains;
        int id = unsignedShort(data, lightOffset + CELLS + 2 * index);
        // The 1.7.10 getBiome bounds check accepts id == biomeList.length.
        var biomes = BiomeGenBase.getBiomeGenArray();
        var biome = id < biomes.length ? biomes[id] : null;
        return biome != null ? biome : BiomeGenBase.plains;
    }

    private static Encoder encoder() {
        var encoder = ENCODERS.get();
        if (encoder == null) {
            encoder = new Encoder();
            ENCODERS.set(encoder);
        }
        return encoder;
    }

    public byte[] compress() {
        var encoder = encoder();
        var compressor = encoder.compressor;
        try {
            compressor.setInput(states == null ? data : expand(encoder));
            compressor.finish();
            byte[] output = encoder.output;
            int length = 0;
            while (!compressor.finished()) {
                int count = compressor.deflate(output, length, output.length - length);
                if (count == 0) throw new IllegalStateException("Section exceeds packet size");
                length += count;
            }
            return Arrays.copyOf(output, length);
        } finally {
            // Reset the stream and discard its input. Packets never share a compression dictionary.
            compressor.reset();
        }
    }

    private byte[] expand(Encoder encoder) {
        var buffer = encoder.capturing ? ByteBuffer.allocate(LENGTH) : encoder.input;
        for (int i = 0; i < CELLS; i++) {
            long state = states[data[i] & 255];
            buffer.putInt(i * 4, (int) state);
            buffer.putShort(META + i * 2, (short) (state >>> 32));
        }
        System.arraycopy(data, lightOffset, buffer.array(), LIGHT, LENGTH - LIGHT);
        return buffer.array();
    }

    public static void releaseEncoder() {
        var encoder = ENCODERS.get();
        if (encoder == null) return;
        ENCODERS.remove();
        encoder.compressor.end();
    }

    public static void releaseDecoder() {
        var decoder = DECODERS.get();
        if (decoder == null) return;
        DECODERS.remove();
        decoder.inflater.end();
    }

    public static SectionData decompress(byte[] input) {
        if (input.length == 0 || input.length > MAX_COMPRESSED_BYTES) {
            throw new IllegalArgumentException("Invalid compressed section length");
        }
        var decoder = DECODERS.get();
        if (decoder == null) {
            decoder = new Decoder();
            DECODERS.set(decoder);
        }
        var inflater = decoder.inflater;
        try {
            inflater.setInput(input);
            var output = decoder.output;
            if (output == null) output = decoder.output = new byte[LENGTH];
            int length = 0;
            while (length < LENGTH && !inflater.finished()) {
                int count = inflater.inflate(output, length, LENGTH - length);
                if (count == 0) break;
                length += count;
            }
            if ((length != LENGTH && length != CELLS) || !inflater.finished() || inflater.getRemaining() != 0) {
                throw new IllegalArgumentException("Invalid section length");
            }
            if (length == CELLS) return new SectionData(Arrays.copyOf(output, CELLS));
            return decoder.snapshot();
        } catch (DataFormatException ex) {
            throw new IllegalArgumentException("Invalid section payload", ex);
        } finally {
            inflater.reset();
        }
    }
}
