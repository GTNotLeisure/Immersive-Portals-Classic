package dev.immersiveportals.classic.mixins.early;

import java.util.function.BooleanSupplier;

import net.coderbot.iris.gl.uniform.FloatSupplier;
import net.coderbot.iris.gl.uniform.UniformHolder;
import net.coderbot.iris.gl.uniform.UniformUpdateFrequency;
import net.coderbot.iris.uniforms.IrisExclusiveUniforms;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.client.render.PortalShaderView;

@Mixin(value = IrisExclusiveUniforms.WorldInfoUniforms.class, remap = false)
public abstract class MixinPortalWorldInfo {

    @WrapOperation(
        method = "addWorldInfoUniforms",
        at = @At(
            value = "INVOKE",
            target = "Lnet/coderbot/iris/gl/uniform/UniformHolder;uniform1b(Lnet/coderbot/iris/gl/uniform/UniformUpdateFrequency;Ljava/lang/String;Ljava/util/function/BooleanSupplier;)Lnet/coderbot/iris/gl/uniform/UniformHolder;"),
        require = 0)
    private static UniformHolder ipclassic$sky(UniformHolder uniforms, UniformUpdateFrequency frequency, String name,
        BooleanSupplier provider, Operation<UniformHolder> original) {
        boolean ceiling = "hasCeiling".equals(name);
        if (!ceiling && !"hasSkylight".equals(name)) return original.call(uniforms, frequency, name, provider);
        BooleanSupplier sample = () -> {
            var scene = PortalShaderView.environment();
            return scene == null ? provider.getAsBoolean() : scene.hasSky() != ceiling;
        };
        return original.call(uniforms, frequency, name, sample);
    }

    @WrapOperation(
        method = "addWorldInfoUniforms",
        at = @At(
            value = "INVOKE",
            target = "Lnet/coderbot/iris/gl/uniform/UniformHolder;uniform1f(Lnet/coderbot/iris/gl/uniform/UniformUpdateFrequency;Ljava/lang/String;Lnet/coderbot/iris/gl/uniform/FloatSupplier;)Lnet/coderbot/iris/gl/uniform/UniformHolder;"),
        require = 0)
    private static UniformHolder ipclassic$ambient(UniformHolder uniforms, UniformUpdateFrequency frequency,
        String name, FloatSupplier provider, Operation<UniformHolder> original) {
        if (!"ambientLight".equals(name)) return original.call(uniforms, frequency, name, provider);
        FloatSupplier sample = () -> {
            var scene = PortalShaderView.environment();
            return scene == null ? provider.getAsFloat() : scene.ambient();
        };
        return original.call(uniforms, frequency, name, sample);
    }
}
