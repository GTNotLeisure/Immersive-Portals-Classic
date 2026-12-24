package dev.immersiveportals.classic.mixins.late;

import net.minecraft.client.Minecraft;
import net.minecraftforge.event.world.WorldEvent;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.cleanroommc.modularui.ClientProxy;
import com.cleanroommc.modularui.screen.ModularContainer;

import dev.immersiveportals.classic.client.PortalTravelGui;
import dev.immersiveportals.classic.compat.ModularMenus;

@Mixin(value = ClientProxy.class, remap = false)
public abstract class MixinPortalModularTravel {

    /*
     * Unloading the departing world normally removes both the client and the integrated server's widget channels.
     */
    @Inject(method = "onUnloadWorld", at = @At("HEAD"), cancellable = true)
    private void ipclassic$keepMenu(WorldEvent.Unload event, CallbackInfo callback) {
        var client = Minecraft.getMinecraft();
        if (event.world != client.theWorld || !event.world.isRemote) return;
        var player = client.thePlayer;
        if (player != null && player.openContainer instanceof ModularContainer menu
            && PortalTravelGui.carrying(player, menu)
            && ModularMenus.carry(menu, player)) callback.cancel();
    }
}
