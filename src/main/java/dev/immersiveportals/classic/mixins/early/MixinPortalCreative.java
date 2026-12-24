package dev.immersiveportals.classic.mixins.early;

import net.minecraft.client.gui.GuiTextField;
import net.minecraft.client.gui.inventory.CreativeCrafting;
import net.minecraft.client.gui.inventory.GuiContainerCreative;
import net.minecraft.inventory.Container;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import dev.immersiveportals.classic.client.PortalTravelGui.CreativeState;
import dev.immersiveportals.classic.client.PortalTravelGui.CreativeView;

@Mixin(GuiContainerCreative.class)
public abstract class MixinPortalCreative implements CreativeState {

    @Unique
    private CreativeView ipclassic$openingView;

    @Shadow
    private CreativeCrafting field_147059_E;

    @Shadow
    private GuiTextField searchField;

    @Shadow
    private float currentScroll;

    @Shadow
    private void updateCreativeSearch() {
        throw new AssertionError();
    }

    @Override
    public CreativeView ipclassic$captureView() {
        var screen = (GuiContainerCreative) (Object) this;
        if (searchField == null) return null;
        return new CreativeView(
            screen.func_147056_g(),
            searchField.getVisible() ? searchField.getText() : null,
            searchField.getCursorPosition(),
            searchField.getSelectionEnd(),
            currentScroll);
    }

    @Override
    public void ipclassic$detach(Container inventory) {
        if (field_147059_E != null) inventory.removeCraftingFromCrafters(field_147059_E);
    }

    @Override
    public void ipclassic$prepareView(CreativeView view) {
        ipclassic$openingView = view;
    }

    @ModifyArg(
        method = "setCurrentCreativeTab",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiTextField;setText(Ljava/lang/String;)V"),
        index = 0,
        require = 0)
    private String ipclassic$initialQuery(String text) {
        var view = ipclassic$openingView;
        if (view == null || view.query() == null
            || !text.isEmpty()
            || view.tab() != ((GuiContainerCreative) (Object) this).func_147056_g()
            || !searchField.getText()
                .isEmpty())
            return text;
        ipclassic$openingView = null;
        return view.query();
    }

    @Override
    public void ipclassic$restoreView(CreativeView view) {
        var screen = (GuiContainerCreative) (Object) this;
        // Vanilla preserves the tab and page itself. Respect a different selection made by an init listener.
        if (view.tab() != screen.func_147056_g() || searchField == null
            || currentScroll != 0
            || !(screen.inventorySlots instanceof AccessorPortalCreativeItems items)) return;
        if (view.query() != null) {
            if (!searchField.getVisible()) return;
            if (!view.query()
                .equals(searchField.getText())) {
                if (ipclassic$openingView == null || !searchField.getText()
                    .isEmpty()) return;
                searchField.setText(view.query());
                updateCreativeSearch();
            }
            searchField.setCursorPosition(view.cursor());
            searchField.setSelectionPos(view.selection());
        }
        if (view.scroll() > 0) {
            currentScroll = view.scroll();
            items.ipclassic$scroll(currentScroll);
        }
    }
}
