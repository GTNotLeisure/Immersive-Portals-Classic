package dev.immersiveportals.classic.mixins.late;

import net.minecraft.entity.player.EntityPlayerMP;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.cleanroommc.modularui.api.UIFactory;
import com.cleanroommc.modularui.factory.GuiData;
import com.cleanroommc.modularui.factory.GuiManager;
import com.cleanroommc.modularui.factory.PosGuiData;

import dev.immersiveportals.classic.compat.ModularMenus;
import dev.immersiveportals.classic.compat.PortalTileFactory;
import dev.immersiveportals.classic.server.PortalContainerSession;
import dev.immersiveportals.classic.server.PortalInteraction;

@Mixin(value = GuiManager.class, remap = false)
public abstract class MixinPortalModularFactoryOpen {

    /*
     * Native position descriptors resolve in the player's world before a window can be validated.
     */
    @Inject(method = "open", at = @At("HEAD"), cancellable = true)
    private static <T extends GuiData> void ipclassic$requireDestination(UIFactory<T> factory, T data,
        EntityPlayerMP player, CallbackInfo callback) {
        if (PortalContainerSession.remoteCallback(player)) {
            callback.cancel();
            return;
        }
        if (PortalInteraction.remote(player)) {
            if (factory instanceof ModularMenus.Factory remote) {
                if (!remote.ipclassic$opening(player, data)) callback.cancel();
            } else {
                callback.cancel();
                PortalTileFactory.open(factory, data, player);
            }
            return;
        }
        if (data instanceof PosGuiData position && PortalContainerSession.nativePage(
            player,
            position.getWorld(),
            position.getX(),
            position.getY(),
            position.getZ(),
            () -> GuiManager.open(factory, data, player))) callback.cancel();
    }
}
