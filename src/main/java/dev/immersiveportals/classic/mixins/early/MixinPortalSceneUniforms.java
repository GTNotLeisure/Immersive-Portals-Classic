package dev.immersiveportals.classic.mixins.early;

import net.coderbot.iris.gl.uniform.FloatSupplier;
import net.coderbot.iris.gl.uniform.UniformHolder;
import net.coderbot.iris.gl.uniform.UniformUpdateFrequency;
import net.coderbot.iris.uniforms.IrisExclusiveUniforms;

import org.joml.Vector3d;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.client.render.PortalShaderView;

@Mixin(value = IrisExclusiveUniforms.class, remap = false)
public abstract class MixinPortalSceneUniforms {

    @ModifyReturnValue(method = "getEyePosition", at = @At("RETURN"), require = 0)
    private static Vector3d ipclassic$eye(Vector3d original) {
        var scene = PortalShaderView.environment();
        if (scene == null) return original;
        var eye = scene.eye();
        return new Vector3d(eye.x(), eye.y(), eye.z());
    }

    @ModifyReturnValue(method = "getPlayerLookVector", at = @At("RETURN"), require = 0)
    private static Vector3d ipclassic$forward(Vector3d original) {
        var scene = PortalShaderView.environment();
        if (scene == null) return original;
        var direction = scene.forward();
        return new Vector3d(direction.x(), direction.y(), direction.z());
    }

    @ModifyReturnValue(method = "getThunderStrength", at = @At("RETURN"), require = 0)
    private static float ipclassic$thunder(float original) {
        var scene = PortalShaderView.environment();
        return scene == null || scene.local() ? original : scene.thunder();
    }

    @ModifyReturnValue(method = "getLightningBoltPosition", at = @At("RETURN"), require = 0)
    private static Vector4f ipclassic$lightning(Vector4f original) {
        var scene = PortalShaderView.environment();
        if (scene == null || scene.local()) return original;
        var bolt = scene.lightning();
        if (bolt == null) return new Vector4f(0, 0, 0, 0);
        var relative = bolt.sub(scene.eye());
        return new Vector4f((float) relative.x(), (float) relative.y(), (float) relative.z(), 1);
    }

    @WrapOperation(
        method = "addIrisExclusiveUniforms",
        at = @At(
            value = "INVOKE",
            target = "Lnet/coderbot/iris/gl/uniform/UniformHolder;uniform1f(Lnet/coderbot/iris/gl/uniform/UniformUpdateFrequency;Ljava/lang/String;Lnet/coderbot/iris/gl/uniform/FloatSupplier;)Lnet/coderbot/iris/gl/uniform/UniformHolder;"),
        require = 0)
    private static UniformHolder ipclassic$flash(UniformHolder uniforms, UniformUpdateFrequency frequency, String name,
        FloatSupplier provider, Operation<UniformHolder> original) {
        if (!"endFlashIntensity".equals(name) && !"previousEndFlashIntensity".equals(name))
            return original.call(uniforms, frequency, name, provider);
        FloatSupplier sample = () -> {
            var scene = PortalShaderView.environment();
            return scene == null || scene.local() ? provider.getAsFloat() : 0;
        };
        return original.call(uniforms, frequency, name, sample);
    }
}
