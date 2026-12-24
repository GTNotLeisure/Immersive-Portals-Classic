package dev.immersiveportals.classic.server;

import java.util.IdentityHashMap;
import java.util.Map;

import net.minecraft.block.Block;
import net.minecraft.block.BlockAnvil;
import net.minecraft.block.BlockDoor;
import net.minecraft.block.BlockFenceGate;
import net.minecraft.block.BlockHugeMushroom;
import net.minecraft.block.BlockPumpkin;
import net.minecraft.block.BlockRotatedPillar;
import net.minecraft.block.BlockSlab;
import net.minecraft.block.BlockStairs;
import net.minecraft.block.BlockTrapDoor;
import net.minecraft.init.Blocks;
import net.minecraftforge.common.util.ForgeDirection;

import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalBlockRotation;
import dev.immersiveportals.classic.api.PortalBlockRotation.Rule;
import dev.immersiveportals.classic.compat.SectionIds;

public class PistonOrientations {

    private static final Map<Block, Rule> RULES = new IdentityHashMap<>();
    private static final ForgeDirection[] AXES = { ForgeDirection.UP, ForgeDirection.EAST, ForgeDirection.SOUTH };
    private static final ForgeDirection[] STAIRS = { ForgeDirection.EAST, ForgeDirection.WEST, ForgeDirection.SOUTH,
        ForgeDirection.NORTH };
    private static final ForgeDirection[] HORIZONTAL = { ForgeDirection.SOUTH, ForgeDirection.WEST,
        ForgeDirection.NORTH, ForgeDirection.EAST };

    private PistonOrientations() {}

    public static boolean register(Block block, Rule rule) {
        return block != Blocks.piston && block != Blocks.sticky_piston && RULES.putIfAbsent(block, rule) == null;
    }

    public static int rotate(Block block, int metadata, PortalBlockRotation rotation) {
        if (metadata < 0 || metadata > 0xffff || block.hasTileEntity(metadata)) return -1;
        if (block == Blocks.piston || block == Blocks.sticky_piston) {
            if (metadata >= ForgeDirection.VALID_DIRECTIONS.length) return -1;
            return rotation.apply(ForgeDirection.getOrientation(metadata))
                .ordinal();
        }
        var rule = RULES.get(block);
        int target = transform(block, metadata, rotation, rule);
        if (target < 0 || target > 15 && target != metadata && target > SectionIds.metadataLimit()
            || block.hasTileEntity(target)) return -1;
        return transform(block, target, rotation.inverse(), rule) == metadata ? target : -1;
    }

    private static int transform(Block block, int meta, PortalBlockRotation rotation, Rule rule) {
        if (rule != null) {
            try {
                return rule.rotate(meta, rotation);
            } catch (RuntimeException | LinkageError failure) {
                ImmersivePortals.LOG.debug(
                    "Cannot rotate {} at metadata {}",
                    Block.blockRegistry.getNameForObject(block),
                    meta,
                    failure);
                return -1;
            }
        }
        if (block instanceof BlockRotatedPillar) {
            int bits = meta & 12;
            if (bits == 12) return meta;
            return (meta & ~12) | axis(rotation.apply(AXES[bits >> 2])) << 2;
        }
        if (block == Blocks.quartz_block && meta >= 2 && meta <= 4) {
            return 2 + axis(rotation.apply(AXES[meta - 2]));
        }
        if (block instanceof BlockStairs) {
            // A straight stair is the union of two perpendicular half-cubes. A roll can swap their roles.
            var half = rotation.apply((meta & 4) == 0 ? ForgeDirection.DOWN : ForgeDirection.UP);
            var side = rotation.apply(STAIRS[meta & 3]);
            if (side.offsetY != 0) {
                var old = half;
                half = side;
                side = old;
            }
            if (half.offsetY == 0) return -1;
            return (meta & ~7) | (half == ForgeDirection.UP ? 4 : 0) | index(STAIRS, side);
        }
        if (block instanceof BlockSlab && !block.renderAsNormalBlock()) {
            if (rotation.up().offsetY == 0) return -1;
            return rotation.up() == ForgeDirection.DOWN ? meta ^ 8 : meta;
        }
        if (block instanceof BlockTrapDoor) {
            if (rotation.up().offsetY == 0) return -1;
            var support = ForgeDirection.getOrientation((meta & 3) + 2);
            int turned = rotation.apply(support)
                .ordinal() - 2;
            return ((meta & ~3) | turned) ^ (rotation.up() == ForgeDirection.DOWN ? 8 : 0);
        }
        if (block instanceof BlockPumpkin || block instanceof BlockFenceGate
            || block instanceof BlockAnvil
            || block instanceof BlockDoor) {
            if (rotation.up() != ForgeDirection.UP) return -1;
            if (block instanceof BlockDoor && (meta & 8) != 0) return meta;
            return (meta & ~3) | index(HORIZONTAL, rotation.apply(HORIZONTAL[meta & 3]));
        }
        if (block instanceof BlockHugeMushroom && meta == 10) return rotation.up().offsetY == 0 ? -1 : meta;
        if (block instanceof BlockHugeMushroom && meta >= 1 && meta <= 9) {
            if (rotation.up() != ForgeDirection.UP) return -1;
            int x = (meta - 1) % 3 - 1;
            int z = (meta - 1) / 3 - 1;
            int turnedX = x * rotation.east().offsetX + z * rotation.south().offsetX;
            int turnedZ = x * rotation.east().offsetZ + z * rotation.south().offsetZ;
            return 5 + turnedX + 3 * turnedZ;
        }
        // Unregistered variants, dyes and unrelated mod data keep their native metadata.
        return meta;
    }

    private static int index(ForgeDirection[] list, ForgeDirection direction) {
        for (int i = 0; i < list.length; i++) {
            if (list[i] == direction) return i;
        }
        throw new IllegalArgumentException("Not a horizontal direction " + direction);
    }

    private static int axis(ForgeDirection side) {
        return side.offsetY != 0 ? 0 : side.offsetX != 0 ? 1 : 2;
    }
}
