package dev.immersiveportals.classic.compat;

import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.common.util.ForgeDirection;

import appeng.api.config.SecurityPermissions;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridHost;
import appeng.api.networking.IGridNode;
import appeng.parts.automation.PartExportBus;
import appeng.parts.automation.PartImportBus;
import appeng.parts.automation.PartSharedItemBus;
import appeng.util.Platform;
import dev.immersiveportals.classic.api.PortalConnections.Link;
import dev.immersiveportals.classic.api.PortalLinkProvider.Binding;
import dev.immersiveportals.classic.api.PortalLinkProvider.Endpoint;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.server.PortalTileTransfer;

public class MeItemBus implements Binding {

    public interface Port {

        boolean ipclassic$meLink(MeItemBus previous, MeItemBus next);
    }

    private final PartSharedItemBus<?> part;
    private final IGridNode node;
    private final IGrid grid;
    private final IGridNode receiver;
    private final int owner;
    private final PortalTileTransfer transfer;
    private final boolean importing;
    private boolean resolving;
    private boolean closed;

    private MeItemBus(PartSharedItemBus<?> part, IGridNode node, PortalTileTransfer transfer) {
        this.part = part;
        this.node = node;
        this.grid = node.getGrid();
        this.receiver = receiver(transfer.target(), transfer.incoming());
        this.owner = node.getPlayerID();
        this.transfer = transfer;
        this.importing = part instanceof PartImportBus;
    }

    /*
     * Discovery starts at the primary end of an opening. An item bus may be mounted at either end.
     */
    protected static Binding connect(Endpoint source, Endpoint target) {
        var first = bus(source);
        var second = bus(target);
        if ((first == null) == (second == null)) return null;
        return first != null ? attach(first, source, target) : attach(second, target, source);
    }

    private static PartSharedItemBus<?> bus(Endpoint port) {
        var part = Platform.getPartFromTE(port.tile(), port.side());
        if (part instanceof PartImportBus input) return input;
        return part instanceof PartExportBus output ? output : null;
    }

    private static MeItemBus attach(PartSharedItemBus<?> part, Endpoint source, Endpoint destination) {
        if (!(part instanceof Port port)) return null;
        var node = part.getGridNode();
        if (node == null || !node.isActive()) return null;
        var transfer = PortalTileTransfer.find(source.tile(), source.side());
        if (transfer == null || transfer.target() != destination.tile() || transfer.incoming() != destination.side())
            return null;
        var bus = new MeItemBus(part, node, transfer);
        if (!MeNetworkLinks.owned(
            transfer.link()
                .face()
                .group()
                .primary()
                .owner(),
            bus.owner) || !bus.current()) return null;
        try {
            return port.ipclassic$meLink(null, bus) ? bus : null;
        } catch (RuntimeException | LinkageError failure) {
            bus.disconnect();
            throw failure;
        }
    }

    private static IGridNode receiver(TileEntity tile, ForgeDirection side) {
        var part = Platform.getPartFromTE(tile, side);
        if (part != null) return part.getGridNode();
        return tile instanceof IGridHost host ? host.getGridNode(side) : null;
    }

    private boolean ready() {
        if (closed || !PortalConfig.meItemBusesThroughPortals
            || !PortalConfig.useThroughPortals
            || transfer.origin()
                .step(transfer.side(), 1)
                .tile() != null
            || part.getTile() != transfer.source()
            || part.getSide() != transfer.side()
            || Platform.getPartFromTE(transfer.source(), transfer.side()) != part
            || part.getGridNode() != node
            || !node.isActive()
            || node.getGrid() != grid
            || node.getWorld() != transfer.origin()
                .world()
            || node.getPlayerID() != owner
            || !MeNetworkLinks
                .permits(node, owner, importing ? SecurityPermissions.INJECT : SecurityPermissions.EXTRACT))
            return false;
        return receiver(transfer.target(), transfer.incoming()) == receiver
            && permits(importing ? SecurityPermissions.EXTRACT : SecurityPermissions.INJECT)
            && !closed;
    }

    private boolean permits(SecurityPermissions action) {
        return receiver == null || MeNetworkLinks.permits(receiver, owner, action);
    }

    protected boolean importing() {
        return importing;
    }

    protected boolean canReturn() {
        return permits(SecurityPermissions.INJECT);
    }

    protected boolean current() {
        return !closed && transfer.valid() && ready() && transfer.sameDevices();
    }

    /*
     * A native adaptor can retain its tile, chest partner and slot layout. Keep it only for one bus operation.
     */
    public MeBusInventory inventory(int flags) {
        if (closed || resolving) return null;
        resolving = true;
        try {
            var inventory = current() ? MeBusInventory.open(this, transfer, flags) : null;
            if (inventory == null) closed = true;
            return inventory;
        } finally {
            resolving = false;
        }
    }

    @Override
    public boolean valid() {
        return current();
    }

    @Override
    public boolean valid(Link route) {
        return route != null && route.face()
            .group()
            == transfer.link()
                .face()
                .group()
            && ready()
            && transfer.sameDevices();
    }

    @Override
    public void disconnect() {
        closed = true;
        ((Port) part).ipclassic$meLink(this, null);
    }
}
