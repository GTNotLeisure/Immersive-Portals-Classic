package dev.immersiveportals.classic.travel;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.init.Blocks;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.ChunkCoordinates;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

import dev.immersiveportals.classic.api.PortalStructure;
import dev.immersiveportals.classic.compat.Protection;
import dev.immersiveportals.classic.core.frame.PlacementSearch;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.server.PlacementColumns;
import dev.immersiveportals.classic.travel.NetherFrame.Cell;

public class EndLanding implements AutoCloseable {

    private static final int SEARCH_RADIUS = 12;
    private static final int HEADROOM = 6;
    private static final long SEARCH_NANOS = 2_000_000L;
    private final WorldServer target;
    private final PlacementColumns columns;
    private final boolean end;
    private final int x;
    private final int z;
    private final int providerY;
    private int ring;
    private int index;
    private Plan plan;

    public record Plan(Cell floor, List<Cell> additions) {

        public Vec3D exit() {
            return new Vec3D(floor.x() + 0.5, floor.y() + 4, floor.z() + 0.5);
        }
    }

    public EndLanding(WorldServer world, ChunkCoordinates anchor) {
        target = world;
        columns = new PlacementColumns(world);
        end = world.provider.dimensionId == 1;
        x = anchor.posX;
        z = anchor.posZ;
        providerY = anchor.posY;
    }

    public boolean active() {
        return columns.active();
    }

    public boolean step() {
        if (!FrameChanges.writable(target) || x < -29998980 || x > 29998980 || z < -29998980 || z > 29998980)
            return true;
        if (!columns.ready(x - 2, z - 2, x + 2, z + 2, 0)) return false;
        long start = System.nanoTime();
        do {
            int[] offset = PlacementSearch.ringOffset(ring, index);
            int cx = x + offset[0], cz = z + offset[1];
            if (loaded(cx, cz)) {
                boolean platform = end && ring == 0;
                int y = platform ? providerY - 2 : target.getTopSolidOrLiquidBlock(cx, cz) - 1;
                plan = inspect(new Cell(cx, y, cz), platform);
                if (plan != null) return true;
            }
            if (++index >= Math.max(1, ring * 8)) {
                index = 0;
                ring++;
            }
            if (ring > SEARCH_RADIUS) return true;
        } while (System.nanoTime() - start < SEARCH_NANOS);
        return false;
    }

    public Plan plan() {
        if (plan == null || !FrameChanges.writable(target)) return null;
        var anchor = end ? target.getEntrancePortalLocation() : target.getSpawnPoint();
        if (anchor == null || anchor.posX != x || anchor.posZ != z || anchor.posY != providerY) return null;
        return inspect(plan.floor(), end && ring == 0);
    }

    private boolean loaded(int cx, int cz) {
        for (int i = (cx - 2) >> 4; i <= (cx + 2) >> 4; i++) {
            for (int j = (cz - 2) >> 4; j <= (cz + 2) >> 4; j++) {
                var column = PortalStructure.Cell.loadedColumn(target, i, j);
                if (column == null || !column.isTerrainPopulated || !Protection.allowFrame(target, i << 4, j << 4))
                    return false;
            }
        }
        return true;
    }

    private Plan inspect(Cell floor, boolean platform) {
        int y = floor.y();
        if (y < 1 || y + HEADROOM >= Math.min(256, target.getActualHeight()) || !loaded(floor.x(), floor.z()))
            return null;
        List<Cell> additions = null;
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                int px = floor.x() + dx, pz = floor.z() + dz;
                int base = y;
                var block = target.getBlock(px, base, pz);
                if (!platform && block == Blocks.air) block = target.getBlock(px, --base, pz);
                if (block.hasTileEntity(target.getBlockMetadata(px, base, pz))
                    || target.getTileEntity(px, base, pz) != null) return null;
                if (platform && block == Blocks.air) {
                    if (target.getBlockMetadata(px, base, pz) != 0 || target.getBlock(px, base - 1, pz) != Blocks.air
                        || target.getTileEntity(px, base - 1, pz) != null) return null;
                    if (additions == null) additions = new ArrayList<>();
                    additions.add(new Cell(px, base, pz));
                } else if (block == Blocks.air || block == Blocks.cactus
                    || block.isBurning(target, px, base, pz)
                    || !World.doesBlockHaveSolidTopSurface(target, px, base, pz)) {
                        return null;
                    }
                for (int py = base + 1; py <= y + HEADROOM; py++) {
                    if (target.getBlock(px, py, pz) != Blocks.air || target.getTileEntity(px, py, pz) != null)
                        return null;
                }
            }
        }
        if (!target.checkNoEntityCollision(
            AxisAlignedBB
                .getBoundingBox(floor.x() - 2, y + 1, floor.z() - 2, floor.x() + 3, y + HEADROOM + 1, floor.z() + 3)))
            return null;
        if (!FrameChanges.available(target, floor.add(-2, 0, -2), floor.add(2, HEADROOM, 2))) return null;
        return new Plan(floor, additions == null ? List.of() : List.copyOf(additions));
    }

    @Override
    public void close() {
        columns.close();
    }
}
