package dev.immersiveportals.classic.frameless;

import java.util.Locale;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.IMessageHandler;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import dev.immersiveportals.classic.client.ClientPortals;
import dev.immersiveportals.classic.client.DoorControls;
import io.netty.buffer.ByteBuf;

public class DoorReply implements IMessage {

    public enum Status {

        PANEL,
        OK,
        SELECTED,
        RELEASED,
        BLOCKED,
        OVERLAP,
        DENIED,
        MISSING,
        CHANGED,
        WORLD,
        BUSY,
        UNLOADED,
        PAIRED,
        WAITING,
        REMOVED,
        UNLINKED,
        FIRED,
        MISSED;

        public String key() {
            return "door." + name().toLowerCase(Locale.ROOT);
        }
    }

    private Status status;
    private long token;
    private DoorPanel panel;

    public DoorReply() {}

    public DoorReply(Status status, long token) {
        this.status = status;
        this.token = token;
    }

    public DoorReply(DoorPanel panel, long request) {
        this(Status.PANEL, request);
        this.panel = panel;
    }

    @Override
    public void fromBytes(ByteBuf in) {
        int code = in.readUnsignedByte();
        if (code >= Status.values().length) throw new IllegalArgumentException("Unknown door result");
        status = Status.values()[code];
        if (status == Status.PANEL) {
            panel = DoorPanel.read(in);
            token = in.isReadable() ? in.readLong() : 0;
        } else token = in.readLong();
        if (in.isReadable()) throw new IllegalArgumentException("Trailing door result data");
    }

    @Override
    public void toBytes(ByteBuf out) {
        out.writeByte(status.ordinal());
        if (status == Status.PANEL) {
            panel.write(out);
            if (token != 0) out.writeLong(token);
        } else out.writeLong(token);
    }

    public static class Handler implements IMessageHandler<DoorReply, IMessage> {

        @Override
        public IMessage onMessage(DoorReply packet, MessageContext context) {
            ClientPortals.enqueue(context, () -> DoorControls.receive(packet.status, packet.token, packet.panel));
            return null;
        }
    }
}
