package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;

import dev.immersiveportals.classic.compat.roxy.RoxyModelCache;

@Pseudo
@Mixin(targets = "net.rasanovum.roxy.legacy.bridge.ObservedModelStore", remap = false)
public abstract class MixinPortalRoxyObservedModels {

    /*
     * The individual-file path keeps its original stream and decoder. Only complete in-memory records are shared.
     */
    @Inject(
        method = "get(Ljava/lang/String;IZ)Lnet/rasanovum/roxy/legacy/bridge/ModelSnapshot;",
        at = @At(value = "NEW", target = "java/io/ByteArrayInputStream"),
        cancellable = true,
        require = 0)
    private void ipclassic$restore(String name, int metadata, boolean standardShade,
        CallbackInfoReturnable<Object> result, @Local byte[] payload,
        @Share("ipclassic$record") LocalRef<byte[]> record) {
        var model = RoxyModelCache.restoreObservation(name, metadata, standardShade, payload);
        if (model != null) result.setReturnValue(model);
        else record.set(payload);
    }

    @Inject(
        method = "get(Ljava/lang/String;IZ)Lnet/rasanovum/roxy/legacy/bridge/ModelSnapshot;",
        at = @At("RETURN"),
        require = 0)
    private void ipclassic$remember(String name, int metadata, boolean standardShade,
        CallbackInfoReturnable<Object> result, @Share("ipclassic$record") LocalRef<byte[]> record) {
        RoxyModelCache.rememberObservation(name, metadata, standardShade, record.get(), result.getReturnValue());
    }
}
