package dev.immersiveportals.classic.mixins.late;

import net.minecraft.client.gui.GuiTextField;
import net.minecraft.tileentity.TileEntity;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.client.MenuWorld;
import dev.immersiveportals.classic.client.PortalTileView;
import dev.immersiveportals.classic.compat.ForestryTradeMenu;
import forestry.mail.gui.GuiTradeName;
import forestry.mail.tiles.TileTrader;

@Mixin(value = GuiTradeName.class, remap = false)
public abstract class MixinPortalTradeName {

    @Shadow
    private GuiTextField addressNameField;

    @Unique
    private TileEntity ipclassic$station;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void ipclassic$bind(TileTrader station, CallbackInfo callback) {
        if (station.getWorldObj() instanceof MenuWorld) ipclassic$station = station;
    }

    @Inject(method = "setAddress", at = @At("HEAD"), cancellable = true)
    private void ipclassic$address(CallbackInfo callback) {
        if (ipclassic$station == null) return;
        callback.cancel();
        if (PortalTileView.adapter(ipclassic$station) instanceof ForestryTradeMenu menu && addressNameField != null)
            menu.setAddress(addressNameField.getText());
    }
}
