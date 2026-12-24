package dev.immersiveportals.classic.mixins.early;

import java.util.List;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.network.Packet;
import net.minecraft.network.play.server.S21PacketChunkData;
import net.minecraft.server.management.PlayerManager.PlayerInstance;
import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.chunk.Chunk;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.server.ChunkUpdateTrace;
import dev.immersiveportals.classic.server.LiveChunks;
import dev.immersiveportals.classic.server.PortalStreaming;
import dev.immersiveportals.classic.travel.PortalTeleporter;

@Mixin(PlayerInstance.class)
public abstract class MixinPortalUnwatch {

    @Shadow
    @Final
    private List<EntityPlayerMP> playersWatchingChunk;

    @Shadow
    @Final
    private ChunkCoordIntPair chunkLocation;

    /*
     * Skip only unsent section deltas. Preserve chunk lookup, dirty list reset and Forge tile callbacks.
     */
    @WrapOperation(
        method = "sendChunkUpdate",
        at = @At(
            value = "NEW",
            target = "(Lnet/minecraft/world/chunk/Chunk;ZI)Lnet/minecraft/network/play/server/S21PacketChunkData;"),
        require = 0)
    private S21PacketChunkData ipclassic$dirtySections(Chunk chunk, boolean full, int sections,
        Operation<S21PacketChunkData> original) {
        if (!full && PortalStreaming.tickets()
            .pendingUpdate(chunk, chunkLocation, playersWatchingChunk)) {
            ChunkUpdateTrace.skipPending();
            return null;
        }
        return original.call(chunk, full, sections);
    }

    @WrapWithCondition(
        method = "sendChunkUpdate",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/server/management/PlayerManager$PlayerInstance;sendToAllPlayersWatchingChunk(Lnet/minecraft/network/Packet;)V"),
        require = 0)
    private boolean ipclassic$hasUpdate(PlayerInstance watcher, Packet packet) {
        return packet != null;
    }

    // At this point the dirty section packet has already been built. Empty unload packets use removePlayer.
    @Inject(method = "sendToAllPlayersWatchingChunk", at = @At("HEAD"), require = 0)
    private void ipclassic$countUpdate(Packet packet, CallbackInfo ci) {
        if (ChunkUpdateTrace.ENABLED && packet instanceof S21PacketChunkData)
            ChunkUpdateTrace.record(playersWatchingChunk, chunkLocation);
    }

    // This condition guards only the empty S21 packet. All watcher cleanup and Forge UnWatch events still run.
    @WrapOperation(
        method = "removePlayer",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/chunk/Chunk;func_150802_k()Z"),
        require = 0)
    private boolean ipclassic$sendUnload(Chunk chunk, Operation<Boolean> original, EntityPlayerMP player) {
        return !LiveChunks.leavingWorld(player, chunk) && !PortalTeleporter.discardUnload(player, chunk)
            && original.call(chunk);
    }
}
