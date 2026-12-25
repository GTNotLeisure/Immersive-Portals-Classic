package dev.immersiveportals.classic.rpc;

import net.minecraft.entity.player.EntityPlayerMP;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.IMessageHandler;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import cpw.mods.fml.relauncher.Side;
import dev.immersiveportals.classic.api.remote.RemoteSide;
import dev.immersiveportals.classic.client.ClientPortals;
import dev.immersiveportals.classic.net.PortalNetwork;
import io.netty.buffer.ByteBuf;

public abstract class RpcMessage implements IMessage {

    private byte[] payload;

    private RpcMessage() {}

    private RpcMessage(String target, Object[] args) {
        payload = RpcCodec.encode(target, args);
    }

    @Override
    public void toBytes(ByteBuf out) {
        out.writeShort(payload.length)
            .writeBytes(payload);
    }

    @Override
    public void fromBytes(ByteBuf in) {
        payload = null;
        if (in.readableBytes() < 2) return;
        int length = in.readUnsignedShort();
        if (length < 4 || length > RpcCodec.MAX_PACKET || length > in.readableBytes()) return;
        payload = new byte[length];
        in.readBytes(payload);
    }

    protected boolean valid() {
        return payload != null;
    }

    protected void dispatch(RemoteSide side, EntityPlayerMP player) {
        RpcEntries.dispatch(payload, side, player);
    }

    public static class ToClient extends RpcMessage {

        public ToClient() {}

        public ToClient(String target, Object[] args) {
            super(target, args);
        }

        public static class Handler implements IMessageHandler<ToClient, IMessage> {

            @Override
            public IMessage onMessage(ToClient message, MessageContext context) {
                if (context.side == Side.CLIENT && message.valid()) {
                    ClientPortals.enqueue(context, () -> message.dispatch(RemoteSide.CLIENT, null));
                }
                return null;
            }
        }
    }

    public static class ToServer extends RpcMessage {

        public ToServer() {}

        public ToServer(String target, Object[] args) {
            super(target, args);
        }

        public static class Handler implements IMessageHandler<ToServer, IMessage> {

            @Override
            public IMessage onMessage(ToServer message, MessageContext context) {
                if (context.side == Side.SERVER && message.valid()) {
                    var handler = context.getServerHandler();
                    var sender = handler == null ? null : handler.playerEntity;
                    if (sender != null)
                        PortalNetwork.enqueue(sender, () -> message.dispatch(RemoteSide.SERVER, sender));
                }
                return null;
            }
        }
    }
}
