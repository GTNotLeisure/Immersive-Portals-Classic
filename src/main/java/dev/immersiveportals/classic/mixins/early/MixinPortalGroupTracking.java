package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.EntityTracker;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.world.chunk.Chunk;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.travel.PortalRelations;

@Mixin(EntityTracker.class)
public abstract class MixinPortalGroupTracking {

    @Inject(method = "func_85172_a", at = @At("HEAD"))
    private void ipclassic$trackGroup(EntityPlayerMP player, Chunk chunk, CallbackInfo ci) {
        PortalRelations.startGroupTracking(player);
    }
}
