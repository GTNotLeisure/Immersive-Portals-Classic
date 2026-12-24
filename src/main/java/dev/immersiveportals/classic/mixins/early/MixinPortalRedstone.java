package dev.immersiveportals.classic.mixins.early;

import net.minecraft.block.Block;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;

import dev.immersiveportals.classic.server.PortalNeighbors;
import dev.immersiveportals.classic.server.PortalSignals;

@Mixin(World.class)
public abstract class MixinPortalRedstone {

    @ModifyReturnValue(method = "getIndirectPowerLevelTo", at = @At("RETURN"))
    private int ipclassic$weak(int local, int x, int y, int z, int side) {
        return local == 0 && (Object) this instanceof WorldServer world
            ? PortalSignals.power(world, x, y, z, side, false)
            : local;
    }

    @ModifyReturnValue(method = "isBlockProvidingPowerTo", at = @At("RETURN"))
    private int ipclassic$strong(int local, int x, int y, int z, int side) {
        return local == 0 && (Object) this instanceof WorldServer world
            ? PortalSignals.power(world, x, y, z, side, true)
            : local;
    }

    // Some sources notify an air cell without requesting a render update.
    @ModifyExpressionValue(
        method = "notifyBlockOfNeighborChange",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;getBlock(III)Lnet/minecraft/block/Block;"))
    private Block ipclassic$changed(Block block, int x, int y, int z, Block cause) {
        if ((Object) this instanceof WorldServer world) PortalNeighbors.changed(world, x, y, z);
        return block;
    }
}
