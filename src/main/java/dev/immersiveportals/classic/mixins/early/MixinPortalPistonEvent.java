package dev.immersiveportals.classic.mixins.early;

import net.minecraft.block.Block;
import net.minecraft.block.BlockPistonBase;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.server.PortalPistonBatch;

@Mixin(WorldServer.class)
public abstract class MixinPortalPistonEvent {

    // Vanilla and EFR build their own movement lists inside this event. Observe the tiles they actually create.
    @WrapOperation(
        method = "func_147485_a",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/block/Block;onBlockEventReceived(Lnet/minecraft/world/World;IIIII)Z"),
        require = 1)
    private boolean ipclassic$pistonEvent(Block block, World world, int x, int y, int z, int event, int side,
        Operation<Boolean> original) {
        if (block instanceof BlockPistonBase && world instanceof WorldServer server) {
            return PortalPistonBatch
                .move(server, x, y, z, event, side, () -> original.call(block, world, x, y, z, event, side));
        }
        return original.call(block, world, x, y, z, event, side);
    }
}
