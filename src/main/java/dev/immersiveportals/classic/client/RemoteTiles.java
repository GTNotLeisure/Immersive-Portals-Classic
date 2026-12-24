package dev.immersiveportals.classic.client;

import java.lang.ref.WeakReference;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import net.minecraft.block.Block;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.play.server.S35PacketUpdateTileEntity;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityBeacon;
import net.minecraft.tileentity.TileEntityFlowerPot;
import net.minecraft.tileentity.TileEntityMobSpawner;
import net.minecraft.tileentity.TileEntitySign;
import net.minecraft.tileentity.TileEntitySkull;
import net.minecraft.world.ChunkPosition;

import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalTileVisuals;
import dev.immersiveportals.classic.api.PortalTileVisuals.Visual;
import dev.immersiveportals.classic.net.SectionData;
import dev.immersiveportals.classic.net.TileDescriptions;
import dev.immersiveportals.classic.net.TileDescriptions.Entry;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;

public class RemoteTiles {

    public interface Incremental {

        boolean ipclassic$acceptsDescription(int action, NBTTagCompound data);

        default boolean ipclassic$awaitingDescription() {
            return false;
        }
    }

    private static final Set<Block> WARNED = new HashSet<>();
    private final Int2ObjectOpenHashMap<Cell> cells;
    private byte[] payload;
    private boolean retaining;
    private Map<ChunkPosition, TileEntity> published;

    private static class Cell {

        private final Entry description;
        private Block block;
        private int metadata;
        private TileEntity tile;
        private WeakReference<TileEntity> receiver;
        private ChunkPosition position;
        private boolean decoding;
        private boolean pending;

        private Cell(Entry description, Cell previous) {
            this.description = description;
            if (previous == null || !Objects.equals(description.provider(), previous.description.provider())) return;
            if (description.provider() != null) tile = previous.tile;
            if (description.action() != previous.description.action()) return;
            receiver = previous.receiver;
        }

        private boolean attached(RemoteBlocks world, int x, int y, int z) {
            return tile != null && tile.xCoord == x
                && tile.yCoord == y
                && tile.zCoord == z
                && tile.getWorldObj() == world
                && !tile.isInvalid();
        }

        private TileEntity existing(RemoteBlocks world, int x, int y, int z) {
            return attached(world, x, y, z) && block == world.getBlock(x, y, z)
                && metadata == world.getBlockMetadata(x, y, z) ? tile : null;
        }

        private boolean accepts(TileEntity candidate) {
            if (!(candidate instanceof Incremental update) || description.provider() != null
                || description.tag() == null) return false;
            try {
                return update.ipclassic$acceptsDescription(description.action(), description.tag());
            } catch (RuntimeException | LinkageError failure) {
                if (WARNED.add(candidate.blockType))
                    ImmersivePortals.LOG.warn("Cannot reuse portal tile for {}", candidate.blockType, failure);
                return false;
            }
        }

        /*
         * Receiving the native description transfers the tile renderer before the native terrain is submitted.
         */
        private boolean compatible(RemoteBlocks world) {
            if (receiver == null || !(tile instanceof Incremental) || description.provider() != null) return true;
            var live = receiver.get();
            return live == null || !live.isInvalid() && attached(world, live.xCoord, live.yCoord, live.zCoord)
                && tile.getClass() == live.getClass()
                && accepts(tile)
                && accepts(live);
        }

        private boolean inherit(RemoteBlocks world, Cell previous, SectionData data, int x, int y, int z) {
            if (previous == null || previous.decoding
                || previous.description.provider() != null
                || previous.description.action() != description.action()
                || previous.description.tag() == null
                || !previous.attached(world, x, y, z)
                || !previous.compatible(world)) return false;
            int index = description.index();
            var candidate = previous.tile;
            if (candidate.blockType != data.block(index) || candidate.blockMetadata != data.metadata(index)
                || !accepts(candidate)) return false;
            tile = candidate;
            pending = true;
            previous.tile = null;
            previous.pending = false;
            return true;
        }

        private void publish(Map<ChunkPosition, TileEntity> target, TileEntity current) {
            if (current == null) {
                if (position != null) target.remove(position);
                return;
            }
            if (position == null)
                position = new ChunkPosition(current.xCoord & 15, current.yCoord, current.zCoord & 15);
            if (target.get(position) != current) target.put(position, current);
        }

        private TileEntity get(RemoteBlocks world, int x, int y, int z) {
            if (decoding) return attached(world, x, y, z) ? tile : null;
            var current = world.getBlock(x, y, z);
            int meta = world.getBlockMetadata(x, y, z);
            if (block == current && metadata == meta && (tile == null || attached(world, x, y, z))) return tile;
            block = current;
            metadata = meta;
            var previous = attached(world, x, y, z) && tile.blockType == block && tile.blockMetadata == meta ? tile
                : null;
            boolean reuse = pending && accepts(previous) && compatible(world);
            tile = null;
            decoding = true;
            try {
                if (!block.hasTileEntity(meta)) return null;
                /*
                 * Publish before decoding. Several neighbor-aware renderers look themselves up recursively.
                 */
                if (description.provider() == null) {
                    var active = reuse ? world.tileSection(x, y, z) : null;
                    pending = false;
                    tile = active != null && active.cells.get(description.index()) == this ? previous
                        : world.createTile(block, meta, x, y, z);
                    if (tile != null && description.tag() != null) apply(tile, description);
                } else {
                    var visual = new Visual(
                        description.provider(),
                        (NBTTagCompound) description.tag()
                            .copy());
                    if (previous != null && PortalTileVisuals.reusable(previous, description.provider())) {
                        tile = previous;
                    } else {
                        tile = world
                            .attachTile(PortalTileVisuals.create(visual, world, block, meta), block, meta, x, y, z);
                    }
                    if (tile != null) PortalTileVisuals.apply(visual, tile);
                }
                if (!attached(world, x, y, z)) tile = null;
                else if (description.provider() != null) world.animate(tile);
            } catch (RuntimeException | LinkageError failure) {
                tile = null;
                if (WARNED.add(block)) ImmersivePortals.LOG
                    .warn("Cannot build portal tile for {}. Keeping the rest of the section.", block, failure);
            } finally {
                decoding = false;
            }
            return tile;
        }
    }

    private RemoteTiles(byte[] data, RemoteTiles previous) {
        payload = data;
        var entries = TileDescriptions.decode(data);
        cells = new Int2ObjectOpenHashMap<>(entries.size());
        for (var entry : entries) {
            var known = previous == null ? null : previous.cells.get(entry.index());
            cells.put(entry.index(), known != null && entry.equals(known.description) ? known : new Cell(entry, known));
        }
    }

    public static RemoteTiles update(RemoteTiles previous, byte[] payload) {
        if (payload.length == 0) return null;
        if (previous != null && Arrays.equals(payload, previous.payload)) return previous;
        var next = new RemoteTiles(payload, previous);
        if (previous == null || !next.cells.equals(previous.cells)) return next;
        previous.payload = payload;
        return previous;
    }

    /*
     * Only changed cells move their previews. Their new identities still invalidate the affected mesh borders.
     */
    protected boolean inherit(RemoteBlocks world, RemoteTiles previous, SectionData data, int x, int y, int z) {
        retaining = previous.cells.size() == cells.size();
        for (var cell : cells.values()) {
            int index = cell.description.index();
            var old = previous.cells.get(index);
            if (old == cell) {
                if (!cell.compatible(world)) retaining = false;
                continue;
            }
            if (!cell.inherit(world, old, data, x + (index & 15), y + (index >> 8), z + (index >> 4 & 15)))
                retaining = false;
        }
        return retaining;
    }

    protected boolean endRetention() {
        boolean active = retaining;
        retaining = false;
        return active;
    }

    protected static int affectedNeighbors(RemoteTiles previous, RemoteTiles next) {
        if (previous == next) return 0;
        int mask = 0;
        if (previous != null) {
            for (var cell : previous.cells.values()) {
                int index = cell.description.index();
                if (next == null || next.cells.get(index) != cell) mask |= affected(index);
            }
        }
        if (next != null) {
            for (var cell : next.cells.values()) {
                int index = cell.description.index();
                if (previous == null || !previous.cells.containsKey(index)) mask |= affected(index);
            }
        }
        return mask;
    }

    /*
     * The center is bit 13. Extend toward each touched face in the X, Z, Y section layout.
     */
    private static int affected(int index) {
        int mask = extend(1 << 13, index, 9);
        mask = extend(mask, index >> 4, 3);
        return extend(mask, index >> 8, 1);
    }

    private static int extend(int mask, int coordinate, int stride) {
        return switch (coordinate & 15) {
            case 0 -> mask | mask >>> stride;
            case 15 -> mask | mask << stride;
            default -> mask;
        };
    }

    public TileEntity get(RemoteBlocks world, int index, int x, int y, int z) {
        var cell = cells.get(index);
        if (cell == null) return null;
        var inherited = cell.pending ? cell.tile : null;
        var tile = cell.get(world, x, y, z);
        if (inherited != null && tile != inherited && endRetention()) world.retirePreview(x, y, z, this);
        if (published != null) cell.publish(published, tile);
        return tile;
    }

    protected TileEntity existing(RemoteBlocks world, int index, int x, int y, int z) {
        var cell = cells.get(index);
        if (cell == null) return null;
        var tile = cell.existing(world, x, y, z);
        if (tile == null && published != null && cell.position != null) published.remove(cell.position);
        return tile;
    }

    protected boolean awaiting(int index, TileEntity preview, TileEntity live, boolean beforePosition) {
        var cell = cells.get(index);
        if (cell == null || cell.tile != preview || cell.receiver != null && cell.receiver.get() == live) return false;
        if (preview instanceof Incremental && (cell.receiver != null || !cell.accepts(preview))) return false;
        var entry = cell.description;
        return entry.tag() != null && (beforePosition || entry.provider() == null && entry.action() >= 0);
    }

    protected TileEntity unclaimed(RemoteBlocks world, int index, int x, int y, int z) {
        var cell = cells.get(index);
        if (cell == null || cell.receiver != null || cell.decoding || !cell.attached(world, x, y, z)) return null;
        var preview = cell.tile;
        if (!cell.pending) return cell.existing(world, x, y, z);
        return preview.blockType == world.getBlock(x, y, z) && preview.blockMetadata == world.getBlockMetadata(x, y, z)
            ? preview
            : null;
    }

    protected void receivedEvent(RemoteBlocks world, int index, TileEntity live, int descriptionAction) {
        var cell = cells.get(index);
        if (cell == null) return;
        boolean claimed = cell.receiver != null && cell.receiver.get() == live;
        if (claimed && !retaining) return;
        var entry = cell.description;
        if (descriptionAction < 0) {
            if (entry.provider() == null) return;
        } else if (entry.provider() != null || entry.action() != descriptionAction
            || entry.tag() == null
            || cell.tile != null && cell.tile.getClass() != live.getClass()) return;
        if (!claimed) cell.receiver = new WeakReference<>(live);
        if (retaining && !cell.compatible(world)) {
            retaining = false;
            world.retirePreview(live.xCoord, live.yCoord, live.zCoord, this);
        }
    }

    protected void unpublish(Map<ChunkPosition, TileEntity> target) {
        published = null;
        for (var cell : cells.values()) if (cell.position != null) target.remove(cell.position);
    }

    protected void publish(RemoteBlocks world, int x, int y, int z, Map<ChunkPosition, TileEntity> target) {
        published = target;
        for (var cell : cells.values()) {
            if (cell.tile == null) continue;
            int index = cell.description.index();
            var tile = cell.existing(world, x + (index & 15), y + (index >> 8), z + (index >> 4 & 15));
            if (tile != null) cell.publish(target, tile);
        }
    }

    public static void apply(TileEntity tile, Entry description) {
        var data = description.tag();
        if (tile instanceof TileEntitySign sign && description.action() == -1) {
            for (int line = 0; line < 4; line++) sign.signText[line] = data.getString("Text" + (line + 1));
            return;
        }
        // Follow NetHandlerPlayClient's S35 dispatch without sending packets to the active world.
        boolean vanilla = switch (description.action()) {
            case 1 -> tile instanceof TileEntityMobSpawner;
            case 3 -> tile instanceof TileEntityBeacon;
            case 4 -> tile instanceof TileEntitySkull;
            case 5 -> tile instanceof TileEntityFlowerPot;
            default -> false;
        };
        var copy = (NBTTagCompound) data.copy();
        if (vanilla) tile.readFromNBT(copy);
        else tile.onDataPacket(
            null,
            new S35PacketUpdateTileEntity(tile.xCoord, tile.yCoord, tile.zCoord, description.action(), copy));
    }
}
