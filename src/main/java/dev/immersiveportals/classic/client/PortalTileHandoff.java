package dev.immersiveportals.classic.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ChunkProviderClient;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.network.play.server.S24PacketBlockAction;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.chunk.Chunk;

import com.gtnewhorizons.angelica.mixins.interfaces.AwaitingDescriptorTE;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.api.PortalTileVisuals;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.net.ColumnPos;

public class PortalTileHandoff {

    private static final int BLOCK_ACTION = -1;
    private static boolean descriptorUnavailable;

    private PortalTileHandoff() {}

    /**
     * Retain a matching preview until the new tile receives its native description.
     */
    public static boolean preferPreview(TileEntity preview, TileEntity live, boolean awaitingPosition) {
        if (preview.getClass() != live.getClass() || preview.isInvalid()
            || !(preview.getWorldObj() instanceof RemoteBlocks remote)
            || !awaitingDescription(live, awaitingPosition)) return false;
        var world = live.getWorldObj();
        int x = live.xCoord, y = live.yCoord, z = live.zCoord;
        var section = remote.tileSection(x, y, z);
        return section != null && section.awaiting(RemoteBlocks.index(x, y, z), preview, live, awaitingPosition)
            && world != null
            && world.provider.dimensionId == remote.provider.dimensionId
            && PortalHandoff.showActors(world.provider.dimensionId)
            && world.getBlock(x, y, z) == preview.blockType
            && world.getBlockMetadata(x, y, z) == preview.blockMetadata;
    }

    /*
     * A submitted terrain layer can precede its tile renderers. Only borrow an existing unclaimed visual.
     */
    public static TileEntity landingTile(TileEntity live, boolean awaitingPosition) {
        if (!awaitingDescription(live, awaitingPosition)) return live;
        var world = live.getWorldObj();
        if (world == null || !PortalHandoff.showActors(world.provider.dimensionId)
            || !(ClientPortals.terrain()
                .blocks(world.provider.dimensionId) instanceof RemoteBlocks remote))
            return live;
        int x = live.xCoord, y = live.yCoord, z = live.zCoord;
        var section = remote.tileSection(x, y, z);
        var preview = section == null ? null : section.unclaimed(remote, RemoteBlocks.index(x, y, z), x, y, z);
        return preview != null && preferPreview(preview, live, awaitingPosition) ? preview : live;
    }

    /*
     * A host knows whether it has a controller, even after S08 or a renderer's descriptor timeout.
     */
    private static boolean awaitingDescription(TileEntity tile, boolean awaitingPosition) {
        if (tile instanceof RemoteTiles.Incremental host) return host.ipclassic$awaitingDescription();
        if (awaitingPosition) return true;
        if (descriptorUnavailable || !Mods.angelicaRenderer()) return false;
        try {
            return waiting(tile);
        } catch (LinkageError failure) {
            descriptorUnavailable = true;
            return false;
        }
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private static boolean waiting(TileEntity tile) {
        return tile instanceof AwaitingDescriptorTE state && state.angelica$isAwaitingDescriptor()
            && state.angelica$getDescriptorWaitTicks() > 0;
    }

    private static Chunk landingChunk(NetHandlerPlayClient connection, int x, int y, int z, boolean allowLate) {
        if (!PortalHandoff.changingDimension()) return null;
        var client = Minecraft.getMinecraft();
        if (!client.func_152345_ab() || client.getNetHandler() != connection) return null;
        var world = client.theWorld;
        if (world == null || !allowLate && !PortalHandoff.awaitingPosition(world.provider.dimensionId)) return null;
        var provider = world.getChunkProvider();
        if (y < 0 || y > 255 || provider == null || provider.getClass() != ChunkProviderClient.class) return null;
        var chunk = provider.provideChunk(x >> 4, z >> 4);
        if (chunk == null || chunk.isEmpty()
            || !chunk.isChunkLoaded
            || !chunk.isTerrainPopulated
            || chunk.worldObj != world
            || chunk.xPosition != x >> 4
            || chunk.zPosition != z >> 4) return null;
        return chunk;
    }

    private static RemoteBlocks source(Chunk chunk, int x, int y, int z) {
        int dimension = chunk.worldObj.provider.dimensionId;
        if (!PortalHandoff.retain(new ColumnPos(dimension, x >> 4, z >> 4)) || !(ClientPortals.terrain()
            .blocks(dimension) instanceof RemoteBlocks remote)) return null;
        return remote.provider.dimensionId == dimension && remote.getBlock(x, y, z) == chunk.getBlock(x & 15, y, z & 15)
            && remote.getBlockMetadata(x, y, z) == chunk.getBlockMetadata(x & 15, y, z & 15) ? remote : null;
    }

    /*
     * An incremental controller can be replaced by an S35 on either side of the position acknowledgement.
     */
    public static void receivedDescription(NetHandlerPlayClient connection, TileEntity live, int action) {
        int x = live.xCoord, y = live.yCoord, z = live.zCoord;
        var chunk = landingChunk(connection, x, y, z, live instanceof RemoteTiles.Incremental);
        if (chunk == null || live.getWorldObj() != chunk.worldObj
            || live.isInvalid()
            || live instanceof RemoteTiles.Incremental host && host.ipclassic$awaitingDescription()
            || chunk.getTileEntityUnsafe(x & 15, y, z & 15) != live
            || action < 0) return;
        var remote = source(chunk, x, y, z);
        if (remote == null) return;
        var section = remote.tileSection(x, y, z);
        if (section != null) section.receivedEvent(remote, RemoteBlocks.index(x, y, z), live, action);
    }

    /**
     * Seed animation after the native event. Later actions remain authoritative.
     */
    public static void initialBlockEvent(NetHandlerPlayClient connection, S24PacketBlockAction packet) {
        int x = packet.func_148867_d(), y = packet.func_148866_e(), z = packet.func_148865_f();
        var chunk = landingChunk(connection, x, y, z, false);
        if (chunk == null || chunk.getBlock(x & 15, y, z & 15) != packet.func_148868_c()) return;
        var live = chunk.getTileEntityUnsafe(x & 15, y, z & 15);
        if (live == null || live.getWorldObj() != chunk.worldObj
            || live.xCoord != x
            || live.yCoord != y
            || live.zCoord != z) return;
        var remote = source(chunk, x, y, z);
        var section = remote == null ? null : remote.tileSection(x, y, z);
        int index = RemoteBlocks.index(x, y, z);
        var previous = section == null ? null : section.existing(remote, index, x, y, z);
        if (previous != null && !section.awaiting(index, previous, live, true)) return;
        if (PortalTileVisuals.initializeAnimation(live, previous, packet.func_148869_g(), packet.func_148864_h())
            && section != null) section.receivedEvent(remote, index, live, BLOCK_ACTION);
    }
}
