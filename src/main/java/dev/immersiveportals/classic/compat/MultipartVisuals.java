package dev.immersiveportals.classic.compat;

import net.minecraft.block.Block;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;

import codechicken.lib.data.MCDataOutputWrapper;
import codechicken.lib.packet.PacketCustom;
import codechicken.multipart.BlockMultipart;
import codechicken.multipart.MultiPartRegistry$;
import codechicken.multipart.MultipartGenerator$;
import codechicken.multipart.TMultiPart;
import codechicken.multipart.TileMultipart;
import codechicken.multipart.TileMultipartClient;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.api.PortalTileVisuals;
import dev.immersiveportals.classic.api.PortalTileVisuals.Adapter;
import io.netty.buffer.ByteBufOutputStream;
import io.netty.buffer.Unpooled;
import scala.collection.mutable.ListBuffer;

public class MultipartVisuals implements Adapter<TileMultipart> {

    private static final int LIMIT = 32 * 1024 - 128;
    private static final int DESCRIPTION = 1;

    private MultipartVisuals() {}

    public static void register() {
        PortalTileVisuals.registerFamily("ipclassic:multipart", TileMultipart.class, new MultipartVisuals());
    }

    @Override
    public NBTTagCompound describe(TileMultipart server) {
        if (!(server.getBlockType() instanceof BlockMultipart) || server.jPartList()
            .isEmpty()) return null;
        var buffer = Unpooled.buffer(256, LIMIT);
        try {
            buffer.writeByte(DESCRIPTION);
            server.writeDesc(new MCDataOutputWrapper(new ByteBufOutputStream(buffer)));
            var data = new NBTTagCompound();
            var bytes = new byte[buffer.readableBytes()];
            buffer.readBytes(bytes);
            data.setByteArray("parts", bytes);
            return data;
        } finally {
            buffer.release();
        }
    }

    @Override
    @SideOnly(Side.CLIENT)
    public TileEntity create(World view, Block block, int metadata, NBTTagCompound data) {
        if (!(block instanceof BlockMultipart) || !view.isRemote) return null;
        var bytes = data.getByteArray("parts");
        if (bytes.length < 3 || bytes.length > LIMIT || bytes[0] != DESCRIPTION) return null;
        var buffer = Unpooled.wrappedBuffer(bytes);
        try {
            var input = new PacketCustom(buffer);
            int count = input.readUByte();
            if (count < 1 || count > 250) return null;
            var parts = new ListBuffer<TMultiPart>();
            for (int i = 0; i < count; i++) {
                var part = MultiPartRegistry$.MODULE$.readPart(input);
                if (part == null) return null;
                part.readDesc(input);
                parts.$plus$eq(part);
            }
            if (buffer.isReadable()) return null;
            /*
             * Bind before attachment to avoid joining the live client tile cache or starting part ticks.
             */
            var tile = MultipartGenerator$.MODULE$.generateCompositeTile(null, parts, true);
            if (tile == null || tile.getWorldObj() != null) return null;
            tile.loadParts(parts);
            return tile;
        } finally {
            buffer.release();
        }
    }

    @Override
    @SideOnly(Side.CLIENT)
    public void apply(TileMultipart display, NBTTagCompound data) {
        display.internalPartChange(null);
        if (display instanceof TileMultipartClient client) client.updateRenderCache();
    }
}
