package dev.immersiveportals.classic.compat;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.Packet;
import net.minecraft.network.play.server.S35PacketUpdateTileEntity;
import net.minecraft.tileentity.TileEntity;

import buildcraft.api.core.ISerializable;
import buildcraft.api.transport.IPipeTile;
import buildcraft.core.lib.block.TileBuildCraft;
import buildcraft.core.lib.network.ISyncedTile;
import dev.immersiveportals.classic.net.TileDescriptions.Entry;
import io.netty.buffer.Unpooled;

public class BuildCraftState {

    private static final String DATA = "ipclassic:buildcraft";
    private static final int ACTION = 247;
    private static final int MAX_BYTES = 24 * 1024 - 64;

    private BuildCraftState() {}

    protected static Packet capture(TileEntity tile) {
        var state = snapshot(tile);
        if (state == null) return tile.getDescriptionPacket();
        var tag = new NBTTagCompound();
        tag.setByteArray(DATA, state);
        return new S35PacketUpdateTileEntity(tile.xCoord, tile.yCoord, tile.zCoord, ACTION, tag);
    }

    protected static byte[] snapshot(TileEntity tile) {
        var data = Unpooled.buffer(256, MAX_BYTES);
        try {
            if (tile instanceof IPipeTile pipe && tile instanceof ISyncedTile synced) {
                int count = pipe.getPipe() instanceof ISerializable ? 4 : 3;
                data.writeByte(count);
                for (byte i = 0; i < count; i++) synced.getStateInstance(i)
                    .writeData(data);
            } else if (tile instanceof TileBuildCraft machine) {
                data.writeByte(0);
                machine.writeData(data);
            } else return null;
            var bytes = new byte[data.readableBytes()];
            data.readBytes(bytes);
            return bytes;
        } finally {
            data.release();
        }
    }

    protected static boolean apply(TileEntity tile, Entry description) {
        return description.action() == ACTION && description.tag()
            .hasKey(DATA, 7)
            && restore(
                tile,
                description.tag()
                    .getByteArray(DATA));
    }

    protected static boolean restore(TileEntity tile, byte[] payload) {
        if (payload.length < 1 || payload.length > MAX_BYTES) return false;
        var data = Unpooled.wrappedBuffer(payload);
        try {
            int count = data.readUnsignedByte();
            if (count == 0 && tile instanceof TileBuildCraft machine) machine.readData(data);
            else if ((count == 3 || count == 4) && tile instanceof IPipeTile && tile instanceof ISyncedTile synced) {
                /*
                 * The core state instantiates the pipe before its pluggables and filters are read.
                 */
                for (byte i = 0; i < count; i++) {
                    synced.getStateInstance(i)
                        .readData(data);
                    synced.afterStateUpdated(i);
                }
            } else return false;
            return !data.isReadable();
        } finally {
            data.release();
        }
    }
}
