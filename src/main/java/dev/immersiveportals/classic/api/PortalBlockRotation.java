package dev.immersiveportals.classic.api;

import java.util.Objects;

import net.minecraft.block.Block;
import net.minecraftforge.common.util.ForgeDirection;

import dev.immersiveportals.classic.server.PistonOrientations;

public record PortalBlockRotation(ForgeDirection east, ForgeDirection up, ForgeDirection south) {

    @FunctionalInterface
    public interface Rule {

        public int rotate(int metadata, PortalBlockRotation rotation);
    }

    public PortalBlockRotation {
        if (east == ForgeDirection.UNKNOWN || up == ForgeDirection.UNKNOWN
            || south == ForgeDirection.UNKNOWN
            || east.offsetY * up.offsetZ - east.offsetZ * up.offsetY != south.offsetX
            || east.offsetZ * up.offsetX - east.offsetX * up.offsetZ != south.offsetY
            || east.offsetX * up.offsetY - east.offsetY * up.offsetX != south.offsetZ)
            throw new IllegalArgumentException("Expected a right-handed block rotation");
    }

    /**
     * Register a reversible, side-effect-free encoding during mod initialization. Returns false if another
     * provider already owns the block or a vanilla piston has a reserved encoding.
     */
    public static boolean register(Block block, Rule rule) {
        return PistonOrientations.register(Objects.requireNonNull(block), Objects.requireNonNull(rule));
    }

    public ForgeDirection apply(ForgeDirection side) {
        return switch (side) {
            case EAST -> east;
            case WEST -> east.getOpposite();
            case UP -> up;
            case DOWN -> up.getOpposite();
            case SOUTH -> south;
            case NORTH -> south.getOpposite();
            case UNKNOWN -> ForgeDirection.UNKNOWN;
        };
    }

    public PortalBlockRotation inverse() {
        return new PortalBlockRotation(
            source(ForgeDirection.EAST),
            source(ForgeDirection.UP),
            source(ForgeDirection.SOUTH));
    }

    private ForgeDirection source(ForgeDirection side) {
        for (var candidate : ForgeDirection.VALID_DIRECTIONS) {
            if (apply(candidate) == side) return candidate;
        }
        throw new IllegalStateException("Missing block axis " + side);
    }

    /**
     * Resolve orientation independently of occupancy. Native piston, tile and protection checks still apply.
     */
    public int metadata(Block block, int metadata) {
        return PistonOrientations.rotate(block, metadata, this);
    }
}
