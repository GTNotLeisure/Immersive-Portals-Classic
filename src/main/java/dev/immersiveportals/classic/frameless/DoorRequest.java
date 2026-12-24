package dev.immersiveportals.classic.frameless;

import java.util.UUID;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.IMessageHandler;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import dev.immersiveportals.classic.net.PortalNetwork;
import io.netty.buffer.ByteBuf;

public class DoorRequest implements IMessage {

    public enum Action {
        OPEN,
        SELECT,
        APPLY,
        REMOVE,
        UNLINK,
        FIRE,
        CLEAR,
        RESIZE,
        CANCEL
    }

    public record Intent(Action action, int slot, long token, int destination, DoorSettings settings, UUID partner) {}

    private Intent intent;

    public DoorRequest() {}

    public DoorRequest(Action action, int slot) {
        this(action, slot, 0, 0, DoorSettings.ANCHOR, null);
    }

    public DoorRequest(Action action, int slot, long token, int destination, DoorSettings settings, UUID partner) {
        intent = new Intent(action, slot, token, destination, settings, partner);
    }

    @Override
    public void fromBytes(ByteBuf in) {
        if (in.readableBytes() < 2 || in.readableBytes() > 35) return;
        int code = in.readUnsignedByte(), slot = in.readUnsignedByte();
        if (code >= Action.values().length || slot > 8) return;
        var action = Action.values()[code];
        long token = 0;
        int destination = 0;
        DoorSettings settings = DoorSettings.ANCHOR;
        UUID partner = null;
        try {
            switch (action) {
                case APPLY, REMOVE, UNLINK -> {
                    token = in.readLong();
                    destination = in.readInt();
                    settings = DoorSettings.read(in);
                    partner = DoorPanel.uuid(in);
                }
                case RESIZE -> {
                    settings = DoorSettings.read(in);
                    if (in.isReadable()) destination = in.readInt();
                }
                case OPEN -> {
                    if (in.isReadable()) token = in.readLong();
                }
                case CANCEL -> token = in.readLong();
                default -> {}
            }
        } catch (IllegalArgumentException | IndexOutOfBoundsException malformed) {
            return;
        }
        if (!in.isReadable()) intent = new Intent(action, slot, token, destination, settings, partner);
    }

    @Override
    public void toBytes(ByteBuf out) {
        out.writeByte(intent.action.ordinal())
            .writeByte(intent.slot);
        switch (intent.action) {
            case APPLY, REMOVE, UNLINK -> {
                out.writeLong(intent.token)
                    .writeInt(intent.destination);
                intent.settings.write(out);
                DoorPanel.uuid(out, intent.partner);
            }
            case RESIZE -> {
                intent.settings.write(out);
                if (intent.destination > 0) out.writeInt(intent.destination);
            }
            case OPEN -> {
                if (intent.token != 0) out.writeLong(intent.token);
            }
            case CANCEL -> out.writeLong(intent.token);
            default -> {}
        }
    }

    public static class Handler implements IMessageHandler<DoorRequest, IMessage> {

        @Override
        public IMessage onMessage(DoorRequest packet, MessageContext context) {
            var player = context.getServerHandler().playerEntity;
            if (packet.intent != null) PortalNetwork.enqueue(player, () -> DoorServer.handle(player, packet.intent));
            return null;
        }
    }
}
