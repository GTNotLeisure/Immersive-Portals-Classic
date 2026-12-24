package dev.immersiveportals.classic.mixins.early;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.client.PortalTileView;

@Mixin(Minecraft.class)
public abstract class MixinPortalMenuScreen {

    @WrapOperation(
        method = { "runTick", "displayGuiScreen" },
        at = { @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiScreen;handleInput()V"),
            @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiScreen;updateScreen()V"),
            @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiScreen;onGuiClosed()V") })
    private void ipclassic$screen(GuiScreen screen, Operation<Void> original) {
        PortalTileView.screen(screen, () -> original.call(screen));
    }

    @WrapOperation(
        method = { "displayGuiScreen", "resize" },
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/gui/GuiScreen;setWorldAndResolution(Lnet/minecraft/client/Minecraft;II)V"))
    private void ipclassic$size(GuiScreen screen, Minecraft client, int width, int height, Operation<Void> original) {
        PortalTileView.screen(screen, () -> original.call(screen, client, width, height));
    }

    @Inject(method = "runTick", at = @At("RETURN"))
    private void ipclassic$releaseScreen(CallbackInfo callback) {
        PortalTileView.tick((Minecraft) (Object) this);
    }
}
