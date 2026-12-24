package dev.immersiveportals.classic.mixins.late;

import net.minecraft.network.PacketBuffer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.gtnewhorizons.modularui.api.screen.ModularUIContext;
import com.gtnewhorizons.modularui.common.internal.network.CWidgetUpdate;
import com.gtnewhorizons.modularui.common.internal.network.IPacket;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.client.PortalTileView;
import dev.immersiveportals.classic.compat.LegacyTileMenu;

@Mixin(value = ModularUIContext.class, remap = false)
public abstract class MixinPortalLegacyClient {

    @Inject(method = "readServerPacket", at = @At("HEAD"), cancellable = true)
    private void ipclassic$acceptServer(PacketBuffer data, int widget, CallbackInfo callback) {
        if (this instanceof LegacyTileMenu.Context binding && binding.ipclassic$remote()
            && !LegacyTileMenu.receiving(this)) callback.cancel();
    }

    @WrapOperation(
        method = "sendClientPacket",
        at = @At(
            value = "INVOKE",
            target = "Lcom/gtnewhorizons/modularui/common/internal/network/NetworkHandler;sendToServer(Lcom/gtnewhorizons/modularui/common/internal/network/IPacket;)V"))
    private void ipclassic$sendClient(IPacket packet, Operation<Void> original) {
        if (!(packet instanceof CWidgetUpdate update) || !PortalTileView.preparingWidgets()
            && !(this instanceof LegacyTileMenu.Context binding && binding.ipclassic$remote())) {
            original.call(packet);
            return;
        }
        try {
            var context = (ModularUIContext) (Object) this;
            PortalTileView.sendWidget(context.getContainer(), update.widgetId, update.packet);
        } finally {
            update.packet.release();
        }
    }
}
