package dev.immersiveportals.classic.mixins.early;

import java.util.Random;

import net.minecraft.block.Block;
import net.minecraft.block.BlockDynamicLiquid;
import net.minecraft.init.Blocks;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.server.PortalFluids;

@Mixin(BlockDynamicLiquid.class)
public abstract class MixinPortalFluid {

    @WrapMethod(method = "updateTick")
    private void ipclassic$fluidTick(World world, int x, int y, int z, Random random, Operation<Void> original) {
        var previous = PortalFluids.enter(world, x, y, z, (Block) (Object) this);
        try {
            original.call(world, x, y, z, random);
        } finally {
            PortalFluids.leave(previous);
        }
    }

    @WrapOperation(
        method = { "updateTick", "func_149810_a" },
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/block/BlockDynamicLiquid;func_149804_e(Lnet/minecraft/world/World;III)I"),
        require = 1)
    private int ipclassic$decay(BlockDynamicLiquid liquid, World world, int x, int y, int z,
        Operation<Integer> original) {
        var source = PortalFluids.source(world);
        if (source == null || source.direction(x, y, z) == null) return original.call(liquid, world, x, y, z);
        var step = source.lookup(x, y, z, true);
        int local = step == null ? original.call(liquid, world, x, y, z) : -1;
        return source.decay(liquid.getMaterial(), x, y, z, step, local);
    }

    @WrapOperation(
        method = { "updateTick", "func_149808_o" },
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;getBlock(III)Lnet/minecraft/block/Block;"),
        require = 1)
    private Block ipclassic$neighbor(World world, int x, int y, int z, Operation<Block> original) {
        var source = PortalFluids.source(world);
        var step = source == null ? null : source.lookup(x, y, z, false);
        if (step == null) return original.call(world, x, y, z);
        // Vanilla's lava branch writes stone to the queried local coordinate. The real reaction goes through flow().
        if ((Object) this == Blocks.flowing_lava && step.block()
            .getMaterial() == Blocks.water.getMaterial()) return Blocks.air;
        return step.block();
    }

    @WrapOperation(
        method = { "updateTick", "func_149808_o" },
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;getBlockMetadata(III)I"),
        require = 1)
    private int ipclassic$level(World world, int x, int y, int z, Operation<Integer> original) {
        var source = PortalFluids.source(world);
        var step = source == null ? null : source.lookup(x, y, z, false);
        return step == null ? original.call(world, x, y, z) : step.metadata();
    }

    @Inject(method = "func_149813_h", at = @At("HEAD"), cancellable = true)
    private void ipclassic$flow(World world, int x, int y, int z, int metadata, CallbackInfo ci) {
        var source = PortalFluids.source(world);
        if (source != null && source.flow((BlockDynamicLiquid) (Object) this, x, y, z)) ci.cancel();
    }

    @Inject(method = "func_149809_q", at = @At("HEAD"), cancellable = true)
    private void ipclassic$canFlow(World world, int x, int y, int z, CallbackInfoReturnable<Boolean> cir) {
        var source = PortalFluids.source(world);
        var step = source == null ? null : source.lookup(x, y, z, false);
        if (step != null) cir.setReturnValue(PortalFluids.canFlow(step, ((Block) (Object) this).getMaterial()));
    }

    @Inject(id = "ipclassic$blocked", method = "func_149807_p", at = @At("HEAD"), cancellable = true)
    private void ipclassic$blocked(World world, int x, int y, int z, CallbackInfoReturnable<Boolean> cir) {
        var source = PortalFluids.source(world);
        if (source == null) return;
        var step = source.probe(x, y, z);
        if (step != null) cir.setReturnValue(PortalFluids.blocked(step));
    }

    @Inject(id = "ipclassic$dropCost", method = "func_149812_c", at = @At("HEAD"), cancellable = true)
    private void ipclassic$dropCost(World world, int x, int y, int z, int depth, int side,
        CallbackInfoReturnable<Integer> cir) {
        if (depth != 1) return;
        var source = PortalFluids.source(world);
        var step = source == null ? null : source.lookup(x, y, z, false);
        if (step != null) cir.setReturnValue(PortalFluids.cost(step, ((Block) (Object) this).getMaterial(), depth));
    }
}
