package dev.immersiveportals.classic.mixins.late;

import net.coderbot.iris.uniforms.transforms.SmoothedFloat;

import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;

import dev.immersiveportals.classic.client.render.PortalShaderView;

@Mixin(value = SmoothedFloat.class, remap = false)
public abstract class MixinPortalSmoothedFloat {

    @ModifyExpressionValue(
        method = "update()V",
        at = @At(
            value = "FIELD",
            target = "Lnet/coderbot/iris/uniforms/transforms/SmoothedFloat;hasInitialValue:Z",
            opcode = Opcodes.GETFIELD),
        require = 0)
    private boolean ipclassic$keepSample(boolean initialized) {
        if (!initialized) return false;
        var history = PortalShaderView.history();
        return history == null || !history.firstFrame();
    }
}
