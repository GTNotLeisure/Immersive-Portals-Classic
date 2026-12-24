package dev.immersiveportals.classic.mixins.late;

import net.coderbot.iris.gl.program.ProgramBuilder;
import net.coderbot.iris.pipeline.DeferredWorldRenderingPipeline;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;

import com.gtnewhorizons.angelica.glsm.shader.UniformType;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;

import dev.immersiveportals.classic.client.render.PortalCurveShader;

@Mixin(value = DeferredWorldRenderingPipeline.class, remap = false)
public abstract class MixinPortalCurvePrograms {

    @ModifyArgs(
        method = "beginBuilder",
        at = @At(
            value = "INVOKE",
            target = "Lnet/coderbot/iris/gl/program/ProgramBuilder;begin(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Lcom/google/common/collect/ImmutableSet;)Lnet/coderbot/iris/gl/program/ProgramBuilder;"))
    private static void ipclassic$clipPrograms(Args args) {
        String name = args.get(0);
        String fragment = args.get(5);
        if (name != null && name.startsWith("shadow")
            && args.get(2) == null
            && args.get(3) == null
            && args.get(4) == null) {
            String vertex = args.get(1);
            String transformed = PortalCurveShader.shadowVertex(vertex);
            if (transformed != vertex) {
                var clipped = PortalCurveShader.fragment(fragment, true);
                if (clipped != fragment) {
                    args.set(1, transformed);
                    args.set(5, clipped);
                    return;
                }
            }
        }
        args.set(5, PortalCurveShader.fragment(fragment));
    }

    @ModifyReturnValue(method = "beginBuilder", at = @At("RETURN"))
    private static ProgramBuilder ipclassic$externalUniform(ProgramBuilder builder) {
        builder.externallyManagedUniform(PortalCurveShader.UNIFORM, UniformType.VEC4);
        builder.externallyManagedUniform(PortalCurveShader.SHADOW_AXES, UniformType.VEC4);
        return builder;
    }
}
