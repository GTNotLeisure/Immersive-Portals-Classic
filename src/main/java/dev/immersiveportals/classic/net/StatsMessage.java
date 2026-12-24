package dev.immersiveportals.classic.net;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.IMessageHandler;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import dev.immersiveportals.classic.api.PortalStats;
import dev.immersiveportals.classic.client.ClientPortals;
import io.netty.buffer.ByteBuf;

public class StatsMessage implements IMessage {

    private PortalStats stats;

    public StatsMessage() {}

    public StatsMessage(PortalStats stats) {
        this.stats = stats;
    }

    @Override
    public void fromBytes(ByteBuf in) {
        if (in.readableBytes() != 32 && in.readableBytes() != 44 && in.readableBytes() != 52)
            throw new IllegalArgumentException("Invalid portal statistics");
        long crossings = in.readLong(), denied = in.readLong();
        int watched = in.readInt(), viewers = in.readInt();
        long bytes = in.readLong();
        int waiting = in.isReadable() ? in.readInt() : 0;
        int searches = in.isReadable() ? in.readInt() : 0;
        int flights = in.isReadable() ? in.readInt() : 0;
        int reading = in.isReadable() ? in.readInt() : 0;
        int retiring = in.isReadable() ? in.readInt() : 0;
        stats = new PortalStats(
            crossings,
            denied,
            watched,
            viewers,
            bytes,
            waiting,
            searches,
            flights,
            reading,
            retiring);
    }

    @Override
    public void toBytes(ByteBuf out) {
        out.writeLong(stats.crossings())
            .writeLong(stats.denied())
            .writeInt(stats.watchedChunks())
            .writeInt(stats.viewers())
            .writeLong(stats.bytesSent());
        boolean queued = stats.pendingLoads() != 0 || stats.retiringChunks() != 0;
        if (queued || stats.waitingDoors() != 0 || stats.exitSearches() != 0 || stats.projectiles() != 0)
            out.writeInt(stats.waitingDoors())
                .writeInt(stats.exitSearches())
                .writeInt(stats.projectiles());
        if (queued) out.writeInt(stats.pendingLoads())
            .writeInt(stats.retiringChunks());
    }

    public static class Handler implements IMessageHandler<StatsMessage, IMessage> {

        @Override
        public IMessage onMessage(StatsMessage message, MessageContext context) {
            ClientPortals.enqueue(context, () -> ClientPortals.updateStats(message.stats));
            return null;
        }
    }
}
