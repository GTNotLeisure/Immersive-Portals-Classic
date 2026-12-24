package dev.immersiveportals.classic.net;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.IMessageHandler;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import dev.immersiveportals.classic.client.ClientPortals;
import dev.immersiveportals.classic.client.render.PortalBlastEffects;
import dev.immersiveportals.classic.core.math.Vec3D;
import io.netty.buffer.ByteBuf;

public class BlastMessage implements IMessage {

    private int viewer;
    private int dimension;
    private Vec3D center;
    private boolean huge;
    private boolean sound;

    public BlastMessage() {}

    public BlastMessage(int viewer, int dimension, Vec3D center, boolean huge, boolean sound) {
        this.viewer = viewer;
        this.dimension = dimension;
        this.center = center;
        this.huge = huge;
        this.sound = sound;
    }

    @Override
    public void fromBytes(ByteBuf in) {
        viewer = in.readInt();
        dimension = in.readInt();
        center = new Vec3D(in.readDouble(), in.readDouble(), in.readDouble());
        int flags = in.readUnsignedByte();
        if (!center.isFinite() || flags > 3 || in.isReadable())
            throw new IllegalArgumentException("Invalid portal blast");
        huge = (flags & 1) != 0;
        sound = (flags & 2) != 0;
    }

    @Override
    public void toBytes(ByteBuf out) {
        out.writeInt(viewer)
            .writeInt(dimension);
        out.writeDouble(center.x())
            .writeDouble(center.y())
            .writeDouble(center.z());
        out.writeByte((huge ? 1 : 0) | (sound ? 2 : 0));
    }

    public static class Handler implements IMessageHandler<BlastMessage, IMessage> {

        @Override
        public IMessage onMessage(BlastMessage packet, MessageContext context) {
            ClientPortals.enqueue(
                context,
                () -> PortalBlastEffects
                    .receive(packet.viewer, packet.dimension, packet.center, packet.huge, packet.sound));
            return null;
        }
    }
}
