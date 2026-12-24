package dev.immersiveportals.classic.mixins.late;

import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import codechicken.lib.vec.BlockCoord;
import dev.immersiveportals.classic.server.PortalStreaming;

@Pseudo
@Mixin(targets = "codechicken.multipart.handler.MultipartSPH$", remap = false)
public abstract class MixinPortalMultipartUpdates {

    @Inject(method = "getTileStream", at = @At("RETURN"), require = 0)
    private void ipclassic$partChange(World world, BlockCoord pos, CallbackInfoReturnable<?> callback) {
        if (world instanceof WorldServer server && PortalStreaming.observers() != null) PortalStreaming.tickets()
            .changed(server, pos.x, pos.y, pos.z);
    }
}
