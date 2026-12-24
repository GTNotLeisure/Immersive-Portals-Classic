package dev.immersiveportals.classic.mixins.early;

import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.network.play.client.C15PacketClientSettings;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.server.Viewer;

@Mixin(NetHandlerPlayServer.class)
public abstract class MixinPortalViewDistance implements Viewer.ClientSettings {

    @Unique
    private volatile int ipclassic$viewDistance;

    // The play connection outlives the player instance. Leave vanilla and other mods' watch radii untouched.
    @Inject(method = "processClientSettings", at = @At("HEAD"), require = 0)
    private void ipclassic$rememberDistance(C15PacketClientSettings packet, CallbackInfo ci) {
        ipclassic$viewDistance = Math.max(0, packet.func_149521_d());
    }

    @Override
    public int ipclassic$requestedDistance() {
        return ipclassic$viewDistance;
    }
}
