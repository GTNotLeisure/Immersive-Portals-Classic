package dev.immersiveportals.classic.compat;

import java.util.Collections;
import java.util.Iterator;
import java.util.List;

import net.minecraft.inventory.InventoryLargeChest;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraftforge.common.util.ForgeDirection;

import com.gtnewhorizon.gtnhlib.item.ItemStackNBT;

import appeng.api.AEApi;
import appeng.api.config.FuzzyMode;
import appeng.api.config.InsertionMode;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IAEStack;
import appeng.util.InventoryAdaptor;
import appeng.util.Platform;
import appeng.util.inv.IInventoryDestination;
import appeng.util.inv.ItemSlot;
import appeng.util.target.TileTarget;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.server.PortalTileTransfer;

public class MeBusInventory extends InventoryAdaptor {

    private final MeItemBus bus;
    private final PortalTileTransfer transfer;
    private final TileTarget target;
    private final Partner partner;
    private final InventoryAdaptor delegate;
    private ItemStack simulated;
    private boolean expired;

    private record Partner(Cell cell, TileEntityChest tile) {

        private boolean permitted(Cell origin) {
            return origin.permits(cell) && cell.tile() == tile;
        }
    }

    private MeBusInventory(MeItemBus bus, PortalTileTransfer transfer, TileTarget target, Partner partner,
        InventoryAdaptor delegate) {
        this.bus = bus;
        this.transfer = transfer;
        this.target = target;
        this.partner = partner;
        this.delegate = delegate;
    }

    protected static MeBusInventory open(MeItemBus bus, PortalTileTransfer transfer, int flags) {
        var target = TileTarget.capture(transfer.target());
        if (target == null) return null;
        Partner partner = null;
        if (target.chestInventory() instanceof InventoryLargeChest pair) {
            var link = transfer.link();
            var cell = new Cell(link.world(), link.x(), link.y(), link.z());
            for (var side : ForgeDirection.VALID_DIRECTIONS) {
                if (side.offsetY != 0) continue;
                var neighbor = cell.step(side, 1);
                if (neighbor.tile() instanceof TileEntityChest chest && pair.isPartOfLargeChest(chest)) {
                    partner = new Partner(neighbor, chest);
                    break;
                }
            }
            if (partner == null || !partner.permitted(transfer.origin())) return null;
        }
        var adaptor = InventoryAdaptor.getAdaptorForTarget(target, transfer.incoming(), flags);
        if (adaptor == null) return null;
        var result = new MeBusInventory(bus, transfer, target, partner, adaptor);
        return result.current() ? result : null;
    }

    private boolean current() {
        if (expired) return false;
        if (target.isValid() && (partner == null || partner.permitted(transfer.origin())) && bus.current()) return true;
        expired = true;
        return false;
    }

    /*
     * A fuzzy search still authorizes only the item and quantity that the grid just simulated.
     */
    private ItemStack remember(ItemStack candidate) {
        simulated = null;
        if (candidate == null || candidate.stackSize <= 0 || !current()) return null;
        simulated = candidate.copy();
        return candidate;
    }

    @Override
    public ItemStack simulateRemove(int amount, ItemStack filter, IInventoryDestination destination) {
        return remember(bus.importing() && current() ? delegate.simulateRemove(amount, filter, destination) : null);
    }

    @Override
    public ItemStack simulateSimilarRemove(int amount, ItemStack filter, FuzzyMode fuzzy,
        IInventoryDestination destination) {
        return remember(
            bus.importing() && current() ? delegate.simulateSimilarRemove(amount, filter, fuzzy, destination) : null);
    }

    @Override
    public ItemStack removeItems(int amount, ItemStack filter, IInventoryDestination destination) {
        return remove(amount, filter, null, destination);
    }

    @Override
    public ItemStack removeSimilarItems(int amount, ItemStack filter, FuzzyMode fuzzy,
        IInventoryDestination destination) {
        return remove(amount, filter, fuzzy, destination);
    }

    private ItemStack remove(int amount, ItemStack filter, FuzzyMode fuzzy, IInventoryDestination destination) {
        var expected = simulated;
        simulated = null;
        if (expected == null || amount <= 0 || !current()) return null;
        if (filter != null && !(fuzzy == null ? Platform.isSameItemPrecise(expected, filter)
            : Platform.isSameItemFuzzy(expected, filter, fuzzy))) return null;
        int limit = Math.min(amount, expected.stackSize);
        /*
         * An ME inventory callback can close the route. Recheck after it and before each slot debit.
         */
        IInventoryDestination checked = stack -> Platform.isSameItemPrecise(stack, expected)
            && (destination == null || destination.canInsert(stack))
            && current();
        var result = delegate.removeItems(limit, expected, checked);
        return result != null && result.stackSize > 0 ? result : null;
    }

    /*
     * A source-only item capability may lack an insertion side. Resolve that side separately for a rejected import.
     */
    private InventoryAdaptor sink() {
        if (!current()) return null;
        if (!bus.importing()) return delegate;
        if (!bus.canReturn()) return null;
        var sink = InventoryAdaptor.getAdaptorForTarget(target, transfer.incoming(), ALLOW_ITEMS | FOR_INSERTS);
        return sink != null && current() && bus.canReturn() ? sink : null;
    }

    @Override
    public IAEStack<?> simulateAddStack(IAEStack<?> offer, InsertionMode mode) {
        var sink = sink();
        if (sink == null) return offer;
        var rejected = sink.simulateAddStack(offer, mode);
        return current() ? rejected : offer;
    }

    @Override
    public IAEStack<?> addStack(IAEStack<?> offer, InsertionMode mode) {
        var sink = sink();
        return sink == null ? offer : sink.addStack(offer, mode);
    }

    @Override
    public ItemStack simulateAdd(ItemStack offer) {
        var sink = sink();
        if (sink == null) return offer;
        var rejected = sink.simulateAdd(offer, InsertionMode.DEFAULT);
        return current() ? rejected : offer;
    }

    @Override
    public ItemStack addItems(ItemStack offer) {
        if (offer == null || offer.stackSize <= 0) return null;
        var sink = sink();
        return sink == null ? offer : sink.addItems(offer, InsertionMode.DEFAULT);
    }

    @Override
    public boolean containsItems() {
        return current() && delegate.containsItems();
    }

    @Override
    public Iterator<ItemSlot> iterator() {
        return current() ? delegate.iterator() : Collections.emptyIterator();
    }

    private static int dropSize(ItemStack stack) {
        return Math.max(1, Math.min(Byte.MAX_VALUE, stack.getMaxStackSize()));
    }

    private void drop(ItemStack stack) {
        expired = true;
        var origin = transfer.origin();
        Platform.spawnDrops(origin.world(), origin.x(), origin.y(), origin.z(), List.of(stack));
    }

    /*
     * Imports debit at most 64 items. Respect the individual item's stack limit on a rejected return.
     */
    public void recover(ItemStack remainder) {
        if (remainder == null || remainder.stackSize <= 0) return;
        if (remainder.stackSize > Byte.MAX_VALUE) {
            recover(
                AEApi.instance()
                    .storage()
                    .createItemStack(remainder));
            return;
        }
        int limit = dropSize(remainder);
        if (remainder.stackSize <= limit) {
            drop(remainder);
            return;
        }
        for (int left = remainder.stackSize; left > 0; left -= limit) {
            var stack = remainder.copy();
            stack.stackSize = Math.min(left, limit);
            drop(stack);
        }
    }

    /*
     * Superluminal exports can debit millions of items. AE2 terminals unpack their native recovery packets.
     */
    public void recover(IAEItemStack remainder) {
        if (remainder == null || remainder.getStackSize() <= 0) return;
        var stack = remainder.getStackSize() <= Byte.MAX_VALUE ? remainder.getItemStack() : null;
        if (stack != null && remainder.getStackSize() <= dropSize(stack)) {
            drop(stack);
            return;
        }
        var packet = AEApi.instance()
            .definitions()
            .items()
            .itemMEStackPacket()
            .maybeStack(1)
            .get();
        Platform.writeStackNBT(remainder, ItemStackNBT.get(packet));
        drop(packet);
    }
}
