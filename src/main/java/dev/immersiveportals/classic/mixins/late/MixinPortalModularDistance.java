package dev.immersiveportals.classic.mixins.late;

import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayerMP;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.cleanroommc.modularui.factory.PosGuiData;

import dev.immersiveportals.classic.server.PortalContainerSession;

@Mixin(value = PosGuiData.class, remap = false)
public abstract class MixinPortalModularDistance {

    @Inject(
        method = "getSquaredDistance(Lnet/minecraft/entity/Entity;)D",
        at = @At("HEAD"),
        cancellable = true,
        require = 0)
    private void ipclassic$distance(Entity entity, CallbackInfoReturnable<Double> callback) {
        if (entity instanceof EntityPlayerMP player) {
            var data = (PosGuiData) (Object) this;
            if (data.getPlayer() != player) return;
            double distance = PortalContainerSession
                .distance(player, data.getX() + 0.5, data.getY() + 0.5, data.getZ() + 0.5);
            if (distance >= 0) callback.setReturnValue(distance);
        }
    }
}
