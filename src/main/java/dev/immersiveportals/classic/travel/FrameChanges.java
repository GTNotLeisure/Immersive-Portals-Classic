package dev.immersiveportals.classic.travel;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.block.Block;
import net.minecraft.block.BlockEndPortal;
import net.minecraft.init.Blocks;
import net.minecraft.tileentity.TileEntityEndPortal;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.world.WorldServer;

import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.api.PortalStructure;
import dev.immersiveportals.classic.compat.Protection;
import dev.immersiveportals.classic.core.math.Box3D;
import dev.immersiveportals.classic.server.PortalStreaming;
import dev.immersiveportals.classic.travel.NetherFrame.Cell;

public class FrameChanges implements AutoCloseable {

    private record Write(WorldServer world, Cell cell, Block previous, Block placed, int metadata) {

        private boolean present() {
            return matches(world, cell, placed, metadata);
        }

        private void restore() {
            if (!present()) return;
            if (previous != Blocks.end_portal) {
                if (!cell.set(world, previous) || !matches(world, cell, previous, 0)) failed();
                return;
            }
            boolean allowed = BlockEndPortal.field_149948_a;
            var outer = restoring;
            restoring = this;
            try {
                BlockEndPortal.field_149948_a = true;
                if (!cell.set(world, previous) || !vanillaPortal(world, cell)) failed();
            } finally {
                BlockEndPortal.field_149948_a = allowed;
                restoring = outer;
            }
        }

        private void failed() {
            ImmersivePortals.LOG.warn("Could not restore portal block in {} at {}", world.provider.dimensionId, cell);
        }
    }

    private static Write restoring;
    private final List<Write> writes = new ArrayList<>();

    public static boolean writable(WorldServer world) {
        return PortalStreaming.tickets()
            .isLive(world) && !world.captureBlockSnapshots
            && !world.restoringBlockSnapshots;
    }

    public static boolean available(WorldServer world, Cell min, Cell max) {
        if (!writable(world) || min.y() < 0
            || max.y() >= 256
            || min.x() > max.x()
            || min.y() > max.y()
            || min.z() > max.z()) return false;
        for (int x = min.x() >> 4; x <= max.x() >> 4; x++) {
            for (int z = min.z() >> 4; z <= max.z() >> 4; z++) {
                if (PortalStructure.Cell.loadedColumn(world, x, z) == null
                    || !Protection.allowFrame(world, x << 4, z << 4)) return false;
            }
        }
        var area = new Box3D(min.x(), min.y(), min.z(), max.x() + 1, max.y() + 1, max.z() + 1);
        return PortalRegistry.get(world)
            .source(null, null)
            .portalsIn(Integer.toString(world.provider.dimensionId), area.inflate(-1e-6))
            .isEmpty();
    }

    public static boolean matches(WorldServer world, Cell cell, Block expected, int metadata) {
        return writable(world) && cell.loaded(world)
            && cell.block(world) == expected
            && world.getBlockMetadata(cell.x(), cell.y(), cell.z()) == metadata
            && world.getTileEntity(cell.x(), cell.y(), cell.z()) == null;
    }

    public static boolean restoringPortal(WorldServer world, int x, int y, int z) {
        var entry = restoring;
        return entry != null && entry.world() == world
            && entry.cell()
                .x() == x
            && entry.cell()
                .y() == y
            && entry.cell()
                .z() == z;
    }

    public static TileEntityEndPortal portalTile(WorldServer world, Cell cell) {
        if (!cell.loaded(world) || cell.block(world) != Blocks.end_portal
            || world.getBlockMetadata(cell.x(), cell.y(), cell.z()) != 0) return null;
        var tile = new PortalStructure.Cell(world, cell.x(), cell.y(), cell.z()).tile();
        return tile != null && tile.getClass() == TileEntityEndPortal.class ? (TileEntityEndPortal) tile : null;
    }

    public static boolean vanillaPortal(WorldServer world, Cell cell) {
        return portalTile(world, cell) != null;
    }

    public boolean placeObsidian(WorldServer world, List<Cell> additions) {
        for (var cell : additions) {
            if (!writable(world) || !cell.loaded(world)
                || !world.checkNoEntityCollision(
                    AxisAlignedBB
                        .getBoundingBox(cell.x(), cell.y(), cell.z(), cell.x() + 1, cell.y() + 1, cell.z() + 1))
                || !Protection.allowFrame(world, cell.x(), cell.z())
                || !matches(world, cell, Blocks.air, 0)
                || !write(new Write(world, cell, Blocks.air, Blocks.obsidian, 0))) return false;
        }
        return true;
    }

    public boolean replacePortal(WorldServer world, Cell cell) {
        return replacePortal(world, cell, portalTile(world, cell));
    }

    public boolean replacePortal(WorldServer world, Cell cell, TileEntityEndPortal expected) {
        return expected != null && Protection.allowFrame(world, cell.x(), cell.z())
            && writable(world)
            && portalTile(world, cell) == expected
            && write(new Write(world, cell, Blocks.end_portal, NetherPortals.light(), PortalLight.END));
    }

    private boolean write(Write entry) {
        var cell = entry.cell();
        var world = entry.world();
        writes.add(entry);
        return world.setBlock(cell.x(), cell.y(), cell.z(), entry.placed(), entry.metadata(), 2) && entry.present();
    }

    public boolean intact() {
        for (var entry : writes) {
            if (!Protection.allowFrame(
                entry.world(),
                entry.cell()
                    .x(),
                entry.cell()
                    .z())
                || !entry.present()) return false;
        }
        return true;
    }

    public void commit() {
        writes.clear();
    }

    @Override
    public void close() {
        for (int i = writes.size() - 1; i >= 0; i--) {
            var entry = writes.get(i);
            try {
                entry.restore();
            } catch (RuntimeException | LinkageError failure) {
                ImmersivePortals.LOG.error("Failed to restore portal block at {}", entry.cell(), failure);
            }
        }
        writes.clear();
    }
}
