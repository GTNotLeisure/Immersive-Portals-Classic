package dev.immersiveportals.classic.net;

import java.util.Arrays;
import java.util.List;

import net.minecraft.world.chunk.Chunk;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.IMessageHandler;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import dev.immersiveportals.classic.client.ClientPortals;
import io.netty.buffer.ByteBuf;

public class TerrainMessage implements IMessage {

    private static final int FORGET = -1;
    private static final int COLUMN_START = 0x40;
    private static final int MAX_COLUMNS = 2048;
    private static final int COLUMN_BYTES = 3 * Integer.BYTES;
    private ColumnPos[] additional;
    private ColumnPos column;
    private int section;
    private int pending;
    private byte[] payload;
    private byte[] tiles = TileDescriptions.EMPTY;

    public TerrainMessage() {}

    public TerrainMessage(ColumnPos column, int section, SectionData data) {
        this(column, section, data, TileDescriptions.EMPTY);
    }

    public TerrainMessage(ColumnPos column, int section, SectionData data, byte[] tiles) {
        if (section < FORGET || section > 15 || section == FORGET && data != null) {
            throw new IllegalArgumentException("Invalid terrain section");
        }
        this.tiles = data == null ? TileDescriptions.EMPTY : tiles;
        this.column = column;
        this.section = section;
        payload = data == null ? TileDescriptions.EMPTY : data.compress();
    }

    public static TerrainMessage capture(ColumnPos column, Chunk chunk, int section) {
        if (section < 0 || section > 15) throw new IllegalArgumentException("Invalid terrain section");
        var data = SectionData.captureCompressed(chunk, section);
        var message = new TerrainMessage();
        message.column = column;
        message.section = section;
        message.payload = data == null ? TileDescriptions.EMPTY : data.payload();
        if (data != null && data.hasBlocks()) message.tiles = TileDescriptions.capture(chunk, section);
        return message;
    }

    public static TerrainMessage forget(ColumnPos column) {
        return new TerrainMessage(column, FORGET, null);
    }

    /**
     * The cached packet is shared by observers. Only the first delivery to one observer carries its pending heights.
     */
    public TerrainMessage startColumn(int mask) {
        if (mask == 0) return this;
        if (section < 0 || (mask & ~0xffff) != 0 || (mask & 1 << section) != 0)
            throw new IllegalArgumentException("Invalid pending terrain mask");
        var first = new TerrainMessage();
        first.column = column;
        first.section = section;
        first.payload = payload;
        first.tiles = tiles;
        first.pending = mask;
        return first;
    }

    /**
     * One ordered client task removes an entire departing view. A single removal keeps its original encoding.
     */
    public static TerrainMessage forgetColumns(List<ColumnPos> columns) {
        if (columns.isEmpty() || columns.size() > MAX_COLUMNS)
            throw new IllegalArgumentException("Invalid column count");
        var message = forget(columns.get(0));
        if (columns.size() > 1) message.additional = columns.subList(1, columns.size())
            .toArray(ColumnPos[]::new);
        return message;
    }

    /**
     * Identical snapshots may result from population, light updates or repeated tile notifications.
     */
    public boolean sameContents(TerrainMessage previous) {
        return this == previous || previous != null && section == previous.section
            && pending == previous.pending
            && column.equals(previous.column)
            && Arrays.equals(additional, previous.additional)
            && Arrays.equals(payload, previous.payload)
            && Arrays.equals(tiles, previous.tiles);
    }

    public boolean hasData() {
        return payload.length != 0;
    }

    public int size() {
        return 16 + payload.length
            + tiles.length
            + (pending == 0 ? 0 : Short.BYTES)
            + (additional == null ? 0 : additional.length * COLUMN_BYTES);
    }

    @Override
    public void toBytes(ByteBuf out) {
        column.write(out);
        out.writeByte(pending == 0 ? section : section | COLUMN_START);
        if (pending != 0) out.writeShort(pending);
        out.writeShort(payload.length)
            .writeBytes(payload)
            .writeBytes(tiles);
        if (additional != null) for (var pos : additional) pos.write(out);
    }

    @Override
    public void fromBytes(ByteBuf in) {
        if (in.readableBytes() < COLUMN_BYTES + 1 + Short.BYTES)
            throw new IllegalArgumentException("Incomplete terrain header");
        additional = null;
        tiles = TileDescriptions.EMPTY;
        column = ColumnPos.read(in);
        section = in.readByte();
        pending = 0;
        if (section >= COLUMN_START && section < COLUMN_START + 16) {
            if (in.readableBytes() < 2 * Short.BYTES) throw new IllegalArgumentException("Incomplete terrain mask");
            section &= 15;
            pending = in.readUnsignedShort();
            if (pending == 0 || (pending & 1 << section) != 0)
                throw new IllegalArgumentException("Invalid pending terrain mask");
        }
        int len = in.readUnsignedShort();
        if (section == FORGET) {
            int remaining = in.readableBytes();
            if (len != 0 || remaining % COLUMN_BYTES != 0 || remaining >= MAX_COLUMNS * COLUMN_BYTES)
                throw new IllegalArgumentException("Invalid column removal");
            payload = TileDescriptions.EMPTY;
            if (remaining > 0) {
                additional = new ColumnPos[remaining / COLUMN_BYTES];
                for (int i = 0; i < additional.length; i++) additional[i] = ColumnPos.read(in);
            }
            return;
        }
        if (section < 0 || section > 15
            || len > SectionData.MAX_COMPRESSED_BYTES
            || len > in.readableBytes()
            || in.readableBytes() - len > TileDescriptions.MAX_BYTES
            || len == 0 && in.readableBytes() != 0) {
            throw new IllegalArgumentException("Invalid terrain update");
        }
        payload = len == 0 ? TileDescriptions.EMPTY : new byte[len];
        if (len > 0) in.readBytes(payload);
        if (in.isReadable()) {
            tiles = new byte[in.readableBytes()];
            in.readBytes(tiles);
        }
    }

    public static class Handler implements IMessageHandler<TerrainMessage, IMessage> {

        @Override
        public IMessage onMessage(TerrainMessage message, MessageContext context) {
            ClientPortals.enqueue(context, () -> {
                if (message.section == FORGET) {
                    var terrain = ClientPortals.terrain();
                    terrain.forget(message.column);
                    if (message.additional != null) for (var pos : message.additional) terrain.forget(pos);
                } else {
                    var data = message.payload.length == 0 ? null : SectionData.decompress(message.payload);
                    ClientPortals.terrain()
                        .update(message.column, message.section, data, message.tiles, message.pending);
                }
            });
            return null;
        }
    }
}
