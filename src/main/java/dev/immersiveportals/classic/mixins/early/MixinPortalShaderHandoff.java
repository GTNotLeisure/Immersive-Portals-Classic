package dev.immersiveportals.classic.mixins.early;

import java.util.Map;
import java.util.function.Function;

import net.coderbot.iris.Iris;
import net.coderbot.iris.block_rendering.BlockRenderingSettings;
import net.coderbot.iris.pipeline.DeferredWorldRenderingPipeline;
import net.coderbot.iris.pipeline.PipelineManager;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.minecraft.client.Minecraft;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;

import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.client.render.PortalRenderer;
import dev.immersiveportals.classic.client.render.PortalShaderPool;
import dev.immersiveportals.classic.client.render.PortalShaderView;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.compat.roxy.RoxyShaderWarmup;

@Mixin(value = PipelineManager.class, remap = false)
public abstract class MixinPortalShaderHandoff {

    @Shadow
    @Final
    private Map<String, WorldRenderingPipeline> pipelinesPerDimension;

    @Shadow
    private String lastPreparedDimension;

    @Shadow
    private WorldRenderingPipeline pipeline;

    @Shadow
    private void resetTextureState() {
        throw new AssertionError();
    }

    @Inject(method = "preparePipeline", at = @At("HEAD"), require = 0)
    private void ipclassic$startShaderWorker(String destination, CallbackInfoReturnable<WorldRenderingPipeline> ci) {
        if (lastPreparedDimension == null && pipelinesPerDimension.isEmpty()
            && Mods.angelicaRenderer()
            && Mods.roxyTerrain()
            && Iris.getPipelineManager() == (Object) this
            && Iris.getCurrentPack()
                .isPresent()
            && !PortalHandoff.changingDimension()) RoxyShaderWarmup.start();
    }

    /**
     * Iris clears the pack before a full reload and retains it during a dimension handoff.
     */
    @Inject(method = "destroyPipeline()V", at = @At("HEAD"), require = 0)
    private void ipclassic$releaseShaderViews(CallbackInfo ci) {
        if (pipeline instanceof DeferredWorldRenderingPipeline && Mods.angelicaRenderer()
            && Iris.getPipelineManager() == (Object) this
            && Iris.getCurrentPack()
                .isEmpty()
            && Minecraft.getMinecraft()
                .func_152345_ab()) {
            if (Mods.roxyTerrain()) RoxyShaderWarmup.stop(true);
            PortalRenderer.invalidateShaders();
        }
    }

    @Inject(
        method = "preparePipeline",
        at = @At(value = "INVOKE", target = "Lnet/coderbot/iris/pipeline/PipelineManager;destroyPipeline()V"),
        require = 0)
    private void ipclassic$keepReverseView(String destination, CallbackInfoReturnable<WorldRenderingPipeline> ci,
        @Share("ipclassic$ready") LocalRef<WorldRenderingPipeline> ready) {
        if (pipeline == null || pipelinesPerDimension.size() != 1
            || pipelinesPerDimension.get(lastPreparedDimension) != pipeline) return;
        var next = PortalShaderView.exchange(lastPreparedDimension, destination, pipeline);
        if (next instanceof WorldRenderingPipeline replacement) {
            // The reverse portal now owns the old primary. Leave all other teardown work to the manager.
            pipelinesPerDimension.remove(lastPreparedDimension);
            resetTextureState();
            ready.set(replacement);
        }
    }

    @WrapWithCondition(
        method = "preparePipeline",
        at = @At(
            value = "INVOKE",
            target = "Lnet/coderbot/iris/block_rendering/BlockRenderingSettings;reloadRendererIfRequired()V"),
        require = 0)
    private boolean ipclassic$coalesceReload(BlockRenderingSettings settings) {
        return !Mods.angelicaRenderer() || settings != BlockRenderingSettings.INSTANCE
            || !settings.isReloadRequired()
            || !(Minecraft.getMinecraft().renderGlobal instanceof PortalShaderView.RendererReload reload)
            || !reload.ipclassic$deferReload();
    }

    @WrapOperation(
        method = "preparePipeline",
        at = @At(value = "INVOKE", target = "Ljava/util/function/Function;apply(Ljava/lang/Object;)Ljava/lang/Object;"),
        require = 0)
    private Object ipclassic$prepare(Function<?, ?> factory, Object dimension, Operation<Object> build,
        @Share("ipclassic$ready") LocalRef<WorldRenderingPipeline> ready) {
        var exchanged = ready.get();
        if (exchanged != null) return exchanged;
        if (dimension instanceof String name) {
            var prepared = PortalShaderView.take(name);
            if (prepared != null) return prepared;
        }
        long started = System.nanoTime();
        var result = build.call(factory, dimension);
        if (result instanceof DeferredWorldRenderingPipeline) PortalShaderPool.pipelineBuilt(started);
        return result;
    }
}
