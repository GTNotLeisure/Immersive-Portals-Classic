package dev.immersiveportals.classic.net;

import java.util.ArrayList;
import java.util.List;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.IMessageHandler;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import dev.immersiveportals.classic.client.ClientPortals;
import io.netty.buffer.ByteBuf;

public class TileEventMessage implements IMessage {

    public static final int LIMIT = 1024;
    private static final int BYTES = 24;
    private List<Change> changes = List.of();

    public record Change(ColumnPos column, int index, int blockId, int metadata, int event, int value) {

        public int x() {
            return column.x() * 16 + (index & 15);
        }

        public int y() {
            return index >>> 8;
        }

        public int z() {
            return column.z() * 16 + (index >> 4 & 15);
        }

        public boolean valid() {
            return column.x() >= -1875000 && column.x() < 1875000
                && column.z() >= -1875000
                && column.z() < 1875000
                && index >= 0
                && index <= 65535
                && blockId > 0
                && blockId <= 0xFFFFFF
                && metadata >= 0
                && metadata <= 65535
                && event >= -128
                && event <= 255
                && value >= -128
                && value <= 255;
        }

        private void write(ByteBuf out) {
            column.write(out);
            out.writeShort(index)
                .writeInt(blockId)
                .writeShort(metadata)
                .writeShort(event)
                .writeShort(value);
        }

        private static Change read(ByteBuf in) {
            var change = new Change(
                ColumnPos.read(in),
                in.readUnsignedShort(),
                in.readInt(),
                in.readUnsignedShort(),
                in.readShort(),
                in.readShort());
            if (!change.valid()) throw new IllegalArgumentException("Invalid portal tile event");
            return change;
        }
    }

    public TileEventMessage() {}

    public TileEventMessage(List<Change> updates) {
        if (updates.isEmpty() || updates.size() > LIMIT)
            throw new IllegalArgumentException("Invalid tile update count");
        changes = List.copyOf(updates);
    }

    @Override
    public void toBytes(ByteBuf out) {
        out.writeShort(changes.size());
        for (var change : changes) change.write(out);
    }

    @Override
    public void fromBytes(ByteBuf in) {
        int count = in.readUnsignedShort();
        if (count < 1 || count > LIMIT || in.readableBytes() != count * BYTES)
            throw new IllegalArgumentException("Invalid portal tile event batch");
        changes = new ArrayList<>(count);
        for (int i = 0; i < count; i++) changes.add(Change.read(in));
    }

    public static class Handler implements IMessageHandler<TileEventMessage, IMessage> {

        @Override
        public IMessage onMessage(TileEventMessage message, MessageContext context) {
            ClientPortals.enqueue(
                context,
                () -> ClientPortals.terrain()
                    .tileEvents(message.changes));
            return null;
        }
    }
}
