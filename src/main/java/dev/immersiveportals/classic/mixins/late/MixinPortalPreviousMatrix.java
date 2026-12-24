package dev.immersiveportals.classic.mixins.late;

import java.util.function.Supplier;

import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.immersiveportals.classic.client.render.PortalShaderHistory;
import dev.immersiveportals.classic.client.render.PortalShaderView;

@Mixin(targets = "net.coderbot.iris.uniforms.MatrixUniforms$Previous", remap = false)
public abstract class MixinPortalPreviousMatrix implements PortalShaderHistory.Previous {

    @Shadow
    @Final
    private Supplier<Matrix4fc> parent;

    @Shadow
    @Final
    private Matrix4f current;

    @Shadow
    @Final
    private Matrix4f previous;

    @Shadow
    private int lastFrame;

    @Override
    public void ipclassic$adopt(Matrix4fc latest) {
        // The pipeline manager resets its frame counter when changing worlds.
        current.set(latest);
        previous.set(latest);
        lastFrame = -1;
    }

    @Inject(method = "get()Lorg/joml/Matrix4fc;", at = @At("HEAD"), cancellable = true, require = 0)
    private void ipclassic$previous(CallbackInfoReturnable<Matrix4fc> cir) {
        var history = PortalShaderView.history();
        if (history != null) cir.setReturnValue(history.previous(this, parent));
    }
}
