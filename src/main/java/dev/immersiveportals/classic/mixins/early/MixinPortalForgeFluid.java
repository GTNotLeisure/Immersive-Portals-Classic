package dev.immersiveportals.classic.mixins.early;

import java.util.Random;

import net.minecraft.block.Block;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import net.minecraftforge.fluids.BlockFluidBase;
import net.minecraftforge.fluids.BlockFluidClassic;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.server.PortalFluids;

@Mixin(value = BlockFluidClassic.class, remap = false)
public abstract class MixinPortalForgeFluid extends BlockFluidBase {

    protected MixinPortalForgeFluid() {
        super(null, null);
    }

    @WrapMethod(method = "updateTick")
    private void ipclassic$forgeFluidTick(World world, int x, int y, int z, Random random, Operation<Void> original) {
        var previous = PortalFluids.enter(world, x, y, z, this);
        try {
            original.call(world, x, y, z, random);
        } finally {
            PortalFluids.leave(previous);
        }
    }

    @WrapOperation(
        method = "updateTick",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/World;getBlock(III)Lnet/minecraft/block/Block;",
            remap = true),
        require = 0)
    private Block ipclassic$forgeNeighbor(World world, int x, int y, int z, Operation<Block> original) {
        var source = PortalFluids.source(world);
        if (source == null || source.direction(x, y, z) == null) return original.call(world, x, y, z);
        var step = source.lookup(x, y, z, true);
        if (step == null) return original.call(world, x, y, z);
        if (step == PortalFluids.CLOSED || !step.receiving() && !step.face()
            .group()
            .twoWay()) return net.minecraft.init.Blocks.air;
        return step.block();
    }

    @Inject(method = "getQuantaValue", at = @At("HEAD"), cancellable = true)
    private void ipclassic$forgeQuanta(IBlockAccess access, int x, int y, int z, CallbackInfoReturnable<Integer> cir) {
        if (!(access instanceof World world)) return;
        var source = PortalFluids.source(world);
        if (source == null || source.direction(x, y, z) == null) return;
        int quanta = source.quanta((BlockFluidClassic) (Object) this, x, y, z, quantaPerBlock);
        if (quanta != Integer.MIN_VALUE) cir.setReturnValue(quanta);
    }

    @Inject(method = "canFlowInto", at = @At("HEAD"), cancellable = true)
    private void ipclassic$forgeCanFlow(IBlockAccess access, int x, int y, int z, CallbackInfoReturnable<Boolean> cir) {
        if (!(access instanceof World world)) return;
        var source = PortalFluids.source(world);
        if (source == null || source.direction(x, y, z) == null) return;
        var step = source.lookup(x, y, z, false);
        if (step != null) cir.setReturnValue(PortalFluids.canFlowForge((BlockFluidClassic) (Object) this, step));
    }

    @WrapOperation(
        method = "updateTick",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraftforge/fluids/BlockFluidClassic;canDisplace(Lnet/minecraft/world/IBlockAccess;III)Z"),
        require = 0)
    private boolean ipclassic$forgeCanDisplace(BlockFluidClassic self, IBlockAccess access, int x, int y, int z,
        Operation<Boolean> original) {
        if (access instanceof World world) {
            var source = PortalFluids.source(world);
            if (source != null && source.direction(x, y, z) != null) {
                var step = source.lookup(x, y, z, false);
                if (step != null) return PortalFluids.canFlowForge(self, step);
            }
        }
        return original.call(self, access, x, y, z);
    }

    @Inject(method = "flowIntoBlock", at = @At("HEAD"), cancellable = true)
    private void ipclassic$forgeFlow(World world, int x, int y, int z, int meta, CallbackInfo ci) {
        var source = PortalFluids.source(world);
        if (source != null
            && source.flowForge((BlockFluidClassic) (Object) this, x, y, z, meta, densityDir, quantaPerBlock)) {
            ci.cancel();
        }
    }
}
