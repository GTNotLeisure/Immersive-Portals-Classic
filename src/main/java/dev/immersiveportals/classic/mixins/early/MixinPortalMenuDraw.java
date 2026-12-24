package dev.immersiveportals.classic.mixins.early;

import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.renderer.EntityRenderer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.client.PortalTileView;

@Mixin(EntityRenderer.class)
public abstract class MixinPortalMenuDraw {

    @WrapOperation(
        method = "updateCameraAndRender",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiScreen;drawScreen(IIF)V"),
        require = 0)
    private void ipclassic$drawMenu(GuiScreen screen, int x, int y, float partialTicks, Operation<Void> original) {
        PortalTileView.screen(screen, () -> original.call(screen, x, y, partialTicks));
    }
}
