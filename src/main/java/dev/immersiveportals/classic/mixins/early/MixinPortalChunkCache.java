package dev.immersiveportals.classic.mixins.early;

import net.minecraft.world.ChunkCache;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import dev.immersiveportals.classic.client.render.PortalRenderAccess;

@Mixin(ChunkCache.class)
public abstract class MixinPortalChunkCache {

    @ModifyVariable(
        method = "<init>(Lnet/minecraft/world/World;IIIIIII)V",
        at = @At("LOAD"),
        argsOnly = true,
        index = 1)
    private World ipclassic$view(World original) {
        var world = PortalRenderAccess.snapshot(original);
        return world == null ? original : world;
    }
}
