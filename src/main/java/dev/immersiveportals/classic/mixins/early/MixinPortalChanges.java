package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.world.WorldManager;
import net.minecraft.world.WorldServer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.server.PortalStreaming;

@Mixin(WorldManager.class)
public abstract class MixinPortalChanges {

    @Shadow
    private WorldServer theWorldServer;

    @Inject(method = "playSound", at = @At("RETURN"))
    private void ipclassic$sound(String name, double x, double y, double z, float volume, float pitch,
        CallbackInfo callback) {
        var streaming = PortalStreaming.observers();
        if (streaming != null) streaming.sound(theWorldServer, null, name, x, y, z, volume, pitch);
    }

    @Inject(method = "playSoundToNearExcept", at = @At("RETURN"))
    private void ipclassic$soundExcept(EntityPlayer excluded, String name, double x, double y, double z, float volume,
        float pitch, CallbackInfo callback) {
        var streaming = PortalStreaming.observers();
        if (streaming != null) streaming.sound(theWorldServer, excluded, name, x, y, z, volume, pitch);
    }

    @Inject(method = "playAuxSFX", at = @At("RETURN"))
    private void ipclassic$auxiliary(EntityPlayer excluded, int event, int x, int y, int z, int data,
        CallbackInfo callback) {
        if (event < 2000 || event > 2006) return;
        var streaming = PortalStreaming.observers();
        if (streaming != null) streaming.auxiliary(theWorldServer, excluded, event, x, y, z, data);
    }

    @Inject(method = { "markBlockForUpdate", "markBlockForRenderUpdate" }, at = @At("HEAD"))
    private void ipclassic$invalidate(int x, int y, int z, CallbackInfo callback) {
        PortalStreaming.changed(theWorldServer, x, y, z);
    }
}
