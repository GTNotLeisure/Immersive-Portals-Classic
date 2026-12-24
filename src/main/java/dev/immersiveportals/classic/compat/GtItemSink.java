package dev.immersiveportals.classic.compat;

import java.util.OptionalInt;
import java.util.function.BooleanSupplier;

import net.minecraft.inventory.IInventory;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraftforge.common.util.ForgeDirection;

import com.gtnewhorizon.gtnhlib.capability.item.ItemSink;
import com.gtnewhorizon.gtnhlib.item.ImmutableItemStack;
import com.gtnewhorizon.gtnhlib.item.InventoryItemSink;
import com.gtnewhorizon.gtnhlib.util.ItemUtil;

import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.server.PortalInventories;
import dev.immersiveportals.classic.server.PortalTileTransfer;

public class GtItemSink implements ItemSink {

    private final PortalTileTransfer transfer;
    private final IInventory chest;
    private final ItemSink sink;
    private final BooleanSupplier outlet;
    private boolean closed;

    private GtItemSink(PortalTileTransfer transfer, IInventory chest, ItemSink sink, BooleanSupplier outlet) {
        this.transfer = transfer;
        this.chest = chest;
        this.sink = sink;
        this.outlet = outlet;
    }

    public static ItemSink find(TileEntity source, ForgeDirection side, Object machine) {
        if (!PortalConfig.itemOutputsThroughPortals || !Mods.GregTech.isModLoaded()) return null;
        var transfer = PortalTileTransfer.find(source, side);
        if (transfer == null || machine != null && machine != transfer.emitter()) return null;
        return open(transfer, null);
    }

    protected static ItemSink open(PortalTileTransfer transfer, BooleanSupplier outlet) {
        var source = transfer.source();
        var target = transfer.target();
        var emitter = transfer.emitter();
        IInventory chest = null;
        ItemSink sink;
        if (target instanceof TileEntityChest) {
            chest = PortalInventories.chest(transfer, null);
            if (chest == null) return null;
            /*
             * Preserve GTNHLib capability priority without performing another unchecked lookup of the second half.
             */
            sink = ItemUtil.getItemSink(target, transfer.incoming(), ItemUtil.FOR_INSERTS);
            if (sink == null) sink = new InventoryItemSink(chest, transfer.incoming());
        } else sink = ItemUtil.getItemSink(target, transfer.incoming());
        if (sink == null || sink == source
            || sink == emitter
            || sink instanceof InventoryItemSink inventory && (inventory.inv == source || inventory.inv == emitter))
            return null;
        return new GtItemSink(transfer, chest, sink, outlet);
    }

    private boolean current() {
        if (!closed && PortalConfig.itemOutputsThroughPortals
            && (outlet == null || outlet.getAsBoolean())
            && (chest == null || PortalInventories.chest(transfer, chest) != null)
            && transfer.valid()) return true;
        closed = true;
        return false;
    }

    @Override
    public void resetSink() {
        if (current()) sink.resetSink();
    }

    @Override
    public void setAllowedSinkSlots(int[] slots) {
        if (!closed) sink.setAllowedSinkSlots(slots);
    }

    @Override
    public void setSlotStackLimit(int limit) {
        if (!closed) sink.setSlotStackLimit(limit);
    }

    @Override
    public boolean mayAcceptItems() {
        return !closed && sink.mayAcceptItems();
    }

    @Override
    public OptionalInt simulateStore(ImmutableItemStack stack) {
        if (!closed) {
            var rejected = sink.simulateStore(stack);
            if (current()) return rejected;
        }
        return OptionalInt.of(stack.getStackSize());
    }

    /*
     * A closed gate rejects the entire offer. GTNHLib then restores the extracted items to their original slot.
     */
    @Override
    public int store(ImmutableItemStack stack) {
        return current() ? sink.store(stack) : stack.getStackSize();
    }
}
