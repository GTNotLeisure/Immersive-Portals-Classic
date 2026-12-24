package dev.immersiveportals.classic.portal;

import net.minecraft.block.Block;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.world.IBlockAccess;

public record BlockBounds(Block block, float minX, float minY, float minZ, float maxX, float maxY, float maxZ)
    implements AutoCloseable {

    public BlockBounds(Block block) {
        this(
            block,
            (float) block.getBlockBoundsMinX(),
            (float) block.getBlockBoundsMinY(),
            (float) block.getBlockBoundsMinZ(),
            (float) block.getBlockBoundsMaxX(),
            (float) block.getBlockBoundsMaxY(),
            (float) block.getBlockBoundsMaxZ());
    }

    public static AxisAlignedBB at(IBlockAccess world, Block block, int x, int y, int z) {
        try (var previous = new BlockBounds(block)) {
            block.setBlockBoundsBasedOnState(world, x, y, z);
            return at(block, x, y, z);
        }
    }

    public static AxisAlignedBB at(Block block, int x, int y, int z) {
        return AxisAlignedBB.getBoundingBox(
            x + block.getBlockBoundsMinX(),
            y + block.getBlockBoundsMinY(),
            z + block.getBlockBoundsMinZ(),
            x + block.getBlockBoundsMaxX(),
            y + block.getBlockBoundsMaxY(),
            z + block.getBlockBoundsMaxZ());
    }

    @Override
    public void close() {
        block.setBlockBounds(minX, minY, minZ, maxX, maxY, maxZ);
    }
}
