package dev.immersiveportals.classic.net;

import java.io.IOException;

import net.minecraft.inventory.Container;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTSizeTracker;
import net.minecraft.network.PacketBuffer;
import net.minecraft.network.play.server.S35PacketUpdateTileEntity;
import net.minecraft.tileentity.TileEntity;

import cpw.mods.fml.common.network.ByteBufUtils;
import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.IMessageHandler;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.client.PortalTileView;
import dev.immersiveportals.classic.compat.FmlMenu;
import dev.immersiveportals.classic.mixins.early.AccessorPortalTileDescription;
import dev.immersiveportals.classic.net.TileDescriptions.Entry;
import dev.immersiveportals.classic.portal.MenuTile;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufInputStream;
import io.netty.buffer.ByteBufOutputStream;
import io.netty.buffer.Unpooled;

public class ModMenuMessage implements IMessage {

    private static final int MAX_DESCRIPTION = 24 * 1024;
    private static final int MAX_STATE = 64;
    private static final int REPLACES_WINDOW = 0x80;
    private static final int SEPARATE_CONTROLLER = 0x80;
    private String modId;
    private int gui;
    private MenuTile address;
    private MenuTile selection;
    private int window;
    private int slots;
    private int session;
    private int previousWindow;
    private int previousSession;
    private byte[] state;
    private byte[] description;
    private Entry display;

    public ModMenuMessage() {}

    public ModMenuMessage(String modId, int gui, MenuTile address, Container menu, int session, byte[] state,
        TileEntity tile) {
        this(modId, gui, address, menu, session, state, tile, 0, 0);
    }

    public ModMenuMessage(String modId, int gui, MenuTile address, Container menu, int session, byte[] state,
        TileEntity tile, int previousWindow, int previousSession) {
        this(modId, gui, address, menu, session, state, tile, previousWindow, previousSession, address);
    }

    public ModMenuMessage(String modId, int gui, MenuTile address, Container menu, int session, byte[] state,
        TileEntity tile, int previousWindow, int previousSession, MenuTile selection) {
        if (state.length > MAX_STATE || modId.isEmpty()
            || selection == null
            || selection.dimension() != address.dimension()
            || modId.length() > 128
            || previousWindow < 0
            || previousWindow > 100
            || previousWindow != 0 && (previousWindow == menu.windowId || previousSession == session)
            || menu.inventorySlots.size() > Short.MAX_VALUE) throw new IllegalArgumentException("Invalid FML menu");
        this.modId = modId;
        this.gui = gui;
        this.address = address;
        this.selection = selection;
        window = menu.windowId;
        slots = menu.inventorySlots.size();
        this.session = session;
        this.previousWindow = previousWindow;
        this.previousSession = previousSession;
        this.state = state;
        description = describe(tile);
    }

    private static byte[] describe(TileEntity tile) {
        if (tile == null) return TileDescriptions.EMPTY;
        var raw = Unpooled.buffer(256, MAX_DESCRIPTION);
        try {
            if (!(FmlMenu.description(tile) instanceof S35PacketUpdateTileEntity packet)
                || !(packet instanceof AccessorPortalTileDescription sync)
                || sync.ipclassic$description() == null) return TileDescriptions.EMPTY;
            raw.writeByte(sync.ipclassic$action());
            CompressedStreamTools.write(sync.ipclassic$description(), new ByteBufOutputStream(raw));
            var result = new byte[raw.readableBytes()];
            raw.readBytes(result);
            return result;
        } catch (IOException | RuntimeException | LinkageError failure) {
            ImmersivePortals.LOG.warn(
                "Unable to capture an FML GUI description for {}",
                tile.getClass()
                    .getName(),
                failure);
            return TileDescriptions.EMPTY;
        } finally {
            raw.release();
        }
    }

    @Override
    public void toBytes(ByteBuf out) {
        ByteBufUtils.writeUTF8String(out, modId);
        out.writeInt(gui);
        address.write(new PacketBuffer(out));
        boolean separate = !address.equals(selection);
        out.writeByte(separate ? window | SEPARATE_CONTROLLER : window);
        if (separate) selection.write(new PacketBuffer(out));
        out.writeShort(slots)
            .writeInt(session)
            .writeByte(previousWindow == 0 ? state.length : state.length | REPLACES_WINDOW);
        if (previousWindow != 0) out.writeByte(previousWindow)
            .writeInt(previousSession);
        out.writeBytes(state)
            .writeBytes(description);
    }

    @Override
    public void fromBytes(ByteBuf in) {
        if (in.readableBytes() < 32 || in.readableBytes() > MAX_DESCRIPTION + MAX_STATE + 420) return;
        try {
            modId = ByteBufUtils.readUTF8String(in);
            if (modId.isEmpty() || modId.length() > 128) return;
            gui = in.readInt();
            address = MenuTile.read(new PacketBuffer(in));
            window = in.readUnsignedByte();
            if ((window & SEPARATE_CONTROLLER) != 0) {
                window &= ~SEPARATE_CONTROLLER;
                selection = MenuTile.read(new PacketBuffer(in));
                if (selection.dimension() != address.dimension() || selection.equals(address)) return;
            } else selection = address;
            slots = in.readShort();
            session = in.readInt();
            int size = in.readUnsignedByte();
            if ((size & REPLACES_WINDOW) != 0) {
                previousWindow = in.readUnsignedByte();
                previousSession = in.readInt();
                if (previousWindow < 1 || previousWindow > 100
                    || previousWindow == window
                    || previousSession == session) return;
                size &= ~REPLACES_WINDOW;
            }
            if (window < 1 || window > 100
                || slots < 0
                || size > MAX_STATE
                || in.readableBytes() < size
                || in.readableBytes() - size > MAX_DESCRIPTION) return;
            var payload = new byte[size];
            in.readBytes(payload);
            if (in.isReadable()) {
                int action = in.readUnsignedByte();
                var tag = CompressedStreamTools
                    .func_152456_a(new ByteBufInputStream(in), new NBTSizeTracker(TileDescriptions.MAX_BYTES * 8L));
                if (in.isReadable()) return;
                display = new Entry(0, action, tag);
            }
            state = payload;
        } catch (IOException | RuntimeException invalid) {
            state = null;
        }
    }

    public static class Handler implements IMessageHandler<ModMenuMessage, IMessage> {

        @Override
        public IMessage onMessage(ModMenuMessage message, MessageContext context) {
            if (message.state != null) {
                PortalTileView.receiveMod(
                    context,
                    message.address,
                    message.window,
                    message.session,
                    message.state,
                    message.modId,
                    message.gui,
                    message.slots,
                    message.display,
                    message.previousWindow,
                    message.previousSession,
                    message.selection);
            }
            return null;
        }
    }
}
