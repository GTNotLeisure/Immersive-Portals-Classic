package dev.immersiveportals.classic.mixins.early;

import net.minecraft.block.Block;
import net.minecraft.block.BlockLiquid;
import net.minecraft.entity.Entity;
import net.minecraft.init.Blocks;
import net.minecraft.util.Vec3;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.ForgeDirection;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.server.PortalBoundaries;
import dev.immersiveportals.classic.server.PortalFluids;

@Mixin(BlockLiquid.class)
public abstract class MixinPortalCurrent {

    @WrapOperation(
        method = "getFlowVector",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/block/BlockLiquid;getEffectiveFlowDecay(Lnet/minecraft/world/IBlockAccess;III)I"),
        require = 1)
    private int ipclassic$currentLevel(BlockLiquid liquid, IBlockAccess blocks, int nx, int ny, int nz,
        Operation<Integer> original, IBlockAccess access, int x, int y, int z) {
        if (access instanceof WorldServer world && ny == y && (nx != x || nz != z) && PortalFluids.vanilla(liquid)) {
            var side = PortalFluids.stepDirection(nx - x, 0, nz - z);
            var step = PortalBoundaries.resolve(world, x, y, z, side, true);
            if (step != null)
                return PortalFluids.effective(step, liquid.getMaterial(), world.getBlockMetadata(x, y, z));
        }
        return original.call(liquid, blocks, nx, ny, nz);
    }

    @ModifyExpressionValue(
        method = "velocityToAddToEntity",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/block/BlockLiquid;getFlowVector(Lnet/minecraft/world/IBlockAccess;III)Lnet/minecraft/util/Vec3;"),
        require = 1)
    private Vec3 ipclassic$fallingCurrent(Vec3 flow, World world, int x, int y, int z, Entity entity, Vec3 velocity) {
        return world instanceof WorldServer server ? PortalFluids.downward(flow, server, x, y, z, (Block) (Object) this)
            : flow;
    }

    @WrapOperation(
        method = "func_149805_n",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;getBlock(III)Lnet/minecraft/block/Block;"),
        require = 1)
    private Block ipclassic$lavaContact(World world, int nx, int ny, int nz, Operation<Block> original, World owner,
        int x, int y, int z) {
        if (owner instanceof WorldServer server
            && ((Object) this == Blocks.lava || (Object) this == Blocks.flowing_lava)) {
            var side = PortalFluids.stepDirection(nx - x, ny - y, nz - z);
            var step = PortalBoundaries.resolve(server, x, y, z, side, true);
            if (step != null) {
                if (step.outDir() == ForgeDirection.DOWN && side != ForgeDirection.UP) return Blocks.air;
                return PortalFluids.vanilla(step.block()) ? step.block() : Blocks.air;
            }
        }
        return original.call(world, nx, ny, nz);
    }
}
