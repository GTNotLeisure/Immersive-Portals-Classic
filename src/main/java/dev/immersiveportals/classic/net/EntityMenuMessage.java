package dev.immersiveportals.classic.net;

import java.util.List;
import java.util.UUID;

import net.minecraft.entity.Entity;

import cpw.mods.fml.common.network.ByteBufUtils;
import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.IMessageHandler;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import dev.immersiveportals.classic.client.PortalTileView;
import dev.immersiveportals.classic.net.SceneMessage.Actor;
import io.netty.buffer.ByteBuf;

public class EntityMenuMessage implements IMessage {

    public record Open(String mod, int gui, int x, int y, int z, int window, int slots, int session, int request,
        UUID owner, Actor actor) {}

    private Open open;
    private List<SceneAppearance> outgoing;
    private SceneAppearance incoming;

    public EntityMenuMessage() {}

    public EntityMenuMessage(Open open, Entity entity) {
        this.open = open;
        outgoing = new SceneAppearance.Sender().menu(entity);
    }

    @Override
    public void toBytes(ByteBuf out) {
        ByteBufUtils.writeUTF8String(out, open.mod());
        out.writeInt(open.gui())
            .writeInt(open.x())
            .writeInt(open.y())
            .writeInt(open.z())
            .writeByte(open.window())
            .writeShort(open.slots())
            .writeInt(open.session())
            .writeInt(open.request())
            .writeLong(
                open.owner()
                    .getMostSignificantBits())
            .writeLong(
                open.owner()
                    .getLeastSignificantBits())
            .writeInt(
                open.actor()
                    .dimension());
        open.actor()
            .write(out);
        SceneAppearance.write(out, outgoing);
    }

    @Override
    public void fromBytes(ByteBuf in) {
        open = null;
        if (in.readableBytes() > 10240) return;
        try {
            String mod = ByteBufUtils.readUTF8String(in);
            int gui = in.readInt(), x = in.readInt(), y = in.readInt(), z = in.readInt();
            int window = in.readUnsignedByte(), slots = in.readShort(), session = in.readInt(), request = in.readInt();
            if (mod.isEmpty() || mod.length() > 128
                || window < 1
                || window > 100
                || slots <= 0
                || session == 0
                || request == 0) return;
            var owner = new UUID(in.readLong(), in.readLong());
            var actor = Actor.read(in, in.readInt());
            if (actor.player() != null) return;
            incoming = SceneAppearance.read(in, List.of(actor))
                .get(actor.id());
            if (!in.isReadable()) open = new Open(mod, gui, x, y, z, window, slots, session, request, owner, actor);
        } catch (RuntimeException invalid) {
            open = null;
        }
    }

    public static class Handler implements IMessageHandler<EntityMenuMessage, IMessage> {

        @Override
        public IMessage onMessage(EntityMenuMessage message, MessageContext context) {
            if (message.open != null) PortalTileView.receiveEntity(context, message.open, message.incoming);
            return null;
        }
    }
}
