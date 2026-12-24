package dev.immersiveportals.classic.mixins.early;

import java.util.Set;

import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.ChunkProviderServer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.immersiveportals.classic.server.SavedColumns;

@Mixin(ChunkProviderServer.class)
public abstract class MixinPortalSavedColumns implements SavedColumns.Provider {

    @Shadow(remap = false)
    private Set<Long> loadingChunks;

    @Shadow
    private Chunk defaultEmptyChunk;

    @Unique
    private Thread ipclassic$restoring;

    @Unique
    private long ipclassic$column;

    @Override
    public Chunk ipclassic$existing(int x, int z) {
        long key = ChunkCoordIntPair.chunkXZ2Int(x, z);
        if (ipclassic$restoring != null || loadingChunks.contains(key)) return null;
        ipclassic$column = key;
        ipclassic$restoring = Thread.currentThread();
        try {
            return ((ChunkProviderServer) (Object) this).loadChunk(x, z);
        } finally {
            ipclassic$restoring = null;
        }
    }

    @Inject(
        method = "originalLoadChunk",
        remap = false,
        require = 1,
        at = @At(
            value = "FIELD",
            remap = true,
            ordinal = 0,
            target = "Lnet/minecraft/world/gen/ChunkProviderServer;currentChunkProvider:Lnet/minecraft/world/chunk/IChunkProvider;"),
        cancellable = true)
    private void ipclassic$skipGeneration(int x, int z, CallbackInfoReturnable<Chunk> callback) {
        if (ipclassic$restoring != Thread.currentThread() || ipclassic$column != ChunkCoordIntPair.chunkXZ2Int(x, z))
            return;
        loadingChunks.remove(ipclassic$column);
        callback.setReturnValue(defaultEmptyChunk);
    }
}
