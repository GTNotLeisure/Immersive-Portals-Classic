package dev.immersiveportals.classic.compat;

import java.util.Map;
import java.util.UUID;

import net.minecraft.server.MinecraftServer;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.common.util.ForgeDirection;

import appeng.api.AEApi;
import appeng.api.config.SecurityPermissions;
import appeng.api.exceptions.FailedConnection;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridConnection;
import appeng.api.networking.IGridHost;
import appeng.api.networking.IGridNode;
import appeng.api.networking.security.ISecurityGrid;
import appeng.api.networking.security.ISecurityProvider;
import appeng.api.parts.IPartHost;
import dev.immersiveportals.classic.api.PortalConnections;
import dev.immersiveportals.classic.api.PortalLinkProvider;
import dev.immersiveportals.classic.config.PortalConfig;

public class MeNetworkLinks implements PortalLinkProvider {

    @Override
    public boolean structureEndpoint(Endpoint endpoint) {
        return PortalConfig.connectMeNetworks && Mods.aeSupported()
            && endpoint.tile() instanceof MeControllers.Controller;
    }

    @Override
    public Binding connect(Endpoint source, Endpoint target) {
        if (PortalConfig.meItemBusesThroughPortals && Mods.aeSupported()) {
            var bus = MeItemBus.connect(source, target);
            if (bus != null) return bus;
        }
        if (!PortalConfig.connectMeNetworks) return null;
        var a = node(source);
        if (a == null) return null;
        var b = node(target);
        if (!compatible(a, b) || connected(a, b)) return null;
        boolean controllers = Mods.aeSupported() && MeControllers.pair(source, target);
        if (controllers ? !MeControllers.allows(source, target, a, b) : !owned(source, a.getPlayerID(), null))
            return null;
        try {
            var edge = AEApi.instance()
                .createGridConnection(a, b);
            if (controllers) MeControllers.attach(edge, source, target);
            return new GridLink(source, target, a, b, edge, controllers);
        } catch (FailedConnection denied) {
            return null;
        }
    }

    private static IGridNode node(Endpoint endpoint) {
        var tile = endpoint.tile();
        if (!(tile instanceof IGridHost host) || tile.isInvalid() || tile.getWorldObj() != endpoint.world())
            return null;
        var side = endpoint.side();
        var node = host.getGridNode(side);
        if (!registered(node) || node.getConnectedSides()
            .contains(side)) return null;
        if (tile instanceof IPartHost parts) {
            if (parts.getTile() != tile || parts.isBlocked(side)) return null;
            var part = parts.getPart(side);
            if (part != null) {
                if (part.getExternalFacingNode() != node) return null;
            } else {
                var cable = parts.getPart(ForgeDirection.UNKNOWN);
                if (cable == null || cable.getGridNode() != node) return null;
            }
        }
        var block = node.getGridBlock();
        if (block == null || !block.isWorldAccessible()
            || !block.getConnectableSides()
                .contains(side))
            return null;
        var location = block.getLocation();
        return location != null && location.getWorld() == endpoint.world()
            && node.getWorld() == endpoint.world()
            && location.x == tile.xCoord
            && location.y == tile.yCoord
            && location.z == tile.zCoord ? node : null;
    }

    private static boolean registered(IGridNode node) {
        return node != null && node.getGrid() != null
            && node.getMachine() != null
            && node.getGrid()
                .getMachines(
                    node.getMachine()
                        .getClass())
                .contains(node);
    }

    private static boolean owned(Endpoint source, int player, PortalConnections.Link link) {
        if (link == null) {
            var tile = source.tile();
            link = PortalConnections.open(source.world(), tile.xCoord, tile.yCoord, tile.zCoord, source.side());
        }
        return link != null && owned(
            link.face()
                .group()
                .primary()
                .owner(),
            player);
    }

    public static boolean owned(UUID owner, int player) {
        if (owner == null || player < 0) return false;
        var players = AEApi.instance()
            .registries()
            .players();
        var online = players.findPlayer(player);
        if (online != null) return owner.equals(online.getUniqueID());
        var server = MinecraftServer.getServer();
        if (server == null) return false;
        var profile = server.func_152358_ax()
            .func_152652_a(owner);
        return profile != null && players.getID(profile) == player;
    }

    /**
     * A native multiblock element can also be an ME device. Its own grid keeps authority over the device.
     */
    public static boolean structureAccess(TileEntity tile, Object participant, UUID owner, Map<Object, Integer> grids) {
        // Every GT base tile exposes IGridHost. Only actual ME machines behind it own a node.
        if (!(participant instanceof IGridHost host)) return true;
        IGridNode previous = null;
        for (var side : ForgeDirection.VALID_DIRECTIONS) {
            var node = host.getGridNode(side);
            if (node == null || node == previous) continue;
            if (!registered(node)) return false;
            var block = node.getGridBlock();
            var position = block == null || !block.isWorldAccessible() ? null : block.getLocation();
            if (position == null || position.x != tile.xCoord
                || position.y != tile.yCoord
                || position.z != tile.zCoord
                || position.getWorld() != tile.getWorldObj()
                || node.getWorld() != tile.getWorldObj()) return false;
            var grid = node.getGrid();
            int player = node.getPlayerID();
            if (grid == null || player < 0) return false;
            if (grids == null || grids.getOrDefault(grid, -1) != player) {
                if (!owned(owner, player) || security(grid, player) < 0) return false;
                if (grids != null) grids.put(grid, player);
            }
            previous = node;
        }
        return previous != null;
    }

    private static boolean compatible(IGridNode a, IGridNode b) {
        if (b == null || a == b
            || a.getPlayerID() < 0
            || a.getPlayerID() != b.getPlayerID()
            || !a.getGridBlock()
                .getGridColor()
                .matches(
                    b.getGridBlock()
                        .getGridColor()))
            return false;
        int first = security(a.getGrid(), a.getPlayerID());
        if (first < 0 || a.getGrid() == b.getGrid()) return first >= 0;
        int second = security(b.getGrid(), b.getPlayerID());
        return second >= 0 && first + second <= 1;
    }

    // Two providers disable AE2's security cache when their grids merge. Refuse that case before creating an edge.
    private static int security(IGrid grid, int player) {
        return security(grid, player, null);
    }

    protected static boolean permits(IGridNode node, int player, SecurityPermissions operation) {
        return registered(node) && security(node.getGrid(), player, operation) >= 0;
    }

    private static int security(IGrid grid, int player, SecurityPermissions operation) {
        if (grid == null) return -1;
        int count = 0;
        for (var type : grid.getMachinesClasses()) {
            if (!ISecurityProvider.class.isAssignableFrom(type)) continue;
            for (var node : grid.getMachines(type)) {
                if (++count > 1 || !(node.getMachine() instanceof ISecurityProvider provider)) return -1;
                if (provider.getOwner() == player) continue;
                ISecurityGrid cache = grid.getCache(ISecurityGrid.class);
                if (cache == null || !cache.isAvailable()) return -1;
                /*
                 * A bus requests one operation. Merged grids trust a MachineSource for both kinds of transfer.
                 */
                if (operation != null) {
                    if (!cache.hasPermission(player, operation)) return -1;
                } else if (!cache.hasPermission(player, SecurityPermissions.BUILD)
                    || !cache.hasPermission(player, SecurityPermissions.INJECT)
                    || !cache.hasPermission(player, SecurityPermissions.EXTRACT)) return -1;
            }
        }
        return count;
    }

    private static boolean connected(IGridNode a, IGridNode b) {
        for (var edge : a.getConnections()) {
            if (edge.getOtherSide(a) == b) return true;
        }
        return false;
    }

    private record GridLink(Endpoint source, Endpoint target, IGridNode a, IGridNode b, IGridConnection edge,
        boolean controllers) implements Binding {

        @Override
        public boolean valid() {
            return valid(null);
        }

        @Override
        public boolean valid(PortalConnections.Link route) {
            return PortalConfig.connectMeNetworks && a == node(source)
                && b == node(target)
                && a.getGrid() == b.getGrid()
                && compatible(a, b)
                && (controllers ? MeControllers.allows(source, target, a, b) : owned(source, a.getPlayerID(), route))
                && !edge.hasDirection()
                && edge.getOtherSide(a) == b
                && attached(a)
                && attached(b);
        }

        private boolean attached(IGridNode node) {
            for (var connection : node.getConnections()) {
                if (connection == edge) return true;
            }
            return false;
        }

        @Override
        public void disconnect() {
            try {
                if (controllers) MeControllers.detach(edge);
            } finally {
                if (attached(a) || attached(b)) edge.destroy();
            }
        }
    }
}
