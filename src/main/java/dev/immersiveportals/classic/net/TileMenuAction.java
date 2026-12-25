package dev.immersiveportals.classic.net;

import java.nio.charset.StandardCharsets;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.IMessageHandler;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import cpw.mods.fml.relauncher.Side;
import dev.immersiveportals.classic.server.PortalTileMenus;
import io.netty.buffer.ByteBuf;

public class TileMenuAction implements IMessage {

    public static final int PAYLOAD = 254;
    public static final int DECLINE = 255;
    public static final int MAX_PAYLOAD = 122;
    private static final int MAX_TEXT = 9;

    private int window;
    private int session;
    private int key;
    private int value;
    private String text = "";
    private byte[] payload;

    public TileMenuAction() {}

    public TileMenuAction(int window, int session, int key, int value) {
        this(window, session, key, value, "");
    }

    public TileMenuAction(int window, int session, ByteBuf data) {
        this(window, session, PAYLOAD, 0);
        if (!data.isReadable() || data.readableBytes() > MAX_PAYLOAD)
            throw new IllegalArgumentException("Invalid menu action length");
        payload = new byte[data.readableBytes()];
        data.getBytes(data.readerIndex(), payload);
    }

    public TileMenuAction(int window, int session, int key, int value, String text) {
        if (text.length() > MAX_TEXT || !StandardCharsets.US_ASCII.newEncoder()
            .canEncode(text)) throw new IllegalArgumentException("Invalid menu action text");
        this.window = window;
        this.session = session;
        this.key = key;
        this.value = value;
        this.text = text;
    }

    @Override
    public void fromBytes(ByteBuf in) {
        window = 0;
        payload = null;
        text = "";
        if (in.readableBytes() < 7 || in.readableBytes() > 7 + MAX_PAYLOAD) return;
        window = in.readUnsignedByte();
        session = in.readInt();
        key = in.readUnsignedByte();
        value = in.readUnsignedByte();
        if (key == PAYLOAD) {
            if (value != 0 || !in.isReadable()) {
                window = 0;
                return;
            }
            payload = new byte[in.readableBytes()];
            in.readBytes(payload);
            return;
        }
        int length = in.readableBytes();
        if (length > MAX_TEXT) {
            window = 0;
            return;
        }
        if (length > 0) {
            int start = in.readerIndex();
            for (int i = 0; i < length; i++) {
                if ((in.getByte(start + i) & 0x80) != 0) {
                    window = 0;
                    return;
                }
            }
            text = in.toString(StandardCharsets.US_ASCII);
            in.skipBytes(length);
        }
    }

    @Override
    public void toBytes(ByteBuf out) {
        out.writeByte(window)
            .writeInt(session)
            .writeByte(key)
            .writeByte(value);
        if (payload != null) out.writeBytes(payload);
        else if (!text.isEmpty()) out.writeBytes(text.getBytes(StandardCharsets.US_ASCII));
    }

    public static class Handler implements IMessageHandler<TileMenuAction, IMessage> {

        @Override
        public IMessage onMessage(TileMenuAction message, MessageContext context) {
            if (context.side == Side.SERVER && message.window > 0 && message.window <= 100) {
                var handler = context.getServerHandler();
                var player = handler == null ? null : handler.playerEntity;
                if (player != null) {
                    PortalNetwork.enqueue(
                        player,
                        () -> PortalTileMenus.configure(
                            player,
                            message.window,
                            message.session,
                            message.key,
                            message.value,
                            message.text,
                            message.payload));
                }
            }
            return null;
        }
    }
}
