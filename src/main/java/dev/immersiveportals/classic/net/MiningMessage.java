package dev.immersiveportals.classic.net;

import java.util.UUID;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.IMessageHandler;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import dev.immersiveportals.classic.client.ClientPortals;
import dev.immersiveportals.classic.client.PortalTargeting;
import dev.immersiveportals.classic.net.UseMessage.Aim;
import io.netty.buffer.ByteBuf;

public class MiningMessage implements IMessage {

    private UUID face;
    private int x;
    private int y;
    private int z;
    private int stage;
    private Aim aim;

    public MiningMessage() {}

    public MiningMessage(UUID face, int x, int y, int z, int stage) {
        this.face = face;
        this.x = x;
        this.y = y;
        this.z = z;
        this.stage = stage;
    }

    public MiningMessage(UUID face, Aim aim, int stage) {
        this(face, aim.x(), aim.y(), aim.z(), stage);
        this.aim = aim;
    }

    @Override
    public void fromBytes(ByteBuf in) {
        face = new UUID(in.readLong(), in.readLong());
        x = in.readInt();
        y = in.readUnsignedByte();
        z = in.readInt();
        stage = in.readByte();
        aim = null;
        if (stage < -1 || stage > 9) throw new IllegalArgumentException("Invalid portal mining stage");
        if (!in.isReadable()) return;
        if (in.readableBytes() != 6) throw new IllegalArgumentException("Invalid portal mining target length");
        int slot = in.readUnsignedByte(), side = in.readUnsignedByte();
        if (slot >= 9 || side > 5) throw new IllegalArgumentException("Invalid portal mining target");
        aim = new Aim(slot, x, y, z, side, in.readInt());
    }

    @Override
    public void toBytes(ByteBuf out) {
        out.writeLong(face.getMostSignificantBits())
            .writeLong(face.getLeastSignificantBits());
        out.writeInt(x)
            .writeByte(y)
            .writeInt(z)
            .writeByte(stage);
        if (aim != null) out.writeByte(aim.slot())
            .writeByte(aim.side())
            .writeInt(aim.part());
    }

    public static class Handler implements IMessageHandler<MiningMessage, IMessage> {

        @Override
        public IMessage onMessage(MiningMessage message, MessageContext context) {
            ClientPortals.enqueue(context, () -> {
                if (message.aim == null)
                    PortalTargeting.damage(message.face, message.x, message.y, message.z, message.stage);
                else PortalTargeting.damage(message.face, message.aim, message.stage);
            });
            return null;
        }
    }
}
