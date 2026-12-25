package dev.immersiveportals.classic.server;

import java.util.UUID;
import java.util.function.BooleanSupplier;

import net.minecraft.block.BlockChest;
import net.minecraft.command.IEntitySelector;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.ISidedInventory;
import net.minecraft.inventory.InventoryLargeChest;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.IHopper;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.tileentity.TileEntityHopper;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.MathHelper;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.ForgeDirection;

import dev.immersiveportals.classic.api.PortalConnections.Link;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.compat.CollectibleItems;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.travel.PortalCargo;
import dev.immersiveportals.classic.travel.PortalPickup;
import dev.immersiveportals.classic.travel.PortalTravel;

public class PortalInventories {

    private static final ThreadLocal<Intake> INTAKE = new ThreadLocal<>();

    private record Intake(IHopper hopper, Cell source, Link link, long revision, EntityItem item, int networkId,
        UUID id, ItemStack stack) {

        private boolean permits(ItemStack offered) {
            var world = source.world();
            var target = link.world();
            if (!PortalConfig.hopperThroughPortals || !PortalTravel.trackingPickups(world.provider.dimensionId)
                || !PortalTravel.active(world)
                || !PortalTravel.active(target)
                || offered == null
                || offered.stackSize <= 0
                || !ItemStack.areItemStacksEqual(offered, CollectibleItems.stack(item))
                || !link.sameRoute(PortalNeighbors.open(world, source.x(), source.y(), source.z(), ForgeDirection.UP)))
                return false;
            var registry = PortalRegistry.get(world);
            return current(source, hopper)
                && !(new Cell(target, link.x(), link.y(), link.z()).tile() instanceof IInventory)
                && collectible(item, link)
                && item.getEntityId() == networkId
                && id.equals(item.getUniqueID())
                && ItemStack.areItemStacksEqual(
                    offered,
                    item.getDataWatcher()
                        .getWatchableObjectItemStack(10))
                && registry.revision() == revision
                && registry.current(link.face());
        }
    }

    private PortalInventories() {}

    public static IInventory find(IHopper hopper, ForgeDirection direction) {
        if (!PortalConfig.hopperThroughPortals || !(hopper.getWorldObj() instanceof WorldServer world)) return null;
        int x = MathHelper.floor_double(hopper.getXPos());
        int y = MathHelper.floor_double(hopper.getYPos());
        int z = MathHelper.floor_double(hopper.getZPos());
        return find(world, x, y, z, direction, hopper);
    }

    public static IInventory find(WorldServer world, int x, int y, int z, ForgeDirection direction, IInventory source) {
        return find(world, x, y, z, direction, source, false);
    }

    public static IInventory output(TileEntity tile, ForgeDirection direction) {
        if (!(tile.getWorldObj() instanceof WorldServer world) || !(tile instanceof IInventory source)) return null;
        return find(world, tile.xCoord, tile.yCoord, tile.zCoord, direction, source, true);
    }

    private static IInventory find(WorldServer world, int x, int y, int z, ForgeDirection direction, IInventory source,
        boolean output) {
        if (!PortalConfig.hopperThroughPortals || source == null
            || world == null
            || world.captureBlockSnapshots
            || world.restoringBlockSnapshots) return null;
        /*
         * Most hoppers have no opening in their column. Skip tile lookups until a route is available.
         */
        var link = PortalNeighbors.open(world, x, y, z, direction);
        if (link == null) return null;
        var origin = new Cell(world, x, y, z);
        var target = link.world();
        if (target.captureBlockSnapshots || target.restoringBlockSnapshots) return null;
        int tx = link.x(), ty = link.y(), tz = link.z();
        var destination = new Cell(target, tx, ty, tz);
        var tile = destination.tile();
        if (tile == source) return null;
        IInventory result;
        if (tile instanceof IInventory inventory && !(tile instanceof TileEntityChest)) {
            result = inventory;
        } else {
            if (!current(origin, source)) return null;
            if (tile instanceof TileEntityChest primary) {
                result = target.getBlock(tx, ty, tz) instanceof BlockChest chest
                    ? chest(origin, destination, chest, primary, null)
                    : primary;
            } else {
                result = mobile(link, source);
            }
            /*
             * A modded lid check or entity selector can move an endpoint or close the opening.
             */
            if (result == null || result == source
                || !link.sameRoute(PortalNeighbors.open(world, x, y, z, direction))
                || destination.tile() != tile
                || result instanceof Entity carrier && !present(carrier, link)) return null;
        }
        if (!current(origin, source) || !PortalRegistry.get(world)
            .current(link.face())) return null;
        BooleanSupplier check = null;
        if (output) {
            if (result instanceof Entity carrier) {
                check = () -> link.sameRoute(PortalNeighbors.open(world, x, y, z, direction)) && origin.tile() == source
                    && destination.tile() == tile
                    && present(carrier, link)
                    && (world.getBlockMetadata(x, y, z) & 7) == direction.ordinal();
            } else {
                var transfer = new PortalTileTransfer(origin, (TileEntity) source, direction, link, tile);
                boolean paired = tile instanceof TileEntityChest && target.getBlock(tx, ty, tz) instanceof BlockChest;
                check = () -> (!paired || chest(transfer, result) != null) && transfer.valid()
                    && (world.getBlockMetadata(x, y, z) & 7) == direction.ordinal();
            }
        }
        if (result instanceof ISidedInventory sided && (output || direction != link.direction())) return new Rotated(
            sided,
            link.direction()
                .getOpposite()
                .ordinal(),
            check);
        return output ? new Destination<>(result, check) : result;
    }

    public static boolean accepts(IInventory inventory) {
        if (!(inventory instanceof Destination<?>target) || target.check == null) return true;
        if (!target.closed && PortalConfig.hopperThroughPortals && target.check.getAsBoolean()) return true;
        target.closed = true;
        return false;
    }

    private static AxisAlignedBB bounds(Link link) {
        int x = link.x(), y = link.y(), z = link.z();
        return AxisAlignedBB.getBoundingBox(x, y, z, x + 1, y + 1, z + 1);
    }

    private static boolean present(Entity entity, Link link) {
        return !entity.isDead && entity.worldObj == link.world()
            && entity.dimension == link.world().provider.dimensionId
            && MathHelper.floor_double(entity.posX) == link.x()
            && MathHelper.floor_double(entity.posY) == link.y()
            && MathHelper.floor_double(entity.posZ) == link.z()
            && link.world()
                .getEntityByID(entity.getEntityId()) == entity
            && !PortalCargo.reserved(entity)
            && !entity.getEntityData()
                .getBoolean("PreventRemoteMovement");
    }

    private static IInventory mobile(Link link, IInventory source) {
        /*
         * Keep vanilla's random choice among inventory entities in the authorized cell.
         */
        var world = link.world();
        var inventories = world.getEntitiesWithinAABBExcludingEntity(
            null,
            bounds(link),
            entity -> entity != source && IEntitySelector.selectInventories.isEntityApplicable(entity)
                && present(entity, link));
        return inventories.isEmpty() ? null : (IInventory) inventories.get(world.rand.nextInt(inventories.size()));
    }

    private static boolean collectible(EntityItem item, Link link) {
        return present(item, link) && !item.isInvisible() && item.ridingEntity == null && item.riddenByEntity == null;
    }

    /**
     * Search the connected input cell only after vanilla exhausts inventories and local drops.
     */
    public static boolean collect(IHopper hopper) {
        if (!PortalConfig.hopperThroughPortals || !(hopper.getWorldObj() instanceof WorldServer world)) return false;
        int x = MathHelper.floor_double(hopper.getXPos());
        int y = MathHelper.floor_double(hopper.getYPos());
        int z = MathHelper.floor_double(hopper.getZPos());
        var link = PortalNeighbors.open(world, x, y, z, ForgeDirection.UP);
        if (link == null || INTAKE.get() != null
            || !PortalTravel.trackingPickups(world.provider.dimensionId)
            || !PortalTravel.active(world)
            || !PortalTravel.active(link.world())) return false;
        var source = new Cell(world, x, y, z);
        var target = new Cell(link.world(), link.x(), link.y(), link.z());
        if (!current(source, hopper) || target.tile() instanceof IInventory) return false;
        var registry = PortalRegistry.get(world);
        long revision = registry.revision();
        /*
         * A drop grazing the box from another cell must not hide an eligible drop behind it.
         */
        for (var item : link.world()
            .selectEntitiesWithinAABB(EntityItem.class, bounds(link), IEntitySelector.selectAnything)) {
            if (PortalPickup.blocked(item) || !collectible(item, link)) continue;
            int networkId = item.getEntityId();
            var id = item.getUniqueID();
            ItemStack stack;
            PortalPickup.stage(item);
            try {
                stack = CollectibleItems.stack(item);
            } finally {
                PortalPickup.unstage(item);
            }
            if (stack == null || stack.stackSize <= 0) continue;
            INTAKE.set(new Intake(hopper, source, link, revision, item, networkId, id, stack));
            try {
                return TileEntityHopper.func_145898_a(hopper, item);
            } finally {
                INTAKE.remove();
            }
        }
        return false;
    }

    /*
     * Reuse the checked getter result for vanilla's copy, including items with custom accessors.
     */
    public static ItemStack selected(EntityItem item) {
        var intake = INTAKE.get();
        return intake != null && intake.item() == item ? intake.stack() : null;
    }

    /**
     * Recheck the route after the item's getter and stack copy, immediately before native inventory mutation.
     */
    public static boolean permits(IInventory inventory, EntityItem item, ItemStack offered) {
        var transfer = INTAKE.get();
        return transfer == null || transfer.item() != item
            || transfer.hopper() == inventory && transfer.permits(offered);
    }

    private static boolean current(Cell cell, IInventory source) {
        if (source instanceof TileEntity tile) return cell.tile() == tile;
        if (source instanceof Entity entity && (entity.isDead || entity.worldObj != cell.world()
            || PortalCargo.reserved(entity)
            || cell.world()
                .getEntityByID(entity.getEntityId()) != entity))
            return false;
        return !(source instanceof IHopper hopper)
            || hopper.getWorldObj() == cell.world() && MathHelper.floor_double(hopper.getXPos()) == cell.x()
                && MathHelper.floor_double(hopper.getYPos()) == cell.y()
                && MathHelper.floor_double(hopper.getZPos()) == cell.z();
    }

    /*
     * A native large chest is a new wrapper on every lookup. Match its two original tile identities.
     */
    public static IInventory chest(PortalTileTransfer transfer, IInventory previous) {
        var link = transfer.link();
        var destination = new Cell(link.world(), link.x(), link.y(), link.z());
        if (!(transfer.target() instanceof TileEntityChest tile) || destination.tile() != tile
            || !(link.world()
                .getBlock(link.x(), link.y(), link.z()) instanceof BlockChest chest))
            return null;
        return chest(transfer.origin(), destination, chest, tile, previous);
    }

    private static IInventory chest(Cell origin, Cell destination, BlockChest chest, TileEntityChest primary,
        IInventory previous) {
        var target = destination.world();
        Cell partner = null;
        TileEntityChest secondary = null;
        /*
         * The native lookup reads all four neighbors and can invoke modded lid checks.
         */
        for (var side : ForgeDirection.VALID_DIRECTIONS) {
            if (side.offsetY != 0) continue;
            var other = destination.step(side, 1);
            if (!other.loaded()) return null;
            if (target.getBlock(other.x(), other.y(), other.z()) != chest) continue;
            if (partner != null || !(other.tile() instanceof TileEntityChest half) || !origin.permits(other))
                return null;
            partner = other;
            secondary = half;
        }
        var result = chest.func_149951_m(target, destination.x(), destination.y(), destination.z());
        if (result == null || partner != null && (!origin.permits(partner) || partner.tile() != secondary)) return null;
        if (result instanceof InventoryLargeChest pair
            && (secondary == null || !pair.isPartOfLargeChest(primary) || !pair.isPartOfLargeChest(secondary)))
            return null;
        if (previous != null && previous != result
            && (!(previous instanceof InventoryLargeChest pair) || !(result instanceof InventoryLargeChest)
                || !pair.isPartOfLargeChest(primary)
                || !pair.isPartOfLargeChest(secondary)))
            return null;
        return result;
    }

    private static class Rotated extends Destination<ISidedInventory> implements ISidedInventory {

        private static final int[] EMPTY_SLOTS = new int[0];
        private final int face;

        private Rotated(ISidedInventory inventory, int face, BooleanSupplier check) {
            super(inventory, check);
            this.face = face;
        }

        @Override
        public int[] getAccessibleSlotsFromSide(int side) {
            return closed ? EMPTY_SLOTS : inventory.getAccessibleSlotsFromSide(face);
        }

        @Override
        public boolean canInsertItem(int slot, ItemStack stack, int side) {
            return !closed && inventory.canInsertItem(slot, stack, face);
        }

        @Override
        public boolean canExtractItem(int slot, ItemStack stack, int side) {
            return !closed && inventory.canExtractItem(slot, stack, face);
        }
    }

    private static class Destination<T extends IInventory> implements IInventory {

        protected final T inventory;
        private final BooleanSupplier check;
        protected boolean closed;
        private boolean cooled;

        private Destination(T inventory, BooleanSupplier check) {
            this.inventory = inventory;
            this.check = check;
        }

        @Override
        public int getSizeInventory() {
            return inventory.getSizeInventory();
        }

        @Override
        public ItemStack getStackInSlot(int slot) {
            return closed ? null : inventory.getStackInSlot(slot);
        }

        @Override
        public ItemStack decrStackSize(int slot, int count) {
            return closed ? null : inventory.decrStackSize(slot, count);
        }

        @Override
        public ItemStack getStackInSlotOnClosing(int slot) {
            return closed ? null : inventory.getStackInSlotOnClosing(slot);
        }

        @Override
        public void setInventorySlotContents(int slot, ItemStack stack) {
            if (!closed) inventory.setInventorySlotContents(slot, stack);
        }

        @Override
        public String getInventoryName() {
            return inventory.getInventoryName();
        }

        @Override
        public boolean hasCustomInventoryName() {
            return inventory.hasCustomInventoryName();
        }

        @Override
        public int getInventoryStackLimit() {
            return inventory.getInventoryStackLimit();
        }

        @Override
        public void markDirty() {
            if (closed) return;
            /*
             * The native insertion checks the concrete hopper class before its first markDirty call.
             */
            if (!cooled && check != null && inventory instanceof TileEntityHopper hopper) {
                cooled = true;
                hopper.func_145896_c(8);
                hopper.markDirty();
            }
            inventory.markDirty();
        }

        @Override
        public boolean isUseableByPlayer(EntityPlayer player) {
            return !closed && inventory.isUseableByPlayer(player);
        }

        @Override
        public void openInventory() {
            if (!closed) inventory.openInventory();
        }

        @Override
        public void closeInventory() {
            if (!closed) inventory.closeInventory();
        }

        @Override
        public boolean isItemValidForSlot(int slot, ItemStack stack) {
            return !closed && inventory.isItemValidForSlot(slot, stack);
        }
    }
}
