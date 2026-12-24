package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.client.MenuWorld;
import dev.immersiveportals.classic.client.PortalTileView;
import dev.immersiveportals.classic.compat.GalacticraftMenu;
import micdoodle8.mods.galacticraft.core.client.gui.container.GuiOxygenDistributor;
import micdoodle8.mods.galacticraft.core.client.gui.element.GuiElementCheckbox;
import micdoodle8.mods.galacticraft.core.tile.TileEntityOxygenDistributor;

@Mixin(value = GuiOxygenDistributor.class, remap = false)
public abstract class MixinPortalDistributorScreen {

    @Shadow
    @Final
    private TileEntityOxygenDistributor distributor;

    @Inject(method = "onSelectionChanged", at = @At("HEAD"), cancellable = true)
    private void ipclassic$bubble(GuiElementCheckbox checkbox, boolean visible, CallbackInfo callback) {
        if (!(distributor.getWorldObj() instanceof MenuWorld)) return;
        callback.cancel();
        if (PortalTileView.adapter(distributor) instanceof GalacticraftMenu)
            PortalTileView.configure(6, visible ? 1 : 0);
    }
}
