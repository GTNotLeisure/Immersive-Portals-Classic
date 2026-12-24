package dev.immersiveportals.classic.net;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.IMessageHandler;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import dev.immersiveportals.classic.api.PortalAttachment;
import dev.immersiveportals.classic.api.PortalGroup;
import dev.immersiveportals.classic.client.ClientPortals;
import dev.immersiveportals.classic.core.portal.PortalSpecCodec;
import io.netty.buffer.ByteBuf;

public class GroupMessage implements IMessage {

    // A union stores four doubles per rectangle, followed by the fixed portal fields and dimension ID.
    private static final int MAX_GROUP_BYTES = 4 * Double.BYTES * PortalSpecCodec.MAX_SHAPE_ELEMENTS + 1024;

    private UUID id;
    private PortalGroup group;

    public GroupMessage() {}

    public GroupMessage(PortalGroup group) {
        this.group = group;
        this.id = group.id();
    }

    public GroupMessage(UUID removed) {
        this.id = removed;
    }

    @Override
    public void fromBytes(ByteBuf in) {
        if (!in.readBoolean()) {
            if (in.readableBytes() != 2 * Long.BYTES) throw new IllegalArgumentException("Invalid removal length");
            group = null;
            id = new UUID(in.readLong(), in.readLong());
            return;
        }
        int dimension = in.readInt();
        int options = in.readUnsignedByte();
        if (options > 3) throw new IllegalArgumentException("Invalid group options");
        boolean twoWay = (options & 1) != 0, twoSided = in.readBoolean();
        PortalAttachment attachment = null;
        if ((options & 2) != 0) {
            int length = in.readUnsignedByte();
            if (length < 1 || length > PortalAttachment.MAX_NAME || in.readableBytes() < length + 12) {
                throw new IllegalArgumentException("Invalid provider length");
            }
            String name = in.toString(in.readerIndex(), length, StandardCharsets.US_ASCII);
            in.skipBytes(length);
            attachment = new PortalAttachment(name, in.readInt(), in.readInt());
        }
        int size = in.readInt();
        if (size < 1 || size > MAX_GROUP_BYTES || size != in.readableBytes()) {
            throw new IllegalArgumentException("Invalid group length");
        }
        byte[] bytes = new byte[size];
        in.readBytes(bytes);
        group = new PortalGroup(dimension, PortalSpecCodec.decode(bytes), twoWay, twoSided, attachment);
        id = group.id();
    }

    @Override
    public void toBytes(ByteBuf out) {
        out.writeBoolean(group != null);
        if (group == null) {
            out.writeLong(id.getMostSignificantBits())
                .writeLong(id.getLeastSignificantBits());
            return;
        }
        out.writeInt(group.dimension())
            .writeByte((group.twoWay() ? 1 : 0) | (group.attached() ? 2 : 0))
            .writeBoolean(group.twoSided());
        if (group.attached()) {
            var attachment = group.attachment();
            byte[] name = attachment.provider()
                .getBytes(StandardCharsets.US_ASCII);
            out.writeByte(name.length)
                .writeBytes(name)
                .writeInt(attachment.sourceId())
                .writeInt(attachment.targetId());
        }
        byte[] bytes = PortalSpecCodec.encode(group.primary());
        out.writeInt(bytes.length)
            .writeBytes(bytes);
    }

    public static class Handler implements IMessageHandler<GroupMessage, IMessage> {

        @Override
        public IMessage onMessage(GroupMessage message, MessageContext context) {
            ClientPortals.enqueue(context, () -> ClientPortals.update(message.id, message.group));
            return null;
        }
    }
}
