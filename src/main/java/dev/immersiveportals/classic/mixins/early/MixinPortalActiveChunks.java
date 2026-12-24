package dev.immersiveportals.classic.mixins.early;

import java.util.Set;

import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.compat.HodgepodgeChunks;

@Mixin(World.class)
public abstract class MixinPortalActiveChunks {

    @Shadow
    protected Set<ChunkCoordIntPair> activeChunkSet;

    @Inject(method = "setActivePlayerChunksAndCheckLight", at = @At("RETURN"), require = 0)
    private void ipclassic$paceArrivalReads(CallbackInfo ci) {
        if ((Object) this instanceof WorldServer server) HodgepodgeChunks.prepareActive(server, activeChunkSet);
    }
}
