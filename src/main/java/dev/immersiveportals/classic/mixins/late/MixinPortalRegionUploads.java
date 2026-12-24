package dev.immersiveportals.classic.mixins.late;

import org.embeddedt.embeddium.impl.gl.arena.staging.MappedStagingBuffer;
import org.embeddedt.embeddium.impl.gl.arena.staging.StagingBuffer;
import org.embeddedt.embeddium.impl.gl.device.CommandList;
import org.embeddedt.embeddium.impl.render.chunk.region.RenderRegionManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.client.render.PortalSliceHandoff;

@Mixin(value = RenderRegionManager.class, remap = false)
public abstract class MixinPortalRegionUploads {

    @WrapWithCondition(
        method = "delete",
        at = @At(
            value = "INVOKE",
            target = "Lorg/embeddedt/embeddium/impl/gl/arena/staging/StagingBuffer;delete(Lorg/embeddedt/embeddium/impl/gl/device/CommandList;)V"),
        require = 0)
    private boolean ipclassic$deleteUpload(StagingBuffer buffer, CommandList commands) {
        return !(buffer instanceof PortalSliceHandoff.Upload upload) || !PortalSliceHandoff.offer(upload);
    }

    /*
     * Keep the original cursor, free space and fences. Only flip() can reclaim bytes still in use by the GPU.
     */
    @WrapOperation(
        method = "createStagingBuffer",
        at = @At(value = "NEW", target = "org/embeddedt/embeddium/impl/gl/arena/staging/MappedStagingBuffer"),
        require = 0)
    private static MappedStagingBuffer ipclassic$acquireUpload(CommandList commands,
        Operation<MappedStagingBuffer> original) {
        if (PortalSliceHandoff.takeUpload() instanceof MappedStagingBuffer buffer) return buffer;
        return original.call(commands);
    }
}
