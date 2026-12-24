package dev.immersiveportals.classic.frameless;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import net.minecraft.block.Block;
import net.minecraft.block.BlockBush;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.ForgeDirection;

import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.compat.Protection;
import dev.immersiveportals.classic.editor.PlacementSpace;
import dev.immersiveportals.classic.editor.PlacementSpace.Cell;
import dev.immersiveportals.classic.editor.WandGeometry.Opening;
import dev.immersiveportals.classic.frameless.DoorReply.Status;
import dev.immersiveportals.classic.portal.LoadedRay;

public class DoorSpace {

    private static final PlacementSpace UNKNOWN = new PlacementSpace(List.of(), true, false);

    private static final Support LANDING = new Support(new int[] { 2, 2, 2, 2, 2 }, 25);
    private static final Support[][] FOOTPRINTS = footprints();

    private DoorSpace() {}

    private record Support(int[] rows, int area) {}

    /*
     * Fractional placement distributes the same footprint area across neighboring cells.
     */
    private static Support[][] footprints() {
        var areas = new Support[16][13];
        for (int w = 3; w <= 15; w += 2) {
            double rx = .8 * (w * .5 + 1.5);
            for (int h = 3; h <= 12; h++) {
                double ry = .8 * (h * .5 + 1.5);
                int depth = (int) ry;
                var rows = new int[2 * depth + 1];
                int total = 0;
                for (int j = -depth; j <= depth; j++) {
                    int half = (int) rx;
                    while (half > 0 && half * half / (rx * rx) + j * j / (ry * ry) > 1) half--;
                    rows[j + depth] = half;
                    total += half * 2 + 1;
                }
                areas[w][h] = new Support(rows, total);
            }
        }
        return areas;
    }

    public static PlacementSpace inspect(World world, DoorSite site, DoorSettings settings, boolean centered,
        Iterable<PortalFace> nearby, UUID replacing) {
        if (world == null || site == null || !site.valid() || site.dimension() != world.provider.dimensionId)
            return UNKNOWN;
        var shape = site.shape(settings, centered, false);
        var frame = site.frame(settings, centered);
        var obstructions = new ArrayList<Cell>();
        var scan = new Scan(world, site, null, obstructions);
        new DoorFootprint(site, settings, centered).visit(scan);
        boolean overlap = PlacementSpace.overlaps(Opening.at(frame, shape), nearby, replacing);
        return new PlacementSpace(obstructions, scan.unknown, overlap);
    }

    public static Status validate(WorldServer world, EntityPlayerMP player, DoorSite site, DoorSettings settings,
        boolean centered, Iterable<PortalFace> nearby, UUID replacing) {
        return check(world, player, site, settings, centered, nearby, replacing);
    }

    /**
     * Predict a landing using loaded geometry only. Claims and the final placement stay on the server.
     */
    public static Status landing(World world, DoorSite site, DoorSettings settings, boolean centered,
        Iterable<PortalFace> nearby) {
        if (!site.valid() || site.dimension() != world.provider.dimensionId) return Status.WORLD;
        var result = check(world, null, site, settings, centered, nearby, null);
        if (result == Status.OK && site.horizontal() && !flat(world, site, settings, false)) return Status.BLOCKED;
        return result;
    }

    private static Status check(World world, EntityPlayerMP player, DoorSite site, DoorSettings settings,
        boolean centered, Iterable<PortalFace> nearby, UUID replacing) {
        var scan = new Scan(world, site, player, null);
        new DoorFootprint(site, settings, centered).visit(scan);
        if (scan.denied) return Status.DENIED;
        if (scan.unknown) return Status.UNLOADED;
        if (scan.blocked || site.mounted() && !site.horizontal() && !wall(world, site, settings)) return Status.BLOCKED;
        var opening = Opening.at(site.frame(settings, centered), site.shape(settings, centered, false));
        return PlacementSpace.overlaps(opening, nearby, replacing) ? Status.OVERLAP : Status.OK;
    }

    private static class Scan implements DoorFootprint.Visitor {

        private final World world;
        private final DoorSite site;
        private final EntityPlayerMP player;
        private final List<Cell> occupied;
        private final List<AxisAlignedBB> boxes = new ArrayList<>();
        private boolean unknown;
        private boolean denied;
        private boolean blocked;

        private Scan(World world, DoorSite site, EntityPlayerMP player, List<Cell> occupied) {
            this.world = world;
            this.site = site;
            this.player = player;
            this.occupied = occupied;
        }

        @Override
        public boolean visit(int x, int y, int z) {
            var n = site.face();
            if (!loaded(x, y, z) || site.mounted() && !loaded(x - n.offsetX, y - n.offsetY, z - n.offsetZ)) {
                unknown = true;
                return occupied != null;
            }
            if (player != null) {
                var server = (WorldServer) world;
                if (!allowed(server, player, x, y, z)
                    || site.mounted() && !allowed(server, player, x - n.offsetX, y - n.offsetY, z - n.offsetZ)) {
                    denied = true;
                    return false;
                }
            }
            if (clear(world, x, y, z, site.mounted(), boxes)) return true;
            blocked = true;
            if (occupied == null) return false;
            occupied.add(new Cell(x, y, z));
            return true;
        }

        private boolean loaded(int x, int y, int z) {
            return LoadedRay.present(world, x, y, z);
        }
    }

    private static boolean allowed(WorldServer world, EntityPlayerMP player, int x, int y, int z) {
        return world.blockExists(x, y, z) && Protection.allowUse(player, world, x, y, z)
            && Protection.allowEdit(player, world, x, y, z)
            && Protection.allowItem(player, world, x, z);
    }

    private static boolean solid(World world, int x, int y, int z, Block block, List<AxisAlignedBB> boxes) {
        boxes.clear();
        var cell = AxisAlignedBB.getBoundingBox(x, y, z, x + 1, y + 1, z + 1);
        block.addCollisionBoxesToList(world, x, y, z, cell, boxes, null);
        return !boxes.isEmpty();
    }

    public static boolean clear(World world, int x, int y, int z, boolean mounted, List<AxisAlignedBB> boxes) {
        if (!world.blockExists(x, y, z)) return false;
        try {
            if (world.isAirBlock(x, y, z)) return true;
            var block = world.getBlock(x, y, z);
            if (block.getMaterial()
                .isLiquid() || block.hasTileEntity(world.getBlockMetadata(x, y, z))
                || solid(world, x, y, z, block, boxes)) return false;
            return !mounted || block.isReplaceable(world, x, y, z) || block instanceof BlockBush;
        } catch (RuntimeException | LinkageError unknownCollision) {
            return false;
        }
    }

    public static boolean backing(World world, int x, int y, int z, List<AxisAlignedBB> boxes) {
        if (!world.blockExists(x, y, z)) return false;
        try {
            if (world.isAirBlock(x, y, z)) return false;
            var block = world.getBlock(x, y, z);
            return !block.getMaterial()
                .isLiquid() && solid(world, x, y, z, block, boxes);
        } catch (RuntimeException | LinkageError unknownCollision) {
            return false;
        }
    }

    public static boolean sturdy(World world, int x, int y, int z, ForgeDirection face) {
        if (!world.blockExists(x, y, z)) return false;
        try {
            return !world.getBlock(x, y, z)
                .getMaterial()
                .isLiquid() && world.isSideSolid(x, y, z, face, false);
        } catch (RuntimeException | LinkageError unknownSupport) {
            return false;
        }
    }

    private static double coverage(int half, double distance) {
        return Math.max(0, Math.min(1, half + 1 - Math.abs(distance)));
    }

    public static boolean wall(World world, DoorSite site, DoorSettings settings) {
        var face = site.face();
        double center = site.shiftX() * face.offsetZ - site.shiftZ() * face.offsetX;
        int half = settings.width() / 2;
        int first = (int) Math.floor(center) - half, last = (int) Math.ceil(center) + half;
        double area = settings.width() * settings.height();
        double backed = 0, missing = 0;
        var boxes = new ArrayList<AxisAlignedBB>();
        for (int j = 0; j < settings.height(); j++) {
            for (int i = first; i <= last; i++) {
                int x = site.x() - face.offsetX + i * face.offsetZ;
                int z = site.z() - face.offsetZ - i * face.offsetX;
                double weight = coverage(half, i - center);
                if (backing(world, x, site.y() + j, z, boxes)) {
                    backed += weight;
                    if (backed >= area * .8 - 1e-10) return true;
                } else {
                    missing += weight;
                    if (missing > area * .2 + 1e-10) return false;
                }
            }
        }
        return false;
    }

    public static boolean flat(World world, DoorSite site, DoorSettings settings, boolean landing) {
        if (!site.horizontal()) return false;
        var n = site.face();
        var along = site.up();
        var support = landing ? LANDING : FOOTPRINTS[settings.width()][settings.height()];
        int y = site.y() - n.offsetY;
        int dx = -along.offsetZ * n.offsetY, dz = along.offsetX * n.offsetY;
        double u = site.shiftX() * dx + site.shiftZ() * dz;
        double v = site.shiftX() * along.offsetX + site.shiftZ() * along.offsetZ;
        double blend = Math.abs(v);
        double supported = 0, unsupported = 0;
        double threshold = support.area() * .5;
        var boxes = landing ? new ArrayList<AxisAlignedBB>() : null;
        int[] rows = support.rows();
        int previous = -1;
        int count = rows.length + (blend > 0 ? 1 : 0);
        for (int row = 0; row < count; row++) {
            int j = (row - rows.length / 2) * (v < 0 ? -1 : 1);
            int half = row < rows.length ? rows[row] : -1;
            int span = Math.max(half, previous);
            int first = (int) Math.floor(u) - span, last = (int) Math.ceil(u) + span;
            int x = site.x() + j * along.offsetX + first * dx;
            int z = site.z() + j * along.offsetZ + first * dz;
            for (int i = first; i <= last; i++, x += dx, z += dz) {
                double weight = coverage(half, i - u);
                if (blend > 0) weight += blend * (coverage(previous, i - u) - weight);
                if (sturdy(world, x, y, z, n) && (!landing || clear(world, x, site.y(), z, true, boxes))) {
                    supported += weight;
                    if (supported > threshold + 1e-10) return true;
                } else {
                    unsupported += weight;
                    if (unsupported >= threshold - 1e-10) return false;
                }
            }
            if (blend > 0) previous = half;
        }
        return false;
    }

    public static boolean standing(World world, int x, int y, int z) {
        if (!sturdy(world, x, y - 1, z, ForgeDirection.UP)) return false;
        var boxes = new ArrayList<AxisAlignedBB>();
        return clear(world, x, y, z, false, boxes) && clear(world, x, y + 1, z, false, boxes);
    }

    public static boolean overlaps(DoorSite a, DoorSite b, DoorSettings settings) {
        if (a.dimension() != b.dimension()) return false;
        boolean centered = DoorSite.centered(a, b);
        return new DoorFootprint(a, settings, centered).overlaps(new DoorFootprint(b, settings, centered));
    }
}
