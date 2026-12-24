package dev.immersiveportals.classic.mixins.early;

import java.util.HashSet;
import java.util.List;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.management.PlayerManager;
import net.minecraft.server.management.PlayerManager.PlayerInstance;
import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.World;
import net.minecraft.world.chunk.storage.AnvilChunkLoader;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReceiver;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;

import dev.immersiveportals.classic.compat.HodgepodgeChunks;
import dev.immersiveportals.classic.server.LiveChunks;
import dev.immersiveportals.classic.travel.PortalTeleporter;

@Mixin(value = PlayerManager.class, priority = 1100)
public abstract class MixinPortalPlayerManager {

    @WrapWithCondition(
        method = "updatePlayerPertinentChunks",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/server/management/PlayerManager$PlayerInstance;removePlayer(Lnet/minecraft/entity/player/EntityPlayerMP;)V"),
        require = 0)
    private boolean ipclassic$removeOldWatch(PlayerInstance watcher, EntityPlayerMP player) {
        return !LiveChunks.holdWatch(watcher, player);
    }

    // Remove the same square that Hodgepodge used, including on an ordinary return or disconnect.
    @ModifyExpressionValue(
        method = "removePlayer",
        at = { @At(value = "FIELD", target = "Lnet/minecraft/entity/player/EntityPlayerMP;managedPosX:D"),
            @At(value = "FIELD", target = "Lnet/minecraft/entity/player/EntityPlayerMP;managedPosZ:D") },
        require = 0)
    private double ipclassic$watchCoordinate(double coordinate, EntityPlayerMP player) {
        return HodgepodgeChunks.watchCoordinate(player, coordinate);
    }

    // Resizing the vanilla view iterates every player, using the current position to add and remove outer rows.
    @WrapOperation(
        method = "func_152622_a",
        at = { @At(value = "FIELD", target = "Lnet/minecraft/entity/player/EntityPlayerMP;posX:D"),
            @At(value = "FIELD", target = "Lnet/minecraft/entity/player/EntityPlayerMP;posZ:D") },
        require = 0)
    private double ipclassic$resizeCoordinate(EntityPlayerMP player, Operation<Double> original) {
        return HodgepodgeChunks.watchCoordinate(player, original.call(player));
    }

    /*
     * Hodgepodge follows an immediate disk hit with a synchronous provideChunk even for distant watches.
     */
    @WrapOperation(
        method = "updatePlayerPertinentChunks",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/chunk/storage/AnvilChunkLoader;chunkExists(Lnet/minecraft/world/World;II)Z",
            remap = false),
        require = 0)
    private boolean ipclassic$paceRelocation(AnvilChunkLoader loader, World world, int x, int z,
        Operation<Boolean> original, EntityPlayerMP player) {
        return original.call(loader, world, x, z) && !HodgepodgeChunks.deferRead(player, x, z);
    }

    @Inject(method = "removePlayer", at = @At("RETURN"))
    private void ipclassic$clearWatchCenter(EntityPlayerMP player, CallbackInfo ci) {
        HodgepodgeChunks.removed(player);
    }

    // Hodgepodge budgets movement, but Forge initially creates every watcher in one tick on dimension change.
    @ModifyReceiver(
        method = "addPlayer",
        at = @At(value = "INVOKE", target = "Ljava/util/List;iterator()Ljava/util/Iterator;", remap = false),
        require = 0)
    private List<ChunkCoordIntPair> ipclassic$initialWatches(List<ChunkCoordIntPair> ordered, EntityPlayerMP player,
        @Share("immediate") LocalRef<List<ChunkCoordIntPair>> immediate) {
        if (!PortalTeleporter.arriving((PlayerManager) (Object) this, player)) return ordered;
        var ready = HodgepodgeChunks.initialWatches(player, ordered);
        if (ready != ordered) immediate.set(ready);
        return ready;
    }

    // Forge's spiral filter creates missing watchers. Keep the existing distance order until the scheduler
    // calls PlayerInstance.addPlayer for each deferred position.
    @WrapWithCondition(
        method = "addPlayer",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/server/management/PlayerManager;filterChunkLoadQueue(Lnet/minecraft/entity/player/EntityPlayerMP;)V"),
        require = 0)
    private boolean ipclassic$filterInitialQueue(PlayerManager manager, EntityPlayerMP player,
        @Share("immediate") LocalRef<List<ChunkCoordIntPair>> immediate) {
        var ready = immediate.get();
        if (ready == null) return true;
        player.loadedChunks.retainAll(new HashSet<>(ready));
        return false;
    }
}
