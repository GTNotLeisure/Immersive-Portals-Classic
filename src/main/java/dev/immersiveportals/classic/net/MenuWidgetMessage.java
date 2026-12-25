package dev.immersiveportals.classic.net;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.IMessageHandler;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import cpw.mods.fml.relauncher.Side;
import dev.immersiveportals.classic.client.PortalTileView;
import dev.immersiveportals.classic.server.PortalTileMenus;
import io.netty.buffer.ByteBuf;

public abstract class MenuWidgetMessage implements IMessage {

    private static final int HEADER = 9;
    private static final int MAX_BYTES = 24 * 1024;
    private int window;
    private int session;
    private int widget;
    private byte[] payload;

    protected MenuWidgetMessage() {}

    protected MenuWidgetMessage(int window, int session, int widget, ByteBuf source) {
        if (window < 1 || window > 100 || !accepts(source))
            throw new IllegalArgumentException("Invalid portal widget update");
        this.window = window;
        this.session = session;
        this.widget = widget;
        payload = new byte[source.readableBytes()];
        source.getBytes(source.readerIndex(), payload);
    }

    public static boolean accepts(ByteBuf source) {
        return source != null && source.isReadable(2) && source.readableBytes() <= MAX_BYTES;
    }

    @Override
    public void fromBytes(ByteBuf in) {
        payload = null;
        if (in.readableBytes() < HEADER + 2 || in.readableBytes() > HEADER + MAX_BYTES) return;
        window = in.readUnsignedByte();
        if (window < 1 || window > 100) return;
        session = in.readInt();
        widget = in.readInt();
        payload = new byte[in.readableBytes()];
        in.readBytes(payload);
    }

    @Override
    public void toBytes(ByteBuf out) {
        out.writeByte(window)
            .writeInt(session)
            .writeInt(widget)
            .writeBytes(payload);
    }

    public static class ToServer extends MenuWidgetMessage {

        public ToServer() {}

        public ToServer(int window, int session, int widget, ByteBuf source) {
            super(window, session, widget, source);
        }

        public static class Handler implements IMessageHandler<ToServer, IMessage> {

            @Override
            public IMessage onMessage(ToServer request, MessageContext context) {
                MenuWidgetMessage message = request;
                if (context.side == Side.SERVER && message.payload != null) {
                    var handler = context.getServerHandler();
                    var player = handler == null ? null : handler.playerEntity;
                    if (player != null) {
                        PortalNetwork.enqueue(
                            player,
                            () -> PortalTileMenus
                                .widget(player, message.window, message.session, message.widget, message.payload));
                    }
                }
                return null;
            }
        }
    }

    public static class ToClient extends MenuWidgetMessage {

        public ToClient() {}

        public ToClient(int window, int session, int widget, ByteBuf source) {
            super(window, session, widget, source);
        }

        public static class Handler implements IMessageHandler<ToClient, IMessage> {

            @Override
            public IMessage onMessage(ToClient response, MessageContext context) {
                MenuWidgetMessage message = response;
                if (message.payload != null)
                    PortalTileView.widget(context, message.window, message.session, message.widget, message.payload);
                return null;
            }
        }
    }
}
