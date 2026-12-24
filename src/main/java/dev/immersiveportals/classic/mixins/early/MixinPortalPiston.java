package dev.immersiveportals.classic.mixins.early;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.tileentity.TileEntityPiston;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalBooleanRef;

import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.server.PortalPistonBatch;

@Mixin(TileEntityPiston.class)
public abstract class MixinPortalPiston {

    @Unique
    private PortalPistonBatch ipclassic$batch;

    @Inject(method = "<init>(Lnet/minecraft/block/Block;IIZZ)V", at = @At("RETURN"))
    private void ipclassic$join(Block block, int meta, int side, boolean extending, boolean renderHead,
        CallbackInfo ci) {
        if (block != Blocks.piston_head && !renderHead) {
            ipclassic$batch = PortalPistonBatch.join((TileEntityPiston) (Object) this);
        }
    }

    @WrapOperation(
        method = { "updateEntity", "clearPistonTileEntity" },
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;removeTileEntity(III)V"),
        require = 1)
    private void ipclassic$retire(World world, int x, int y, int z, Operation<Void> original) {
        if (ipclassic$batch != null && world instanceof WorldServer server) {
            var tile = (TileEntityPiston) (Object) this;
            if (!ipclassic$batch.carries(tile)) ipclassic$batch = null;
            else {
                ipclassic$batch.retiring(tile);
                /*
                 * A placement listener may have removed the payload or installed a different tile.
                 */
                if (new Cell(server, x, y, z).tile() != tile) return;
            }
        }
        original.call(world, x, y, z);
    }

    @WrapOperation(
        method = { "updateEntity", "clearPistonTileEntity" },
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;setBlock(IIILnet/minecraft/block/Block;II)Z"),
        require = 1)
    private boolean ipclassic$land(World world, int x, int y, int z, Block block, int meta, int flags,
        Operation<Boolean> original, @Share("ipclassic$crossed") LocalBooleanRef crossed) {
        var batch = ipclassic$batch;
        ipclassic$batch = null;
        if (batch != null && world instanceof WorldServer source) {
            var route = batch.landing(source, (TileEntityPiston) (Object) this, x, y, z, block, meta);
            if (route != null) {
                try {
                    if (route.land(
                        source,
                        batch,
                        () -> original.call(world, x, y, z, route.replacement(), 0, batch.flags(2)))) return true;
                } finally {
                    var cell = new Cell(source, x, y, z);
                    crossed.set(
                        batch.finish() || !cell.loaded()
                            || source.captureBlockSnapshots
                            || source.restoringBlockSnapshots
                            || world.getBlock(x, y, z) != block);
                }
            }
            var cell = new Cell(source, x, y, z);
            if (!cell.loaded() || world.getBlock(x, y, z) != Blocks.piston_extension || cell.tile() != null) {
                crossed.set(true);
                return false;
            }
            crossed.set(source.captureBlockSnapshots || source.restoringBlockSnapshots);
        }
        return original.call(world, x, y, z, block, meta, flags);
    }

    @WrapWithCondition(
        method = { "updateEntity", "clearPistonTileEntity" },
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/World;notifyBlockOfNeighborChange(IIILnet/minecraft/block/Block;)V"),
        require = 1)
    private boolean ipclassic$notifyLocalLanding(World world, int x, int y, int z, Block block,
        @Share("ipclassic$crossed") LocalBooleanRef crossed) {
        return !crossed.get();
    }
}
