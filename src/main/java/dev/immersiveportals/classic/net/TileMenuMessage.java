package dev.immersiveportals.classic.net;

import net.minecraft.network.PacketBuffer;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.IMessageHandler;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import dev.immersiveportals.classic.client.PortalTileView;
import dev.immersiveportals.classic.portal.MenuTile;
import io.netty.buffer.ByteBuf;

public class TileMenuMessage implements IMessage {

    private static final int MAX_STATE = 64;
    private MenuTile address;
    private int window;
    private int session;
    private byte[] state;

    public TileMenuMessage() {}

    public TileMenuMessage(MenuTile address, int window, int session, byte[] state) {
        if (address == null && state.length == 0 || state.length > MAX_STATE)
            throw new IllegalArgumentException("Invalid menu data");
        this.address = address;
        this.window = window;
        this.session = session;
        this.state = state;
    }

    @Override
    public void fromBytes(ByteBuf in) {
        if (in.readableBytes() < 7 || in.readableBytes() > 6 + MenuTile.MAX_BYTES + MAX_STATE) return;
        window = in.readUnsignedByte();
        session = in.readInt();
        if (in.readBoolean()) {
            try {
                address = MenuTile.read(new PacketBuffer(in));
            } catch (RuntimeException invalid) {
                return;
            }
        }
        if (window < 1 || window > 100 || address == null && !in.isReadable() || in.readableBytes() > MAX_STATE) return;
        state = new byte[in.readableBytes()];
        in.readBytes(state);
    }

    @Override
    public void toBytes(ByteBuf out) {
        out.writeByte(window)
            .writeInt(session)
            .writeBoolean(address != null);
        if (address != null) address.write(new PacketBuffer(out));
        out.writeBytes(state);
    }

    public static class Handler implements IMessageHandler<TileMenuMessage, IMessage> {

        @Override
        public IMessage onMessage(TileMenuMessage message, MessageContext context) {
            if (message.state != null)
                PortalTileView.receive(context, message.address, message.window, message.session, message.state);
            return null;
        }
    }
}
