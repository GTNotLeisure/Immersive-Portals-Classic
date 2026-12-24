package dev.immersiveportals.classic.net;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTSizeTracker;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.play.server.S35PacketUpdateTileEntity;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityCommandBlock;
import net.minecraft.tileentity.TileEntitySign;
import net.minecraft.world.chunk.Chunk;

import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalTileVisuals;
import dev.immersiveportals.classic.mixins.early.AccessorPortalTileDescription;
import io.netty.buffer.ByteBufOutputStream;
import io.netty.buffer.Unpooled;

public class TileDescriptions {

    public static final byte[] EMPTY = new byte[0];
    public static final int MAX_BYTES = 256 * 1024;
    private static final int MAX_TAG = 32 * 1024;
    private static final int TAG = 1 << 12;
    private static final int SIGN = 1 << 13;
    private static final int VISUAL = 1 << 14;
    private static final Set<Class<?>> WARNED = new HashSet<>();

    public record Entry(int index, int action, NBTTagCompound tag, String provider) {

        public Entry(int index, int action, NBTTagCompound tag) {
            this(index, action, tag, null);
        }
    }

    private TileDescriptions() {}

    public static byte[] capture(Chunk chunk, int section) {
        if (chunk.chunkTileEntityMap.isEmpty()) return EMPTY;
        List<TileEntity> tiles = new ArrayList<>();
        for (var tile : chunk.chunkTileEntityMap.values()) {
            if (tile.yCoord >> 4 == section && tile.xCoord >> 4 == chunk.xPosition
                && tile.zCoord >> 4 == chunk.zPosition
                && !tile.isInvalid()
                && tile.getWorldObj() == chunk.worldObj
                && !(tile instanceof TileEntityCommandBlock)) {
                tiles.add(tile);
            }
        }
        if (tiles.isEmpty()) return EMPTY;
        var raw = Unpooled.buffer(256, MAX_BYTES);
        try {
            var out = new ByteBufOutputStream(raw);
            for (var tile : tiles) {
                if (raw.readableBytes() > MAX_BYTES - 4) break;
                int start = raw.writerIndex();
                int index = ((tile.yCoord & 15) << 8) | ((tile.zCoord & 15) << 4) | (tile.xCoord & 15);
                try {
                    var visual = PortalTileVisuals.describe(tile);
                    if (visual != null) {
                        out.writeShort(index | VISUAL);
                        out.writeUTF(visual.provider());
                        CompressedStreamTools.write(visual.data(), out);
                    } else if (tile instanceof TileEntitySign sign) {
                        out.writeShort(index | SIGN);
                        for (int line = 0; line < 4; line++) out.writeUTF(sign.signText[line]);
                    } else if (tile.getDescriptionPacket() instanceof S35PacketUpdateTileEntity packet
                        && packet instanceof AccessorPortalTileDescription state
                        && state.ipclassic$description() != null) {
                            out.writeShort(index | TAG);
                            out.writeByte(state.ipclassic$action());
                            CompressedStreamTools.write(state.ipclassic$description(), out);
                        } else out.writeShort(index);
                    if (raw.writerIndex() - start <= MAX_TAG && raw.writableBytes() >= 2) continue;
                } catch (RuntimeException | LinkageError | IOException failure) {
                    if (WARNED.add(tile.getClass())) ImmersivePortals.LOG.warn(
                        "Cannot capture portal tile description for {}",
                        tile.getClass()
                            .getName(),
                        failure);
                }
                raw.writerIndex(start);
                raw.writeShort(index);
            }
            raw.writeShort(0xffff);
            var compressed = new ByteArrayOutputStream();
            var codec = new Deflater(Deflater.BEST_SPEED);
            try (var stream = new DeflaterOutputStream(compressed, codec)) {
                raw.readBytes(stream, raw.readableBytes());
            } finally {
                codec.end();
            }
            return compressed.size() > MAX_BYTES ? EMPTY : compressed.toByteArray();
        } catch (IOException failure) {
            ImmersivePortals.LOG.warn("Cannot encode portal tile descriptions", failure);
            return EMPTY;
        } finally {
            raw.release();
        }
    }

    public static List<Entry> decode(byte[] bytes) {
        if (bytes.length == 0) return List.of();
        if (bytes.length > MAX_BYTES) throw new IllegalArgumentException("Oversized portal tile data");
        try (var inflated = new InflaterInputStream(new ByteArrayInputStream(bytes))) {
            var expanded = inflated.readNBytes(MAX_BYTES + 1);
            if (expanded.length > MAX_BYTES) throw new IOException("Oversized tile section");
            var input = new DataInputStream(new ByteArrayInputStream(expanded));
            var tracker = new NBTSizeTracker(MAX_BYTES * 8L);
            var result = new ArrayList<Entry>();
            for (int key = input.readUnsignedShort(); key != 0xffff; key = input.readUnsignedShort()) {
                int kind = key & ~4095;
                if (kind != 0 && kind != TAG && kind != SIGN && kind != VISUAL || result.size() >= 4096)
                    throw new IOException("Invalid tile section");
                int index = key & 4095;
                int action = -1;
                NBTTagCompound tag = null;
                String provider = null;
                if (kind == VISUAL) {
                    provider = input.readUTF();
                    if (provider.length() > 96) throw new IOException("Invalid tile visual ID");
                    tag = CompressedStreamTools.func_152456_a(input, tracker);
                    action = -2;
                } else if (kind == SIGN) {
                    tag = new NBTTagCompound();
                    for (int line = 0; line < 4; line++) tag.setString("Text" + (line + 1), input.readUTF());
                } else if (kind == TAG) {
                    action = input.readUnsignedByte();
                    tag = CompressedStreamTools.func_152456_a(input, tracker);
                }
                result.add(new Entry(index, action, tag, provider));
            }
            if (input.available() != 0) throw new IOException("Trailing tile data");
            return result;
        } catch (IOException failure) {
            throw new IllegalArgumentException("Invalid portal tile data", failure);
        }
    }
}
