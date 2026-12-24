package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.immersiveportals.classic.client.MenuWorld;
import dev.immersiveportals.classic.client.PortalTileView;
import dev.immersiveportals.classic.compat.GalacticraftMenu;
import micdoodle8.mods.galacticraft.core.client.gui.container.GuiOxygenSealer;
import micdoodle8.mods.galacticraft.core.tile.TileEntityOxygenSealer;
import micdoodle8.mods.galacticraft.core.util.EnumColor;
import micdoodle8.mods.galacticraft.core.util.GCCoreUtil;

@Mixin(value = GuiOxygenSealer.class, remap = false)
public abstract class MixinPortalSealerScreen {

    @Shadow
    @Final
    private TileEntityOxygenSealer sealer;

    @Inject(method = "getStatus", at = @At("HEAD"), cancellable = true)
    private void ipclassic$vent(CallbackInfoReturnable<String> callback) {
        if (sealer.getWorldObj() instanceof MenuWorld && PortalTileView.adapter(sealer) instanceof GalacticraftMenu menu
            && menu.blocked())
            callback.setReturnValue(EnumColor.DARK_RED + GCCoreUtil.translate("gui.status.sealerblocked.name"));
    }

    @Inject(method = "getThermalStatus", at = @At("HEAD"), cancellable = true)
    private void ipclassic$thermal(CallbackInfoReturnable<String> callback) {
        if (sealer.getWorldObj() instanceof MenuWorld && PortalTileView.adapter(sealer) instanceof GalacticraftMenu menu
            && menu.heated())
            callback.setReturnValue(EnumColor.DARK_GREEN + GCCoreUtil.translate("gui.status.on.name"));
    }
}
