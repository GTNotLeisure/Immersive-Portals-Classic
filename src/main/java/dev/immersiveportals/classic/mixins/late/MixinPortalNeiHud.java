package dev.immersiveportals.classic.mixins.late;

import java.awt.Point;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;

import codechicken.nei.HUDRenderer;
import dev.immersiveportals.classic.client.PortalInspection;
import dev.immersiveportals.classic.client.PortalTargeting;
import dev.immersiveportals.classic.compat.PortalNei;

@Mixin(value = HUDRenderer.class, remap = false)
public abstract class MixinPortalNeiHud {

    @Shadow
    private static Point getPositioning() {
        throw new AssertionError();
    }

    @ModifyExpressionValue(
        method = "renderOverlay()V",
        at = @At(value = "INVOKE", target = "Lcodechicken/nei/NEIClientConfig;getBooleanSetting(Ljava/lang/String;)Z"))
    private static boolean ipclassic$highlight(boolean enabled) {
        if (!enabled) return false;
        if (!PortalTargeting.intercepts()) {
            PortalInspection.dismiss();
            return true;
        }
        PortalNei.draw(getPositioning());
        return false;
    }
}
