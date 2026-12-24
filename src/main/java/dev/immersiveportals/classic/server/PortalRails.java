package dev.immersiveportals.classic.server;

import net.minecraft.block.BlockRailBase;
import net.minecraft.block.BlockRailPowered;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.ForgeDirection;

import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.server.PortalFluids.Step;

public class PortalRails {

    private PortalRails() {}

    /**
     * Checks whether stepping horizontally from rail (x, y, z) toward (nx, ny, nz) crosses a portal.
     * Returns {@code null} if no portal is crossed (defer to vanilla), {@code Boolean.TRUE} if a rail
     * exists on the far side (same height, +1, or -1), or {@code Boolean.FALSE} if no rail exists
     * on the far side (blocking false connection to any rail behind the portal).
     */
    public static Boolean hasRailAcross(WorldServer world, int x, int y, int z, int nx, int nz) {
        if (!PortalConfig.useThroughPortals) return null;
        ForgeDirection dir = PortalFluids.stepDirection(nx - x, 0, nz - z);
        if (dir == null) return null;
        var step = PortalBoundaries.resolve(world, x, y, z, dir, true);
        if (step == null) {
            var upper = upper(world, x, y, z, dir, null);
            return Boolean.TRUE.equals(upper) ? Boolean.TRUE : null;
        }
        if (step == PortalFluids.CLOSED || step.outDir().offsetY != 0) return false;
        WorldServer dest = step.world();
        int tx = step.x(), ty = step.y(), tz = step.z();
        return BlockRailBase.func_150049_b_(dest, tx, ty, tz)
            || ty > 0 && BlockRailBase.func_150049_b_(dest, tx, ty - 1, tz)
            || Boolean.TRUE.equals(upper(world, x, y, z, dir, step));
    }

    /**
     * Checks whether an ascending slope at (x, y, z) facing (nx, y + 1, nz) connects to an upper rail
     * across a portal. Returns {@code null} when no portal is crossed.
     */
    public static Boolean hasUpperRailAcross(WorldServer world, int x, int y, int z, int nx, int nz) {
        if (!PortalConfig.useThroughPortals) return null;
        ForgeDirection dir = PortalFluids.stepDirection(nx - x, 0, nz - z);
        if (dir == null) return null;
        var lower = PortalBoundaries.resolve(world, x, y, z, dir, true);
        return upper(world, x, y, z, dir, lower);
    }

    private static Boolean upper(WorldServer world, int x, int y, int z, ForgeDirection dir, Step lower) {
        var upper = PortalBoundaries.resolve(world, x, y + 1, z, dir, true);
        if (upper == null) return lower == null ? null : Boolean.FALSE;
        if (upper == PortalFluids.CLOSED || upper.outDir().offsetY != 0
            || lower == PortalFluids.CLOSED
            || lower != null && (lower.face() != upper.face() || lower.receiving() != upper.receiving())) return false;
        return BlockRailBase.func_150049_b_(upper.world(), upper.x(), upper.y(), upper.z());
    }

    /**
     * Propagates powered-rail signal searches across a portal boundary (up to vanilla's 8-block chain).
     * Returns {@code null} if no portal was crossed on this step.
     */
    public static Boolean poweredChainAcross(WorldServer world, BlockRailPowered railBlock, int x, int y, int z,
        int meta, boolean forward, int depth) {
        if (!PortalConfig.useThroughPortals || depth >= 8) return null;
        int shape = meta & 7;
        ForgeDirection dir = switch (shape) {
            case 0 -> forward ? ForgeDirection.SOUTH : ForgeDirection.NORTH;
            case 1 -> forward ? ForgeDirection.WEST : ForgeDirection.EAST;
            case 2 -> forward ? ForgeDirection.WEST : ForgeDirection.EAST;
            case 3 -> forward ? ForgeDirection.WEST : ForgeDirection.EAST;
            case 4 -> forward ? ForgeDirection.SOUTH : ForgeDirection.NORTH;
            case 5 -> forward ? ForgeDirection.SOUTH : ForgeDirection.NORTH;
            default -> null;
        };
        if (dir == null) return null;
        boolean stepUp = (shape == 2 && !forward) || (shape == 3 && forward)
            || (shape == 4 && !forward)
            || (shape == 5 && forward);
        var lower = PortalBoundaries.resolve(world, x, y, z, dir, true);
        var step = stepUp ? PortalBoundaries.resolve(world, x, y + 1, z, dir, true) : lower;
        if (stepUp && lower != null && (step == null || lower == PortalFluids.CLOSED || lower.face() != step.face()))
            return false;
        if (step == null) return null;
        if (step == PortalFluids.CLOSED || !PortalConfig.redstoneThroughPortals
            || step.outDir().offsetY != 0
            || !step.face()
                .group()
                .twoWay())
            return false;
        return checkRemotePowered(step.world(), railBlock, step.x(), step.y(), step.z(), step.outDir(), depth, !stepUp);
    }

    private static boolean checkRemotePowered(WorldServer dest, BlockRailPowered railBlock, int tx, int ty, int tz,
        ForgeDirection outDir, int depth, boolean allowDown) {
        if (matchesPowered(dest, railBlock, tx, ty, tz, outDir, depth)) return true;
        return allowDown && ty > 0 && matchesPowered(dest, railBlock, tx, ty - 1, tz, outDir, depth);
    }

    private static boolean matchesPowered(WorldServer dest, BlockRailPowered railBlock, int tx, int ty, int tz,
        ForgeDirection outDir, int depth) {
        if (!PortalSignals.ready(dest, tx, ty, tz) || dest.getBlock(tx, ty, tz) != railBlock) return false;
        int rMeta = dest.getBlockMetadata(tx, ty, tz);
        int rShape = rMeta & 7;
        boolean axisNS = outDir == ForgeDirection.NORTH || outDir == ForgeDirection.SOUTH;
        if (axisNS && (rShape == 1 || rShape == 2 || rShape == 3)) return false;
        if (!axisNS && (rShape == 0 || rShape == 4 || rShape == 5)) return false;
        if ((rMeta & 8) == 0) return false;
        if (dest.isBlockIndirectlyGettingPowered(tx, ty, tz)) return true;
        // Continue search in the exit direction through vanilla or another portal
        if (depth + 1 >= 8) return false;
        boolean nextForward = axisNS ? (outDir == ForgeDirection.SOUTH) : (outDir == ForgeDirection.WEST);
        Boolean remote = poweredChainAcross(dest, railBlock, tx, ty, tz, rMeta, nextForward, depth + 1);
        if (remote != null) return remote;
        int nx = tx + outDir.offsetX;
        int ny = ty;
        int nz = tz + outDir.offsetZ;
        boolean nextUp = (rShape == 2 && outDir == ForgeDirection.EAST)
            || (rShape == 3 && outDir == ForgeDirection.WEST)
            || (rShape == 4 && outDir == ForgeDirection.NORTH)
            || (rShape == 5 && outDir == ForgeDirection.SOUTH);
        if (nextUp) ny++;
        var next = new Cell(dest, nx, ny, nz);
        if (!next.loaded() || !new Cell(dest, tx, ty, tz).permits(next)) return false;
        return checkRemotePowered(dest, railBlock, nx, ny, nz, outDir, depth + 1, !nextUp);
    }

}
