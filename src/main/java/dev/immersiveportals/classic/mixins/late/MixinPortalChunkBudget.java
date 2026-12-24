package dev.immersiveportals.classic.mixins.late;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.storage.AnvilChunkLoader;
import net.minecraft.world.gen.ChunkProviderServer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mitchej123.hodgepodge.mixins.hooks.ChunkGenScheduler;

import dev.immersiveportals.classic.compat.ArrivalBudget;

@Mixin(value = ChunkGenScheduler.class, remap = false)
public abstract class MixinPortalChunkBudget implements ArrivalBudget.Receiver {

    @Unique
    private ArrivalBudget ipclassic$arrival;

    @Override
    public void ipclassic$beginArrival(ArrivalBudget arrival) {
        ipclassic$arrival = arrival;
    }

    // The scheduler checks once before spending the budget and again when recording overruns.
    @ModifyExpressionValue(
        method = "processTick",
        at = @At(
            value = "INVOKE",
            target = "Lcom/mitchej123/hodgepodge/mixins/hooks/ChunkGenScheduler;shouldAmortize()Z"),
        require = 0)
    private boolean ipclassic$paceArrival(boolean configured, WorldServer world) {
        if (ipclassic$arrival == null) return configured;
        if (ipclassic$arrival.active(world)) {
            ipclassic$arrival.beginPhase();
            return true;
        }
        /*
         * Keep distant pending reads paced after movement without changing the native generation policy.
         */
        if (ipclassic$arrival.reading(world)) return configured;
        ipclassic$arrival.finish("moved");
        ipclassic$arrival = null;
        return configured;
    }

    /**
     * Keep distant disk reads in the native pending queue instead of draining them before the tick budget applies.
     */
    @WrapOperation(
        method = "pruneAndSort",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/chunk/storage/AnvilChunkLoader;chunkExists(Lnet/minecraft/world/World;II)Z"),
        require = 0)
    private boolean ipclassic$paceReads(AnvilChunkLoader loader, World world, int x, int z,
        Operation<Boolean> original) {
        if (ipclassic$arrival != null && world instanceof WorldServer server
            && !ipclassic$arrival.immediateRead(server, x, z)) return false;
        return original.call(loader, world, x, z);
    }

    /*
     * Leave time for the closest terrain and population tasks after filling missing neighbours.
     */
    @WrapOperation(
        method = "processTick",
        at = @At(
            value = "INVOKE",
            target = "Lcom/mitchej123/hodgepodge/mixins/hooks/ChunkGenScheduler;processFills(JLnet/minecraft/world/WorldServer;Lnet/minecraft/world/gen/ChunkProviderServer;I)I"),
        require = 0)
    private int ipclassic$shareBudget(ChunkGenScheduler scheduler, long available, WorldServer world,
        ChunkProviderServer provider, int distance, Operation<Integer> original) {
        var arrival = ipclassic$arrival;
        if (arrival == null || !arrival.active(world))
            return original.call(scheduler, available, world, provider, distance);
        long share = arrival.shareBudget(available);
        if (arrival.deferFill()) return 0;
        int filled = original.call(scheduler, share, world, provider, distance);
        arrival.filled(filled);
        return filled;
    }

    /*
     * Keep overdue entries in Hodgepodge's queue. Its next pass selects the closest live candidate again.
     */
    @WrapWithCondition(
        method = "processTick",
        at = @At(
            value = "INVOKE",
            target = "Lcom/mitchej123/hodgepodge/mixins/hooks/ChunkGenScheduler;forceProcessAged(Lnet/minecraft/world/WorldServer;Lnet/minecraft/world/gen/ChunkProviderServer;I)V"),
        require = 0)
    private boolean ipclassic$allowAged(ChunkGenScheduler scheduler, WorldServer world, ChunkProviderServer provider,
        int distance) {
        return ipclassic$arrival == null || !ipclassic$arrival.active(world) || !ipclassic$arrival.deferAged();
    }

    @ModifyExpressionValue(
        method = "processPopulationQueue",
        at = @At(value = "INVOKE", target = "Lit/unimi/dsi/fastutil/longs/LongList;isEmpty()Z", ordinal = 0),
        require = 0)
    private boolean ipclassic$deferPopulation(boolean empty, long available, WorldServer world) {
        return empty || ipclassic$arrival != null && ipclassic$arrival.active(world)
            && ipclassic$arrival.deferPopulation(available);
    }

    /*
     * Keep the aged hole in the native queue until its full 3x3 neighbourhood is ready.
     */
    @Inject(
        method = "forceProcessAged",
        at = { @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/gen/ChunkProviderServer;func_73154_d(II)Lnet/minecraft/world/chunk/Chunk;"),
            @At(
                value = "INVOKE",
                target = "Lnet/minecraft/world/gen/ChunkProviderServer;provideChunk(II)Lnet/minecraft/world/chunk/Chunk;") },
        cancellable = true,
        require = 0)
    private void ipclassic$paceAgedHole(WorldServer world, ChunkProviderServer provider, int distance,
        CallbackInfo ci) {
        if (ipclassic$arrival != null && ipclassic$arrival.active(world) && ipclassic$arrival.deferNeighbor(world))
            ci.cancel();
    }

    /*
     * INVOKE_ASSIGN selects the discarded chunk. Shift past POP for an empty stack, before populationDepth changes.
     */
    @Inject(
        method = "forceProcessAged",
        at = { @At(
            value = "INVOKE_ASSIGN",
            target = "Lnet/minecraft/world/gen/ChunkProviderServer;func_73154_d(II)Lnet/minecraft/world/chunk/Chunk;",
            shift = At.Shift.AFTER),
            @At(
                value = "INVOKE_ASSIGN",
                target = "Lnet/minecraft/world/gen/ChunkProviderServer;provideChunk(II)Lnet/minecraft/world/chunk/Chunk;",
                shift = At.Shift.AFTER) },
        cancellable = true,
        require = 0)
    private void ipclassic$finishAgedFill(WorldServer world, ChunkProviderServer provider, int distance,
        CallbackInfo ci) {
        if (ipclassic$arrival != null && ipclassic$arrival.active(world) && ipclassic$arrival.stopAfterAgedFill())
            ci.cancel();
    }

    /*
     * Use the scheduler's empty-queue return without removing any pending chunks.
     */
    @ModifyExpressionValue(
        method = "generateTerrain",
        at = @At(value = "INVOKE", target = "Lit/unimi/dsi/fastutil/longs/LongSet;isEmpty()Z", ordinal = 0),
        require = 0)
    private boolean ipclassic$deferTerrain(boolean empty, WorldServer world, long available) {
        return empty || ipclassic$arrival != null && ipclassic$arrival.active(world)
            && ipclassic$arrival.deferTerrain(available);
    }

    // Observe the scheduler's own per-tick counters, including the empty-queue fast path.
    @ModifyArg(
        method = "processTick",
        at = @At(
            value = "INVOKE",
            target = "Lcom/mitchej123/hodgepodge/mixins/hooks/ChunkGenStats;recordTick(IIIIJIJJJZ)V"),
        index = 0,
        require = 0)
    private int ipclassic$observeQueue(int pending, int population, int backlog, int generated, long generationTime,
        int populated, long populationTime, long used, long available, boolean inDebt) {
        return ipclassic$finishQueue(pending, population, backlog, populated, used, available, inDebt);
    }

    /*
     * Hodgepodge versions before 2.7.223 also report the number of blocked chunk loads.
     */
    @ModifyArg(
        method = "processTick",
        at = @At(
            value = "INVOKE",
            target = "Lcom/mitchej123/hodgepodge/mixins/hooks/ChunkGenStats;recordTick(IIIIIJIJJJZ)V"),
        index = 0,
        require = 0)
    private int ipclassic$observeLegacyQueue(int pending, int population, int backlog, int blocked, int generated,
        long generationTime, int populated, long populationTime, long used, long available, boolean inDebt) {
        return ipclassic$finishQueue(pending, population, backlog, populated, used, available, inDebt);
    }

    @Unique
    private int ipclassic$finishQueue(int pending, int population, int backlog, int populated, long used,
        long available, boolean inDebt) {
        if (ipclassic$arrival != null
            && ipclassic$arrival.finished(pending, population, backlog, populated, used, available, inDebt))
            ipclassic$arrival = null;
        return pending;
    }

    @Inject(method = "removePlayer", at = @At("HEAD"), require = 0)
    private void ipclassic$endArrival(EntityPlayerMP player, CallbackInfo ci) {
        if (ipclassic$arrival != null && ipclassic$arrival.belongsTo(player)) {
            ipclassic$arrival.finish("removed");
            ipclassic$arrival = null;
        }
    }
}
