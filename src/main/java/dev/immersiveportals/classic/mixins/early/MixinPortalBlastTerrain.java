package dev.immersiveportals.classic.mixins.early;

import java.util.Iterator;
import java.util.List;

import net.minecraft.block.Block;
import net.minecraft.world.ChunkPosition;
import net.minecraft.world.Explosion;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.server.PortalBlast;

@Mixin(Explosion.class)
public abstract class MixinPortalBlastTerrain {

    @WrapOperation(
        method = "doExplosionB",
        at = @At(
            value = "INVOKE",
            target = "Ljava/util/List;iterator()Ljava/util/Iterator;",
            ordinal = 0,
            remap = false),
        require = 1)
    private Iterator<ChunkPosition> ipclassic$blastedCells(List<ChunkPosition> cells,
        Operation<Iterator<ChunkPosition>> original) {
        return (Object) this instanceof PortalBlast blast ? blast.terrain(false) : original.call(cells);
    }

    @WrapOperation(
        method = "doExplosionB",
        at = @At(
            value = "INVOKE",
            target = "Ljava/util/List;iterator()Ljava/util/Iterator;",
            ordinal = 1,
            remap = false),
        require = 1)
    private Iterator<ChunkPosition> ipclassic$ignitionCells(List<ChunkPosition> cells,
        Operation<Iterator<ChunkPosition>> original) {
        return (Object) this instanceof PortalBlast blast ? blast.terrain(true) : original.call(cells);
    }

    @WrapWithCondition(
        method = "doExplosionB",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/block/Block;dropBlockAsItemWithChance(Lnet/minecraft/world/World;IIIIFI)V"),
        require = 1)
    private boolean ipclassic$allowDrop(Block block, World world, int x, int y, int z, int metadata, float chance,
        int fortune) {
        return !((Object) this instanceof PortalBlast blast) || blast.dropping(world, x, y, z, block, metadata);
    }

    @WrapOperation(
        method = "doExplosionB",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/block/Block;onBlockExploded(Lnet/minecraft/world/World;IIILnet/minecraft/world/Explosion;)V",
            remap = false),
        require = 1)
    private void ipclassic$destroy(Block block, World world, int x, int y, int z, Explosion explosion,
        Operation<Void> original) {
        if ((Object) this instanceof PortalBlast blast)
            blast.destroy(world, x, y, z, block, () -> original.call(block, world, x, y, z, explosion));
        else original.call(block, world, x, y, z, explosion);
    }

    @WrapOperation(
        method = "doExplosionB",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;setBlock(IIILnet/minecraft/block/Block;)Z"),
        require = 1)
    private boolean ipclassic$ignite(World world, int x, int y, int z, Block block, Operation<Boolean> original) {
        return !((Object) this instanceof PortalBlast blast) || blast.mayIgnite(world, x, y, z, block)
            ? original.call(world, x, y, z, block)
            : false;
    }
}
