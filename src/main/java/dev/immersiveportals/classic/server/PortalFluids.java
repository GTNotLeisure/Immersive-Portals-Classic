package dev.immersiveportals.classic.server;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import net.minecraft.block.Block;
import net.minecraft.block.BlockDynamicLiquid;
import net.minecraft.block.material.Material;
import net.minecraft.init.Blocks;
import net.minecraft.util.Vec3;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.fluids.BlockFluidClassic;

import com.mojang.authlib.GameProfile;

import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.core.math.Vec3D;

public class PortalFluids {

    public static final Step CLOSED = new Step(null, 0, 0, 0, ForgeDirection.UNKNOWN, null);
    private static volatile Source active;
    private static final Set<Cell> WRITING = new HashSet<>();

    public record Step(WorldServer world, int x, int y, int z, ForgeDirection outDir, PortalFace face,
        boolean receiving) {

        public Step(WorldServer world, int x, int y, int z, ForgeDirection outDir, PortalFace face) {
            this(world, x, y, z, outDir, face, false);
        }

        public Cell cell() {
            return new Cell(world, x, y, z);
        }

        public Block block() {
            return this == CLOSED ? Blocks.air : world.getBlock(x, y, z);
        }

        public int metadata() {
            return this == CLOSED ? -1 : world.getBlockMetadata(x, y, z);
        }
    }

    public static class Source {

        private final Thread owner = Thread.currentThread();
        private final WorldServer world;
        private final int x, y, z;
        private Cell firstWater;

        private Source(WorldServer world, int x, int y, int z) {
            this.world = world;
            this.x = x;
            this.y = y;
            this.z = z;
        }

        public ForgeDirection direction(int nx, int ny, int nz) {
            return stepDirection(nx - x, ny - y, nz - z);
        }

        public Step lookup(int nx, int ny, int nz, boolean receive) {
            return PortalBoundaries.resolve(world, x, y, z, direction(nx, ny, nz), receive);
        }

        public Step probe(int nx, int ny, int nz) {
            var direct = lookup(nx, ny, nz, false);
            if (direct != null || ny != y - 1) return direct;
            var neighbor = lookup(nx, y, nz, false);
            if (neighbor == null || neighbor == CLOSED || neighbor.outDir() == ForgeDirection.DOWN) return neighbor;
            return advance(neighbor, ForgeDirection.DOWN);
        }

        public int decay(Material material, int nx, int ny, int nz, Step step, int local) {
            if (step != null && step != CLOSED
                && !step.receiving()
                && !step.face()
                    .group()
                    .twoWay())
                return -1;
            int value = step == null ? local : liquidDecay(step, material);
            if (value != 0 || material != Material.water || ny != y) return value;
            var cell = step == null ? new Cell(world, nx, ny, nz) : step.cell();
            // The same source can be visible through two portals or through both a portal and a local edge.
            // Falling level 8 contributes the same effective level without counting as a second water source.
            if (cell.equals(firstWater)) return 8;
            firstWater = cell;
            return 0;
        }

        public boolean flow(BlockDynamicLiquid liquid, int nx, int ny, int nz) {
            var dir = direction(nx, ny, nz);
            var step = PortalBoundaries.resolve(world, x, y, z, dir, false);
            if (step == null) return false;
            if (step == CLOSED) return true;
            var source = new Cell(world, x, y, z);
            var target = step.cell();
            if (WRITING.contains(source) || WRITING.contains(target)) return true;
            WRITING.add(source);
            WRITING.add(target);
            try {
                flowThrough(source, liquid, dir, step);
            } finally {
                WRITING.remove(source);
                WRITING.remove(target);
            }
            return true;
        }

        public int quanta(BlockFluidClassic fluid, int nx, int ny, int nz, int quantaPerBlock) {
            var step = lookup(nx, ny, nz, true);
            if (step == null) return Integer.MIN_VALUE;
            if (step == CLOSED || !step.receiving() && !step.face()
                .group()
                .twoWay()) return -1;
            var block = step.block();
            if (block == Blocks.air) return 0;
            if (block != fluid) return -1;
            return quantaPerBlock - step.metadata();
        }

        public boolean flowForge(BlockFluidClassic fluid, int nx, int ny, int nz, int meta, int densityDir,
            int quantaPerBlock) {
            var dir = direction(nx, ny, nz);
            var step = PortalBoundaries.resolve(world, x, y, z, dir, false);
            if (step == null) return false;
            if (step == CLOSED) return true;
            var source = new Cell(world, x, y, z);
            var target = step.cell();
            if (WRITING.contains(source) || WRITING.contains(target)) return true;
            WRITING.add(source);
            WRITING.add(target);
            try {
                flowThroughForge(source, fluid, dir, step, meta, densityDir, quantaPerBlock);
            } finally {
                WRITING.remove(source);
                WRITING.remove(target);
            }
            return true;
        }

        public void changed() {
            PortalBoundaries.changed(world, x, y, z);
        }
    }

    private PortalFluids() {}

    /*
     * Only the server thread enters a source. Publish its owner and coordinates together for off-thread queries.
     */
    private static Source current() {
        var source = active;
        return source != null && source.owner == Thread.currentThread() ? source : null;
    }

    public static Source enter(World world, int x, int y, int z, Block liquid) {
        var previous = current();
        if ((liquid == Blocks.flowing_water || liquid == Blocks.flowing_lava || liquid instanceof BlockFluidClassic)
            && world instanceof WorldServer server
            && PortalBoundaries.nearby(server, x, y, z)) active = new Source(server, x, y, z);
        else if (previous != null) active = null;
        return previous;
    }

    public static void leave(Source previous) {
        var source = active;
        if (source == null && previous == null) return;
        var thread = Thread.currentThread();
        if (source != null && source.owner != thread || previous != null && previous.owner != thread) return;
        active = previous;
        if (source != null) source.changed();
    }

    public static Source source(World world) {
        var source = current();
        return source != null && source.world == world ? source : null;
    }

    public static ForgeDirection stepDirection(int dx, int dy, int dz) {
        if (Math.abs((long) dx) + Math.abs((long) dy) + Math.abs((long) dz) != 1) return null;
        if (dx == -1) return ForgeDirection.WEST;
        if (dx == 1) return ForgeDirection.EAST;
        if (dy == -1) return ForgeDirection.DOWN;
        if (dy == 1) return ForgeDirection.UP;
        if (dz == -1) return ForgeDirection.NORTH;
        return ForgeDirection.SOUTH;
    }

    public static ForgeDirection dominantDirection(Vec3D v) {
        double ax = Math.abs(v.x()), ay = Math.abs(v.y()), az = Math.abs(v.z());
        if (ay >= ax && ay >= az) return v.y() >= 0 ? ForgeDirection.UP : ForgeDirection.DOWN;
        if (ax >= az) return v.x() >= 0 ? ForgeDirection.EAST : ForgeDirection.WEST;
        return v.z() >= 0 ? ForgeDirection.SOUTH : ForgeDirection.NORTH;
    }

    public static Step resolveStep(WorldServer world, int x, int y, int z, ForgeDirection dir) {
        var step = PortalBoundaries.resolve(world, x, y, z, dir, false);
        return step == CLOSED ? null : step;
    }

    public static boolean vanilla(Block block) {
        return block == Blocks.water || block == Blocks.flowing_water
            || block == Blocks.lava
            || block == Blocks.flowing_lava;
    }

    private static int liquidDecay(Step step, Material material) {
        var block = step.block();
        return vanilla(block) && block.getMaterial() == material ? step.metadata() : -1;
    }

    /** A nonnegative value prevents the native flow calculation from probing the local wall or the floor behind it. */
    public static int effective(Step step, Material material, int local) {
        int here = local >= 8 ? 0 : local;
        if (step == CLOSED) return here;
        int value = liquidDecay(step, material);
        if (value < 0) {
            if (step.receiving() || blocked(step)) return here;
            int below = liquidDecay(advance(step, ForgeDirection.DOWN), material);
            return below < 0 ? here : 8 + (below >= 8 ? 0 : below);
        }
        int there = value >= 8 ? 0 : value;
        if (step.receiving()) return Math.min(here, there);
        if (step.outDir() == ForgeDirection.DOWN && value >= 8) return 8;
        return step.face()
            .group()
            .twoWay() ? there : Math.max(here, there);
    }

    public static Vec3 downward(Vec3 velocity, WorldServer world, int x, int y, int z, Block liquid) {
        if (!vanilla(liquid)) return velocity;
        var step = resolveStep(world, x, y, z, ForgeDirection.DOWN);
        if (step == null || liquidDecay(step, liquid.getMaterial()) <= 0) return velocity;
        int local = world.getBlockMetadata(x, y, z);
        int remote = step.metadata();
        if (remote < 8 && local < 8 && remote <= local) return velocity;
        return velocity.addVector(0, -6, 0)
            .normalize();
    }

    public static boolean blocked(Step step) {
        if (step == CLOSED) return true;
        var block = step.block();
        if (block == Blocks.air || vanilla(block)) return false;
        var material = block.getMaterial();
        return block == Blocks.wooden_door || block == Blocks.iron_door
            || block == Blocks.standing_sign
            || block == Blocks.ladder
            || block == Blocks.reeds
            || material == Material.portal
            || material.blocksMovement()
            || material.isLiquid()
            || block.hasTileEntity(step.metadata())
            || step.cell()
                .tile() != null;
    }

    public static boolean canFlow(Step step, Material liquid) {
        return !blocked(step) && step.block()
            .getMaterial() != liquid;
    }

    public static boolean canFlowForge(BlockFluidClassic fluid, Step step) {
        if (step == CLOSED) return false;
        var block = step.block();
        if (block == Blocks.air || block == fluid) return true;
        return !blocked(step);
    }

    private static Step advance(Step step, ForgeDirection side) {
        var cell = step.cell();
        var next = cell.step(side, 1);
        if (!next.loaded() || !cell.permits(next)
            || PortalBoundaries.resolve(cell.world(), cell.x(), cell.y(), cell.z(), side, false) != null) return CLOSED;
        return new Step(next.world(), next.x(), next.y(), next.z(), side, step.face());
    }

    /** Continue vanilla's four-step drop search in the exit world without traversing a second gate. */
    public static int cost(Step step, Material material, int depth) {
        if (step == CLOSED) return 1000;
        int best = 1000;
        for (var side : ForgeDirection.VALID_DIRECTIONS) {
            if (side.offsetY != 0 || side == step.outDir()
                .getOpposite()) continue;
            var neighbor = advance(step, side);
            if (blocked(neighbor) || liquidDecay(neighbor, material) == 0) continue;
            if (!blocked(advance(neighbor, ForgeDirection.DOWN))) return depth;
            if (depth < 4) best = Math.min(best, cost(neighbor, material, depth + 1));
        }
        return best;
    }

    private static void flowThrough(Cell source, BlockDynamicLiquid liquid, ForgeDirection dir, Step step) {
        var world = source.world();
        var dest = step.world();
        int x = step.x(), y = step.y(), z = step.z();
        if (!PortalSignals.ready(world, source.x(), source.y(), source.z()) || !PortalSignals.ready(dest, x, y, z))
            return;
        var origin = world.getBlock(source.x(), source.y(), source.z());
        var material = liquid.getMaterial();
        if (!vanilla(origin) || origin.getMaterial() != material) return;
        int level = world.getBlockMetadata(source.x(), source.y(), source.z());
        var existing = step.block();
        int oldLevel = step.metadata();
        if (blocked(step)) return;
        boolean falling = step.outDir() == ForgeDirection.DOWN;
        Block next = liquid;
        int metadata;
        if (material == Material.lava && existing.getMaterial() == Material.water) {
            // Side contact hardens the lava cell itself in BlockLiquid's native neighbor callback.
            if (!falling) return;
            next = Blocks.stone;
            metadata = 0;
        } else if (material == Material.water && existing.getMaterial() == Material.lava) {
            if (oldLevel > 4) return;
            next = oldLevel == 0 ? Blocks.obsidian : Blocks.cobblestone;
            metadata = 0;
        } else {
            int loss = material == Material.lava && !dest.provider.isHellWorld ? 2 : 1;
            metadata = falling ? level | 8 : level >= 8 ? loss : level + loss;
            if (!falling && metadata >= 8) return;
            if (existing.getMaterial() == material
                && (oldLevel == 0 || falling == (oldLevel >= 8) && oldLevel <= metadata)) return;
        }
        try {
            if (!propose(step, existing, oldLevel, next)) return;
        } catch (RuntimeException | LinkageError failure) {
            PortalSignals.report(dest.provider.dimensionId, x, y, z, failure);
            return;
        }

        /*
         * Both the placement event and the displaced block's tile check can change the route.
         */
        if (blocked(step)) return;
        var live = PortalBoundaries.resolve(world, source.x(), source.y(), source.z(), dir, false);
        if (live == null || live.face() != step.face()
            || !step.equals(live)
            || world.getBlock(source.x(), source.y(), source.z()) != origin
            || world.getBlockMetadata(source.x(), source.y(), source.z()) != level
            || step.block() != existing
            || step.metadata() != oldLevel
            || !step.cell()
                .loadedWithNeighbors()
            || !dest.setBlock(x, y, z, next, metadata, 3)) return;

        // A failed or vetoed placement never drops the same displaced block a second time.
        if (next != liquid || material == Material.lava && existing != Blocks.air && !vanilla(existing)) {
            dest.playSoundEffect(
                x + .5,
                y + .5,
                z + .5,
                "random.fizz",
                .5F,
                2.6F + (dest.rand.nextFloat() - dest.rand.nextFloat()) * .8F);
        } else if (existing != Blocks.air && !vanilla(existing)) {
            existing.dropBlockAsItem(dest, x, y, z, oldLevel, 0);
        }
        if (next == liquid && step.cell()
            .loaded() && step.block() == liquid) dest.scheduleBlockUpdate(x, y, z, liquid, liquid.tickRate(dest));
        PortalBoundaries.changed(dest, x, y, z);
    }

    private static void flowThroughForge(Cell source, BlockFluidClassic fluid, ForgeDirection dir, Step step, int meta,
        int densityDir, int quantaPerBlock) {
        if (meta < 0 || meta >= quantaPerBlock) return;
        var world = source.world();
        var dest = step.world();
        int x = step.x(), y = step.y(), z = step.z();
        if (!PortalSignals.ready(world, source.x(), source.y(), source.z()) || !PortalSignals.ready(dest, x, y, z))
            return;
        if (world.getBlock(source.x(), source.y(), source.z()) != fluid) return;
        int sourceMeta = world.getBlockMetadata(source.x(), source.y(), source.z());
        var existing = step.block();
        int oldMeta = step.metadata();
        if (!canFlowForge(fluid, step)) return;
        boolean vertical = densityDir < 0 && step.outDir() == ForgeDirection.DOWN
            || densityDir > 0 && step.outDir() == ForgeDirection.UP;
        int nextMeta = vertical ? 1 : meta;
        if (nextMeta >= quantaPerBlock) return;
        if (existing == fluid && (oldMeta == 0 || oldMeta <= nextMeta)) return;
        try {
            if (!propose(step, existing, oldMeta, fluid)) return;
        } catch (RuntimeException | LinkageError failure) {
            PortalSignals.report(dest.provider.dimensionId, x, y, z, failure);
            return;
        }

        if (!canFlowForge(fluid, step)) return;
        var live = PortalBoundaries.resolve(world, source.x(), source.y(), source.z(), dir, false);
        if (live == null || live.face() != step.face()
            || !step.equals(live)
            || world.getBlock(source.x(), source.y(), source.z()) != fluid
            || world.getBlockMetadata(source.x(), source.y(), source.z()) != sourceMeta
            || step.block() != existing
            || step.metadata() != oldMeta
            || !step.cell()
                .loadedWithNeighbors()
            || !dest.setBlock(x, y, z, fluid, nextMeta, 3)) return;

        if (existing != Blocks.air && existing != fluid) {
            existing.dropBlockAsItem(dest, x, y, z, oldMeta, 0);
        }
        if (step.cell()
            .loaded() && step.block() == fluid) dest.scheduleBlockUpdate(x, y, z, fluid, fluid.tickRate(dest));
        PortalBoundaries.changed(dest, x, y, z);
    }

    private static boolean propose(Step step, Block block, int metadata, Block next) {
        var world = step.world();
        var name = "ipclassic:fluid:" + world.provider.dimensionId;
        var id = UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8));
        var player = FakePlayerFactory.get(world, new GameProfile(id, "[PortalFluid]"));
        return PortalPlacement.allowed(player, step.cell(), block, metadata, next, step.outDir());
    }
}
