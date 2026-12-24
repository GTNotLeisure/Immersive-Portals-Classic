package dev.immersiveportals.classic.travel;

import java.util.UUID;

import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayerMP;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.IMessageHandler;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import dev.immersiveportals.classic.client.ClientPortals;
import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;
import dev.immersiveportals.classic.net.PortalNetwork;
import io.netty.buffer.ByteBuf;

public class TravelDeniedMessage implements IMessage {

    private int dimension;
    private UUID face;

    public TravelDeniedMessage() {}

    public static void send(Entity entity, PortalSnapshot portal) {
        if (!(entity instanceof EntityPlayerMP player) || player.isDead
            || player.worldObj == null
            || player.dimension != player.worldObj.provider.dimensionId
            || !portal.dimension()
                .equals(Integer.toString(player.dimension))
            || player.playerNetServerHandler == null
            || player.playerNetServerHandler.netManager == null
            || !player.playerNetServerHandler.netManager.isChannelOpen()) return;
        var packet = new TravelDeniedMessage();
        packet.dimension = player.dimension;
        packet.face = portal.id();
        PortalNetwork.send(packet, player);
    }

    @Override
    public void fromBytes(ByteBuf buf) {
        if (buf.readableBytes() != Integer.BYTES + 2 * Long.BYTES) {
            throw new IllegalArgumentException("Invalid portal rejection length");
        }
        dimension = buf.readInt();
        face = new UUID(buf.readLong(), buf.readLong());
    }

    @Override
    public void toBytes(ByteBuf buf) {
        buf.writeInt(dimension)
            .writeLong(face.getMostSignificantBits())
            .writeLong(face.getLeastSignificantBits());
    }

    public static class Handler implements IMessageHandler<TravelDeniedMessage, IMessage> {

        @Override
        public IMessage onMessage(TravelDeniedMessage packet, MessageContext context) {
            ClientPortals.enqueue(context, () -> PortalHandoff.deny(packet.dimension, packet.face));
            return null;
        }
    }
}
