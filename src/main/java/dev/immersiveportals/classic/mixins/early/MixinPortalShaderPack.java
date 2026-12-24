package dev.immersiveportals.classic.mixins.early;

import net.coderbot.iris.shaderpack.ShaderPack;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;

import dev.immersiveportals.classic.client.render.PortalShaderProgram;

@Mixin(value = ShaderPack.class, remap = false)
public abstract class MixinPortalShaderPack {

    @ModifyExpressionValue(
        method = "getProgramSet",
        at = @At(value = "INVOKE", target = "Lnet/coderbot/iris/Iris;getCurrentDimensionId()I"),
        require = 0)
    private int ipclassic$destination(int actual) {
        return PortalShaderProgram.dimension(actual);
    }

    @ModifyExpressionValue(
        method = "getProgramSet",
        at = @At(
            value = "INVOKE",
            target = "Lnet/coderbot/iris/shaderpack/ShaderPack;resolveDimensionFolder(Ljava/util/Map;Ljava/util/Set;Ljava/lang/String;Ljava/lang/String;I)Ljava/lang/String;"),
        require = 0)
    private String ipclassic$reportSource(String folder) {
        PortalShaderProgram.reportSource(folder);
        return folder;
    }
}
