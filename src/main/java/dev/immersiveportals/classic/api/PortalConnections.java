package dev.immersiveportals.classic.api;

import java.util.Objects;

import net.minecraft.init.Blocks;
import net.minecraft.util.MathHelper;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.ForgeDirection;

import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.compat.Protection;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.BlockPassage;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.server.PortalStreaming;
import dev.immersiveportals.classic.server.PortalTileLinks;
import dev.immersiveportals.classic.travel.NetherPortals;

public class PortalConnections {

    private static final double ERROR = 1.0e-6;
    private static final double GRID_ERROR = 1.0e-8;
    private static final int ACCESS = PortalFlags.VISIBLE | PortalFlags.TELEPORTABLE | PortalFlags.INTERACTABLE;

    private enum Route {
        ADJACENT,
        BLOCK,
        RETURN
    }

    private PortalConnections() {}

    /**
     * Register a connection protocol during mod initialization.
     */
    public static void register(PortalLinkProvider provider) {
        PortalTileLinks.register(Objects.requireNonNull(provider, "provider"));
    }

    public sealed interface Passage permits Link,Rejection {
    }

    public enum Rejection implements Passage {
        UNAVAILABLE,
        UNLOADED,
        NO_GATE,
        PARTIAL,
        CENTER,
        AMBIGUOUS,
        GRID,
        BLOCKED,
        RETURN
    }

    public record Link(PortalFace face, WorldServer world, int x, int y, int z, ForgeDirection direction)
        implements Passage {

        public PortalBlockRotation rotation() {
            return PortalConnections.rotation(face);
        }

        /*
         * Reopening the same geometry or reloading a dimension retires the previous route.
         */
        public boolean sameRoute(Link other) {
            return other != null && face == other.face
                && world == other.world
                && x == other.x
                && y == other.y
                && z == other.z
                && direction == other.direction;
        }

        private boolean returnsTo(Link back, WorldServer origin, int sx, int sy, int sz, ForgeDirection side) {
            return back != null && back.world == origin
                && back.x == sx
                && back.y == sy
                && back.z == sz
                && back.direction == side.getOpposite()
                && back.face.group() == face.group()
                && back.face.role() == face.role()
                    .paired();
        }
    }

    /**
     * The signed axis permutation used by wholeBlock, or null when the portal cannot rotate block data.
     */
    public static PortalBlockRotation rotation(PortalFace face) {
        var warp = face.portal()
            .warp();
        if (face.portal()
            .hasFlag(PortalFlags.MIRROR) || Math.abs(warp.scale() - 1) > GRID_ERROR) return null;
        var east = axis(warp.applyDirection(Vec3D.UNIT_X), true);
        var up = axis(warp.applyDirection(Vec3D.UNIT_Y), true);
        var south = axis(warp.applyDirection(Vec3D.UNIT_Z), true);
        if (east == null || up == null || south == null) return null;
        return new PortalBlockRotation(east, up, south);
    }

    /**
     * Returns null for a closed, ambiguous or non-grid-preserving route. Call from the server thread.
     */
    public static Link adjacent(WorldServer world, int x, int y, int z, ForgeDirection direction) {
        return resolve(world, x, y, z, direction, Route.ADJACENT) instanceof Link link ? link : null;
    }

    /**
     * A unit cube moving one block along an axis. Both openings must cover its complete projected footprint,
     * and travelling back through the paired face must recover the source cell. Occupancy and permissions
     * remain the caller's responsibility.
     */
    public static Link wholeBlock(WorldServer world, int x, int y, int z, ForgeDirection direction) {
        return inspect(world, x, y, z, direction) instanceof Link link ? link : null;
    }

    /**
     * Resolve both ends with the same checks as a piston. Never requests a chunk or loads a dimension.
     */
    public static Passage inspect(WorldServer world, int x, int y, int z, ForgeDirection direction) {
        var result = resolve(world, x, y, z, direction, Route.BLOCK);
        if (!(result instanceof Link link)) return result;
        var back = resolve(
            link.world(),
            link.x(),
            link.y(),
            link.z(),
            link.direction()
                .getOpposite(),
            Route.RETURN);
        return back instanceof Link reverse && link.returnsTo(reverse, world, x, y, z, direction) ? link
            : Rejection.RETURN;
    }

    private static Passage resolve(WorldServer world, int x, int y, int z, ForgeDirection direction, Route route) {
        if (world == null || direction == null
            || direction == ForgeDirection.UNKNOWN
            || !PortalConfig.useThroughPortals
            || world.captureBlockSnapshots
            || world.restoringBlockSnapshots) return Rejection.UNAVAILABLE;
        var source = new Cell(world, x, y, z);
        if (!source.loaded()) return PortalStreaming.tickets()
            .isLive(world) ? Rejection.UNLOADED : Rejection.UNAVAILABLE;
        var registry = PortalRegistry.get(world);
        if (registry.groups()
            .isEmpty()) return Rejection.NO_GATE;
        var from = new Vec3D(x + 0.5, y + 0.5, z + 0.5);
        var step = new Vec3D(direction.offsetX, direction.offsetY, direction.offsetZ);
        var to = from.add(step);
        boolean whole = route != Route.ADJACENT;
        double error = whole ? GRID_ERROR : ERROR;
        PortalFace first = null;
        double t = 0;
        boolean startsOnFace = false;
        for (var candidate : registry.nearby(world.provider.dimensionId, from, whole ? 1.25 : 1)) {
            var portal = candidate.portal();
            if (whole) {
                var coverage = BlockPassage.coverage(portal, from, step);
                if (coverage == BlockPassage.Coverage.NONE) {
                    if (Math.abs(portal.signedDistance(from)) <= GRID_ERROR && portal.normalAt(from)
                        .dot(step) < -GRID_ERROR && portal.projectsInside(from)) {
                        startsOnFace = true;
                    }
                    continue;
                }
                if (coverage != BlockPassage.Coverage.FULL) {
                    if (Math.abs(portal.signedDistance(from)) <= GRID_ERROR
                        || Math.abs(portal.signedDistance(to)) <= GRID_ERROR) return Rejection.CENTER;
                    return Rejection.PARTIAL;
                }
            } else {
                double fraction = portal.crossingFraction(from, to, ERROR);
                if (!Double.isFinite(fraction)) continue;
                t = fraction;
            }
            if (first != null) return Rejection.AMBIGUOUS;
            first = candidate;
        }
        if (startsOnFace) return first == null ? Rejection.CENTER : Rejection.AMBIGUOUS;
        if (first == null) return Rejection.NO_GATE;
        if (!first.group()
            .twoWay()) return Rejection.UNAVAILABLE;
        var portal = first.portal();
        var warp = portal.warp();
        if (!portal.hasFlag(ACCESS) || portal.hasFlag(PortalFlags.MIRROR)
            || portal.hasFlag(PortalFlags.CLOSING)
            || whole && portal.hasFlag(PortalFlags.END_FRAME)
            || portal.hasFlag(PortalFlags.PLAYER_SPECIFIC)) return Rejection.UNAVAILABLE;
        var outgoing = axis(warp.applyDirection(step), whole);
        if (Math.abs(warp.scale() - 1) > error || !whole && portal.normalAt(from.lerp(to, t))
            .dot(step) > -1 + ERROR
            || outgoing == null
            || direction.offsetX == 0 && axis(warp.applyDirection(Vec3D.UNIT_X), whole) == null
            || direction.offsetY == 0 && axis(warp.applyDirection(Vec3D.UNIT_Y), whole) == null
            || direction.offsetZ == 0 && axis(warp.applyDirection(Vec3D.UNIT_Z), whole) == null) return Rejection.GRID;
        double offset = whole ? portal.signedDistance(to) : t - 1;
        boolean centered = Math.abs(offset) <= error;
        if (whole && centered != portal.hasFlag(PortalFlags.FRAME_BOUND)) return Rejection.CENTER;
        if (!whole && !centered && Math.abs(offset + 0.5) > ERROR) return Rejection.GRID;
        var target = warp.applyPoint(to);
        int tx = MathHelper.floor_double(target.x());
        int ty = MathHelper.floor_double(target.y());
        int tz = MathHelper.floor_double(target.z());
        if (target.distanceSquaredTo(new Vec3D(tx + 0.5, ty + 0.5, tz + 0.5)) > error * error) return Rejection.GRID;
        int dimension = Integer.parseInt(portal.targetDimension());
        if (dimension == -1 && !world.func_73046_m()
            .getAllowNether()) return Rejection.UNAVAILABLE;
        var exit = Cell.findLoaded(dimension, tx, ty, tz);
        if (exit == null) return Rejection.UNLOADED;
        var destination = exit.world();
        if (destination.captureBlockSnapshots || destination.restoringBlockSnapshots) return Rejection.UNAVAILABLE;
        if (centered) {
            long revision = registry.revision();
            // An obsidian frame has an empty light cell on both planes. Skip those two cells symmetrically.
            int sx = x + direction.offsetX;
            int sy = y + direction.offsetY;
            int sz = z + direction.offsetZ;
            // While checking the return route the moving tile is on the other side of the connection.
            if (!new Cell(world, sx, sy, sz).loaded() || !clearPlane(world, sx, sy, sz, route != Route.RETURN)
                || !exit.loaded()
                || !clearPlane(destination, tx, ty, tz, route == Route.RETURN)) return Rejection.BLOCKED;
            if (revision != registry.revision() || world.captureBlockSnapshots
                || world.restoringBlockSnapshots
                || destination.captureBlockSnapshots
                || destination.restoringBlockSnapshots) return Rejection.UNAVAILABLE;
            tx += outgoing.offsetX;
            ty += outgoing.offsetY;
            tz += outgoing.offsetZ;
            if (!source.loaded() || !new Cell(destination, tx, ty, tz).loaded()) return Rejection.UNLOADED;
        }
        if (destination == world && x == tx && y == ty && z == tz) return Rejection.RETURN;
        return new Link(first, destination, tx, ty, tz, outgoing);
    }

    private static boolean clearPlane(WorldServer world, int x, int y, int z, boolean moving) {
        return moving && world.getBlock(x, y, z) == Blocks.piston_extension || world.isAirBlock(x, y, z);
    }

    /**
     * A reciprocal, unobstructed route for block automation. Never grants player access.
     */
    public static Link open(WorldServer world, int x, int y, int z, ForgeDirection direction) {
        var route = adjacent(world, x, y, z, direction);
        if (route == null) return null;
        var back = route.direction()
            .getOpposite();
        var target = route.world();
        int tx = route.x(), ty = route.y(), tz = route.z();
        var opposite = adjacent(target, tx, ty, tz, back);
        if (!route.returnsTo(opposite, world, x, y, z, direction)) return null;
        return clear(world, x, y, z, direction, route);
    }

    /*
     * A structure may span a tilted or curved surface only with an exact, reciprocal block map.
     */
    public static Link structure(Cell cell, ForgeDirection side) {
        var route = wholeBlock(cell.world(), cell.x(), cell.y(), cell.z(), side);
        if (route == null || route.world() == cell.world()) return null;
        var from = new Vec3D(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5);
        var step = new Vec3D(side.offsetX, side.offsetY, side.offsetZ);
        if (!BlockPassage.withinLayer(
            route.face()
                .portal(),
            from,
            step)) return null;
        return clear(cell.world(), cell.x(), cell.y(), cell.z(), side, route);
    }

    private static Link clear(WorldServer world, int x, int y, int z, ForgeDirection direction, Link route) {
        var registry = PortalRegistry.get(world);
        long revision = registry.revision();
        var target = route.world();
        int tx = route.x(), ty = route.y(), tz = route.z();
        if (!empty(world, x, y, z, direction) || !empty(
            target,
            tx,
            ty,
            tz,
            route.direction()
                .getOpposite())
            || !NetherPortals.intact(
                route.face()
                    .group())
            || !Protection.allowLink(world, x, z, target, tx, tz)
            || registry.revision() != revision
            || !registry.current(route.face())
            || world.captureBlockSnapshots
            || world.restoringBlockSnapshots
            || target.captureBlockSnapshots
            || target.restoringBlockSnapshots
            || !new Cell(world, x, y, z).loaded()
            || !new Cell(target, tx, ty, tz).loaded()) return null;
        return route;
    }

    private static boolean empty(WorldServer world, int x, int y, int z, ForgeDirection direction) {
        int nx = x + direction.offsetX;
        int ny = y + direction.offsetY;
        int nz = z + direction.offsetZ;
        return new Cell(world, nx, ny, nz).loaded() && world.isAirBlock(nx, ny, nz);
    }

    private static ForgeDirection axis(Vec3D vector, boolean whole) {
        for (var side : ForgeDirection.VALID_DIRECTIONS) {
            double dot = vector.x() * side.offsetX + vector.y() * side.offsetY + vector.z() * side.offsetZ;
            if (dot >= 1 - ERROR * ERROR && (!whole || Math.abs(vector.x() - side.offsetX) <= GRID_ERROR
                && Math.abs(vector.y() - side.offsetY) <= GRID_ERROR
                && Math.abs(vector.z() - side.offsetZ) <= GRID_ERROR)) return side;
        }
        return null;
    }
}
