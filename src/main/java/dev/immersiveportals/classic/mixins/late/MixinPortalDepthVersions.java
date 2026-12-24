package dev.immersiveportals.classic.mixins.late;

import net.coderbot.iris.compat.dh.DHCompat;
import net.coderbot.iris.pipeline.DeferredWorldRenderingPipeline;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;

import dev.immersiveportals.classic.client.render.PortalShaderView;

@Mixin(value = DeferredWorldRenderingPipeline.class, remap = false)
public abstract class MixinPortalDepthVersions implements PortalShaderView.DepthVersions {

    @Override
    public int ipclassic$viewDepthVersion(int version) {
        // DH maintains a second, independent copy of the framebuffer's native version.
        return DHCompat.isPresent() ? version : version ^ Integer.MIN_VALUE;
    }

    // Iris 2.2.46 tests only this counter when moving depth attachments. Each framebuffer starts at zero.
    @ModifyExpressionValue(
        method = { "<init>", "prepareRenderTargets" },
        at = @At(
            value = "INVOKE",
            target = "Lnet/coderbot/iris/rendertarget/IRenderTargetExt;iris$getDepthBufferVersion()I"),
        require = 2)
    private int ipclassic$separateDepthVersions(int version) {
        return PortalShaderView.rendering() ? ipclassic$viewDepthVersion(version) : version;
    }
}
