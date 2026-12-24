package dev.immersiveportals.classic.mixins.early;

import net.coderbot.iris.pipeline.PipelineManager;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = PipelineManager.class, remap = false)
public interface AccessorPortalPipeline {

    @Accessor("pipeline")
    public void ipclassic$pipeline(WorldRenderingPipeline active);
}
