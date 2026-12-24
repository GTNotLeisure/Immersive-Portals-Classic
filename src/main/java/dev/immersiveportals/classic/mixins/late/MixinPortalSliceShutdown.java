package dev.immersiveportals.classic.mixins.late;

import java.util.function.BooleanSupplier;

import org.embeddedt.embeddium.impl.render.chunk.compile.ChunkBuildContext;
import org.embeddedt.embeddium.impl.render.chunk.compile.GlobalChunkBuildContext;
import org.embeddedt.embeddium.impl.render.chunk.compile.executor.ChunkBuilder;
import org.embeddedt.embeddium.impl.render.chunk.compile.executor.ChunkBuilder.ManagedBlocker;
import org.embeddedt.embeddium.impl.render.chunk.compile.executor.ChunkBuilder.WorkerThread;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.gtnewhorizons.angelica.rendering.celeritas.AngelicaChunkBuildContext;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;

import dev.immersiveportals.classic.client.render.PortalSliceHandoff;

@Mixin(value = ChunkBuilder.class, remap = false)
public abstract class MixinPortalSliceShutdown {

    @Shadow
    @Final
    private ChunkBuildContext localContext;

    /*
     * The queue is stopped and cancelled before this wait. A reentrant main-thread job still owns its rows.
     */
    @Inject(method = "shutdownThreads()V", at = @At("HEAD"), require = 0)
    private void ipclassic$retireLocal(CallbackInfo ci) {
        if (GlobalChunkBuildContext.get() == null && localContext instanceof AngelicaChunkBuildContext context
            && (Object) context.getWorldSlice() instanceof PortalSliceHandoff.Storage storage)
            storage.ipclassic$retireRows(context.getWorld());
    }

    /*
     * Keep Angelica's managed wait responsible for pumping render tasks until the worker has stopped.
     */
    @WrapOperation(
        method = "shutdownThreads()V",
        at = @At(
            value = "INVOKE",
            target = "Lorg/embeddedt/embeddium/impl/render/chunk/compile/executor/ChunkBuilder$ManagedBlocker;managedBlock(Ljava/util/function/BooleanSupplier;)V"),
        require = 0)
    private void ipclassic$exitCondition(ManagedBlocker blocker, BooleanSupplier stopped, Operation<Void> original,
        @Local WorkerThread worker) {
        original.call(blocker, PortalSliceHandoff.exitCondition(stopped, worker));
    }
}
