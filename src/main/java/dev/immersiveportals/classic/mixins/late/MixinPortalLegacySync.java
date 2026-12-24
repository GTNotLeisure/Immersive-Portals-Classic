package dev.immersiveportals.classic.mixins.late;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.network.PacketBuffer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import com.gtnewhorizons.modularui.api.screen.ModularUIContext;
import com.gtnewhorizons.modularui.common.internal.network.IPacket;
import com.gtnewhorizons.modularui.common.internal.network.SWidgetUpdate;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.compat.LegacyTileMenu;
import dev.immersiveportals.classic.compat.MachineMenus;
import dev.immersiveportals.classic.portal.TileMenuAdapter.NativeWidgets;
import dev.immersiveportals.classic.server.PortalTileMenus;

@Mixin(value = ModularUIContext.class, remap = false)
public abstract class MixinPortalLegacySync implements LegacyTileMenu.Context {

    @Unique
    private boolean ipclassic$remote;

    @Override
    public void ipclassic$bind() {
        ipclassic$remote = true;
    }

    @Override
    public boolean ipclassic$remote() {
        return ipclassic$remote || ((ModularUIContext) (Object) this).getContainer() instanceof NativeWidgets widgets
            && widgets.ipclassic$widgetSession() != 0;
    }

    @WrapMethod(method = "readClientPacket")
    private void ipclassic$accept(PacketBuffer data, int widget, Operation<Void> original) {
        var context = (ModularUIContext) (Object) this;
        if (ipclassic$remote()) {
            if (LegacyTileMenu.receiving(this)) original.call(data, widget);
            return;
        }
        if (context.getPlayer() instanceof EntityPlayerMP player && (context.getContainer() != player.openContainer
            || MachineMenus.nativePacket(player, player.openContainer, () -> original.call(data, widget)))) return;
        original.call(data, widget);
    }

    @WrapOperation(
        method = "sendServerPacket",
        at = @At(
            value = "INVOKE",
            target = "Lcom/gtnewhorizons/modularui/common/internal/network/NetworkHandler;sendToPlayer(Lcom/gtnewhorizons/modularui/common/internal/network/IPacket;Lnet/minecraft/entity/player/EntityPlayerMP;)V"))
    private void ipclassic$send(IPacket packet, EntityPlayerMP player, Operation<Void> original) {
        if (!ipclassic$remote() || !(packet instanceof SWidgetUpdate update)) {
            original.call(packet, player);
            return;
        }
        try {
            var context = (ModularUIContext) (Object) this;
            if (context.getPlayer() == player)
                PortalTileMenus.sendWidget(player, context.getContainer(), update.widgetId, update.packet);
        } finally {
            update.packet.release();
        }
    }
}
