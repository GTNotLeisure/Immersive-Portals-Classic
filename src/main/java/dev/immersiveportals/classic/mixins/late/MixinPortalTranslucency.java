package dev.immersiveportals.classic.mixins.late;

import net.coderbot.iris.block_rendering.BlockRenderingSettings;
import net.coderbot.iris.pipeline.DeferredWorldRenderingPipeline;
import net.coderbot.iris.pipeline.ShadowRenderer;
import net.coderbot.iris.shaderpack.PackDirectives;
import net.coderbot.iris.shaderpack.ProgramSet;
import net.minecraft.client.renderer.EntityRenderer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.gtnewhorizons.angelica.compat.mojang.Camera;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;

import dev.immersiveportals.classic.client.render.PortalRenderer;
import dev.immersiveportals.classic.client.render.PortalShaderLayout;
import dev.immersiveportals.classic.client.render.PortalShaderProgram;
import dev.immersiveportals.classic.client.render.PortalShaderView;
import dev.immersiveportals.classic.client.render.PortalShadowPass;

@Mixin(value = DeferredWorldRenderingPipeline.class, remap = false)
public abstract class MixinPortalTranslucency implements PortalShaderLayout {

    @Unique
    private BlockRenderingSettings ipclassic$materials;

    @Unique
    private PackDirectives ipclassic$directives;

    @Unique
    private boolean ipclassic$viewMargin;

    @Inject(method = "<init>", at = @At("RETURN"), require = 0)
    private void ipclassic$readDirectives(ProgramSet programs, CallbackInfo ci) {
        ipclassic$directives = programs.getPackDirectives();
        ipclassic$viewMargin = PortalShaderProgram.subtractsViewMargin(programs);
    }

    @Override
    public int ipclassic$shaderDistance(int chunks) {
        var environment = PortalShaderView.environment();
        if (environment != null) {
            /*
             * The horizon includes the distance to the exit and the visible terrain radius.
             */
            int horizon = (int) Math.ceil(environment.shaderDistance() / 16.0);
            return ipclassic$viewMargin ? horizon + 16 : horizon;
        }
        // Some packs subtract 256 blocks before calculating fog, clouds and reflections.
        // Leave the actual LOD radius alone and preserve at least the first 16 visible chunks.
        if (!ipclassic$viewMargin || chunks <= 0 || chunks >= 32) return chunks;
        return 16 + Math.min(chunks, 16);
    }

    @Override
    public int ipclassic$shadowResolution() {
        return ipclassic$directives == null ? 0
            : ipclassic$directives.getShadowDirectives()
                .getResolution();
    }

    /**
     * A reused pipeline can retain temporal color and shadow attachments across unrelated portal cameras.
     */
    @ModifyExpressionValue(
        method = "prepareRenderTargets",
        at = { @At(value = "INVOKE", target = "Lnet/coderbot/iris/rendertarget/RenderTargets;isFullClearRequired()Z"),
            @At(value = "INVOKE", target = "Lnet/coderbot/iris/shadows/ShadowRenderTargets;isFullClearRequired()Z") },
        require = 0)
    private boolean ipclassic$clearHistory(boolean clear) {
        var history = PortalShaderView.history();
        return clear || history != null && history.firstFrame();
    }

    /**
     * A secondary program set must not rebuild the primary world's chunks or replace its material table.
     */
    @ModifyExpressionValue(
        method = "<init>",
        at = @At(
            value = "FIELD",
            target = "Lnet/coderbot/iris/block_rendering/BlockRenderingSettings;INSTANCE:Lnet/coderbot/iris/block_rendering/BlockRenderingSettings;"),
        require = 0)
    private BlockRenderingSettings ipclassic$settings(BlockRenderingSettings current) {
        if (!PortalShaderView.rendering()) return current;
        if (ipclassic$materials == null) ipclassic$materials = new BlockRenderingSettings();
        return ipclassic$materials;
    }

    @Override
    public void ipclassic$captureLayout() {
        var settings = new BlockRenderingSettings();
        ipclassic$copyDirectives(BlockRenderingSettings.INSTANCE, settings);
        ipclassic$materials = settings;
    }

    @Override
    public boolean ipclassic$applyLayout() {
        var settings = ipclassic$materials;
        if (settings == null) return false;
        ipclassic$copyDirectives(settings, BlockRenderingSettings.INSTANCE);
        ipclassic$materials = null;
        return true;
    }

    @Unique
    private static void ipclassic$copyDirectives(BlockRenderingSettings settings, BlockRenderingSettings active) {
        // The same pack still owns the shared block, item and entity maps. Only directives may differ by folder.
        active.setAmbientOcclusionLevel(settings.getAmbientOcclusionLevel());
        active.setDisableDirectionalShading(settings.shouldDisableDirectionalShading());
        active.setUseSeparateAo(settings.shouldUseSeparateAo());
        active.setBreaksAnisotropy(settings.breaksAnisotropy());
        active.setUseExtendedVertexFormat(settings.shouldUseExtendedVertexFormat());
    }

    /**
     * Keep the pack's prepare passes, but do not submit the primary world's shadow casters to a remote eye.
     */
    @WrapWithCondition(
        method = "renderShadows",
        at = @At(
            value = "INVOKE",
            target = "Lnet/coderbot/iris/pipeline/ShadowRenderer;renderShadows(Lnet/minecraft/client/renderer/EntityRenderer;Lcom/gtnewhorizons/angelica/compat/mojang/Camera;)V"),
        require = 0)
    private boolean ipclassic$shadows(ShadowRenderer shadows, EntityRenderer renderer, Camera camera) {
        if (!PortalShaderView.rendering()) return true;
        PortalShadowPass.render(shadows, ipclassic$directives);
        return false;
    }

    @Inject(method = "finalizeLevelRendering", at = @At("RETURN"), require = 0)
    private void ipclassic$finishPrimary(CallbackInfo ci) {
        PortalShaderView.finishPrimary(this);
    }

    @Inject(method = "beginTranslucents", at = @At("RETURN"), require = 0)
    private void ipclassic$translucents(CallbackInfo ci) {
        if (!PortalShaderView.rendering()) PortalRenderer.translucentTerrain();
    }
}
