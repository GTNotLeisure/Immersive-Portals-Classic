package dev.immersiveportals.classic.mixins.late;

import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.inventory.GuiContainer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.client.MenuWorld;
import dev.immersiveportals.classic.client.PortalTileView;
import dev.immersiveportals.classic.compat.GalacticraftMenu;
import micdoodle8.mods.galacticraft.core.client.gui.container.GuiCargoLoader;
import micdoodle8.mods.galacticraft.core.client.gui.container.GuiCargoUnloader;
import micdoodle8.mods.galacticraft.core.client.gui.container.GuiFuelLoader;
import micdoodle8.mods.galacticraft.core.client.gui.container.GuiOxygenSealer;
import micdoodle8.mods.galacticraft.core.client.gui.container.GuiRefinery;
import micdoodle8.mods.galacticraft.core.energy.tile.TileBaseElectricBlock;

@Mixin(
    value = { GuiCargoLoader.class, GuiCargoUnloader.class, GuiFuelLoader.class, GuiOxygenSealer.class,
        GuiRefinery.class },
    remap = false)
public abstract class MixinPortalLoaderScreen {

    @Inject(method = { "actionPerformed", "func_146284_a" }, at = @At("HEAD"), cancellable = true, require = 1)
    private void ipclassic$toggle(GuiButton button, CallbackInfo callback) {
        var menu = ((GuiContainer) (Object) this).inventorySlots;
        if (button.id != 0 || !(menu.getSlot(0).inventory instanceof TileBaseElectricBlock tile)
            || !(tile.getWorldObj() instanceof MenuWorld)) return;
        callback.cancel();
        if (button.enabled && PortalTileView.adapter(tile) instanceof GalacticraftMenu)
            PortalTileView.configure(0, tile.getDisabled(0) ? 0 : 1);
    }
}
