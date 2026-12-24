package dev.immersiveportals.classic.server;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import net.minecraft.block.Block;
import net.minecraft.block.BlockFenceGate;
import net.minecraft.block.BlockSlab;
import net.minecraft.block.BlockStairs;
import net.minecraft.block.BlockTrapDoor;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntityPiston;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.common.util.ForgeDirection;

import com.mojang.authlib.GameProfile;

import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalConnections;
import dev.immersiveportals.classic.api.PortalConnections.Link;
import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.compat.Protection;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.travel.NetherFrame;
import dev.immersiveportals.classic.travel.NetherPortals;

public record PortalPiston(PortalFace face, int x, int y, int z, ForgeDirection movement, Block block, int metadata,
    int placedMetadata) {

    public PortalPiston(PortalFace face, int x, int y, int z, ForgeDirection movement, Block block, int metadata) {
        this(face, x, y, z, movement, block, metadata, mapped(face, block, metadata));
    }

    private static int mapped(PortalFace face, Block block, int metadata) {
        var rotation = PortalConnections.rotation(face);
        return rotation == null ? -1 : rotation.metadata(block, metadata);
    }

    public static PortalPiston capture(TileEntityPiston tile) {
        if (!(tile.getWorldObj() instanceof WorldServer world) || tile.getClass() != TileEntityPiston.class
            || tile.func_145860_a(1) != 0) return null;
        var block = tile.getStoredBlockID();
        if (block == null || block == Blocks.air
            || block == Blocks.piston_head
            || block == Blocks.piston_extension
            || block == Blocks.obsidian) return null;
        int metadata = tile.getBlockMetadata();
        if (block != Blocks.piston && block != Blocks.sticky_piston && block.getMobilityFlag() != 0) return null;
        var direction = ForgeDirection.getOrientation(tile.getPistonOrientation());
        if (!tile.isExtending()) direction = direction.getOpposite();
        int x = tile.xCoord;
        int y = tile.yCoord;
        int z = tile.zCoord;
        var link = PortalConnections
            .wholeBlock(world, x - direction.offsetX, y - direction.offsetY, z - direction.offsetZ, direction);
        if (link == null || new Cell(world, x, y, z).tile() != tile
            || world.getBlock(x, y, z) != Blocks.piston_extension) return null;
        if (!vacant(link)) return null;
        // Freeze both states before any placement hook runs. No orientation provider runs during release.
        var piston = new PortalPiston(link.face(), x, y, z, direction, block, metadata);
        return piston.placedMetadata < 0 ? null : piston;
    }

    public boolean matches(int x, int y, int z, Block block, int metadata) {
        return this.x == x && this.y == y && this.z == z && this.block == block && this.metadata == metadata;
    }

    public Block replacement() {
        var portal = face.portal();
        return portal.hasFlag(PortalFlags.FRAME_BOUND) && !portal.hasFlag(PortalFlags.END_FRAME) ? NetherPortals.light()
            : Blocks.air;
    }

    public boolean propose(Link target) {
        var actor = automation(target.world());
        return PortalPlacement.allowed(
            actor,
            new Cell(target.world(), target.x(), target.y(), target.z()),
            Blocks.air,
            0,
            block,
            placementSide(target));
    }

    private ForgeDirection placementSide(Link target) {
        return block instanceof BlockTrapDoor ? ForgeDirection.getOrientation(2 + (placedMetadata & 3))
            : target.direction();
    }

    private boolean supported(Link target, ForgeDirection side) {
        if (!(block instanceof BlockTrapDoor) || BlockTrapDoor.disableValidation) return true;
        var world = target.world();
        int sx = target.x() - side.offsetX;
        int sy = target.y() - side.offsetY;
        int sz = target.z() - side.offsetZ;
        if (!new Cell(world, sx, sy, sz).loaded()) return false;
        var support = world.getBlock(sx, sy, sz);
        // Forge's placement check tests the top face, but the next neighbor update checks the hinge face.
        return support.getMaterial()
            .isOpaque() && support.renderAsNormalBlock() || support == Blocks.glowstone
            || support instanceof BlockSlab
            || support instanceof BlockStairs
            || world.isSideSolid(sx, sy, sz, side);
    }

    private boolean clearVolume(Link target) {
        // Vanilla asks the block for bounds while the cell is still air. Its metadata is not the rotated pose.
        if (!(block instanceof BlockTrapDoor || block instanceof BlockStairs
            || block instanceof BlockSlab
            || block instanceof BlockFenceGate)) return true;
        int x = target.x();
        int y = target.y();
        int z = target.z();
        double height = block instanceof BlockFenceGate ? 1.5 : 1;
        return target.world()
            .checkNoEntityCollision(AxisAlignedBB.getBoundingBox(x, y, z, x + 1, y + height, z + 1));
    }

    public boolean land(WorldServer source, PortalPistonBatch batch, BooleanSupplier release) {
        var local = new Cell(source, x, y, z);
        boolean releasing = false;
        boolean placing = false;
        try {
            var target = connection(source);
            if (!batch.permits(this, target) || !PortalSignals.ready(source, x, y, z)
                || local.tile() != null
                || !supported(target, placementSide(target))
                || !batch.permits(this, target)
                || !target.equals(connection(source))
                || local.tile() != null) {
                batch.abort();
                return false;
            }
            // Release without neighbor callbacks so reentrant block logic cannot observe two movable copies.
            releasing = true;
            if (!release.getAsBoolean() || !canLand(batch, local, target)) return restore(batch, local);
            var world = target.world();
            placing = true;
            if (!world.setBlock(target.x(), target.y(), target.z(), block, placedMetadata(), batch.flags(3))) {
                batch.abort();
                /*
                 * A modded placement may report failure after installing the payload. Do not copy it back.
                 */
                if (new Cell(world, target.x(), target.y(), target.z()).loaded()
                    && world.getBlock(target.x(), target.y(), target.z()) == block) {
                    batch.placed();
                    return true;
                }
                placing = false;
                return restore(batch, local);
            }
            batch.placed();
            if (!batch.permits(this, target)) batch.abort();
            return true;
        } catch (RuntimeException | LinkageError failure) {
            batch.abort();
            PortalSignals.report(source.provider.dimensionId, x, y, z, failure);
            if (placing) {
                // A throwing onBlockAdded or neighbor callback may already have consumed or dropped the block.
                // Replaying the source placement could duplicate it, even when the target is air again.
                batch.transferred();
                return true;
            }
            return releasing && restore(batch, local);
        }
    }

    public void notifyLanding(WorldServer source, Link target, boolean deferred) {
        var world = target.world();
        int tx = target.x(), ty = target.y(), tz = target.z();
        if (deferred && PortalSignals.ready(world, tx, ty, tz) && world.getBlock(tx, ty, tz) == block)
            world.markAndNotifyBlock(tx, ty, tz, null, Blocks.air, block, 1);
        if (PortalSignals.ready(source, x, y, z) && source.getBlock(x, y, z) == replacement()) {
            if (deferred) source.markAndNotifyBlock(x, y, z, null, Blocks.piston_extension, replacement(), 1);
            else source.notifyBlockChange(x, y, z, Blocks.piston_extension);
        }
        if (PortalSignals.ready(world, tx, ty, tz) && world.getBlock(tx, ty, tz) == block
            && world.getBlockMetadata(tx, ty, tz) == placedMetadata())
            world.notifyBlockOfNeighborChange(tx, ty, tz, block);
    }

    private boolean canLand(PortalPistonBatch batch, Cell local, Link target) {
        var source = local.world();
        if (!batch.permits(this, target) || !released(local) || !target.equals(passage(source)) || !vacant(target))
            return false;
        var origin = automation(source);
        var actor = source == target.world() ? origin : automation(target.world());
        return allowed(source, origin, target, actor) && batch.permits(this, target)
            && released(local)
            && NetherPortals.intact(face.group())
            && target.equals(passage(source))
            && vacant(target)
            && batch.permits(this, target);
    }

    private boolean released(Cell local) {
        return local.loaded() && local.world()
            .getBlock(x, y, z) == replacement()
            && local.world()
                .getBlockMetadata(x, y, z) == 0
            && local.tile() == null;
    }

    private boolean restore(PortalPistonBatch batch, Cell local) {
        batch.abort();
        var source = local.world();
        try {
            if (PortalSignals.ready(source, x, y, z) && local.tile() == null) {
                var present = source.getBlock(x, y, z);
                /*
                 * A failed release can leave the moving block intact. Let the original piston finish that case.
                 */
                if (present == Blocks.piston_extension) return false;
                int state = source.getBlockMetadata(x, y, z);
                if (present == block && state == metadata) return true;
                if (state == 0 && (present == replacement() || present == Blocks.air)
                    && source.setBlock(x, y, z, block, metadata, 3)) return true;
            }
        } catch (RuntimeException | LinkageError failure) {
            PortalSignals.report(source.provider.dimensionId, x, y, z, failure);
        }
        ImmersivePortals.LOG.warn(
            "Cannot restore piston payload {} with metadata {} in dimension {} at ({}, {}, {})",
            Block.blockRegistry.getNameForObject(block),
            metadata,
            source.provider.dimensionId,
            x,
            y,
            z);
        return false;
    }

    private Link passage(WorldServer source) {
        return PortalConnections
            .wholeBlock(source, x - movement.offsetX, y - movement.offsetY, z - movement.offsetZ, movement);
    }

    private Link connection(WorldServer source) {
        if (placedMetadata < 0 || face.portal()
            .hasFlag(PortalFlags.END_FRAME)) return null;
        var target = passage(source);
        if (target == null || target.face() != face
            || !new Cell(source, x, y, z).loaded()
            || source.getBlock(x, y, z) != Blocks.piston_extension
            || source.captureBlockSnapshots
            || source.restoringBlockSnapshots
            || !vacant(target)) return null;
        return target;
    }

    public Link destination(Cell piston, PortalPiston landing, TileEntityPiston expected) {
        var source = piston.world();
        var target = connection(source);
        if (target == null || !piston.loaded()
            || new Cell(source, x, y, z).tile() != expected
            || !NetherPortals.intact(
                face.group(),
                source.provider.dimensionId,
                landing == null ? null : new NetherFrame.Cell(landing.x(), landing.y(), landing.z())))
            return null;
        var origin = automation(source);
        var actor = source == target.world() ? origin : automation(target.world());
        if (!editable(source, piston.x(), piston.y(), piston.z(), origin)
            || !Protection.allowLink(source, piston.x(), piston.z(), source, x, z)
            || !allowed(source, origin, target, actor)
            || !target.equals(connection(source))
            || new Cell(source, x, y, z).tile() != expected) return null;
        return target;
    }

    private static boolean vacant(Link link) {
        var world = link.world();
        int x = link.x();
        int y = link.y();
        int z = link.z();
        // The native notifications will visit adjacent blocks. Do not generate a missing chunk at an exit edge.
        return PortalSignals.ready(world, x, y, z) && world.getBlock(x, y, z) == Blocks.air
            && new Cell(world, x, y, z).tile() == null;
    }

    private boolean allowed(WorldServer source, FakePlayer origin, Link target, FakePlayer actor) {
        var world = target.world();
        int tx = target.x();
        int ty = target.y();
        int tz = target.z();
        var side = target.direction();
        var placement = placementSide(target);
        if (!new Cell(world, tx - side.offsetX, ty - side.offsetY, tz - side.offsetZ).loaded()
            || !supported(target, placement)
            || !clearVolume(target)
            || !Protection.allowLink(source, x, z, source, x - movement.offsetX, z - movement.offsetZ)
            || !Protection.allowLink(source, x, z, world, tx, tz)
            || !Protection.allowLink(world, tx, tz, world, tx - side.offsetX, tz - side.offsetZ)
            || placement != side
                && !Protection.allowLink(world, tx, tz, world, tx - placement.offsetX, tz - placement.offsetZ)
            || !editable(source, x - movement.offsetX, y - movement.offsetY, z - movement.offsetZ, origin)
            || !editable(source, x, y, z, origin)
            || !editable(world, tx, ty, tz, actor)) return false;
        var item = Item.getItemFromBlock(block);
        var stack = item == null ? null : new ItemStack(item, 1, placedMetadata());
        return actor.canPlayerEdit(tx, ty, tz, placement.ordinal(), stack)
            && world.canPlaceEntityOnSide(block, tx, ty, tz, false, placement.ordinal(), null, stack);
    }

    private static boolean editable(WorldServer world, int x, int y, int z, FakePlayer actor) {
        return actor.worldObj == world && actor.dimension == world.provider.dimensionId
            && !world.func_73046_m()
                .isBlockProtected(world, x, y, z, actor)
            && world.canMineBlock(actor, x, y, z);
    }

    private static FakePlayer automation(WorldServer world) {
        var name = "ipclassic:piston:" + world.provider.dimensionId;
        var id = UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8));
        return FakePlayerFactory.get(world, new GameProfile(id, "[PortalPiston]"));
    }

}
