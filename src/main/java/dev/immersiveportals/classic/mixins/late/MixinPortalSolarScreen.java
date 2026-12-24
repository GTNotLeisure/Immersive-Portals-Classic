package dev.immersiveportals.classic.mixins.late;

import net.minecraft.client.gui.GuiButton;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;

import dev.immersiveportals.classic.client.MenuWorld;
import dev.immersiveportals.classic.client.PortalTileView;
import dev.immersiveportals.classic.compat.SolarMenu;
import micdoodle8.mods.galacticraft.core.client.gui.container.GuiSolar;
import micdoodle8.mods.galacticraft.core.tile.TileEntitySolar;

@Mixin(value = GuiSolar.class, remap = false)
public abstract class MixinPortalSolarScreen {

    @Shadow
    @Final
    private TileEntitySolar solarPanel;

    @Unique
    private SolarMenu ipclassic$display;

    @Inject(method = { "initGui", "func_73866_w_" }, at = @At("TAIL"), require = 1)
    private void ipclassic$bind(CallbackInfo callback) {
        ipclassic$display = PortalTileView.adapter(solarPanel) instanceof SolarMenu menu ? menu : null;
    }

    @Inject(method = { "actionPerformed", "func_146284_a" }, at = @At("HEAD"), cancellable = true, require = 1)
    private void ipclassic$toggle(GuiButton button, CallbackInfo callback) {
        if (button.id != 0 || !(solarPanel.getWorldObj() instanceof MenuWorld)) return;
        callback.cancel();
        if (button.enabled && ipclassic$display != null && PortalTileView.adapter(solarPanel) == ipclassic$display)
            PortalTileView.configure(0, solarPanel.getDisabled(0) ? 0 : 1);
    }

    @ModifyExpressionValue(
        method = { "drawGuiContainerForegroundLayer", "func_146979_b" },
        at = @At(value = "INVOKE", target = "Lmicdoodle8/mods/galacticraft/core/tile/TileEntitySolar;getSolarBoost()F"),
        require = 1)
    private float ipclassic$boost(float original) {
        return ipclassic$display == null ? original : ipclassic$display.boost();
    }

    @ModifyExpressionValue(
        method = "getStatus",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;isDaytime()Z", remap = true))
    private boolean ipclassic$daytime(boolean original) {
        return ipclassic$display == null ? original : ipclassic$display.daytime();
    }

    @ModifyExpressionValue(
        method = "getStatus",
        at = { @At(value = "INVOKE", target = "Lnet/minecraft/world/World;isRaining()Z", remap = true),
            @At(value = "INVOKE", target = "Lnet/minecraft/world/World;isThundering()Z", remap = true) },
        require = 2)
    private boolean ipclassic$rain(boolean original) {
        return ipclassic$display == null ? original : ipclassic$display.wet();
    }
}
