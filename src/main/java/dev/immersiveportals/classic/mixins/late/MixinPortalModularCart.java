package dev.immersiveportals.classic.mixins.late;

import net.minecraft.entity.Entity;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.immersiveportals.classic.net.SceneAppearance;
import dev.immersiveportals.classic.travel.PortalCargo;
import vswe.stevescarts.Carts.MinecartModular;

@Mixin(value = MinecartModular.class, remap = false)
public abstract class MixinPortalModularCart implements SceneAppearance.Animator {

    @Override
    public void ipclassic$animateAppearance() {
        var modules = ((MinecartModular) (Object) this).getModules();
        if (modules == null) return;
        for (int i = 0; i < modules.size(); i++) {
            if (modules.get(i) instanceof SceneAppearance.Animator animation) animation.ipclassic$animateAppearance();
        }
    }

    @Inject(method = "dropOnDeath", at = @At("HEAD"), cancellable = true)
    private void ipclassic$keepCargo(CallbackInfoReturnable<Boolean> callback) {
        /**
         * Direct destruction in Steve's Carts bypasses both vanilla's inventory loop and Forge's drop capture.
         */
        if (PortalCargo.reserved((Entity) (Object) this)) callback.setReturnValue(false);
    }
}
