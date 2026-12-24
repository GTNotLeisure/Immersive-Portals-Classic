package dev.immersiveportals.classic.travel;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.MathHelper;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

import dev.immersiveportals.classic.api.PortalStructure;
import dev.immersiveportals.classic.compat.Protection;
import dev.immersiveportals.classic.core.frame.FrameScan;
import dev.immersiveportals.classic.core.frame.FrameTemplate;
import dev.immersiveportals.classic.core.frame.Placement;
import dev.immersiveportals.classic.core.frame.PlacementSearch;
import dev.immersiveportals.classic.core.frame.PlaneAxis;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.server.PlacementColumns;
import dev.immersiveportals.classic.travel.NetherFrame.Cell;

public class NetherPlacement implements AutoCloseable {

    private static final int RADIUS = 16;
    private static final int REUSE_RADIUS = 4;
    private static final long SEARCH_NANOS = 2_000_000L;

    private final PlacementColumns columns;
    private final WorldServer target;
    private final FrameTemplate template;
    private final List<Cell> border;
    private final List<Cell> clearance;
    private final List<Cell> platform;
    private final Cell anchor;
    private final int centerX;
    private final int centerZ;
    private final int originalY;
    private final int minY;
    private final int maxY;
    private final int bottom;
    private final int top;
    private final int minX;
    private final int maxX;
    private final int minZ;
    private final int maxZ;
    private int ring;
    private int ringIndex;
    private Site best;

    private record Site(int x, int y, int z, boolean existing, double score) {}

    public record Plan(FrameScan exit, List<Cell> additions) {}

    public NetherPlacement(WorldServer source, WorldServer target, FrameScan entrance) {
        this.target = target;
        columns = new PlacementColumns(target);
        template = FrameTemplate.of(entrance, false);
        boolean vertical = template.axis()
            .isVertical();
        Placement origin = new Placement(
            template,
            -template.width() / 2,
            vertical ? 0 : -template.height() / 2,
            0,
            true,
            0);
        border = cells(origin.frameCells());
        platform = cells(origin.platformCells());
        clearance = cells(origin.interiorCells());
        anchor = clearance.get(0);
        if (!vertical) {
            for (Cell cell : List.copyOf(clearance)) {
                clearance.add(cell.add(0, -1, 0));
                clearance.add(cell.add(0, -2, 0));
                platform.add(cell.add(0, -3, 0));
            }
        }
        clearance.addAll(cells(origin.clearanceCells()));
        List<Cell> footprint = new ArrayList<>(clearance);
        footprint.addAll(border);
        footprint.addAll(platform);
        bottom = footprint.stream()
            .mapToInt(Cell::y)
            .min()
            .orElseThrow();
        top = footprint.stream()
            .mapToInt(Cell::y)
            .max()
            .orElseThrow();
        minX = footprint.stream()
            .mapToInt(Cell::x)
            .min()
            .orElseThrow();
        maxX = footprint.stream()
            .mapToInt(Cell::x)
            .max()
            .orElseThrow();
        minZ = footprint.stream()
            .mapToInt(Cell::z)
            .min()
            .orElseThrow();
        maxZ = footprint.stream()
            .mapToInt(Cell::z)
            .max()
            .orElseThrow();

        Vec3D center = entrance.center();
        double ratio = source.provider.getMovementFactor() / target.provider.getMovementFactor();
        if (!Double.isFinite(ratio) || ratio <= 0) {
            throw new IllegalArgumentException("Invalid dimension movement factor");
        }
        centerX = clampToWorld(center.x() * ratio);
        centerZ = clampToWorld(center.z() * ratio);
        originalY = vertical ? entrance.minB() : entrance.plane();
        boolean nether = target.provider.dimensionId == -1;
        minY = (nether ? 32 : 1) + (vertical ? 1 : 3);
        maxY = Math.min(target.getActualHeight() - 1, nether ? 121 : 254) - (vertical ? template.height() : 2);
    }

    private static int clampToWorld(double value) {
        return MathHelper.floor_double(Math.max(-29998900, Math.min(29998900, value)));
    }

    private static List<Cell> cells(List<int[]> coordinates) {
        List<Cell> result = new ArrayList<>(coordinates.size());
        for (int[] xyz : coordinates) {
            result.add(new Cell(xyz[0], xyz[1], xyz[2]));
        }
        return result;
    }

    public boolean active() {
        return columns.active();
    }

    public boolean step() {
        if (!FrameChanges.writable(target) || minY > maxY) return true;
        long start = System.nanoTime();
        do {
            int[] offset = PlacementSearch.ringOffset(ring, ringIndex);
            int x = centerX + offset[0];
            int z = centerZ + offset[1];
            if (permitted(x, z)) {
                if (!loadFootprint(x, z) || !resident(x, z)) {
                    return false;
                }
                inspectColumn(x, z);
            }
            if (++ringIndex >= Math.max(1, ring * 8)) {
                ring++;
                ringIndex = 0;
                if (ring > RADIUS || best != null && ring > REUSE_RADIUS && ring > best.score()) {
                    return true;
                }
            }
        } while (System.nanoTime() - start < SEARCH_NANOS);
        return false;
    }

    private boolean permitted(int x, int z) {
        for (int cx = (x + minX) >> 4; cx <= (x + maxX) >> 4; cx++) {
            for (int cz = (z + minZ) >> 4; cz <= (z + maxZ) >> 4; cz++) {
                if (!Protection.allowFrame(target, cx << 4, cz << 4)) return false;
            }
        }
        return true;
    }

    private boolean loadFootprint(int x, int z) {
        return columns.ready(x + minX, z + minZ, x + maxX, z + maxZ, 0);
    }

    private boolean resident(int x, int z) {
        for (int cx = (x + minX) >> 4; cx <= (x + maxX) >> 4; cx++) {
            for (int cz = (z + minZ) >> 4; cz <= (z + maxZ) >> 4; cz++) {
                var column = PortalStructure.Cell.loadedColumn(target, cx, cz);
                if (column == null || !column.isTerrainPopulated) return false;
            }
        }
        return true;
    }

    private void inspectColumn(int x, int z) {
        int preferred = target.provider.dimensionId == -1 ? originalY
            : target.getHeightValue(x, z) + (template.axis()
                .isVertical() ? 1 : 3);
        preferred = Math.max(minY, Math.min(maxY, preferred));
        double horizontal = Math.hypot(x - centerX, z - centerZ);
        int range = Math.max(preferred - minY, maxY - preferred);
        for (int offset = 0; offset <= range; offset++) {
            if (preferred + offset <= maxY) {
                inspect(x, preferred + offset, z, horizontal + offset * 0.5);
            }
            if (offset > 0 && preferred - offset >= minY) {
                inspect(x, preferred - offset, z, horizontal + offset * 0.5);
            }
        }
    }

    private void inspect(int x, int y, int z, double score) {
        Cell first = border.get(0);
        Block material = target.getBlock(x + first.x(), y + first.y(), z + first.z());
        boolean existing = material == Blocks.obsidian;
        if (existing) {
            score -= 64;
        } else if (material != Blocks.air) {
            return;
        }
        if (best != null && score >= best.score()) {
            return;
        }
        if (!existing && !World.doesBlockHaveSolidTopSurface(
            target,
            x + anchor.x(),
            y - (template.axis()
                .isVertical() ? 2 : 4),
            z + anchor.z())) {
            score += 12;
        }
        if ((best == null || score < best.score()) && fits(x, y, z, existing)) {
            best = new Site(x, y, z, existing, score);
        }
    }

    private boolean fits(int x, int y, int z, boolean existing) {
        Block frameBlock = existing ? Blocks.obsidian : Blocks.air;
        for (Cell cell : border) {
            if (target.getBlock(x + cell.x(), y + cell.y(), z + cell.z()) != frameBlock) {
                return false;
            }
        }
        for (Cell cell : clearance) {
            int px = x + cell.x();
            int py = y + cell.y();
            int pz = z + cell.z();
            Block block = target.getBlock(px, py, pz);
            if (block != Blocks.air
                && (block != NetherPortals.light() || target.getBlockMetadata(px, py, pz) != PortalLight.NETHER
                    || NetherPortals.occupied(target, px, py, pz))) {
                return false;
            }
        }
        for (Cell cell : platform) {
            int px = x + cell.x();
            int py = y + cell.y();
            int pz = z + cell.z();
            Block block = target.getBlock(px, py, pz);
            if (block != Blocks.air && (block.hasTileEntity(target.getBlockMetadata(px, py, pz))
                || !World.doesBlockHaveSolidTopSurface(target, px, py, pz)
                || block.isBurning(target, px, py, pz)
                || block == Blocks.cactus)) {
                return false;
            }
        }
        return FrameChanges
            .available(target, new Cell(x + minX, y + bottom, z + minZ), new Cell(x + maxX, y + top, z + maxZ));
    }

    private boolean valid(boolean placed) {
        return best != null && FrameChanges.writable(target)
            && permitted(best.x(), best.z())
            && resident(best.x(), best.z())
            && fits(best.x(), best.y(), best.z(), placed || best.existing());
    }

    public boolean assembled() {
        if (!valid(true)) return false;
        for (var cell : platform) {
            if (target.getBlock(best.x() + cell.x(), best.y() + cell.y(), best.z() + cell.z()) == Blocks.air)
                return false;
        }
        return true;
    }

    public Plan plan() {
        if (!valid(false)) return null;
        int x = best.x();
        int y = best.y();
        int z = best.z();
        PlaneAxis axis = template.axis();
        FrameScan exit = new FrameScan(
            axis,
            axis.a(x, y, z) - template.width() / 2,
            axis.isVertical() ? y : z - template.height() / 2,
            axis.c(x, y, z),
            template.interior());
        List<Cell> additions = new ArrayList<>();
        if (!best.existing()) {
            for (Cell cell : border) {
                additions.add(cell.add(x, y, z));
            }
        }
        for (Cell cell : platform) {
            Cell floor = cell.add(x, y, z);
            if (floor.block(target) == Blocks.air) {
                additions.add(floor);
            }
        }
        for (Cell cell : additions) {
            AxisAlignedBB box = AxisAlignedBB
                .getBoundingBox(cell.x(), cell.y(), cell.z(), cell.x() + 1, cell.y() + 1, cell.z() + 1);
            if (!target.checkNoEntityCollision(box) || !FrameChanges.matches(target, cell, Blocks.air, 0)) {
                return null;
            }
        }
        return new Plan(exit, List.copyOf(additions));
    }

    @Override
    public void close() {
        columns.close();
    }
}
