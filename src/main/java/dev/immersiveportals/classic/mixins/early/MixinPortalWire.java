package dev.immersiveportals.classic.mixins.early;

import net.minecraft.block.BlockRedstoneWire;
import net.minecraft.util.Direction;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.ForgeDirection;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;

import dev.immersiveportals.classic.server.PortalNeighbors;
import dev.immersiveportals.classic.server.PortalSignals;

@Mixin(BlockRedstoneWire.class)
public abstract class MixinPortalWire {

    @ModifyReturnValue(method = "isPowerProviderOrWire(Lnet/minecraft/world/IBlockAccess;IIII)Z", at = @At("RETURN"))
    private static boolean ipclassic$connect(boolean local, IBlockAccess blocks, int x, int y, int z, int side) {
        /*
         * Vanilla passes the neighbor coordinates and a horizontal direction. Slopes use -1.
         */
        if (local || side < 0
            || side >= Direction.directionToFacing.length
            || !(blocks instanceof WorldServer world)
            || !PortalNeighbors.active()) return local;
        var direction = ForgeDirection.getOrientation(Direction.directionToFacing[side]);
        return PortalSignals.connectsAcross(world, x - direction.offsetX, y, z - direction.offsetZ, direction, false);
    }
}
