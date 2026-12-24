package dev.immersiveportals.classic.mixins.early;

import net.coderbot.iris.Iris;
import net.minecraft.client.Minecraft;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;

import dev.immersiveportals.classic.client.render.PortalShaderLayout;
import dev.immersiveportals.classic.client.render.PortalShaderView;
import dev.immersiveportals.classic.compat.roxy.RoxyPortalDepth;

@Pseudo
@Mixin(targets = "net.rasanovum.roxy.legacy.shader.ShaderHooks", remap = false)
public abstract class MixinPortalRoxyDepth {

    @ModifyVariable(
        method = "lambda$uniforms$0(Ljava/lang/String;[F)[F",
        at = @At("HEAD"),
        argsOnly = true,
        ordinal = 0,
        require = 0)
    private static String ipclassic$landingMatrix(String name) {
        /*
         * Roxy retains the previous primary camera matrices when its terrain runtime closes.
         */
        if (!name.endsWith("Prev") || PortalShaderView.rendering()
            || !RoxyPortalDepth.firstPrimaryFrame(Minecraft.getMinecraft().theWorld)) return name;
        return switch (name) {
            case "vxProjPrev" -> "vxProj";
            case "vxModelViewPrev" -> "vxModelView";
            case "vxViewProjPrev" -> "vxViewProj";
            default -> name;
        };
    }

    @ModifyReturnValue(method = "lambda$uniforms$0(Ljava/lang/String;[F)[F", at = @At("RETURN"), require = 0)
    private static float[] ipclassic$viewMatrix(float[] original, String name) {
        var target = PortalShaderView.output();
        return target == null ? original : RoxyPortalDepth.matrix(target, name, original);
    }

    @ModifyExpressionValue(
        method = "lambda$uniforms$1()I",
        at = @At(value = "INVOKE", target = "Lnet/rasanovum/roxy/legacy/terrain/ModernTerrain;distance()I"),
        require = 0)
    private static int ipclassic$viewDistance(int chunks) {
        var pipeline = Iris.getPipelineManager()
            .getPipelineNullable();
        return pipeline instanceof PortalShaderLayout layout ? layout.ipclassic$shaderDistance(chunks) : chunks;
    }

    @ModifyExpressionValue(
        method = "depth(Z)I",
        at = { @At(value = "FIELD", target = "Lnet/rasanovum/roxy/legacy/shader/ShaderHooks;opaqueDepth:I"),
            @At(value = "FIELD", target = "Lnet/rasanovum/roxy/legacy/shader/ShaderHooks;translucentDepth:I") },
        require = 0)
    private static int ipclassic$viewDepth(int depth) {
        var target = PortalShaderView.output();
        return target == null ? depth : RoxyPortalDepth.texture(target);
    }
}
