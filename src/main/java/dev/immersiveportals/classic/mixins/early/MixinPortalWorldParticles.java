package dev.immersiveportals.classic.mixins.early;

import net.minecraft.world.WorldServer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.server.PortalStreaming;

@Mixin(WorldServer.class)
public abstract class MixinPortalWorldParticles {

    @Inject(method = "func_147487_a", at = @At("RETURN"))
    private void ipclassic$relayParticles(String name, double x, double y, double z, int count, double dx, double dy,
        double dz, double speed, CallbackInfo callback) {
        var streaming = PortalStreaming.observers();
        if (streaming != null)
            streaming.particles((WorldServer) (Object) this, name, x, y, z, count, dx, dy, dz, speed);
    }
}
