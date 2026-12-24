package dev.immersiveportals.classic.net;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.IMessageHandler;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import dev.immersiveportals.classic.client.ClientPortals;
import dev.immersiveportals.classic.client.PortalUseFeedback;
import io.netty.buffer.ByteBuf;

public class UseReply implements IMessage {

    public enum Effect {
        SWING,
        AIR
    }

    private int request;
    private Effect effect;

    public UseReply() {}

    public UseReply(int request, Effect effect) {
        this.request = request;
        this.effect = effect;
    }

    @Override
    public void fromBytes(ByteBuf in) {
        effect = null;
        if (in.readableBytes() != 5) return;
        request = in.readInt();
        int code = in.readUnsignedByte();
        if (request != 0 && code < Effect.values().length) effect = Effect.values()[code];
    }

    @Override
    public void toBytes(ByteBuf out) {
        out.writeInt(request)
            .writeByte(effect.ordinal());
    }

    public static class Handler implements IMessageHandler<UseReply, IMessage> {

        @Override
        public IMessage onMessage(UseReply message, MessageContext context) {
            if (message.effect != null)
                ClientPortals.enqueue(context, () -> PortalUseFeedback.receive(message.request, message.effect));
            return null;
        }
    }
}
