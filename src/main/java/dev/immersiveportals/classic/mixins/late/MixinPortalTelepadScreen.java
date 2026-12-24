package dev.immersiveportals.classic.mixins.late;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.entity.player.EntityPlayer;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.client.MenuWorld;
import dev.immersiveportals.classic.client.PortalTileView;
import dev.immersiveportals.classic.compat.TelepadMenu;
import micdoodle8.mods.galacticraft.core.client.gui.element.GuiElementTextBox;
import micdoodle8.mods.galacticraft.planets.asteroids.client.gui.GuiShortRangeTelepad;
import micdoodle8.mods.galacticraft.planets.asteroids.tile.TileEntityShortRangeTelepad;

@Mixin(value = GuiShortRangeTelepad.class, remap = false)
public abstract class MixinPortalTelepadScreen {

    @Shadow
    @Final
    private TileEntityShortRangeTelepad telepad;

    @Shadow
    public abstract boolean canPlayerEdit(GuiElementTextBox field, EntityPlayer player);

    @Inject(method = { "actionPerformed", "func_146284_a" }, at = @At("HEAD"), cancellable = true, require = 1)
    private void ipclassic$toggle(GuiButton button, CallbackInfo callback) {
        if (button.id != 0 || !(telepad.getWorldObj() instanceof MenuWorld)) return;
        callback.cancel();
        if (button.enabled && PortalTileView.adapter(telepad) instanceof TelepadMenu)
            PortalTileView.configure(0, telepad.getDisabled(0) ? 0 : 1);
    }

    @Inject(method = "onTextChanged", at = @At("HEAD"), cancellable = true)
    private void ipclassic$address(GuiElementTextBox field, String text, CallbackInfo callback) {
        if (!(telepad.getWorldObj() instanceof MenuWorld)) return;
        callback.cancel();
        if (!field.isTextFocused || !(PortalTileView.adapter(telepad) instanceof TelepadMenu)
            || !canPlayerEdit(field, Minecraft.getMinecraft().thePlayer)) return;
        int value = field.getIntegerValue();
        if (field.id == 1) telepad.address = value;
        else if (field.id == 2) telepad.targetAddress = value;
        else return;
        PortalTileView.configure(field.id, 0, Integer.toString(value));
    }
}
