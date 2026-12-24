package dev.immersiveportals.classic.travel;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.util.MathHelper;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.common.DimensionManager;

import dev.immersiveportals.classic.api.PortalStructure;
import dev.immersiveportals.classic.compat.Protection;
import dev.immersiveportals.classic.core.frame.FrameScan;
import dev.immersiveportals.classic.core.frame.PlaneAxis;
import dev.immersiveportals.classic.core.geom.Rect2D;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;

public record NetherFrame(int dimension, List<Cell> opening, Set<Cell> border) {

    /**
     * Keep each column contiguous so repeated integrity checks resolve its live chunk once.
     */
    public NetherFrame {
        opening = List.copyOf(opening);
        var ordered = new ArrayList<>(border);
        ordered.sort(
            Comparator.comparingInt((Cell c) -> c.x() >> 4)
                .thenComparingInt(c -> c.z() >> 4));
        border = Collections.unmodifiableSet(new LinkedHashSet<>(ordered));
    }

    public record Cell(int x, int y, int z) {

        public static Cell at(PlaneAxis axis, int a, int b, int c) {
            return new Cell(axis.worldX(a, b, c), axis.worldY(a, b, c), axis.worldZ(a, b, c));
        }

        public Cell add(int dx, int dy, int dz) {
            return new Cell(x + dx, y + dy, z + dz);
        }

        public boolean loaded(World world) {
            if (!(world instanceof WorldServer server)) return world.blockExists(x, y, z);
            return y >= 0 && y < 256 && PortalStructure.Cell.loadedColumn(server, x >> 4, z >> 4) != null;
        }

        public Block block(World world) {
            return world.getBlock(x, y, z);
        }

        public boolean set(World world, Block block) {
            return world.setBlock(x, y, z, block, 0, 2);
        }
    }

    public static NetherFrame of(int dimension, FrameScan scan) {
        PlaneAxis axis = scan.axis();
        List<Cell> opening = new ArrayList<>();
        Set<Cell> border = new HashSet<>();
        for (int b = 0; b < scan.height(); b++) {
            for (int a = 0; a < scan.width(); a++) {
                if (!scan.interior()
                    .get(a, b)) {
                    continue;
                }
                int u = scan.minA() + a;
                int v = scan.minB() + b;
                opening.add(Cell.at(axis, u, v, scan.plane()));
                if (!scan.interior()
                    .get(a - 1, b)) border.add(Cell.at(axis, u - 1, v, scan.plane()));
                if (!scan.interior()
                    .get(a + 1, b)) border.add(Cell.at(axis, u + 1, v, scan.plane()));
                if (!scan.interior()
                    .get(a, b - 1)) border.add(Cell.at(axis, u, v - 1, scan.plane()));
                if (!scan.interior()
                    .get(a, b + 1)) border.add(Cell.at(axis, u, v + 1, scan.plane()));
            }
        }
        return new NetherFrame(dimension, opening, border);
    }

    public static NetherFrame of(PortalSnapshot portal) {
        Rect2D r = portal.shape()
            .bounds();
        List<Cell> opening = new ArrayList<>();
        Set<Cell> border = new HashSet<>();
        for (double v = r.minV() + 0.5; v < r.maxV(); v++) {
            for (double u = r.minU() + 0.5; u < r.maxU(); u++) {
                if (!portal.shape()
                    .contains(u, v)) {
                    continue;
                }
                opening.add(cell(portal, u, v));
                if (!portal.shape()
                    .contains(u - 1, v)) border.add(cell(portal, u - 1, v));
                if (!portal.shape()
                    .contains(u + 1, v)) border.add(cell(portal, u + 1, v));
                if (!portal.shape()
                    .contains(u, v - 1)) border.add(cell(portal, u, v - 1));
                if (!portal.shape()
                    .contains(u, v + 1)) border.add(cell(portal, u, v + 1));
            }
        }
        return new NetherFrame(Integer.parseInt(portal.dimension()), opening, border);
    }

    private static Cell cell(PortalSnapshot portal, double u, double v) {
        Vec3D p = portal.frame()
            .toWorld(u, v, 0);
        return new Cell(MathHelper.floor_double(p.x()), MathHelper.floor_double(p.y()), MathHelper.floor_double(p.z()));
    }

    public boolean intact(boolean requireLoaded) {
        return intact(requireLoaded, null);
    }

    public boolean intact(boolean requireLoaded, Cell landing) {
        WorldServer world = DimensionManager.getWorld(dimension);
        if (!FrameChanges.writable(world)) return !requireLoaded;
        Chunk column = null;
        int previousX = Integer.MIN_VALUE, previousZ = Integer.MIN_VALUE;
        for (Cell cell : border) {
            if (cell.y() < 0 || cell.y() >= 256) return false;
            int x = cell.x() >> 4, z = cell.z() >> 4;
            if (x != previousX || z != previousZ) {
                column = PortalStructure.Cell.loadedColumn(world, x, z);
                previousX = x;
                previousZ = z;
            }
            if (column == null) {
                if (requireLoaded) return false;
            } else if (column.getBlock(cell.x() & 15, cell.y(), cell.z() & 15) != Blocks.obsidian) return false;
        }
        if (requireLoaded) {
            for (Cell cell : opening) {
                if (!cell.loaded(world)) return false;
                Block block = cell.block(world);
                if (block != Blocks.air && block != Blocks.fire && block != NetherPortals.light()) return false;
                if (block == NetherPortals.light()
                    && world.getBlockMetadata(cell.x(), cell.y(), cell.z()) != PortalLight.NETHER) return false;
                if (world.getTileEntity(cell.x(), cell.y(), cell.z()) != null) return false;
            }
        }
        return !opening.isEmpty();
    }

    public boolean loaded(WorldServer world) {
        if (world.provider.dimensionId != dimension) return false;
        for (var cell : border) if (!cell.loaded(world)) return false;
        for (var cell : opening) if (!cell.loaded(world)) return false;
        return true;
    }

    private static boolean replaceable(WorldServer world, Cell cell, Block block) {
        if (!FrameChanges.writable(world) || !cell.loaded(world)) return false;
        int metadata = block == Blocks.fire ? world.getBlockMetadata(cell.x(), cell.y(), cell.z()) : 0;
        return FrameChanges.matches(world, cell, block, metadata);
    }

    public void setLight(boolean active) {
        WorldServer world = DimensionManager.getWorld(dimension);
        if (!FrameChanges.writable(world)) return;
        for (Cell cell : opening) {
            if (!cell.loaded(world)) continue;
            Block current = cell.block(world);
            if (active && (current == Blocks.air || current == Blocks.fire)
                && Protection.allowFrame(world, cell.x(), cell.z())
                && NetherPortals.ownsLight(world, cell, PortalLight.NETHER)
                && replaceable(world, cell, current)) {
                cell.set(world, NetherPortals.light());
            } else if (!active && current == NetherPortals.light()
                && !NetherPortals.ownsLight(world, cell, PortalLight.NETHER)
                && FrameChanges.matches(world, cell, current, PortalLight.NETHER)) {
                    cell.set(world, Blocks.air);
                }
        }
    }

    public void extinguish() {
        WorldServer world = DimensionManager.getWorld(dimension);
        if (!FrameChanges.writable(world)) return;
        for (Cell cell : opening) {
            if (cell.loaded(world) && cell.block(world) == Blocks.fire
                && Protection.allowFrame(world, cell.x(), cell.z())
                && replaceable(world, cell, Blocks.fire)) cell.set(world, Blocks.air);
        }
    }
}
