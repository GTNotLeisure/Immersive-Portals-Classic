package dev.immersiveportals.classic.mixins.late;

import net.minecraftforge.event.entity.player.PlayerInteractEvent;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.api.PortalUseEvent;
import dev.immersiveportals.classic.compat.InfinityHarvest;
import fox.spiteful.avaritia.LudicrousEvents;

@Mixin(value = LudicrousEvents.class, remap = false)
public abstract class MixinPortalInfinityHarvest {

    @Inject(method = "onPlayerMine", at = @At("HEAD"), cancellable = true)
    private void ipclassic$portalClick(PlayerInteractEvent event, CallbackInfo callback) {
        if (!(event instanceof PortalUseEvent portal)) return;
        callback.cancel();
        InfinityHarvest.pickaxe(portal);
    }
}
