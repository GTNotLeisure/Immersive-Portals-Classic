package dev.immersiveportals.classic.server;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.tileentity.TileEntityPiston;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.ForgeDirection;

import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalConnections;
import dev.immersiveportals.classic.api.PortalConnections.Link;
import dev.immersiveportals.classic.api.PortalConnections.Rejection;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.compat.PistonBlocks;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.travel.PortalTravel;

public class PortalPistonBatch {

    private static final ThreadLocal<PortalPistonBatch> ACTIVE = new ThreadLocal<>();
    private static final Set<PortalPistonBatch> PENDING = new LinkedHashSet<>();
    private final Cell piston;
    private final ForgeDirection direction;
    private final long started;
    private final List<Member> tiles = new ArrayList<>();
    private final List<PortalPiston> routes = new ArrayList<>();
    private List<Link> targets = List.of();
    private List<Integer> changes;
    private int current = -1;
    private boolean ready;
    private boolean approved;
    private boolean rejected;
    private boolean transferred;
    private long openedAt = -1;

    private record Member(TileEntityPiston tile, int orientation, boolean extending) {

        private boolean matches(PortalPiston route, WorldServer world, boolean retired) {
            float progress = tile.func_145860_a(1);
            return tile.getWorldObj() == world && tile.getPistonOrientation() == orientation
                && tile.isExtending() == extending
                && tile.isInvalid() == retired
                && (retired ? progress == 1 : progress >= 0 && progress <= 1)
                && route
                    .matches(tile.xCoord, tile.yCoord, tile.zCoord, tile.getStoredBlockID(), tile.getBlockMetadata());
        }
    }

    private PortalPistonBatch(Cell piston, ForgeDirection direction) {
        this.piston = piston;
        this.direction = direction;
        started = PortalRegistry.get(piston.world())
            .revision();
    }

    public static boolean move(WorldServer source, int x, int y, int z, int event, int side,
        BooleanSupplier nativeEvent) {
        var previous = ACTIVE.get();
        var facing = ForgeDirection.getOrientation(side);
        var batch = PortalConfig.useThroughPortals && !source.captureBlockSnapshots
            && !source.restoringBlockSnapshots
            && facing != ForgeDirection.UNKNOWN
            && (event == 0 || event == 1)
            && PortalRegistry.get(source)
                .hasFaces(source.provider.dimensionId)
                    ? new PortalPistonBatch(new Cell(source, x, y, z), event == 0 ? facing : facing.getOpposite())
                    : null;
        if (previous == null && batch == null) return nativeEvent.getAsBoolean();
        ACTIVE.set(batch);
        boolean moved;
        try {
            moved = nativeEvent.getAsBoolean();
        } finally {
            if (previous == null) ACTIVE.remove();
            else ACTIVE.set(previous);
        }
        if (moved && batch != null) batch.capture();
        return moved;
    }

    public static PortalPistonBatch join(TileEntityPiston tile) {
        var batch = ACTIVE.get();
        if (batch != null) batch.tiles.add(new Member(tile, tile.getPistonOrientation(), tile.isExtending()));
        return batch;
    }

    /*
     * Find the leading payload by position since vanilla and EFR may create the moving tiles in opposite orders.
     */
    private Member front() {
        if (tiles.size() < 2) return null;
        Member front = null;
        for (var member : tiles) {
            if (!member.extending() || member.orientation() != direction.ordinal()) return null;
            var tile = member.tile();
            int x = tile.xCoord - piston.x(), y = tile.yCoord - piston.y(), z = tile.zCoord - piston.z();
            int distance = x * direction.offsetX + y * direction.offsetY + z * direction.offsetZ;
            if (distance < 2 || distance > tiles.size() + 1
                || x != direction.offsetX * distance
                || y != direction.offsetY * distance
                || z != direction.offsetZ * distance) return null;
            if (distance == tiles.size() + 1) front = member;
        }
        return front;
    }

    /*
     * Only the front may leave a straight line. The other strokes must stay local and free of sticky attachments.
     */
    private boolean independent(Member front) {
        for (var member : tiles) {
            var tile = member.tile();
            if (PistonBlocks.sticky(tile.getStoredBlockID(), tile.getBlockMetadata())) return false;
            if (member == front) continue;
            var cell = new Cell(piston.world(), tile.xCoord, tile.yCoord, tile.zCoord);
            if (tile.getClass() != TileEntityPiston.class || tile.func_145860_a(1) != 0 || cell.tile() != tile)
                return false;
            var from = cell.step(direction, -1);
            if (PortalConnections.inspect(from.world(), from.x(), from.y(), from.z(), direction) != Rejection.NO_GATE)
                return false;
        }
        return true;
    }

    private void capture() {
        if (rejected || tiles.isEmpty() || !piston.loaded()) return;
        try {
            var front = front();
            for (var member : tiles) {
                if (front != null && member != front) continue;
                var tile = member.tile();
                if (tile.getWorldObj() != piston.world()) return;
                var route = PortalPiston.capture(tile);
                // EFR can represent a pull as an extending tile with the inverse orientation.
                if (route == null || route.movement() != direction
                    || !member.matches(route, piston.world(), false)
                    || !routes.isEmpty() && route.face() != routes.get(0)
                        .face())
                    return;
                routes.add(route);
            }
            if (front != null) {
                if (!independent(front)) return;
                tiles.clear();
                tiles.add(front);
            }
            var group = routes.get(0)
                .face()
                .group();
            openedAt = PortalRegistry.get(piston.world())
                .revision(group.id());
            ready = openedAt >= 0 && openedAt <= started && live();
        } catch (RuntimeException | LinkageError ex) {
            ImmersivePortals.LOG.warn("Portal piston movement check failed at {}", piston, ex);
        }
    }

    public boolean carries(TileEntityPiston tile) {
        return openedAt >= 0 && openedAt <= started
            && (tiles.size() != 1 || tiles.get(0)
                .tile() == tile);
    }

    /*
     * Run placement hooks while a listener breaking the source can still retrieve its native drops.
     */
    public void retiring(TileEntityPiston tile) {
        if (!rejected && ready && current == -1) {
            for (int i = 0; i < tiles.size(); i++) {
                var member = tiles.get(i);
                if (member.tile() != tile) continue;
                var world = piston.world();
                var cell = new Cell(world, tile.xCoord, tile.yCoord, tile.zCoord);
                if (!live() || !cell.loaded()
                    || !member.matches(routes.get(i), world, false)
                    || tile.func_145860_a(1) != 1
                    || cell.tile() != tile
                    || world.getBlock(cell.x(), cell.y(), cell.z()) != Blocks.piston_extension) break;
                current = i;
                ready = false;
                transferred = false;
                if (!approved) {
                    try {
                        if (!preflight()) rejected = true;
                    } catch (RuntimeException | LinkageError ex) {
                        rejected = true;
                        ImmersivePortals.LOG.warn("Portal piston placement check failed at {}", piston, ex);
                    }
                }
                return;
            }
        }
        rejected = true;
    }

    public PortalPiston landing(WorldServer source, TileEntityPiston tile, int x, int y, int z, Block block, int meta) {
        if (rejected || targets.isEmpty()
            || current < 0
            || source != piston.world()
            || tile != tiles.get(current)
                .tile()
            || !routes.get(current)
                .matches(x, y, z, block, meta)) {
            rejected = true;
            return null;
        }
        /*
         * A later hook or the first native removal can change any approved destination.
         */
        try {
            if (!approved) {
                for (int i = 0; i < targets.size(); i++) {
                    if (i != current && !targets.get(i)
                        .equals(inspect(i, false))) {
                        rejected = true;
                        return null;
                    }
                }
            }
            approved = targets.get(current)
                .equals(inspect(current, true)) && !rejected;
        } catch (RuntimeException | LinkageError ex) {
            approved = false;
            ImmersivePortals.LOG.warn("Portal piston placement check failed at {}", piston, ex);
        }
        if (!approved) rejected = true;
        return approved ? routes.get(current) : null;
    }

    public boolean permits(PortalPiston route, Link target) {
        return !rejected && approved
            && !ready
            && current >= 0
            && target != null
            && route.face() == target.face()
            && routes.get(current) == route
            && targets.get(current)
                .equals(target)
            && live()
            && PortalSignals.ready(target.world(), target.x(), target.y(), target.z());
    }

    private boolean live() {
        if (rejected || !PortalConfig.useThroughPortals || !piston.loaded() || !PortalTravel.active(piston.world()))
            return false;
        var group = routes.get(0)
            .face()
            .group();
        var registry = PortalRegistry.get(piston.world());
        return registry.find(group.id()) == group && registry.revision(group.id()) == openedAt;
    }

    public void abort() {
        rejected = true;
    }

    public void transferred() {
        transferred = true;
    }

    /*
     * Bit 16 defers EFR observer notifications until the matching physics update.
     */
    public int flags(int immediate) {
        return routes.size() > 1 ? 2 | 16 : immediate;
    }

    public void placed() {
        transferred = true;
        if (routes.size() == 1) {
            routes.get(current)
                .notifyLanding(piston.world(), targets.get(current), false);
            return;
        }
        if (changes == null) {
            changes = new ArrayList<>(routes.size());
            PENDING.add(this);
        }
        changes.add(current);
    }

    public boolean finish() {
        current = -1;
        ready = transferred && !rejected;
        if (changes != null && (!ready || changes.size() == routes.size())) deliver();
        return transferred;
    }

    private void deliver() {
        if (!PENDING.remove(this)) return;
        var placed = changes;
        changes = null;
        for (int index : placed) {
            var route = routes.get(index);
            try {
                route.notifyLanding(piston.world(), targets.get(index), true);
            } catch (RuntimeException | LinkageError failure) {
                PortalSignals.report(piston.world().provider.dimensionId, route.x(), route.y(), route.z(), failure);
            }
        }
    }

    /*
     * A sibling removed or unloaded during the stroke may never receive another tile tick.
     */
    public static void flush() {
        if (!PENDING.isEmpty()) {
            for (var batch : List.copyOf(PENDING)) batch.deliver();
        }
    }

    public static void clear() {
        PENDING.clear();
    }

    private boolean preflight() {
        var proposed = new ArrayList<Link>(routes.size());
        for (int i = 0; i < routes.size(); i++) {
            var target = inspect(i, false);
            if (target == null || proposed.contains(target)) return false;
            proposed.add(target);
        }
        for (int i = 0; i < routes.size(); i++) {
            var target = proposed.get(i);
            // A previous listener can unload or fill the next cell before it even receives a PlaceEvent.
            if (!live() || i > 0 && !target.equals(inspect(i, false))
                || !routes.get(i)
                    .propose(target)
                || !target.equals(inspect(i, false))) return false;
        }
        targets = List.copyOf(proposed);
        return true;
    }

    private Link inspect(int index, boolean retired) {
        var member = tiles.get(index);
        var route = routes.get(index);
        if (!live() || !member.matches(route, piston.world(), retired)) return null;
        var target = route.destination(piston, routes.get(current), retired ? null : member.tile());
        return target != null && live() && member.matches(route, piston.world(), retired) ? target : null;
    }
}
