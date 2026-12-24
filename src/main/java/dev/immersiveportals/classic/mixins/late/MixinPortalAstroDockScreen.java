package dev.immersiveportals.classic.mixins.late;

import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.inventory.GuiContainer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.client.MenuWorld;
import dev.immersiveportals.classic.client.PortalTileView;
import dev.immersiveportals.classic.compat.AstroDockMenu;
import micdoodle8.mods.galacticraft.planets.asteroids.client.gui.GuiAstroMinerDock;
import micdoodle8.mods.galacticraft.planets.asteroids.tile.TileEntityMinerBase;

@Mixin(value = GuiAstroMinerDock.class, remap = false)
public abstract class MixinPortalAstroDockScreen {

    @Inject(method = { "actionPerformed", "func_146284_a" }, at = @At("HEAD"), cancellable = true, require = 1)
    private void ipclassic$recall(GuiButton button, CallbackInfo callback) {
        var menu = ((GuiContainer) (Object) this).inventorySlots;
        if (!(menu.getSlot(0).inventory instanceof TileEntityMinerBase dock)
            || !(dock.getWorldObj() instanceof MenuWorld)) return;
        callback.cancel();
        if (button.id == 0 && button.enabled && PortalTileView.adapter(dock) instanceof AstroDockMenu)
            PortalTileView.configure(0, 0);
    }
}
