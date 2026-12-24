package dev.immersiveportals.classic.mixins.late;

import net.minecraft.client.gui.GuiButton;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import crazypants.enderio.conduit.gui.GuiExternalConnectionSelector;
import dev.immersiveportals.classic.client.PortalTileView;
import dev.immersiveportals.classic.compat.ConduitMenu;

@Mixin(value = GuiExternalConnectionSelector.class, remap = false)
public abstract class MixinPortalConduitSelector {

    @Inject(method = { "actionPerformed", "func_146284_a" }, at = @At("HEAD"), cancellable = true)
    private void ipclassic$select(GuiButton button, CallbackInfo callback) {
        if (!PortalTileView.active(ConduitMenu.class)) return;
        callback.cancel();
        if (button.enabled) PortalTileView.configure(ConduitMenu.SELECT, button.id);
    }
}
