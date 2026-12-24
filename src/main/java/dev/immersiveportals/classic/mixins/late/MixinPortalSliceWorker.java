package dev.immersiveportals.classic.mixins.late;

import org.embeddedt.embeddium.impl.render.chunk.compile.ChunkBuildContext;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.gtnewhorizons.angelica.rendering.celeritas.AngelicaChunkBuildContext;

import dev.immersiveportals.classic.client.render.PortalSliceHandoff;

@Pseudo
@Mixin(
    targets = "org.embeddedt.embeddium.impl.render.chunk.compile.executor.ChunkBuilder$WorkerRunnable",
    remap = false)
public abstract class MixinPortalSliceWorker {

    @Shadow
    @Final
    private ChunkBuildContext context;

    /*
     * At normal worker exit, swapWorldSlice() has already transferred deferred meshes to separate slices.
     */
    @Inject(method = "run()V", at = @At("RETURN"), require = 0)
    private void ipclassic$retireWorker(CallbackInfo ci) {
        if (context instanceof AngelicaChunkBuildContext worker
            && (Object) worker.getWorldSlice() instanceof PortalSliceHandoff.Storage storage) {
            storage.ipclassic$retireRows(worker.getWorld());
        }
    }
}
