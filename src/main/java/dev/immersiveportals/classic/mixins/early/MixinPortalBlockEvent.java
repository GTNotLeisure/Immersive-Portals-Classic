package dev.immersiveportals.classic.mixins.early;

import net.minecraft.block.BlockEventData;
import net.minecraft.world.WorldServer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;

import dev.immersiveportals.classic.server.PortalStreaming;

@Mixin(WorldServer.class)
public abstract class MixinPortalBlockEvent {

    @ModifyReturnValue(method = "func_147485_a", at = @At("RETURN"))
    private boolean ipclassic$appearance(boolean broadcast, BlockEventData event) {
        if (broadcast) {
            var world = (WorldServer) (Object) this;
            int x = event.func_151340_a(), y = event.func_151342_b(), z = event.func_151341_c();
            PortalStreaming.changed(world, x, y, z);
            PortalStreaming.tileEvent(world, x, y, z, event.getEventID() & 255, event.getEventParameter() & 255);
        }
        return broadcast;
    }
}
