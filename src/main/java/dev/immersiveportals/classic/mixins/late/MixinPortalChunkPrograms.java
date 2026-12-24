package dev.immersiveportals.classic.mixins.late;

import java.util.Map;

import org.embeddedt.embeddium.impl.gl.device.RenderDevice;
import org.embeddedt.embeddium.impl.gl.shader.GlProgram;
import org.embeddedt.embeddium.impl.render.chunk.RenderPassConfiguration;
import org.embeddedt.embeddium.impl.render.chunk.ShaderChunkRenderer;
import org.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderEnvironment;
import org.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderInterface;
import org.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderOptions;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.gtnewhorizons.angelica.client.rendering.AngelicaFogService;

import dev.immersiveportals.classic.client.render.PortalTerrainPrograms;

@Mixin(value = ShaderChunkRenderer.class, remap = false)
public abstract class MixinPortalChunkPrograms {

    @Shadow
    @Final
    private Map<ChunkShaderOptions, GlProgram<ChunkShaderInterface>> programs;

    @Shadow
    @Final
    protected RenderPassConfiguration<?> renderPassConfiguration;

    @Shadow
    @Final
    protected RenderDevice device;

    @Shadow
    @Final
    protected boolean enableLegacyGLPatches;

    @Shadow
    @Final
    protected ChunkShaderEnvironment environment;

    @Shadow
    protected GlProgram<ChunkShaderInterface> activeProgram;

    @Inject(method = "delete", at = @At("HEAD"), require = 0)
    private void ipclassic$retirePrograms(CallbackInfo ci) {
        if (activeProgram == null && environment.fogService() == AngelicaFogService.INSTANCE)
            PortalTerrainPrograms.retire(device, enableLegacyGLPatches, programs);
    }

    @Inject(method = "<init>", at = @At("RETURN"), require = 0)
    private void ipclassic$preparePrograms(CallbackInfo ci) {
        if (environment.fogService() == AngelicaFogService.INSTANCE)
            PortalTerrainPrograms.prepare(device, enableLegacyGLPatches, renderPassConfiguration, programs);
    }
}
