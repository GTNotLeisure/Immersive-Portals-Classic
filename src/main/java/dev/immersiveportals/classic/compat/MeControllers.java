package dev.immersiveportals.classic.compat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.ForgeDirection;

import appeng.api.networking.IGrid;
import appeng.api.networking.IGridConnection;
import appeng.api.networking.IGridNode;
import appeng.api.networking.pathing.IPathingGrid;
import dev.immersiveportals.classic.api.PortalLinkProvider.Endpoint;
import dev.immersiveportals.classic.api.PortalStructure;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.mixins.late.AccessorPortalPathGrid;

public class MeControllers {

    public interface Controller {
    }

    private record Edge(Endpoint a, Endpoint b) {}

    private static final Map<IGridConnection, Edge> LINKS = new IdentityHashMap<>();
    private static final ThreadLocal<List<IGridNode>> CHECKING = ThreadLocal.withInitial(ArrayList::new);

    private MeControllers() {}

    public static boolean pair(Endpoint a, Endpoint b) {
        return a.tile() instanceof Controller && b.tile() instanceof Controller && a.world() != b.world();
    }

    private static Cell cell(Endpoint endpoint) {
        var tile = endpoint.tile();
        return new Cell(endpoint.world(), tile.xCoord, tile.yCoord, tile.zCoord);
    }

    public static boolean allows(Endpoint a, Endpoint b, IGridNode start, IGridNode end) {
        int player = start.getPlayerID();
        if (start.getMachine() != a.tile() || end.getMachine() != b.tile()
            || player != end.getPlayerID()
            || opening(a, b, player) == null) return false;
        // A security change on a controller away from the seam does not trigger an AE2 path recalculation.
        var anchor = cell(a);
        return sameOwner(start, anchor, b.world(), player)
            && (start.getGrid() == end.getGrid() || sameOwner(end, anchor, b.world(), player));
    }

    // PathGridCache uses instanceof. AE2's per-class tables, however, are indexed by the exact implementing type.
    private static boolean controllers(IGrid grid, List<IGridNode> result) {
        if (grid == null) return false;
        for (var type : grid.getMachinesClasses()) {
            if (!Controller.class.isAssignableFrom(type)) continue;
            for (var node : grid.getMachines(type)) {
                if (result.size() == 343 || node.getGrid() != grid) return false;
                result.add(node);
            }
        }
        return true;
    }

    private static boolean sameOwner(IGridNode first, Cell anchor, WorldServer other, int player) {
        /*
         * AE2 exposes live sets. Snapshot before tile callbacks and isolate any nested validation.
         */
        var nodes = CHECKING.get();
        if (!nodes.isEmpty()) nodes = new ArrayList<>();
        try {
            var grid = first.getGrid();
            if (!controllers(grid, nodes)) return false;
            boolean found = false;
            for (var node : nodes) {
                if (node.getGrid() != grid || node.getPlayerID() != player
                    || !(node.getMachine() instanceof TileEntity tile)
                    || tile.isInvalid()
                    || !(tile.getWorldObj() instanceof WorldServer world)
                    || node.getWorld() != world
                    || world != anchor.world() && world != other) return false;
                var actual = new Cell(world, tile.xCoord, tile.yCoord, tile.zCoord);
                if (actual.tile() != tile || !anchor.permits(actual)) return false;
                if (node == first) found = true;
            }
            return found && first.getGrid() == grid;
        } finally {
            nodes.clear();
        }
    }

    private static PortalStructure opening(Endpoint a, Endpoint b, int player) {
        var map = PortalStructure.between(cell(a), a.side(), cell(b), b.side());
        return map != null && MeNetworkLinks.owned(
            map.face()
                .group()
                .primary()
                .owner(),
            player) ? map : null;
    }

    public static void attach(IGridConnection connection, Endpoint a, Endpoint b) {
        LINKS.put(connection, new Edge(a, b));
        try {
            refresh(connection);
        } catch (RuntimeException | LinkageError error) {
            LINKS.remove(connection);
            connection.destroy();
            throw error;
        }
    }

    public static void detach(IGridConnection connection) {
        LINKS.remove(connection);
        refresh(connection);
    }

    // Removing a parallel connection need not move any nodes to a different grid.
    private static void refresh(IGridConnection connection) {
        var grid = connection.a()
            .getGrid();
        if (grid == null) return;
        IPathingGrid path = grid.getCache(IPathingGrid.class);
        if (path instanceof AccessorPortalPathGrid flags) {
            flags.ipclassic$controllerCheck(true);
            path.repath();
        }
    }

    /*
     * World and tile callbacks can disconnect a controller while its opening is being resolved.
     */
    private static IdentityHashMap<IGridConnection, Edge> connections(IGrid grid) {
        IdentityHashMap<IGridConnection, Edge> snapshot = null;
        for (var entry : LINKS.entrySet()) {
            var edge = entry.getKey();
            if (edge.a()
                .getGrid() != grid
                || edge.b()
                    .getGrid() != grid)
                continue;
            if (snapshot == null) snapshot = new IdentityHashMap<>(2);
            snapshot.put(edge, entry.getValue());
        }
        return snapshot;
    }

    /**
     * Null leaves an unrelated network alone. An empty map means the projection would be ambiguous or invalid.
     */
    public static Map<IGridNode, Cell> project(IGridNode first) {
        if (LINKS.isEmpty() || !(first.getMachine() instanceof Controller)) return null;
        var grid = first.getGrid();
        if (grid == null) return null;
        var links = connections(grid);
        if (links == null) return null;
        var anchorWorld = first.getWorld();
        PortalStructure slice = null;
        for (var ends : links.values()) {
            var local = ends.a.world() == anchorWorld ? ends.a : ends.b;
            if (local.world() != anchorWorld) return Map.of();
            var candidate = opening(local, local == ends.a ? ends.b : ends.a, first.getPlayerID());
            if (candidate == null || slice != null && !slice.sameLayer(candidate)) return Map.of();
            slice = candidate;
        }
        if (slice == null) return Map.of();
        var nodes = new ArrayList<IGridNode>();
        if (!controllers(grid, nodes)) return Map.of();
        var byNode = new IdentityHashMap<IGridNode, Cell>(nodes.size());
        var byCell = new HashMap<Cell, IGridNode>();
        for (var node : nodes) {
            if (!(node.getMachine() instanceof TileEntity tile) || !(tile instanceof Controller)
                || !(tile.getWorldObj() instanceof WorldServer world)
                || tile.isInvalid()
                || node.getWorld() != world
                || node.getPlayerID() != first.getPlayerID()) return Map.of();
            var actual = new Cell(world, tile.xCoord, tile.yCoord, tile.zCoord);
            var position = slice.project(actual);
            if (position == null || actual.tile() != tile || byCell.put(position, node) != null) return Map.of();
            byNode.put(node, position);
        }
        if (!byNode.containsKey(first)) return Map.of();
        for (var node : nodes) {
            var position = byNode.get(node);
            if (position == null || !valid(node, position, byCell)) return Map.of();
        }
        nodes.clear();
        if (first.getWorld() != anchorWorld || !controllers(grid, nodes) || nodes.size() != byNode.size())
            return Map.of();
        for (var node : nodes) if (!byNode.containsKey(node)) return Map.of();
        return links.equals(connections(grid)) ? byNode : Map.of();
    }

    private static boolean valid(IGridNode node, Cell position, Map<Cell, IGridNode> cells) {
        int axes = 0;
        for (var side : ForgeDirection.VALID_DIRECTIONS) {
            var neighbor = cells.get(position.step(side, 1));
            if (neighbor == null) continue;
            if (!connected(node, neighbor)) return false;
            if (side.offsetX + side.offsetY + side.offsetZ > 0 && cells.containsKey(position.step(side, -1))) axes++;
        }
        // TileController.onNeighborChange forbids opposite controller pairs along more than one axis.
        return axes <= 1;
    }

    private static boolean connected(IGridNode node, IGridNode other) {
        for (var edge : node.getConnections()) {
            if (edge.getOtherSide(node) != other) continue;
            if (node.getWorld() == other.getWorld()) {
                if (!edge.hasDirection()) return false;
                var from = (TileEntity) node.getMachine();
                var to = (TileEntity) other.getMachine();
                var side = edge.getDirection(node);
                return from.xCoord + side.offsetX == to.xCoord && from.yCoord + side.offsetY == to.yCoord
                    && from.zCoord + side.offsetZ == to.zCoord;
            }
            var registered = LINKS.get(edge);
            return registered != null && !edge.hasDirection()
                && (registered.a.tile() == node.getMachine() && registered.b.tile() == other.getMachine()
                    || registered.b.tile() == node.getMachine() && registered.a.tile() == other.getMachine());
        }
        return false;
    }
}
